package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.tool.StepTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 某块屏上最近一次无障碍界面事件的持久时钟。
 * 持续记录该屏最近的活跃时刻,并在新事件到来时即时唤醒等待中的协程,不再靠定时轮询重头冷等。
 */
internal class EventClock(
    private val now: () -> Long,
) {
    private val lastAt = AtomicLong(UNSET)
    private val version = MutableStateFlow(0L)

    /** 记下此刻发生了一次界面事件或动作,并即时唤醒正在等安静的调用方。 */
    fun mark() {
        val t = now()
        lastAt.updateAndGet { prev -> if (prev == UNSET || t > prev) t else prev }
        version.update { it + 1L }
    }

    /** 服务断开、重连或屏释放时清空历史时间戳,防止把失明期间误算成安静。 */
    fun reset() {
        lastAt.set(UNSET)
        version.update { it + 1L }
    }

    /** 距最近一次事件过了多久;还没有观察基准时返回 0。 */
    fun quietForMs(): Long {
        val last = lastAt.get()
        if (last == UNSET) return 0L
        return (now() - last).coerceAtLeast(0L)
    }

    /**
     * 等到连续 [quietMs] 没有新界面事件;[capMs] 内等到返回 true。
     * [fromNow] 为 true 时至少从此刻起算(用于纯读屏二次观察等需要新窗口的场景),不改写持久时间戳。
     */
    suspend fun awaitQuiet(quietMs: Long, capMs: Long, fromNow: Boolean = false): Boolean =
        StepTimer.settle { quiet(quietMs, capMs, fromNow) }

    private suspend fun quiet(quietMs: Long, capMs: Long, fromNow: Boolean): Boolean {
        val target = quietMs.coerceAtLeast(0L)
        if (target == 0L) return true
        val cap = capMs.coerceAtLeast(0L)
        val start = now()
        while (true) {
            // 先读 version 再读 lastAt:任何在此之后的 mark()/reset() 都会推进 version,避免唤醒丢失。
            val seen = version.value
            val current = now()
            var last = lastAt.get()
            if (last == UNSET) {
                lastAt.compareAndSet(UNSET, current)
                last = lastAt.get()
                if (last == UNSET) last = current
            }
            val baseline = if (fromNow) maxOf(last, start) else last
            val quietFor = (current - baseline).coerceAtLeast(0L)
            if (quietFor >= target) return true
            val remainingCap = cap - (current - start)
            if (remainingCap <= 0L) return false
            val waitMs = minOf(target - quietFor, remainingCap)
            if (waitMs > 0L) {
                withTimeoutOrNull(waitMs) { version.first { it != seen } }
            }
        }
    }

    companion object {
        private const val UNSET = Long.MIN_VALUE
    }
}

/**
 * 按屏号持久维护各自的 [EventClock]。
 * 不同屏互不串扰;没有活跃追踪的屏时不触发额外事件查询。
 */
internal class DisplayEventClocks(
    private val now: () -> Long,
) {
    private val clocks = ConcurrentHashMap<Int, EventClock>()

    /** 是否存在正在追踪的屏。 */
    fun hasActive(): Boolean = clocks.isNotEmpty()

    /** 这块屏是不是正在追踪(Mika 正在它上面操作)。 */
    fun tracks(displayId: Int): Boolean = clocks.containsKey(displayId)

    /** 返回 [displayId] 对应的持久时钟;无效屏号返回不登记的本地时钟。 */
    fun clockFor(displayId: Int): EventClock {
        if (displayId < 0) return EventClock(now)
        return clocks.computeIfAbsent(displayId) { EventClock(now) }
    }

    /** 记录 [displayId] 上到来的无障碍界面事件;未登记的屏忽略,不分配记录。 */
    fun onEvent(displayId: Int) {
        if (displayId < 0) return
        clocks[displayId]?.mark()
    }

    /** 屏释放时移除其时钟,并重置已持有的引用以防后续误判为安静。 */
    fun release(displayId: Int) {
        if (displayId < 0) return
        clocks.remove(displayId)?.reset()
    }

    /** 无障碍服务断开或重连时重置所有已登记屏的时钟,不丢弃引用以便重连后继续接收事件。 */
    fun resetAll() {
        clocks.values.forEach(EventClock::reset)
    }
}

/**
 * API 33 以下用的 windowId → displayId 轻量缓存。
 * 窗口列表稳定期间高频内容事件直接命中内存映射,避免在无障碍主线程上反复做 Binder IPC;
 * 窗口变化、服务断开/重连或屏释放时整表失效。未命中的 windowId 在每次失效周期内受控刷新,
 * 未找到时记录无效屏号,避免已关闭窗口的残留事件反复触发 IPC。
 */
internal class WindowDisplayCache(
    private val invalidDisplay: Int = -1,
    private val maxMissRefreshes: Int = 8,
) {
    private class Snapshot(val displays: Map<Int, Int>, val missRefreshes: Int)

    private val epoch = AtomicLong()
    @Volatile private var current: Snapshot? = null

    fun invalidate() {
        epoch.incrementAndGet()
        current = null
    }

    fun resolve(windowId: Int, load: () -> Map<Int, Int>): Int {
        if (windowId < 0) return invalidDisplay
        current?.displays?.get(windowId)?.let { return it }
        synchronized(this) {
            val snap = current
            snap?.displays?.get(windowId)?.let { return it }
            if (snap != null && snap.missRefreshes >= maxMissRefreshes) return invalidDisplay
            val beforeEpoch = epoch.get()
            val fresh = load()
            val found = fresh[windowId]
            if (epoch.get() == beforeEpoch) {
                val next = if (found != null && snap == null) fresh else HashMap<Int, Int>(fresh.size + maxMissRefreshes + 1).apply {
                    snap?.displays?.forEach { (id, display) -> if (display == invalidDisplay) put(id, display) }
                    putAll(fresh)
                    if (found == null) put(windowId, invalidDisplay)
                }
                val misses = if (snap == null) 0 else snap.missRefreshes + 1
                current = Snapshot(next, misses)
            }
            return found ?: invalidDisplay
        }
    }
}
