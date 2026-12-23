package com.wangzan101.mika.record

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunMetrics
import com.wangzan101.mika.core.run.record.RunMetricsStore
import com.wangzan101.mika.core.run.record.RunRecords
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.core.run.record.RunSummary
import com.wangzan101.mika.core.run.trace.TraceStore
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.core.workspace.DirQuota
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val TAG = "RunRecordStore"
private const val MAX_WIDTH = 720
private const val JPEG_QUALITY = 70

/**
 * 运行记录落盘:`files/runs/<yyyyMMdd-HHmmss>-<6位>/` 下 run.json(概要)、events.jsonl(一行一个事件)、
 * screens/NNNN.jpg(读屏画面)。保留 [keepDays] 天内的全部,且至少最近 [keep] 次;两者之外的删掉,
 * 再按总字节上限 [maxBytes] 从最旧的删起(和详细追踪同一套配额,见 [DirQuota])。写盘出错只记日志,不影响任务。
 * 每次运行的小结([RunMetrics])另存在 `files/run-metrics.jsonl`([metrics]),不随记录清理。
 * 进程里只有一份(由 MikaApp 持有):在跑集合和目录体积缓存都记在这一份身上。
 */
class RunRecordStore internal constructor(
    filesDir: File,
    private val externalDir: () -> File?,
    private val keep: Int,
    private val clock: () -> Long,
    private val keepDays: Int = KEEP_DAYS,
    private val maxBytes: Long = TraceStore.DEFAULT_LIMIT_MIB * TraceStore.MIB,
    private val encode: (ByteArray) -> ByteArray?,
) {
    constructor(context: Context, keep: Int = 30) : this(
        context.applicationContext.filesDir,
        { context.applicationContext.getExternalFilesDir(null) },
        keep,
        System::currentTimeMillis,
        encode = { png -> toJpeg(png) },
    )

    init { require(keep > 0) { "keep must be positive" } }

    private val root = File(filesDir, "runs")

    /** 每个 runs/ 目录(内部一份、外部镜像一份)的在跑集合和目录大小缓存。 */
    private class DirState {
        val live = mutableSetOf<String>()
        val sizes = mutableMapOf<String, Long>()
    }

    private val dirStates = mutableMapOf<File, DirState>()

    private fun stateOf(parent: File): DirState = synchronized(dirStates) { dirStates.getOrPut(parent) { DirState() } }

    private fun clearSizes(parent: File) {
        val state = synchronized(dirStates) { dirStates[parent] } ?: return
        synchronized(state.sizes) { state.sizes.clear() }
    }

    private fun invalidateSize(parent: File, runId: String) {
        val state = synchronized(dirStates) { dirStates[parent] } ?: return
        synchronized(state.sizes) { state.sizes.remove(runId) }
    }

    /** 每次运行的小结;运行记录关上时由写线程记一份(见 [RunHandle])。 */
    val metrics = RunMetricsStore(File(filesDir, RunMetricsStore.FILE_NAME))

    fun open(goal: String): RunHandle {
        val start = clock()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(start))
        val suffix = (1..6).map { ALPHABET[Random.nextInt(ALPHABET.length)] }.joinToString("")
        val id = "$stamp-$suffix"
        val dir = File(root, id)
        dir.mkdirs()
        val state = stateOf(root)
        synchronized(state.live) { state.live += id }
        val handle = RunHandle(id, dir, RunSummary(id = id, goal = Redactor.text(goal), startedAtMs = start), encode, metrics::append) {
            synchronized(state.live) { state.live -= id }
        }
        prune(root, runDirs())
        return handle
    }

    /** 新的在前。 */
    fun list(): List<RunSummary> = runDirs().reversed().mapNotNull { d ->
        runCatching { RunEvent.json.decodeFromString(RunSummary.serializer(), File(d, RUN_JSON).readText()) }.getOrNull()
    }

    /** 一次运行的概要;记录已被清掉或读不出为 null。 */
    fun summary(runId: String): RunSummary? = dirOf(runId)?.let { d ->
        runCatching { RunEvent.json.decodeFromString(RunSummary.serializer(), File(d, RUN_JSON).readText()) }.getOrNull()
    }

    /** 只读地交给核心(查这个对话之前几轮的记录,见 history_read);在 IO 线程上读。 */
    fun reader(): RunRecords = object : RunRecords {
        override suspend fun summary(runId: String) = withContext(Dispatchers.IO) { this@RunRecordStore.summary(runId) }
        override suspend fun events(runId: String) = withContext(Dispatchers.IO) { this@RunRecordStore.events(runId) }
    }

    fun events(runId: String): List<RunEvent> {
        val f = File(dirOf(runId) ?: return emptyList(), EVENTS)
        if (!f.isFile) return emptyList()
        return f.readLines().filter { it.isNotBlank() }.mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() }
    }

    /** 从已有 JSONL 按原顺序取用量字段。旧记录的空值、同一步的多次回复和没有步号的压缩事件原样保留。 */
    fun usageLog(runId: String): String {
        val dir = dirOf(runId) ?: throw FileNotFoundException("Run is unavailable")
        return File(dir, EVENTS).useLines { lines ->
            buildString {
                for ((index, line) in lines.withIndex()) {
                    if (line.isBlank()) continue
                    val event = try {
                        RunEvent.json.parseToJsonElement(line) as? JsonObject
                    } catch (_: SerializationException) { null }
                    val type = event?.get("type") as? JsonPrimitive
                    if (event == null || type == null) {
                        // 进程中断可能留下一行没写完的记录。标出缺口，保留其余事件。
                        appendLine("""{"type":"unreadable_event","line":${index + 1}}""")
                        continue
                    }
                    val fields = USAGE_FIELDS[type.content] ?: continue
                    val metadata = event.filter { (key, value) ->
                        value is JsonPrimitive && (key == "type" || key == "atMs" || key in fields)
                    }
                    appendLine(JsonObject(metadata).toString())
                }
            }.ifEmpty { throw IOException("No run usage events") }
        }
    }

    /**
     * 运行记录关上之后补记一个事件(交出回答后判的结局):追加到 events.jsonl,并计入 run.json 的概要。
     * 记录已被清掉或写盘失败只记日志,不影响任务。
     */
    @Synchronized
    fun append(runId: String, e: RunEvent) {
        val dir = dirOf(runId) ?: return
        runCatching {
            File(dir, EVENTS).appendText(RunEvent.encode(e) + "\n")
            val summaryFile = File(dir, RUN_JSON)
            val summary = RunEvent.json.decodeFromString(RunSummary.serializer(), summaryFile.readText()).with(e)
            val text = RunEvent.json.encodeToString(RunSummary.serializer(), summary)
            if (!AtomicFiles.write(summaryFile, text, durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
            invalidateSize(root, runId)
            if (e is RunEvent.OutcomeJudged) metrics.update(runId) { it.copy(judged = e.outcome) }
        }.onFailure { runCatching { MikaLog.w(TAG, "could not append to run $runId", it) } }
    }

    fun screen(runId: String, id: Int): File? = dirOf(runId)?.let { File(it, screenPath(id)) }?.takeIf { it.isFile }

    /** 复制到外部文件目录的 runs/ 下,便于拉到开发机(调试版和评测用);那边按同样的规则保留。 */
    fun mirrorToExternal(runId: String) {
        val ext = File(externalDir() ?: return, "runs")
        if (copyTo(runId, File(ext, runId))) runCatching { prune(ext, dirsIn(ext)) }
    }

    /** 把一次运行的整个目录复制到 [dest](评测把每题的记录放到自己的结果目录下)。 */
    fun copyTo(runId: String, dest: File): Boolean {
        val src = dirOf(runId) ?: return false
        return runCatching { src.copyRecursively(dest, overwrite = true) }
            .onFailure { runCatching { MikaLog.w(TAG, "could not copy run $runId", it) } }
            .getOrDefault(false)
    }

    /** 只接受本目录下真实存在的运行,防止拼出别的路径。 */
    private fun dirOf(runId: String): File? =
        File(root, runId).takeIf { ID_RE.matches(runId) && it.isDirectory }

    /** 删掉所有运行记录里的读屏画面,事件和小结留着(关掉「保存操作截图」时用)。 */
    fun clearScreens() {
        clearSizes(root)
        runDirs().forEach { File(it, "screens").deleteRecursively() }
        clearSizes(root)
        externalDir()?.let { external ->
            val ext = File(external, "runs")
            clearSizes(ext)
            dirsIn(ext).forEach { File(it, "screens").deleteRecursively() }
            clearSizes(ext)
        }
    }

    private fun runDirs(): List<File> = dirsIn(root)

    private fun dirsIn(parent: File): List<File> =
        parent.listFiles { f -> f.isDirectory && ID_RE.matches(f.name) }.orEmpty().sortedBy { it.name }

    /** 运行开始的时刻:取目录名里的时间戳(本地时间,和 [open] 起名一致);解析不出用目录时间。 */
    private fun startedAt(dir: File): Long =
        runCatching { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(dir.name.take(15))?.time }.getOrNull() ?: dir.lastModified()

    /** [dirs] 从旧到新:先删既不在 [keepDays] 天内、也不在最近 [keep] 次里的;剩下的超过 [maxBytes] 再从最旧的删起。还在写的运行不删。 */
    private fun prune(parent: File, dirs: List<File>) {
        val state = stateOf(parent)
        val running = synchronized(state.live) { state.live.toSet() }
        val cutoff = clock() - keepDays * DAY_MS
        val recent = dirs.takeLast(keep).toSet()
        val (kept, expired) = dirs.partition { it.name in running || it in recent || startedAt(it) >= cutoff }
        expired.forEach { it.deleteRecursively() }
        val keptNames = kept.mapTo(HashSet()) { it.name }
        val measured = synchronized(state.sizes) {
            state.sizes.keys.retainAll(keptNames)
            kept.associateWith { d -> if (d.name in running) DirQuota.sizeOf(d) else state.sizes.getOrPut(d.name) { DirQuota.sizeOf(d) } }
        }
        val over = measured.values.sum() - maxBytes
        if (over <= 0) return
        val evictable = kept.filter { it.name !in running }
        DirQuota.evict(evictable, measured, over)
        synchronized(state.sizes) { evictable.filterNot(File::exists).forEach { state.sizes.remove(it.name) } }
    }

    companion object {
        internal const val RUN_JSON = "run.json"
        internal const val EVENTS = "events.jsonl"
        private val USAGE_FIELDS = mapOf(
            "task_started" to setOf("model"),
            "model_reply" to setOf("step", "model", "role", "tool", "inputTokens", "cachedTokens",
                "outputTokens", "repliedAtMs", "latencyMs", "retryWaitMs"),
            "compressed" to setOf("foldedSteps"),
            "model_calls" to setOf("calls", "httpCalls", "unreported", "httpUnreported", "inputTokens", "cachedTokens", "outputTokens"),
            "task_ended" to setOf("outcome", "kind"),
        )
        /** 至少保留这么多天内的全部运行记录。 */
        const val KEEP_DAYS = 7
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
        private val ID_RE = Regex("""\d{8}-\d{6}-[a-z0-9]{6}""")

        internal fun screenPath(id: Int) = "screens/%04d.jpg".format(Locale.US, id)
    }
}

/**
 * 一次运行的记录;任务结束时 [close]。
 * 写盘和压图都在一个专用线程上做,[event]/[screen] 只入队、从不阻塞 Agent 循环;小结([RunMetrics])也在这个线程上边写边算,
 * 写完最后一个事件交给 [finished](跑起来过的运行才有);
 * 画面积压超过 [MAX_PENDING_FRAMES] 张时丢最旧的。[close] 会等队列写完(最多 [CLOSE_WAIT_MS])。
 */
class RunHandle internal constructor(
    val runId: String,
    private val dir: File,
    private var summary: RunSummary,
    private val encode: (ByteArray) -> ByteArray?,
    private val finished: (RunMetrics) -> Unit = {},
    private val drained: () -> Unit = {},
) : RunSink, Closeable {
    private val lock = Object()
    private val events = ArrayDeque<RunEvent>()
    private val frames = ArrayDeque<Pair<Int, ByteArray>>()
    private var closing = false
    private var sinceSummary = 0
    private val metrics = RunMetrics.Builder(runId)
    private val writer = Thread(::drain, "mika-run-$runId").apply { isDaemon = true }

    init {
        writeSummary()
        writer.start()
    }

    override fun event(e: RunEvent) {
        synchronized(lock) {
            if (closing) return
            events.addLast(e)
            lock.notifyAll()
        }
    }

    override fun media(mediaId: Int, png: ByteArray) {
        synchronized(lock) {
            if (closing) return
            if (frames.size >= MAX_PENDING_FRAMES) frames.removeFirst()
            frames.addLast(mediaId to png)
            lock.notifyAll()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closing) return
            closing = true
            lock.notifyAll()
        }
        writer.join(CLOSE_WAIT_MS)
    }

    private fun drain() {
        while (true) {
            var batch: List<RunEvent> = emptyList()
            var frame: Pair<Int, ByteArray>? = null
            var done = false
            synchronized(lock) {
                while (events.isEmpty() && frames.isEmpty() && !closing) lock.wait()
                if (events.isEmpty() && frames.isEmpty()) {
                    writeSummary()
                    done = true
                } else {
                    batch = events.toList().also { events.clear() }
                    // 事件优先;画面一次一张,中间回来看有没有新事件
                    frame = if (batch.isEmpty()) frames.removeFirstOrNull() else null
                }
            }
            if (done) {
                // 小结在锁外写:写的是另一个文件,不挡着别的线程
                metrics.build()?.let { m -> safely("metrics") { finished(m) } }
                safely("drained") { drained() }
                return
            }
            batch.forEach(::write)
            frame?.let { (id, png) -> writeFrame(id, png) }
        }
    }

    private fun write(e: RunEvent) {
        // 先计入概要再追加,即使追加失败,结局也会写进 run.json
        summary = summary.with(e)
        metrics.add(e)
        safely("event") { File(dir, RunRecordStore.EVENTS).appendText(RunEvent.encode(e) + "\n") }
        sinceSummary += 1
        // 定期刷新概要:进程被杀时 run.json 里也有大致的步数和用量
        if (e is RunEvent.TaskEnded || sinceSummary >= SUMMARY_EVERY) writeSummary()
    }

    private fun writeFrame(id: Int, png: ByteArray) {
        val jpg = safely("screen") { encode(png) } ?: return
        safely("screen") {
            val f = File(dir, RunRecordStore.screenPath(id))
            f.parentFile?.mkdirs()
            f.writeBytes(jpg)
        }
    }

    private fun writeSummary() {
        sinceSummary = 0
        safely("summary") {
            val text = RunEvent.json.encodeToString(RunSummary.serializer(), summary)
            if (!AtomicFiles.write(File(dir, RunRecordStore.RUN_JSON), text, durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
        }
    }

    private inline fun <T> safely(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Throwable) {
        runCatching { MikaLog.w(TAG, "could not write run $what", e) }
        null
    }

    internal companion object {
        const val MAX_PENDING_FRAMES = 4
        const val SUMMARY_EVERY = 10
        const val CLOSE_WAIT_MS = 10_000L
    }
}

/** 先只读尺寸,按 2 的幂降采样解码,再缩到宽 ≤ 720,JPEG 质量 70。 */
private fun toJpeg(png: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= MAX_WIDTH) sample *= 2
    val src = BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scaled = if (src.width <= MAX_WIDTH) src
    else Bitmap.createScaledBitmap(src, MAX_WIDTH, (src.height.toLong() * MAX_WIDTH / src.width).toInt().coerceAtLeast(1), true)
    return try {
        ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
    } finally {
        if (scaled !== src) scaled.recycle()
        src.recycle()
    }
}
