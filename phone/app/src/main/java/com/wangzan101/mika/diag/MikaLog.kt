package com.wangzan101.mika.diag

import android.util.Log
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 进程内的环形日志:警告和错误照常进 logcat,同时留最近 [CAPACITY] 条在内存里;定期、崩溃时、收诊断信息或导出记录时
 * 落到 `files/logs/recent.log`。进程起来时把上次的 recent.log 改名成 previous.log,崩溃前那一段留得住。
 * App 里的警告和错误都经这里([w] / [e],参数和 `Log.w` / `Log.e` 一样),不直接调 `android.util.Log.w/e`(LogRuleTest 守着);
 * `Log.i` / `Log.d` 只进 logcat,不经这里。
 */
object MikaLog {
    const val CAPACITY = 300
    const val DIR = "logs"
    const val RECENT = "recent.log"
    const val PREVIOUS = "previous.log"
    const val LOGCAT = "logcat.txt"
    private const val FRAMES = 4
    private const val LOGCAT_LINES = 500
    private const val LOGCAT_WAIT_S = 3L

    private val ring = ArrayDeque<String>(CAPACITY)
    @Volatile private var dir: File? = null
    @Volatile private var dirty = false

    internal var clock: () -> Long = System::currentTimeMillis
    /** 原样转给 logcat;电脑上跑单测时 android.util.Log 不可用,吞掉。 */
    internal var logcat: (level: Char, tag: String, msg: String, tr: Throwable?) -> Unit = { level, tag, msg, tr ->
        runCatching { if (level == 'E') Log.e(tag, msg, tr) else Log.w(tag, msg, tr) }
    }

    /** 进程起来时调一次:定下目录,把上一个进程的 recent.log 留成 previous.log。 */
    fun init(filesDir: File) {
        val d = File(filesDir, DIR)
        dir = d
        runCatching {
            d.mkdirs()
            val recent = File(d, RECENT)
            if (recent.isFile) recent.renameTo(File(d, PREVIOUS).also { it.delete() })
        }
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) = add('W', tag, msg, tr)

    fun e(tag: String, msg: String, tr: Throwable? = null) = add('E', tag, msg, tr)

    private fun add(level: Char, tag: String, msg: String, tr: Throwable?) {
        logcat(level, tag, msg, tr)
        val line = buildString {
            append(STAMP.get()!!.format(Date(clock()))).append(' ').append(level).append('/').append(tag).append(": ").append(msg)
            if (tr != null) {
                append(" | ").append(CrashRecords.headline(tr))
                tr.stackTrace.take(FRAMES).forEach { append("\n    at ").append(it) }
            }
        }
        synchronized(ring) {
            if (ring.size >= CAPACITY) ring.removeFirst()
            ring.addLast(line)
            dirty = true
        }
    }

    /** 内存里的这些条,旧的在前。 */
    fun recent(): List<String> = synchronized(ring) { ring.toList() }

    /** 有新的就写到 files/logs/recent.log;返回日志目录(还没 [init] 为 null)。 */
    fun flush(): File? {
        val d = dir ?: return null
        val text = synchronized(ring) {
            if (!dirty) return d
            dirty = false
            ring.joinToString("\n", postfix = "\n")
        }
        runCatching {
            d.mkdirs()
            AtomicFiles.write(File(d, RECENT), text, durable = false, move = AtomicFiles.Move.Rename)
        }
        return d
    }

    /**
     * 抓一份 logcat 里 Mika 自己的警告和错误(安卓只让 App 读到自己的日志),写到 files/logs/logcat.txt。
     * 没改成 [w]/[e] 的那些 Log 调用也在里面。读不到返回 null。
     */
    fun snapshotLogcat(): File? {
        val d = dir ?: return null
        return runCatching {
            val p = ProcessBuilder("logcat", "-d", "-t", "$LOGCAT_LINES", "*:W").redirectErrorStream(true).start()
            val out = File(d.apply { mkdirs() }, LOGCAT)
            p.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            if (!p.waitFor(LOGCAT_WAIT_S, TimeUnit.SECONDS)) p.destroy()
            out.takeIf { it.length() > 0 }
        }.getOrNull()
    }

    /** 落盘的日志文件(recent、previous、logcat 里有的)。 */
    fun files(): List<File> {
        val d = dir ?: return emptyList()
        return listOf(RECENT, PREVIOUS, LOGCAT).map { File(d, it) }.filter { it.isFile }
    }

    internal fun clearForTest() = synchronized(ring) { ring.clear(); dirty = false }

    private val STAMP = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }
}
