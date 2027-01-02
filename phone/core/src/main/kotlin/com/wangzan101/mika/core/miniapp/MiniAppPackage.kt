package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 包里的 meta.json：[format] 是包格式版本，[lib] 是组件库版本，[note] 是变更说明，[withData] 表示带了 data.db。 */
@Serializable
data class PackageMeta(val format: Int = 1, val mikaVersion: String, val lib: Int, val note: String, val withData: Boolean)

/** 一个包的全部内容；[files] 是 ui/、scripts/ 下的文件和 icon.png（相对路径 → 字节），[data] 是 data.db。 */
data class PackageContent(val manifest: MiniAppManifest, val files: Map<String, ByteArray>, val meta: PackageMeta, val data: ByteArray?)

/**
 * 装一个包的结果（导入页、电脑经 MCP 导入同一条路）：[outcome] 是保存器的结果；成了且包里带数据时，[dataRows] 是拷进去的行数，
 * [dataError] 是数据没能用的原因（这时小应用照样装好，只是空的；英文细节只进日志）。
 */
data class InstallResult(val outcome: SaveOutcome, val dataRows: Int? = null, val dataError: DataProblem? = null)

/** 包为什么收不了：界面按它给出当地语言的说法。 */
enum class PackageProblem {
    /** 不是合格的包（zip 坏了、条目不对、清单或 meta 读不了等）。 */
    Invalid,

    /** 包本身或解开后超过 5 MB。 */
    TooLarge,

    /** 包的格式比这一版 Mika 认得的新。 */
    NewerFormat,

    /** 这个地址不让从这里打开（应用层用）。 */
    NotAllowed,

    /** 没拿到包（应用层用）。 */
    Empty,
}

/** 读包失败；[problem] 给界面，消息是只进日志的英文细节。 */
class PackageException(message: String, val problem: PackageProblem = PackageProblem.Invalid) : Exception(message)

/**
 * 分享用的 .mikaapp 包（设计稿 §12）：一个 zip，里面 app.json、meta.json、ui/…、scripts/…、icon.png，带数据时还有 data.db。
 * 读包面对的是别人给的文件：路径逐条检查、按实际解压的字节数和文件数设上限，任何一处不对整个失败，不给部分内容。
 */
object MiniAppPackage {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val MAX_FILES = 200
    const val FORMAT = 1

    private const val APP_JSON = "app.json"
    private const val META_JSON = "meta.json"
    private const val ICON = "icon.png"
    private const val DATA_DB = "data.db"
    private val DIRS = listOf("ui/", "scripts/")
    private val TOP_FILES = setOf(APP_JSON, META_JSON, ICON, DATA_DB)

    /** meta.json 先看格式版本再按当前格式解析；不认识的键不报错，交给格式版本把关。 */
    private val META_CODEC = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * 打包。条目顺序固定（app.json、meta.json、icon.png、ui/ 和 scripts/ 按路径排序、data.db 最后），
     * 时间一律写成同一个值，所以同样的内容打出同样的字节。绑定项要先用 [stripBindings] 清掉，这里原样写出。
     */
    fun export(content: PackageContent): ByteArray {
        content.files.keys.forEach { p -> fileIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        require(content.meta.withData == (content.data != null)) { "meta.withData must match whether data is given" }
        val entries = buildList {
            add(APP_JSON to MiniAppJson.encodeToString(MiniAppManifest.serializer(), content.manifest).toByteArray())
            add(META_JSON to META_CODEC.encodeToString(PackageMeta.serializer(), content.meta).toByteArray())
            content.files[ICON]?.let { add(ICON to it) }
            content.files.filterKeys { it != ICON }.toSortedMap().forEach { (p, b) -> add(p to b) }
            content.data?.let { add(DATA_DB to it) }
        }
        // 按当地时区换算的固定时刻，写成 DOS 时间后在任何时区都是 2000-01-01 00:00，不带扩展时间戳
        val fixedTime = LocalDateTime.of(2000, 1, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name).apply { time = fixedTime })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** 读一个别人给的包。任何检查不过都返回失败（消息说明哪里不对），不返回读到一半的内容。 */
    fun read(bytes: ByteArray): Result<PackageContent> = try {
        Result.success(readChecked(bytes))
    } catch (e: PackageException) {
        Result.failure(e)
    } catch (e: Exception) {
        // zip 结构坏了（ZipException、EOF、名字不是合法 UTF-8 等）
        Result.failure(PackageException("not a valid package: ${e.message ?: e.javaClass.simpleName}"))
    }

    /** 清掉和本机有关的绑定项：每个通知数据来源的 apps。别的都不动。 */
    fun stripBindings(m: MiniAppManifest): MiniAppManifest = m.copy(
        feeds = m.feeds.map { f ->
            val n = f.on.notification ?: return@map f
            f.copy(on = f.on.copy(notification = n.copy(apps = emptyList())))
        },
    )

    /**
     * 把 [db] 导出成一份可以放进包里的库 [target]（不能已存在）：先 checkpoint 再 VACUUM INTO，
     * 然后用 [opener] 打开副本，删掉 _mika_log、每张用户表的 _source 改成 import、_mika_meta 去掉日志批次相关的记录，
     * 最后整理一遍，让删掉的内容不留在空闲页里。原库不动。
     */
    fun exportData(db: SqlDb, target: File, opener: SqlOpener) {
        db.checkpoint()
        db.vacuumInto(target)
        opener.open(target, false).use { copy ->
            copy.tx {
                copy.exec("DROP TABLE IF EXISTS _mika_log")
                userTables(copy).forEach { t ->
                    val hasSource = copy.query("PRAGMA table_info(${SchemaSql.quote(t)})").rows.any { it[1] == "_source" }
                    if (hasSource) copy.exec("UPDATE ${SchemaSql.quote(t)} SET _source = 'import'")
                }
                copy.exec(
                    "DELETE FROM _mika_meta WHERE key LIKE 'undone:%' OR key = 'batch_high' OR key LIKE ?",
                    listOf(BatchNumbers.TABLE_DROP_PREFIX + "%"),
                )
            }
            copy.exec("VACUUM")
            copy.checkpoint()
        }
    }

    /** 用户表：除了 _mika_ 开头的内部表和 sqlite_ 开头的系统表以外的全部表。 */
    private fun userTables(db: SqlDb): List<String> = db.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '\\_mika\\_%' ESCAPE '\\' " +
            "AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' ORDER BY name",
    ).rows.map { it.single() as String }

    private fun readChecked(bytes: ByteArray): PackageContent {
        if (bytes.size > MAX_BYTES) fail("package is larger than 5 MB", PackageProblem.TooLarge)
        val entries = LinkedHashMap<String, ByteArray>()
        val dirs = HashSet<String>()
        var total = 0L
        var count = 0
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                // 目录也算条目：不然几万个空目录条目也能塞进 5 MB
                if (++count > MAX_FILES) fail("package has more than $MAX_FILES entries")
                if (name in entries || name in dirs) fail("duplicate entry \"$name\"")
                if (entry.isDirectory) {
                    dirIssue(name)?.let { fail("bad entry \"$name\": $it") }
                    // 目录条目不该有内容。不读就跳过的话，下一次 nextEntry 会把它的数据整个解压掉且不计数（目录形式的 zip 炸弹）；
                    // 只试读一个字节，有就直接失败
                    if (zip.read() >= 0) fail("directory entry \"$name\" has data")
                    dirs += name
                    continue
                }
                entryIssue(name)?.let { fail("bad entry \"$name\": $it") }
                val data = readLimited(zip, MAX_BYTES - total)
                total += data.size
                entries[name] = data
            }
        }
        val appJson = entries.remove(APP_JSON) ?: fail("missing app.json")
        val metaJson = entries.remove(META_JSON) ?: fail("missing meta.json")
        val manifest = parseManifest(appJson.toString(Charsets.UTF_8))
            .getOrElse { fail("app.json is not a valid manifest: ${it.message}") }
        val meta = parseMeta(metaJson)
        val data = entries.remove(DATA_DB)
        if (meta.withData && data == null) fail("meta.json says withData but data.db is missing")
        if (!meta.withData && data != null) fail("data.db is present but meta.json says withData is false")
        return PackageContent(manifest, entries, meta, data)
    }

    private fun parseMeta(bytes: ByteArray): PackageMeta {
        val obj = runCatching { META_CODEC.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject }
            .getOrElse { fail("meta.json is not a JSON object") }
        val format = obj["format"]?.let { e -> runCatching { e.jsonPrimitive.int }.getOrElse { fail("meta.json format is not a number") } } ?: FORMAT
        if (format < 1) fail("meta.json format $format is not valid")
        if (format > FORMAT) {
            fail("package format $format is newer than this version of Galaxy supports ($FORMAT); update Galaxy to import it", PackageProblem.NewerFormat)
        }
        return runCatching { META_CODEC.decodeFromJsonElement(PackageMeta.serializer(), obj) }
            .getOrElse { fail("meta.json is invalid: ${it.message}") }
    }

    /**
     * 从当前条目读出全部字节，最多 [budget] 个；超了就失败。按实际解压出来的字节计，不信条目头里写的大小。
     */
    private fun readLimited(input: InputStream, budget: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var read = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            read += n
            if (read > budget) fail("package unpacks to more than 5 MB", PackageProblem.TooLarge)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** 包里一个文件条目的路径哪里不对；null 表示可以。 */
    private fun entryIssue(name: String): String? = when {
        name in TOP_FILES -> null
        else -> fileIssue(name)
    }

    /** ui/、scripts/ 下的文件和 icon.png 的路径规则：沿用版本目录的规则 [MiniAppStore.pathIssue]，再限定顶层位置。 */
    private fun fileIssue(path: String): String? {
        if (path == ICON) return null
        MiniAppStore.pathIssue(path)?.let { return it }
        return if (DIRS.any { path.startsWith(it) }) null else "only app.json, meta.json, icon.png, data.db, ui/ and scripts/ are allowed"
    }

    /** 目录条目只能是 ui/、scripts/ 或它们下面合规的子目录。 */
    private fun dirIssue(name: String): String? {
        val path = name.removeSuffix("/")
        if ("$path/" in DIRS) return null
        MiniAppStore.pathIssue(path)?.let { return it }
        return if (DIRS.any { path.startsWith(it) }) null else "only ui/ and scripts/ directories are allowed"
    }

    private fun fail(message: String, problem: PackageProblem = PackageProblem.Invalid): Nothing = throw PackageException(message, problem)
}
