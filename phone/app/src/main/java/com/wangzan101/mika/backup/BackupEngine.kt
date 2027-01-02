package com.wangzan101.mika.backup

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.chat.ProjectEnvStore
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A whole-data backup of Mika: a plain ZIP file, no password.
 *
 * Why this exists: secrets are AES-GCM encrypted with AndroidKeyStore keys, and uninstall
 * invalidates those keys, so raw files cannot be carried to a differently signed install.
 * Export runs while the old install is still installed, decrypts everything with its
 * KeyStore keys, and packs the plaintext into one ZIP. Import on the fresh install
 * re-encrypts every secret under the new install's fresh KeyStore keys.
 *
 * The ZIP contains all the user's secrets in plaintext. It must never be uploaded anywhere;
 * the UI warns the user to keep it private and delete it after importing.
 *
 * This class is pure JVM (no Android APIs) so unit tests can run it with a fake [KeyCipher].
 * The only Android-specific part is [create], which wires the real KeyStore ciphers.
 */
open class BackupException(message: String) : Exception(message)

internal enum class BackupImportMode { UNCONFIRMED, OVERWRITE_MATCHING, REPLACE_ALL }

internal class BackupReplaceRequiredException(val mode: BackupImportMode) :
    BackupException("Import would replace existing data and requires confirmation")

/** 备份由比当前安装更新的 Mika 导出：旧版本不认识新版本的数据格式，界面提示先升级。 */
class BackupFromNewerAppException(val backupVersionCode: Long, val currentVersionCode: Long) :
    BackupException("This backup comes from a newer Galaxy (version $backupVersionCode, this install is $currentVersionCode); update Galaxy before importing")

/**
 * 备份超过 [limitBytes]（导出时要写的内容，或导入时读到的 ZIP）：界面据此说明是大小上限，
 * 而不是当成普通的保存/导入失败。
 */
class BackupTooLargeException(val limitBytes: Long, detail: String) :
    BackupException("Backup is too large (over ${limitBytes / (1024 * 1024)} MB): $detail")

@Serializable
data class BackupEntryInfo(
    /** Path inside the ZIP: `files/<relative path>` or `shared_prefs/<name>`. */
    val path: String,
    /** True when the file was decrypted on export and must be re-encrypted on import. */
    val encrypted: Boolean,
    /** KeyStore alias used for the file, when [encrypted]. */
    val alias: String? = null,
)

@Serializable
data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersionName: String,
    val appVersionCode: Long,
    val exportedAtEpochMs: Long,
    val entries: List<BackupEntryInfo>,
    /** prefs file -> key -> KeyStore alias, for values decrypted on export and re-encrypted on import. */
    val decryptedPrefs: Map<String, Map<String, String>> = emptyMap(),
    /** Provider keys that could not be decrypted on export and were left out. */
    val skippedProviderKeys: List<String> = emptyList(),
    /** Prefs keys that could not be decrypted on export and were dropped. */
    val skippedPrefs: Map<String, List<String>> = emptyMap(),
    /** Directories and files deliberately not included (large or not transferable). */
    val excluded: List<String> = emptyList(),
    /** Selected app language tag (BCP-47, e.g. "en", "zh-CN"), or null when following system. */
    val appLanguageTag: String? = null,
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

class BackupEngine(
    private val filesDir: File,
    private val sharedPrefsDir: File,
    private val cipherFor: (String) -> KeyCipher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val appVersionName: String = "",
    private val appVersionCode: Long = 0,
    private val readAppLanguage: () -> String? = { null },
    private val applyAppLanguage: (String?) -> Unit = {},
    /** 导出读任何文件之前跑（小应用库把 WAL 写回主库）。出错不挡备份：交给 [onHookError] 记下，照盘上的文件导出。 */
    private val beforeExport: () -> Unit = {},
    /** 导入时全部条目暂存好、马上要换文件之前跑（关掉小应用库的连接，换完之前不让再开）。 */
    private val beforeReplace: () -> Unit = {},
    /** [beforeReplace] 跑过之后一定跑，换成功或换到一半失败都跑（小应用重开；通知监听和闹钟按盘上的数据对齐）。出错忽略。 */
    private val afterImport: () -> Unit = {},
    /**
     * 文件换好之后、[afterImport] 之前跑：进程里已经打开的偏好还是导入前那份，让它们按盘上的文件重读（见 [BackupEngine.create]）。
     * 参数是要重读的偏好文件名（不带 `.xml`）：导入前后盘上出现过的都在里面，「全部替换」删掉的那些也要重读成空的。出错忽略。
     */
    private val reloadPrefs: (Set<String>) -> Unit = {},
    /** 换完文件、导入成功之后跑（记下这个进程已经恢复过备份，见 [BackupRestoreGate]）。 */
    private val onRestored: (BackupManifest) -> Unit = {},
    /** [beforeExport] 出的错（记日志用）。 */
    private val onHookError: (Throwable) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Directories under [filesDir] that are deliberately not backed up (large or not transferable; voice packs are
     * re-downloaded after restore; run screenshots are bulky media that only serve the local device).
     * Paths are relative to [filesDir]; `*` matches one directory name. Replace-on-import also leaves these alone.
     */
    private val excludedDirs = listOf(
        "sandbox", "library-attachments", "voice-models", "call-recordings", "runs/*/screens",
    )

    private fun excluded(dir: File): Boolean {
        val parts = dir.relativeTo(filesDir).invariantSeparatorsPath.split('/')
        return excludedDirs.any { pattern ->
            val want = pattern.split('/')
            want.size == parts.size && want.zip(parts).all { (w, p) -> w == "*" || w == p }
        }
    }

    companion object {
        /** Largest backup the import will read into memory. */
        const val MAX_BACKUP_BYTES: Long = 128L * 1024 * 1024
        private const val MANIFEST_PATH = "manifest.json"
        internal const val PROVIDER_KEYS_PATH = "settings/provider-keys.json"
        internal const val PROVIDER_HEADERS_PATH = "settings/provider-headers.json"
        internal const val PROVIDER_KEYS_ALIAS = "mika-provider-keys"

        /**
         * 整份用密钥库密钥加密的秘密文件(相对 [filesDir]) -> 别名。这些不进安卓的系统备份,
         * `res/xml/data_extraction_rules.xml`、`backup_rules.xml` 里都要排除(BackupAliasRegistryTest 核对)。
         */
        internal val SECRET_FILES: Map<String, String> = mapOf(
            "settings/net-proxy.bin" to "mika-net-proxy",
            "settings/container-proxy.bin" to "mika-container-proxy",
            "settings/mcp-token.bin" to "mika-mcp-token",
            "settings/remote-relay.bin" to "mika-remote-relay",
            "settings/remote-oauth.bin" to "mika-remote-oauth",
            "settings/device-access.bin" to "mika-device-access",
            "settings/mcp-server-secrets.bin" to "mika-mcp-servers",
            "settings/decision-model.bin" to "mika-decision-key",
            "proactive/journal.bin" to "mika-proactive-journal",
            "wechat/account.enc" to "mika-wechat-account",
            "telegram/account.enc" to "mika-telegram-account",
            "discord/account.enc" to "mika-discord-account",
            "slack/account.enc" to "mika-slack-account",
            "cross-device/account.enc" to "mika-cross-device",
            "settings/skydive.bin" to "mika-skydive-account",
        )

        /**
         * Files under [filesDir] read through a per-alias [KeyCipher]: real secrets ([SECRET_FILES]) are one Keystore
         * ciphertext (IV + data); the [PlainData.FILES] ones are plain now, their alias maps to [PlainData.codec]
         * (reads a not-yet-migrated ciphertext too).
         */
        internal val ENCRYPTED_FILES: Map<String, String> = SECRET_FILES + PlainData.FILES

        /**
         * 每一个会进备份的 Keystore 别名：上面整份加密的文件、provider-keys.json、项目环境变量。
         * 加密的 shared_prefs 值登记在 [BackupPrefs.encryptedKeys]。新增加密存储漏登记时 BackupAliasRegistryTest 会失败。
         */
        internal val FILE_ALIASES: Set<String>
            get() = ENCRYPTED_FILES.values.toSet() + PROVIDER_KEYS_ALIAS + ProjectEnvStore.KEY_ALIAS

        fun create(context: android.content.Context): BackupEngine {
            val app = context.applicationContext
            val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
            return BackupEngine(
                filesDir = app.filesDir,
                sharedPrefsDir = prefsDir,
                // 明文存的那些(见 PlainData)导出、导入都是明文,别的照旧用密钥库的密钥
                cipherFor = PlainData::cipher,
                appVersionName = com.wangzan101.mika.BuildConfig.VERSION_NAME,
                appVersionCode = com.wangzan101.mika.BuildConfig.VERSION_CODE.toLong(),
                readAppLanguage = { com.wangzan101.mika.i18n.AppLanguage.current(app).tag },
                applyAppLanguage = { tag -> com.wangzan101.mika.i18n.AppLanguage.restoreTag(app, tag) },
                beforeExport = { com.wangzan101.mika.miniapp.MiniApps.get(app).checkpointAll() },
                beforeReplace = { com.wangzan101.mika.miniapp.MiniApps.get(app).releaseForRestore() },
                // 系统把打开过的偏好缓存在进程里，换了盘上的文件它不会自己重读：之后任何一次写入都会把导入前的那份
                // 整个写回去，盖掉刚恢复的设置。按多进程方式再取一次，系统发现盘上的文件变了（修改时间或大小对不上，
                // 文件被删掉时取不到文件信息也算变了，重读成空的）就重读，取回的是进程里正在用的那同一个实例。
                // 没打开过的取一次只是加载，不影响别的
                reloadPrefs = { names ->
                    @Suppress("DEPRECATION")
                    names.forEach { app.getSharedPreferences(it, android.content.Context.MODE_MULTI_PROCESS) }
                },
                afterImport = {
                    com.wangzan101.mika.miniapp.MiniApps.get(app).restored()
                    // 计划文件和数据一起恢复回来了：闹钟按恢复的计划排，不按这台机器原来的
                    com.wangzan101.mika.task.TriggerRuntime.rearm(app)
                },
                onRestored = { manifest -> BackupRestoreGate.markRestored(manifest) },
                onHookError = { MikaLog.w("BackupEngine", "mini app checkpoint before export failed", it) },
            )
        }
    }

    private fun hasChatsOrProviders(): Boolean {
        val conversations = File(filesDir, "conversations")
        if (conversations.isDirectory && conversations.listFiles()?.isNotEmpty() == true) return true
        return File(filesDir, "settings/providers.json").isFile
    }

    /**
     * Write a backup ZIP to the stream [openOutput] makes and return its manifest. [openOutput] runs
     * only after every file has been read and the size checked, so an export refused as too large
     * never opens (and never truncates) the destination the user picked in the file picker.
     *
     * The ZIP holds the decrypted plaintext of every file; callers must not upload or log it. A file
     * that cannot be decrypted fails the whole export, except provider keys (see
     * [BackupManifest.skippedProviderKeys]).
     */
    fun export(openOutput: () -> OutputStream): BackupManifest {
        // 小应用库写回出了岔子不该让整个 App 的备份做不成，照盘上的文件导出
        runCatching(beforeExport).onFailure(onHookError)
        val entries = mutableListOf<BackupEntryInfo>()
        val decryptedPrefs = mutableMapOf<String, Map<String, String>>()
        val skippedProviderKeys = mutableListOf<String>()
        val skippedPrefs = mutableMapOf<String, List<String>>()
        val payloads = mutableListOf<Pair<String, ByteArray>>()
        var totalBytes = 0L
        fun charge(bytes: Long, label: String) {
            totalBytes += bytes
            if (totalBytes > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, label)
        }
        fun refuseOversize(file: File, label: String) {
            if (totalBytes + file.length() > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, label)
        }

        collectFiles().forEach { (zipPath, file) ->
            val rel = zipPath.removePrefix("files/")
            val alias = if (ProjectEnvStore.isEnvironmentFile(rel)) ProjectEnvStore.KEY_ALIAS else ENCRYPTED_FILES[rel]
            refuseOversize(file, zipPath)
            val bytes = try {
                file.readBytes()
            } catch (e: Exception) {
                throw BackupException("Could not read ${file.name}: ${e.message}")
            }
            when {
                rel == PROVIDER_KEYS_PATH || rel == PROVIDER_HEADERS_PATH -> {
                    val (plain, skipped) = decryptProviderKeys(bytes, rel)
                    skippedProviderKeys += skipped
                    payloads += zipPath to plain
                    charge(plain.size.toLong(), zipPath)
                    entries += BackupEntryInfo(zipPath, encrypted = true, alias = PROVIDER_KEYS_ALIAS)
                }
                alias != null -> {
                    val plain = try {
                        cipherFor(alias).decrypt(bytes)
                    } catch (_: Exception) {
                        throw BackupException("Could not decrypt $rel: the backup cannot be completed")
                    }
                    payloads += zipPath to plain
                    charge(plain.size.toLong(), zipPath)
                    entries += BackupEntryInfo(zipPath, encrypted = true, alias = alias)
                }
                else -> {
                    payloads += zipPath to bytes
                    charge(bytes.size.toLong(), zipPath)
                    entries += BackupEntryInfo(zipPath, encrypted = false)
                }
            }
        }

        sharedPrefsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val zipPath = "shared_prefs/${file.name}"
                refuseOversize(file, zipPath)
                val bytes = try {
                    file.readBytes()
                } catch (e: Exception) {
                    throw BackupException("Could not read ${file.name}: ${e.message}")
                }
                val (plain, transformed, skipped) = BackupPrefs.transformForExport(bytes, file.name, cipherFor)
                if (transformed.isNotEmpty()) decryptedPrefs[file.name] = transformed
                if (skipped.isNotEmpty()) skippedPrefs[file.name] = skipped
                payloads += zipPath to plain
                charge(plain.size.toLong(), zipPath)
                entries += BackupEntryInfo(zipPath, encrypted = transformed.isNotEmpty())
            }

        val manifest = BackupManifest(
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            exportedAtEpochMs = clock(),
            entries = entries,
            decryptedPrefs = decryptedPrefs,
            skippedProviderKeys = skippedProviderKeys,
            skippedPrefs = skippedPrefs,
            excluded = excludedDirs.map { "$it/ (large, not included)" } +
                listOf("noBackupFilesDir/adb/ (wireless-debugging key, must re-pair)"),
            appLanguageTag = readAppLanguage(),
        )
        ZipOutputStream(openOutput()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_PATH))
            zip.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            payloads.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return manifest
    }

    /** 盘上 shared_prefs 里的偏好文件名（不带 `.xml`）。 */
    private fun prefsFileNames(): Set<String> =
        sharedPrefsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.mapTo(mutableSetOf()) { it.name.removeSuffix(".xml") }.orEmpty()

    /**
     * Restore a backup. Validates the whole ZIP (manifest, version, entry list, paths) before
     * writing anything. When [replace] is false, refuses if the install has chats or providers,
     * or if an incoming file would overwrite a local one with different content (preferences
     * compared by value).
     * Returns the manifest of the restored backup, after [onRestored] has reported it.
     */
    fun import(input: InputStream, replace: Boolean): BackupManifest =
        import(input, if (replace) BackupImportMode.REPLACE_ALL else BackupImportMode.UNCONFIRMED)

    internal fun import(input: InputStream, mode: BackupImportMode): BackupManifest {
        val (manifest, payloads) = readBackup(input)
        val byPath = payloads.toMap()
        // Validate all destination paths before staging, and snapshot obsolete files
        // before temporary imports appear in the tree. Excluded data stays outside
        // the replacement scope, just as it is outside the export scope.
        val targets = manifest.entries.associate { it.path to targetFile(it.path) }
        if (mode != BackupImportMode.REPLACE_ALL && hasChatsOrProviders()) {
            throw BackupReplaceRequiredException(BackupImportMode.REPLACE_ALL)
        }
        if (mode == BackupImportMode.UNCONFIRMED && overwritesLocal(manifest, byPath, targets)) {
            throw BackupReplaceRequiredException(BackupImportMode.OVERWRITE_MATCHING)
        }
        // 导入前盘上的偏好文件：「全部替换」会删掉备份里没有的那些，换完它们已不在盘上，也得让进程里的缓存重读
        val prefsBefore = prefsFileNames()
        val obsolete = if (mode == BackupImportMode.REPLACE_ALL) {
            val retained = targets.values.toSet()
            val prefs = sharedPrefsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }.orEmpty()
            (collectFiles().map { it.second } + prefs).filter { it.canonicalFile !in retained }
        } else emptyList()
        // Stage every entry before replacing anything: a corrupt payload or a full
        // disk then fails with the install's existing data untouched.
        val staged = mutableListOf<Pair<File, File>>()
        // 放开过连接（开始换文件）就一定要通知重开，换到一半失败也一样：小应用按盘上现有的文件对齐
        var released = false
        try {
            try {
                manifest.entries.forEach { info ->
                    val bytes = byPath[info.path]
                        ?: throw BackupException("Backup is missing ${info.path}")
                    val target = targets.getValue(info.path)
                    val out: ByteArray = when {
                        info.path.removePrefix("files/") == PROVIDER_KEYS_PATH ||
                            info.path.removePrefix("files/") == PROVIDER_HEADERS_PATH -> {
                            val alias = info.alias ?: PROVIDER_KEYS_ALIAS
                            encryptProviderKeys(bytes, alias, info.path.removePrefix("files/"))
                        }
                        // Prefs files go before the generic encrypted branch: their entries carry
                        // no single alias (each decrypted key has its own, in manifest.decryptedPrefs).
                        info.path.startsWith("shared_prefs/") -> {
                            val fileName = info.path.removePrefix("shared_prefs/")
                            val aliases = manifest.decryptedPrefs[fileName].orEmpty()
                            if (aliases.isEmpty()) bytes
                            else BackupPrefs.transformForImport(bytes, fileName, aliases, cipherFor)
                        }
                        info.encrypted -> {
                            val alias = info.alias
                                ?: throw BackupException("Backup entry ${info.path} has no KeyStore alias")
                            try {
                                cipherFor(alias).encrypt(bytes)
                            } catch (e: Exception) {
                                throw BackupException("Could not encrypt ${info.path}: ${e.message}")
                            }
                        }
                        else -> bytes
                    }
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, "${target.name}.import-tmp")
                    tmp.writeBytes(out)
                    staged += tmp to target
                }
                released = true
                beforeReplace()
                staged.forEach { (tmp, target) ->
                    if (target.exists() && !target.delete()) {
                        throw BackupException("Could not replace ${target.name}")
                    }
                    if (!tmp.renameTo(target)) throw BackupException("Could not write ${target.name}")
                }
                // Do not delete old-only data if validation, encryption or staging fails.
                obsolete.forEach { old ->
                    if (old.exists() && !old.delete()) throw BackupException("Could not remove ${old.name}")
                }
            } catch (e: Exception) {
                staged.forEach { (tmp, _) -> tmp.delete() }
                if (e is BackupException) throw e
                throw BackupException("Import failed: ${e.message}")
            }
            if (manifest.appLanguageTag != null) applyAppLanguage(manifest.appLanguageTag)
        } finally {
            if (released) {
                runCatching { reloadPrefs(prefsBefore + prefsFileNames()) }
                // 文件已经换了（或换了一部分）：重开出错不算导入失败，也不盖掉换文件时的错
                runCatching(afterImport)
            }
        }
        // 盘上已是恢复回来的数据、进程里还是导入前那份：记下之后，界面只留「关闭 Mika」一个出口
        onRestored(manifest)
        return manifest
    }

    /**
     * 归档里有没有哪个条目会盖掉本机已有、内容不同的文件：偏好按值比（见 [BackupPrefs.wouldOverwrite]），
     * 其余文件按备份里的明文比，本机加密的先用这台机器的密钥解开；解不开、读不出也算不同。
     */
    private fun overwritesLocal(
        manifest: BackupManifest,
        payloads: Map<String, ByteArray>,
        targets: Map<String, File>,
    ): Boolean = manifest.entries.any { info ->
        val target = targets.getValue(info.path)
        val incoming = payloads.getValue(info.path)
        when {
            !target.isFile -> false
            info.path.startsWith("shared_prefs/") -> BackupPrefs.wouldOverwrite(
                target,
                incoming,
                manifest.decryptedPrefs[info.path.removePrefix("shared_prefs/")].orEmpty().keys,
            )
            else -> runCatching {
                val local = target.readBytes()
                when {
                    info.path.removePrefix("files/") == PROVIDER_KEYS_PATH ||
                        info.path.removePrefix("files/") == PROVIDER_HEADERS_PATH -> decryptProviderKeys(local, info.path.removePrefix("files/")).first
                    info.encrypted -> cipherFor(info.alias!!).decrypt(local)
                    else -> local
                }
            }.getOrNull()?.contentEquals(incoming) != true
        }
    }

    /** Files to include, as (ZIP path, file), in deterministic order. */
    private fun collectFiles(): List<Pair<String, File>> {
        if (!filesDir.isDirectory) return emptyList()
        return filesDir.walkTopDown()
            .onEnter { dir -> dir == filesDir || !excluded(dir) }
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .map { file -> "files/${file.relativeTo(filesDir).invariantSeparatorsPath}" to file }
            .sortedBy { it.first }
            .toList()
    }

    private fun targetFile(zipPath: String): File {
        val root = when {
            zipPath.startsWith("files/") -> filesDir
            zipPath.startsWith("shared_prefs/") -> sharedPrefsDir
            else -> throw BackupException("Backup entry has an unexpected path: $zipPath")
        }
        val rel = zipPath.substringAfter('/')
        val target = File(root, rel)
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
            throw BackupException("Backup entry escapes its directory: $zipPath")
        }
        return canonicalTarget
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            check(AtomicFiles.write(file, bytes, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry, temp = tmp)) { "cannot write ${file.name}" }
        } catch (e: Exception) {
            tmp.delete()
            throw BackupException("Could not write ${file.name}: ${e.message}")
        }
    }

    /** Provider secrets: JSON map providerId -> base64(ciphertext). Returns plaintext JSON + skipped ids. */
    private fun decryptProviderKeys(bytes: ByteArray, fileName: String): Pair<ByteArray, List<String>> {
        val root = try {
            json.decodeFromString<JsonObject>(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            throw BackupException("$fileName is not valid JSON")
        }
        val cipher = cipherFor(PROVIDER_KEYS_ALIAS)
        val skipped = mutableListOf<String>()
        val plain = buildJsonObject {
            root.entries.forEach { (id, value) ->
                val decrypted = runCatching {
                    String(cipher.decrypt(Base64.getDecoder().decode(value.jsonPrimitive.content)), Charsets.UTF_8)
                }.getOrNull()
                if (decrypted == null) skipped += id else put(id, decrypted)
            }
        }
        return json.encodeToString(plain).toByteArray(Charsets.UTF_8) to skipped
    }

    /** Re-encrypt a plaintext provider secret map (as written by [decryptProviderKeys]) for this install. */
    private fun encryptProviderKeys(bytes: ByteArray, alias: String, fileName: String): ByteArray {
        val root = try {
            json.decodeFromString<JsonObject>(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            throw BackupException("$fileName in the backup is not valid JSON")
        }
        val cipher = cipherFor(alias)
        val encrypted = buildJsonObject {
            root.entries.forEach { (id, value) ->
                val plain = value.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
                put(id, Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
            }
        }
        return json.encodeToString(encrypted).toByteArray(Charsets.UTF_8)
    }

    /** Read a whole backup into memory and validate it. Returns (manifest, payloads). */
    private fun readBackup(input: InputStream): Pair<BackupManifest, List<Pair<String, ByteArray>>> {
        val payloads = mutableListOf<Pair<String, ByteArray>>()
        var total = 0L
        var manifestBytes: ByteArray? = null
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    // A parent directory is a whole path segment. Filenames such as report..txt are valid.
                    if (name.isBlank() || name.contains('\\') || name.startsWith("/") || name.endsWith("/") ||
                        name.split('/').any { it == ".." }
                    ) {
                        throw BackupException("Backup has an unsafe entry name: $name")
                    }
                    val bytes = ByteArrayOutputStream().also { out -> zip.copyTo(out) }.toByteArray()
                    total += bytes.size
                    if (total > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, name)
                    if (name == MANIFEST_PATH) manifestBytes = bytes else payloads += name to bytes
                    zip.closeEntry()
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("Could not read the backup file: ${e.message}")
        }
        val manifest = try {
            json.decodeFromString<BackupManifest>(String(manifestBytes ?: throw BackupException("Backup has no manifest.json"), Charsets.UTF_8))
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("Backup manifest is not valid: ${e.message}")
        }
        if (manifest.formatVersion != BackupManifest.CURRENT_FORMAT_VERSION) {
            throw BackupException(
                "This backup is format version ${manifest.formatVersion}, this build only understands version ${BackupManifest.CURRENT_FORMAT_VERSION}",
            )
        }
        // appVersionCode 为 0 表示调用方没给当前版本（测试里的引擎），不比
        if (appVersionCode > 0 && manifest.appVersionCode > appVersionCode) {
            throw BackupFromNewerAppException(manifest.appVersionCode, appVersionCode)
        }
        if (manifest.entries.any { it.path == MANIFEST_PATH }) {
            throw BackupException("Backup manifest lists manifest.json as data")
        }
        val seen = mutableSetOf<String>()
        manifest.entries.forEach { info ->
            if (!seen.add(info.path)) throw BackupException("Backup lists ${info.path} twice")
            if (!info.path.startsWith("files/") && !info.path.startsWith("shared_prefs/")) {
                throw BackupException("Backup entry has an unexpected path: ${info.path}")
            }
            if (info.encrypted && info.alias == null && !info.path.startsWith("shared_prefs/")) {
                throw BackupException("Backup entry ${info.path} is marked encrypted but has no KeyStore alias")
            }
        }
        val payloadPaths = payloads.map { it.first }.toSet()
        val manifestPaths = manifest.entries.map { it.path }.toSet()
        if (payloadPaths != manifestPaths) {
            val missing = (manifestPaths - payloadPaths).firstOrNull()
            val extra = (payloadPaths - manifestPaths).firstOrNull()
            throw BackupException(
                "Backup file list does not match its manifest" +
                    (missing?.let { ": missing $it" } ?: extra?.let { ": unexpected $it" } ?: ""),
            )
        }
        payloads.forEach { (path, bytes) ->
            if (path.startsWith("shared_prefs/")) BackupPrefs.validateXml(bytes)
        }
        return manifest to payloads
    }
}
