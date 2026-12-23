package com.wangzan101.mika.backup

import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ImageModelSettings
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.VideoSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * SharedPreferences values that are stored as base64 ciphertext.
 *
 * Everything else in shared_prefs is copied as-is. The keys here are the only ones whose
 * values are encrypted with a KeyStore key; copying them raw would leave the new install
 * unable to read them (the old KeyStore keys die with the old install).
 *
 * Values are base64 of [KeyCipher] output (12-byte IV + ciphertext + GCM tag), written with
 * either java.util.Base64 or android.util.Base64.NO_WRAP, which share the same alphabet.
 *
 * 这是 shared_prefs 里密文键的唯一登记表：真正的秘密写在 [SECRET_KEYS]，改成明文存的那几项从 [PlainData.PREFS] 派生。
 * 新增一个用 cipher 写 prefs 的存储却没登记，BackupAliasRegistryTest 会失败。
 */
object BackupPrefs {
    /** 值的形状：整个值是一段密文，或是一个 JSON 对象、其中每个值是一段密文（如「服务 id → Key」）。 */
    enum class Shape { WHOLE, JSON_MAP }

    sealed interface EncryptedPrefKey {
        val alias: String
        val shape: Shape
        fun matches(key: String): Boolean

        data class Exact(val key: String, override val alias: String, override val shape: Shape = Shape.WHOLE) : EncryptedPrefKey {
            override fun matches(key: String): Boolean = key == this.key
        }

        data class Prefix(val prefix: String, override val alias: String, override val shape: Shape = Shape.WHOLE) : EncryptedPrefKey {
            override fun matches(key: String): Boolean = key.startsWith(prefix)
        }
    }

    /** 用密钥库密钥加密的秘密：prefs 文件名 -> 其中的密文键。 */
    private val SECRET_KEYS: Map<String, List<EncryptedPrefKey>> = mapOf(
        "${FeatureFlags.PREFS}.xml" to listOf(
            EncryptedPrefKey.Exact("speech_doubao_credentials_encrypted", "mika-speech-keys"),
            EncryptedPrefKey.Prefix("speech_bailian_key_encrypted_", "mika-speech-keys"),
            EncryptedPrefKey.Exact(ImageModelSettings.KEYS_KEY, BackupEngine.PROVIDER_KEYS_ALIAS, Shape.JSON_MAP),
            EncryptedPrefKey.Exact(VideoSettings.KEYS_KEY, BackupEngine.PROVIDER_KEYS_ALIAS, Shape.JSON_MAP),
        ),
        "web_search.xml" to listOf(
            EncryptedPrefKey.Prefix("api_key_encrypted_", "mika-web-search-key"),
            EncryptedPrefKey.Exact("api_key_encrypted", "mika-web-search-key"),
        ),
        "mika_call_settings.xml" to listOf(
            EncryptedPrefKey.Exact("volc_credentials_v1", "mika-volc-realtime-calls"),
        ),
        "mika_voice_model_accounts.xml" to listOf(
            EncryptedPrefKey.Prefix("voice_owned_", "mika-voice-model-accounts"),
        ),
        "mika_call_voice_profiles.xml" to listOf(
            EncryptedPrefKey.Exact("encrypted_profiles_v1", "mika-call-voice-profiles"),
        ),
        "task_recovery.xml" to listOf(
            EncryptedPrefKey.Exact("clip_backup", "mika-clip-backup"),
        ),
    )

    /** prefs file name -> encrypted string keys in it. */
    val encryptedKeys: Map<String, List<EncryptedPrefKey>> =
        (SECRET_KEYS.entries.map { it.key to it.value } +
            PlainData.PREFS.map { (name, entry) -> "$name.xml" to listOf<EncryptedPrefKey>(EncryptedPrefKey.Exact(entry.first, entry.second)) })
            .groupBy({ it.first }, { it.second }).mapValues { it.value.flatten() }

    private fun entryFor(fileName: String, key: String): EncryptedPrefKey? =
        encryptedKeys[fileName]?.firstOrNull { it.matches(key) }

    private val mapJson = Json

    /** [Shape.JSON_MAP] 的值：逐项换算；换算不了的项（解不开的旧密文）去掉，记进 [dropped]。整段不是 JSON 对象时为 null。 */
    private fun mapValues(value: String, dropped: MutableList<String>, convert: (String) -> String?): String? {
        val obj = runCatching { mapJson.parseToJsonElement(value).jsonObject }.getOrNull() ?: return null
        val out = buildMap {
            obj.forEach { (id, v) ->
                val converted = runCatching { v.jsonPrimitive.content }.getOrNull()?.let(convert)
                if (converted == null) dropped += id else put(id, JsonPrimitive(converted))
            }
        }
        return JsonObject(out).toString()
    }

    /**
     * Export: decrypt every encrypted string value in [xml] (a SharedPreferences file).
     * Returns (transformed XML, key -> alias for values that were decrypted, keys that
     * could not be decrypted and were dropped). Non-string entries and unknown keys are
     * copied unchanged.
     */
    fun transformForExport(
        xml: ByteArray,
        fileName: String,
        cipherFor: (String) -> KeyCipher,
    ): Triple<ByteArray, Map<String, String>, List<String>> {
        val transformed = mutableMapOf<String, String>()
        val skipped = mutableListOf<String>()
        val out = transform(xml) { key, value ->
            val entry = entryFor(fileName, key) ?: return@transform value
            val alias = entry.alias
            val decrypt = { cipherText: String ->
                runCatching {
                    String(cipherFor(alias).decrypt(Base64.getDecoder().decode(cipherText)), Charsets.UTF_8)
                }.getOrNull()
            }
            val plain = when (entry.shape) {
                Shape.WHOLE -> decrypt(value)
                Shape.JSON_MAP -> {
                    val dropped = mutableListOf<String>()
                    mapValues(value, dropped, decrypt).also { skipped += dropped.map { id -> "$key/$id" } }
                }
            }
            if (plain == null) {
                skipped += key
                null // drop the entry: its ciphertext is useless on a new install
            } else {
                transformed[key] = alias
                plain
            }
        }
        return Triple(out, transformed, skipped)
    }

    /**
     * Import: re-encrypt every string value listed in [aliases] (key -> alias) with this
     * install's fresh KeyStore keys. Values are stored as base64 ciphertext, as before.
     */
    fun transformForImport(
        xml: ByteArray,
        fileName: String,
        aliases: Map<String, String>,
        cipherFor: (String) -> KeyCipher,
    ): ByteArray = transform(xml) { key, value ->
        val alias = aliases[key] ?: return@transform value
        val encrypt = { plain: String ->
            Base64.getEncoder().encodeToString(cipherFor(alias).encrypt(plain.toByteArray(Charsets.UTF_8)))
        }
        when (entryFor(fileName, key)?.shape ?: Shape.WHOLE) {
            Shape.WHOLE -> encrypt(value)
            Shape.JSON_MAP -> mapValues(value, mutableListOf(), encrypt)
                ?: throw BackupException("$fileName: $key is not a JSON object")
        }
    }

    internal fun validateXml(xml: ByteArray) {
        readMap(xml)
    }

    /** Restore installs whole files, so even a key omitted from the incoming map can be lost. */
    internal fun wouldOverwrite(localFile: File, incomingXml: ByteArray, reencryptedKeys: Set<String>): Boolean {
        // An unreadable or malformed local file can still be recovered after confirmation.
        val local = try {
            readValues(localFile.readBytes())
        } catch (_: IOException) {
            return true
        } catch (_: BackupException) {
            return true
        }
        if (local.isEmpty()) return false
        val incoming = readValues(incomingXml)
        // The ZIP holds plaintext for these keys while the local file holds install-specific ciphertext.
        return local.any { (key, value) -> key in reencryptedKeys || incoming[key] != value }
    }

    private fun readValues(xml: ByteArray): Map<String, Pair<String, Any>> = buildMap {
        val children = readMap(xml).childNodes
        for (i in 0 until children.length) {
            val element = children.item(i) as? Element ?: continue
            val value = when (element.tagName) {
                "string" -> element.textContent
                "set" -> {
                    val items = element.getElementsByTagName("string")
                    (0 until items.length).map { items.item(it).textContent }.toSet()
                }
                else -> element.getAttribute("value")
            }
            put(element.getAttribute("name"), element.tagName to value)
        }
    }

    /**
     * Parse a SharedPreferences XML document, apply [transform] to each direct `<string>`
     * child of `<map>`, and serialize it back. [transform] gets (key, current text) and
     * returns the new text, or null to drop the entry. Throws [BackupException] on bad XML.
     */
    private fun transform(xml: ByteArray, transform: (key: String, value: String) -> String?): ByteArray {
        val root = readMap(xml)
        val children = root.childNodes
        val toRemove = mutableListOf<Node>()
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE || node.nodeName != "string") continue
            val element = node as Element
            val key = element.getAttribute("name")
            val value = element.textContent ?: ""
            val replacement = transform(key, value)
            if (replacement == null) toRemove += node else element.textContent = replacement
        }
        toRemove.forEach { root.removeChild(it) }
        val out = ByteArrayOutputStream()
        try {
            TransformerFactory.newInstance().newTransformer().apply {
                setOutputProperty(OutputKeys.ENCODING, "UTF-8")
                setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
                setOutputProperty(OutputKeys.STANDALONE, "yes")
                setOutputProperty(OutputKeys.INDENT, "no")
            }.transform(DOMSource(root.ownerDocument), StreamResult(out))
        } catch (e: Exception) {
            throw BackupException("Could not write SharedPreferences file: ${e.message}")
        }
        return out.toByteArray()
    }

    private fun readMap(xml: ByteArray): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            // The file comes from the user's own backup, but never parse external entities.
            // Best effort: some Android parsers do not support this feature flag.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isNamespaceAware = false
            isExpandEntityReferences = false
        }
        val doc = try {
            factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
        } catch (e: Exception) {
            throw BackupException("SharedPreferences file is not valid XML: ${e.message}")
        }
        val root = doc.documentElement
        if (root == null || root.tagName != "map") throw BackupException("SharedPreferences file has no <map> root")
        return root
    }
}
