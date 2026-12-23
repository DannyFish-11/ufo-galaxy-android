package com.wangzan101.mika.backup

import android.content.Context
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException

/**
 * 不是秘密的用户数据(工作流、清单、记忆、个人画像、任务摘要、话题、联系人、归纳、通话记录和人设、模板、规则)明文存盘,
 * 换手机时随安卓的备份和设备迁移一起带走(见 `res/xml/data_extraction_rules.xml`)。
 *
 * 以前它们也用密钥库的密钥加密;密钥不出本机,换机后解不开,等于全丢。现在:
 * - 存储拿 [codec] 当 [KeyCipher] 用:写明文;读时先按旧密钥解一次(还没改写的旧文件),解不开、本机没有旧密钥就当明文。
 * - 启动时 [migrate] 把还是密文的文件和偏好值一次改写成明文,改完删掉旧密钥;之后读写都不再碰密钥库。
 * - 应用内备份([BackupEngine])按别名取 [cipher]:这些别名给的就是 [codec],导出、导入都是明文。
 *
 * API Key、账号令牌、代理密码这些真正的秘密照旧用密钥库加密,不在这里。
 */
object PlainData {
    /** 文件(相对 filesDir) -> 以前加密它的密钥别名。 */
    val FILES: Map<String, String> = mapOf(
        "memory/memory.bin" to "mika-memory",
        "memory/profile.bin" to "mika-memory",
        "task_memory/task_memory.bin" to "mika-memory",
        "proactive/topics.bin" to "mika-proactive-topics",
        "proactive/contacts.bin" to "mika-proactive-contacts",
        "proactive/digest.bin" to "mika-proactive-digest",
        "call-history-v2.enc" to "mika-call-history",
    )

    /** 偏好文件名 -> (键, 以前的别名)。值是 base64 写的数据(以前是密文,现在是明文)。 */
    val PREFS: Map<String, Pair<String, String>> = mapOf(
        "mika_call_persona" to ("encrypted_persona_v1" to "mika-call-persona"),
        "mika_call_templates" to ("encrypted_templates_v1" to "mika-call-templates"),
        "mika_call_instructions" to ("encrypted_rules_v1" to "mika-call-instructions"),
        "mika_call_history" to ("encrypted_calls_v1" to "mika-call-history"),
    )

    val ALIASES: Set<String> = FILES.values.toSet() + PREFS.values.map { it.second }

    private const val STATE = "plain_data"
    private const val MIGRATED = "migrated_v1"

    /** 这些存储用的「加解密」:见类说明。[alias] 是以前加密它的密钥,只为读还没改写的旧文件。 */
    fun codec(alias: String): KeyCipher = Codec { legacy(alias) }

    /** 应用内备份按别名取:明文存的给 [codec],别的照旧是密钥库的密钥。 */
    fun cipher(alias: String): KeyCipher = if (alias in ALIASES) codec(alias) else KeystoreKeyCipher(alias)

    internal class Codec(private val legacy: () -> KeyCipher?) : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()
        override fun decrypt(data: ByteArray): ByteArray = legacy()?.let { plainOf(data, it) } ?: data.copyOf()
    }

    /** 按 [legacy] 解得开就是旧密文,给解出来的;解不开(认证不过、短得不像密文)为 null:本来就是明文。 */
    internal fun plainOf(data: ByteArray, legacy: KeyCipher): ByteArray? {
        // 旧格式至少有 12 字节 IV 和 16 字节 GCM 标签。不要用密钥库异常判断长度，
        // 否则暂时无法解密的文件也会算作迁移成功，导致旧密钥被删。
        if (data.size < 12 + 16) return null
        return try {
            legacy.decrypt(data)
        } catch (e: AEADBadTagException) {
            null
        }
    }

    private fun legacy(alias: String): KeyCipher? =
        if (keyStore().containsAlias(alias)) KeystoreKeyCipher(alias) else null

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /**
     * 启动时在主线程上跑一次(别的存储读写之前):还是密文的改写成明文,每个别名的都改完就删掉旧密钥。
     * 有哪个这会儿读不了(密钥库忙)就不记「做过了」,下次启动再来。
     */
    fun migrate(context: Context) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (state.getBoolean(MIGRATED, false)) return
        val ks = keyStore()
        var done = true
        for (alias in ALIASES) {
            if (!ks.containsAlias(alias)) continue
            val ok = runCatching { migrateAlias(context, alias, KeystoreKeyCipher(alias)) }.getOrDefault(false)
            if (ok) runCatching { ks.deleteEntry(alias) } else done = false
        }
        if (done) state.edit().putBoolean(MIGRATED, true).apply()
    }

    /** 用 [legacy] 加密的文件和偏好值都改写成明文;全部改好为 true。 */
    internal fun migrateAlias(context: Context, alias: String, legacy: KeyCipher): Boolean {
        for ((path, a) in FILES) if (a == alias) {
            if (!migrateFile(File(context.filesDir, path), legacy)) return false
        }
        for ((name, entry) in PREFS) if (entry.second == alias) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val stored = prefs.getString(entry.first, null) ?: continue
            val plain = plainOf(Base64.getMimeDecoder().decode(stored), legacy) ?: continue
            if (!prefs.edit().putString(entry.first, Base64.getEncoder().encodeToString(plain)).commit()) return false
        }
        return true
    }

    /** 一个文件:是旧密文就原子改写成明文;不存在或已经是明文的不动。改不了为 false。 */
    internal fun migrateFile(file: File, legacy: KeyCipher): Boolean {
        if (!file.isFile) return true
        val plain = plainOf(file.readBytes(), legacy) ?: return true
        return AtomicFiles.write(file, plain, durable = true, temp = File(file.parentFile, "${file.name}.plain-tmp"))
    }
}
