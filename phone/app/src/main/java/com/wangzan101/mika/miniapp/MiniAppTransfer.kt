package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.DataCheck
import com.wangzan101.mika.core.miniapp.DataProblem
import com.wangzan101.mika.core.miniapp.ImportedData
import com.wangzan101.mika.core.miniapp.ImportedDataException
import com.wangzan101.mika.core.miniapp.InstallResult
import com.wangzan101.mika.core.miniapp.ManifestCheck
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import com.wangzan101.mika.core.miniapp.PackageContent
import com.wangzan101.mika.core.miniapp.PackageException
import com.wangzan101.mika.core.miniapp.PackageMeta
import com.wangzan101.mika.core.miniapp.PackageProblem
import com.wangzan101.mika.core.miniapp.SaveOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * 小应用的导出与导入（设计稿 §12.1、§12.2）。
 *
 * 导出：清掉本机绑定（通知数据来源绑的应用），不带 id、绑定的对话和建议；按读包同样的上限先核对再交出去。
 * 导入：只认别的 App 给的 content:// 地址，限量读进内存，用 [MiniAppPackage.read] 读（不用 ZipFile），
 * 给导入页看 [Preview]，用户点了添加才 [install]：走保存器同一条路（清单检查、文件在不在、试跑），来源记成导入或目录。
 * 包里带的 data.db 一概不信，见 [ImportedData]。
 */
object MiniAppTransfer {
    private const val TAG = "MiniAppTransfer"
    private const val IMPORT_DIR = "miniapp-import"
    private const val EXPORT_DIR = "miniapp-export"
    private const val KEEP_HANDOFFS = 3
    private val UNSAFE_NAME = Regex("[^\\p{L}\\p{N}._ -]")

    /** 包超出上限（[bytes] 是压好的大小，[entries] 是条目数），没法交出去。 */
    class TooLarge(val bytes: Long, val entries: Int) : Exception("package of $bytes bytes, $entries entries is over the limit")

    // ---- 导出 ----

    /** 带数据导出前确认框里说的总行数。读库，后台调。 */
    fun dataRows(context: Context, appId: String): Int {
        return MiniApps.get(context).store.engine(appId, ZoneId.systemDefault()).counts().values.sum()
    }

    /**
     * 打包 [appId]，[withData] 时带上数据，写到小应用文件的分享目录，返回只读地址。
     * 超出上限抛 [TooLarge]。读写盘，后台调。
     */
    fun export(context: Context, appId: String, withData: Boolean): Uri {
        val store = MiniApps.get(context).store
        val entry = store.entry(appId) ?: throw IOException("no mini app $appId")
        val m = MiniAppPackage.stripBindings(store.manifest(appId))
        val files = store.files(appId).keys.associateWith { p -> store.read(appId, p) ?: throw IOException("file $p vanished") }
        val note = store.versions(appId).lastOrNull { it.version == entry.version }?.note.orEmpty()
        val data = if (withData) exportData(context, appId) else null
        val content = PackageContent(m, files, PackageMeta(mikaVersion = BuildConfig.VERSION_NAME, lib = m.lib, note = note, withData = withData), data)
        val packed = MiniAppPackage.export(content)
        if (!fits(content, packed)) throw TooLarge(packed.size.toLong(), entries(content))
        // 最后把关：别人拿到后用同一个读包器读，这里读不过的就不交出去
        MiniAppPackage.read(packed).getOrElse { throw IOException("exported package does not read back: ${it.message}", it) }
        return MiniAppFilesProvider.write(context, fileName(m.name)) { it.writeBytes(packed) }
    }

    /** 数据库导出成一份副本（[MiniAppPackage.exportData]）后读进内存，副本随即删掉。 */
    private fun exportData(context: Context, appId: String): ByteArray {
        val dir = File(context.cacheDir, EXPORT_DIR).resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val out = dir.resolve("data.db")
            MiniAppPackage.exportData(MiniApps.get(context).store.db(appId), out, AndroidSqlOpener)
            if (out.length() > MiniAppPackage.MAX_BYTES) throw TooLarge(out.length(), 0)
            return out.readBytes()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun entries(c: PackageContent) = c.files.size + 2 + (if (c.data != null) 1 else 0)

    /**
     * 包能不能被读包器收下：条目数（含 app.json、meta.json、data.db）不超过 [MiniAppPackage.MAX_FILES]，
     * 压好的大小和解开后的总字节数都不超过 [MiniAppPackage.MAX_BYTES]。
     */
    internal fun fits(content: PackageContent, packed: ByteArray): Boolean {
        if (packed.size > MiniAppPackage.MAX_BYTES || entries(content) > MiniAppPackage.MAX_FILES) return false
        var total = 0L
        ZipInputStream(packed.inputStream()).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (zip.nextEntry != null) {
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MiniAppPackage.MAX_BYTES) return false
                }
            }
        }
        return true
    }

    /** 分享出去的文件名：小应用的名字只留字母、数字和少数标点。 */
    private fun fileName(name: String): String =
        name.replace(UNSAFE_NAME, "_").trim('.', '_', ' ').take(60).ifEmpty { "mini-app" } + ".mikaapp"

    // ---- 导入：拿到包 ----

    /**
     * 外面给的地址只收 content://，而且不能是 Mika 自己的内容提供方（[ownPackage] 或以它开头的授权）：
     * 不然别的 App 能借导入页让 Mika 读自己的附件、小应用文件（借刀）。
     */
    internal fun acceptsUri(scheme: String?, authority: String?, ownPackage: String): Boolean =
        scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) && !authority.isNullOrEmpty() &&
            authority != ownPackage && !authority.startsWith("$ownPackage.")

    /** 从别的 App 给的 [uri] 读包：最多读上限加一个字节，超了就失败。 */
    suspend fun read(context: Context, uri: Uri): Result<PackageContent> = readBytes(context, uri).mapCatching { b ->
        MiniAppPackage.read(b).getOrThrow()
    }

    /** 读 [uri] 的原始字节（导入页还要知道大小）。 */
    suspend fun readBytes(context: Context, uri: Uri): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            if (!acceptsUri(uri.scheme, uri.authority, context.packageName)) throw PackageException("uri ${uri.scheme}://${uri.authority} is not accepted", PackageProblem.NotAllowed)
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("cannot read the file")
            input.use(::readLimited)
        }
    }

    private fun readLimited(input: InputStream): ByteArray {
        val limit = MiniAppPackage.MAX_BYTES
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw PackageException("package is larger than 5 MB", PackageProblem.TooLarge)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    // ---- 应用内交给导入页的包（对话里的附件、目录下载的） ----

    /** 交给导入页的一个包。 */
    class Handed(val bytes: ByteArray, val origin: AppOrigin)

    private val handoffs = object : LinkedHashMap<String, Handed>(KEEP_HANDOFFS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Handed>?) = size > KEEP_HANDOFFS
    }

    /** 放下一个包，返回导入页取它用的钥匙；只留最近几个（页面关了没放掉的也不会越攒越多）。 */
    fun handoff(bytes: ByteArray, origin: AppOrigin): String = synchronized(handoffs) {
        UUID.randomUUID().toString().also { handoffs[it] = Handed(bytes, origin) }
    }

    /** 取 [key] 对应的包；转屏、回来再看都还在，直到 [release]。 */
    fun handed(key: String): Handed? = synchronized(handoffs) { handoffs[key] }

    fun release(key: String) {
        synchronized(handoffs) { handoffs.remove(key) }
    }

    // ---- 导入：给人看 ----

    /**
     * 导入页要显示的：包的内容、大小、清单检查的问题（有问题就不能添加），以及带的数据能不能用（没带数据为 null）。
     */
    class Preview(val content: PackageContent, val size: Long, val issues: List<String>, val data: DataCheck?)

    /** 读包并核对，给导入页看。读写盘，后台调。 */
    suspend fun preview(context: Context, bytes: ByteArray): Result<Preview> = withContext(Dispatchers.IO) {
        previewOf(bytes) { d, m -> withDataFile(context, d) { ImportedData.check(it, m, AndroidSqlOpener) } }.onSuccess { p ->
            // 界面只说原因的大类，英文细节留在日志里
            (p.data as? DataCheck.Unusable)?.let { MikaLog.w(TAG, "data not usable (${it.problem}): ${it.detail}") }
        }
    }

    /** [preview] 不碰安卓的部分：读包、再清一遍绑定（手做的包可能带着）、按清过的清单核对；带了数据才交 [checkData] 核对。 */
    internal fun previewOf(bytes: ByteArray, checkData: (ByteArray, MiniAppManifest) -> DataCheck): Result<Preview> =
        MiniAppPackage.read(bytes).map { c ->
            val m = MiniAppPackage.stripBindings(c.manifest)
            val issues = ManifestCheck.issues(m, c.files.keys)
            Preview(c.copy(manifest = m), bytes.size.toLong(), issues, c.data?.let { checkData(it, m) })
        }

    // ---- 导入：装 ----

    /**
     * 装 [content]：清绑定 → 走保存器（清单检查、文件在不在、试跑）建一个来源为 [origin] 的新小应用 →
     * 带了数据就按清单把行拷进去。数据不能用时不装数据、照实说（结构没问题，数据和结构分得开；
     * 拷是一个事务，失败了库是空的，不会半截）。读写盘，后台调。
     */
    suspend fun install(context: Context, content: PackageContent, origin: AppOrigin): InstallResult = withContext(Dispatchers.IO) {
        val mini = MiniApps.get(context)
        installWith(content, origin, mini::install, onDataError = { id, e -> MikaLog.w(TAG, "data of $id not imported", e) }) { id, data ->
            withDataFile(context, data) { mini.store.importData(id, it) }
        }
    }

    /**
     * [install] 不碰安卓的部分：[save] 是保存器的导入（新小应用的数据来源一律关着），[importData] 把包里的库拷进建好的小应用、
     * 返回行数。
     */
    internal suspend fun installWith(content: PackageContent, origin: AppOrigin,
        save: suspend (MiniAppManifest, Map<String, ByteArray>, AppOrigin, String) -> SaveOutcome,
        onDataError: (String, Exception) -> Unit = { _, _ -> },
        importData: (String, ByteArray) -> Int): InstallResult {
        require(origin != AppOrigin.Own) { "imported mini apps are never own" }
        val m = MiniAppPackage.stripBindings(content.manifest)
        val outcome = save(m, content.files, origin, content.meta.note.take(MAX_NOTE))
        val saved = outcome as? SaveOutcome.Saved ?: return InstallResult(outcome)
        val data = content.data ?: return InstallResult(outcome)
        return try {
            InstallResult(outcome, dataRows = importData(saved.entry.id, data))
        } catch (e: Exception) {
            onDataError(saved.entry.id, e)
            InstallResult(outcome, dataError = (e as? ImportedDataException)?.problem ?: DataProblem.CopyFailed)
        }
    }

    /** 把包里的库写成 `cache/miniapp-import/<随机>/data.db` 交给 [block]，用完连同 WAL 等边文件一起删掉。 */
    private fun <T> withDataFile(context: Context, data: ByteArray, block: (File) -> T): T {
        val dir = File(context.cacheDir, IMPORT_DIR).resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val f = dir.resolve("data.db").apply { writeBytes(data) }
            return block(f)
        } finally {
            dir.deleteRecursively()
        }
    }

    private const val MAX_NOTE = 200
}
