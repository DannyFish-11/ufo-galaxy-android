package com.wangzan101.mika.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 加密文件靠两张手工表登记（[BackupEngine.ENCRYPTED_FILES] 等、[BackupPrefs.encryptedKeys]）。
 * 新增一个加密存储却忘了登记，导出时它会以密文进包，换机后新 Keystore 解不开。
 *
 * 这里扫 app 主代码里所有 `KeystoreKeyCipher(...)` 的调用，把别名解析出来（字面量、本文件或 `类名.常量` 指向的
 * `const val`、不传参时的默认别名），核对每一个都已登记，或在 [NOT_BACKED_UP] 里写明不进备份的原因。
 * 解析不了的调用也算失败：别名必须能被这条测试看到。
 *
 * 偏好里的密文值只登记在 [BackupPrefs.encryptedKeys]：这里还核对每个用 cipher 写 SharedPreferences 的存储都在表里有键、
 * 表里没有已无写入方的过时键，以及系统备份规则（两份 xml、三段）和 [BackupEngine.SECRET_FILES] 一致。
 */
class BackupAliasRegistryTest {

    /** 有意不进备份的别名 -> 原因。 */
    private val NOT_BACKED_UP = mapOf(
        "mika-call-recordings" to "call-recordings/ 是排除目录（体积大，只服务本机）",
    )

    private val srcRoot = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val sources: List<File> = srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private val callRegex = Regex("""(?<!fun )\bKeystoreKeyCipher\(\s*([^()]*?)\s*\)""")
    private val defaultRegex = Regex("""fun\s+KeystoreKeyCipher\(\s*alias:\s*String\s*=\s*"([^"]+)"""")

    private fun constIn(file: File, name: String): String? =
        Regex("""const\s+val\s+$name\s*=\s*"([^"]+)"""").find(file.readText())?.groupValues?.get(1)

    private fun resolve(file: File, arg: String): String? {
        Regex("^\"([^\"]+)\"$").find(arg)?.let { return it.groupValues[1] }
        if (arg.isEmpty()) {
            return sources.firstNotNullOfOrNull { defaultRegex.find(it.readText())?.groupValues?.get(1) }
        }
        val parts = arg.split('.')
        val name = parts.last()
        if (!Regex("^[A-Z_][A-Z0-9_]*$").matches(name)) return null
        return if (parts.size == 1) {
            constIn(file, name)
        } else {
            val owner = parts[parts.size - 2]
            sources.filter { it.nameWithoutExtension == owner }.firstNotNullOfOrNull { constIn(it, name) }
        }
    }

    @Test fun everyKeystoreAliasIsRegisteredForBackupOrExplicitlyLeftOut() {
        val registered = BackupEngine.FILE_ALIASES + BackupPrefs.encryptedKeys.values.flatten().map { it.alias }
        val unresolved = mutableListOf<String>()
        val used = mutableMapOf<String, String>()
        // 备份引擎自己按表里的别名建 cipher，不算新的加密存储
        sources.filter { it.parentFile.name != "backup" }.forEach { file ->
            callRegex.findAll(file.readText()).forEach { m ->
                val arg = m.groupValues[1]
                val alias = resolve(file, arg)
                if (alias == null) unresolved += "${file.name}: KeystoreKeyCipher($arg)" else used[alias] = file.name
            }
        }
        assertTrue("found no KeystoreKeyCipher calls; the scan is broken", used.size > 10)
        assertTrue("cannot resolve the alias of: $unresolved — use a string literal or a const val", unresolved.isEmpty())
        val missing = used.filterKeys { it !in registered && it !in NOT_BACKED_UP }
        assertTrue(
            "Keystore aliases not registered in BackupEngine.ENCRYPTED_FILES / BackupPrefs.encryptedKeys " +
                "(they would be exported as ciphertext): $missing",
            missing.isEmpty(),
        )
    }

    private val mainSources = sources.filter { it.parentFile.name != "backup" }

    private fun registeredPrefKeys(): List<String> = BackupPrefs.encryptedKeys.values.flatten().map {
        when (it) {
            is BackupPrefs.EncryptedPrefKey.Exact -> it.key
            is BackupPrefs.EncryptedPrefKey.Prefix -> it.prefix
        }
    }

    /** 文件里以字符串字面量出现过的登记键（整键 `"k"`，前缀 `"k...`）。 */
    private fun mentionsRegisteredKey(text: String): Boolean =
        BackupPrefs.encryptedKeys.values.flatten().any {
            when (it) {
                is BackupPrefs.EncryptedPrefKey.Exact -> text.contains("\"${it.key}\"")
                is BackupPrefs.EncryptedPrefKey.Prefix -> text.contains("\"${it.prefix}")
            }
        }

    /**
     * 每个「既用 cipher 加密、又往 SharedPreferences 写」的存储，都要在 [BackupPrefs.encryptedKeys] 里登记它写的键。
     * 键名由调用方传进来的（如 MediaServiceKeys），就核对每个构造它的文件。
     */
    @Test fun everyStoreThatEncryptsIntoSharedPreferencesHasItsKeysRegistered() {
        val writers = mainSources.filter { f ->
            val text = f.readText()
            text.contains(".encrypt(") && text.contains("putString(")
        }
        assertTrue("found no encrypting SharedPreferences writers; the scan is broken", writers.size >= 5)
        val missing = mutableListOf<String>()
        writers.forEach { writer ->
            if (mentionsRegisteredKey(writer.readText())) return@forEach
            val classes = Regex("""\bclass\s+(\w+)""").findAll(writer.readText()).map { it.groupValues[1] }.toSet()
            val callers = mainSources.filter { it != writer && classes.any { c -> Regex("""\b$c\(""").containsMatchIn(it.readText()) } }
            if (callers.isEmpty()) missing += writer.name
            callers.filterNot { mentionsRegisteredKey(it.readText()) }.forEach { missing += "${it.name} (via ${writer.name})" }
        }
        assertTrue(
            "These stores write encrypted values into SharedPreferences but none of their keys is registered in " +
                "BackupPrefs.encryptedKeys, so a backup would carry ciphertext the new install cannot read: $missing. " +
                "Add the prefs file and key (Exact/Prefix; Shape.JSON_MAP when the value is a JSON object of ciphertexts).",
            missing.isEmpty(),
        )
    }

    /** 表里每个键都还有写入方（以字符串字面量出现在 backup/ 以外的主代码里），删掉存储时一并删登记。 */
    @Test fun everyRegisteredPrefKeyStillHasAWriter() {
        val text = mainSources.joinToString("\n") { it.readText() }
        val stale = registeredPrefKeys().filterNot { text.contains("\"$it") }
        assertTrue("BackupPrefs.encryptedKeys lists keys no store writes any more; remove them: $stale", stale.isEmpty())
    }

    private val resDir = listOf(File("src/main/res/xml"), File("app/src/main/res/xml")).first { it.isDirectory }

    private fun excludes(file: String, section: String?): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir, file))
        val root = section?.let { doc.getElementsByTagName(it).item(0) as Element } ?: doc.documentElement
        val nodes = root.getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }
    }

    /** 系统备份规则三段（安卓 12 起的云备份、设备迁移，安卓 11 及以下）同一份清单；只有云备份另不带 runs/（大小上限）。 */
    @Test fun systemBackupRulesAgreeAndExcludeEverySecretFile() {
        val cloud = excludes("data_extraction_rules.xml", "cloud-backup")
        val transfer = excludes("data_extraction_rules.xml", "device-transfer")
        val legacy = excludes("backup_rules.xml", null)
        val cloudOnly = setOf("file:runs/", "external:runs/")
        assertEquals("device-transfer must match cloud-backup apart from runs/", cloud.filterNot { it in cloudOnly }, transfer)
        assertEquals("backup_rules.xml must match cloud-backup", cloud.toSet(), legacy.toSet())
        val secrets = BackupEngine.SECRET_FILES.keys + BackupEngine.PROVIDER_KEYS_PATH + BackupEngine.PROVIDER_HEADERS_PATH + "projects/env/"
        val notExcluded = secrets.filter { "file:$it" !in cloud }
        assertTrue(
            "Keystore-encrypted files must stay out of Android system backup (the new phone cannot decrypt them); " +
                "add <exclude domain=\"file\"> for $notExcluded to data_extraction_rules.xml (both sections) and backup_rules.xml",
            notExcluded.isEmpty(),
        )
    }
}
