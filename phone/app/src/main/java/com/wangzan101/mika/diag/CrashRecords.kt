package com.wangzan101.mika.diag

import java.io.File
import java.time.Instant

/**
 * `files/crash/` 下的崩溃记录:一次崩溃一个文件 `<毫秒时间>-<类别>.txt`,最多留 [MAX_FILES] 个。
 * 来源有两处:进程里没接住的异常(全局 handler 当场写),和系统记下的上次进程怎么退出的(ANR、native 崩溃、低内存被杀,
 * 启动时补记;[importExits] 按时间记到哪了,同一次退出只记一次)。
 * 同一份记录也用来数「短时间里连着崩」([inCrashLoop]):连着崩时启动不自动拉起渠道、主动能力这些后台活。
 */
class CrashRecords(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    enum class Kind(val id: String, val countsAsLoop: Boolean) {
        Crash("crash", true),
        Anr("anr", true),
        Native("native", true),
        /** 系统内存紧被杀:不是 Mika 自己出错,只记下来,不算连着崩。 */
        LowMemory("lowmemory", false),
    }

    data class Entry(val atMs: Long, val kind: Kind, val process: String, val headline: String, val file: File)

    /** 系统记下的一次进程退出(只收要记的几类);[trace] 读得到时是 ANR 当时的线程堆栈。 */
    data class Exit(val atMs: Long, val kind: Kind, val process: String, val description: String, val details: String, val trace: () -> String? = { null })

    fun record(kind: Kind, atMs: Long, process: String, headline: String, body: String): File? = runCatching {
        dir.mkdirs()
        var f = File(dir, "$atMs-${kind.id}.txt")
        if (f.exists()) f = File(dir, "$atMs-${kind.id}-${System.nanoTime() % 1000}.txt")
        f.writeText(
            "kind: ${kind.id}\nprocess: $process\nat: ${Instant.ofEpochMilli(atMs)}\nheadline: ${headline.lineSequence().firstOrNull().orEmpty().take(MAX_HEADLINE)}\n\n$body",
        )
        prune()
        f
    }.getOrNull()

    /** 没接住的异常:类名和消息(加上最里层的原因)作一行标题,整段堆栈作正文。 */
    fun recordUncaught(thread: Thread, error: Throwable, process: String): File? =
        record(Kind.Crash, clock(), process, headline(error), "thread: ${thread.name}\n\n${error.stackTraceToString()}")

    /** 新的在前。 */
    fun list(): List<Entry> = files().mapNotNull(::parse).sortedByDescending { it.atMs }

    /** 最近 [LOOP_WINDOW_MS] 里算作出错的崩溃到了 [LOOP_THRESHOLD] 次。 */
    fun inCrashLoop(): Boolean {
        val now = clock()
        return list().count { it.kind.countsAsLoop && now - it.atMs in 0..LOOP_WINDOW_MS } >= LOOP_THRESHOLD
    }

    /** 把系统记下的退出补进记录:只记上次补到的时间之后的,补完把时间往前推。返回新记了几条。 */
    fun importExits(exits: List<Exit>): Int {
        if (exits.isEmpty()) return 0
        val mark = File(dir, SEEN_FILE)
        val seen = runCatching { mark.readText().trim().toLong() }.getOrDefault(0L)
        val fresh = exits.filter { it.atMs > seen }.sortedBy { it.atMs }
        fresh.forEach { e ->
            val trace = runCatching { e.trace() }.getOrNull()
            record(e.kind, e.atMs, e.process, e.description.ifBlank { e.kind.id }, e.details + (trace?.let { "\n\n$it" }.orEmpty()))
        }
        runCatching {
            dir.mkdirs()
            mark.writeText(maxOf(seen, exits.maxOf { it.atMs }).toString())
        }
        return fresh.size
    }

    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().toList()

    private fun prune() {
        files().sortedByDescending { it.name.substringBefore('-').toLongOrNull() ?: 0L }.drop(MAX_FILES).forEach { it.delete() }
    }

    private fun parse(f: File): Entry? = runCatching {
        val at = f.name.substringBefore('-').toLong()
        val kindId = f.name.removeSuffix(".txt").split('-').getOrNull(1)
        val kind = Kind.entries.firstOrNull { it.id == kindId } ?: return null
        val head = f.bufferedReader().useLines { lines -> lines.take(5).toList() }
        fun field(name: String) = head.firstOrNull { it.startsWith("$name: ") }?.substringAfter(": ").orEmpty()
        Entry(at, kind, field("process"), field("headline"), f)
    }.getOrNull()

    companion object {
        const val MAX_FILES = 20
        const val LOOP_WINDOW_MS = 10 * 60_000L
        const val LOOP_THRESHOLD = 3
        private const val MAX_HEADLINE = 300
        private const val SEEN_FILE = "exits-seen"

        fun headline(error: Throwable): String {
            val root = generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(20).last()
            fun one(t: Throwable) = t.javaClass.name + (t.message?.lineSequence()?.firstOrNull()?.let { ": $it" }.orEmpty())
            return one(error) + if (root !== error) " (caused by ${one(root)})" else ""
        }
    }
}
