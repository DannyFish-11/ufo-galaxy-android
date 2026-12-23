package com.wangzan101.mika.core.tool

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * 一次工具调用里时间花在哪:等界面稳定([settleMs])、一段一段打字([typeMs])、读控件树、
 * 截图给模型、认屏上文字、动作本身(注入手势、按键,[Part.Gesture])。执行入口每次调用装一个(协程上下文),
 * core 和端口在这些地方各自往里记;没装(别处调用)时什么也不记。只进运行记录,用来看一步慢在哪。
 *
 * 各项互不重叠:套在另一项里的(等界面里的读屏、认字前等画面停稳)只算最外层那一项,
 * 所以各项加起来不超过这次调用的耗时,剩下的是找控件、核对、拼结果这些。
 *
 * [nanoTime] 是计时用的时钟,测试换成可控的。
 */
class StepTimer(private val nanoTime: () -> Long = System::nanoTime) : AbstractCoroutineContextElement(StepTimer) {
    enum class Part { Settle, Type, Read, Shot, Ocr, Gesture }

    private val spent = Array(Part.entries.size) { AtomicLong() }
    private val depth = AtomicInteger()

    fun ms(part: Part): Long = spent[part.ordinal].get()
    val settleMs: Long get() = ms(Part.Settle)
    val typeMs: Long get() = ms(Part.Type)

    companion object Key : CoroutineContext.Key<StepTimer> {
        /** [block] 的耗时记进 [part];套在另一项里的不记。 */
        suspend fun <T> measure(part: Part, block: suspend () -> T): T {
            val t = coroutineContext[StepTimer] ?: return block()
            if (t.depth.getAndIncrement() > 0) return try { block() } finally { t.depth.decrementAndGet() }
            val start = t.nanoTime()
            try {
                return block()
            } finally {
                t.spent[part.ordinal].addAndGet((t.nanoTime() - start) / 1_000_000)
                t.depth.decrementAndGet()
            }
        }

        /** 等界面稳定、等界面变化。 */
        suspend fun <T> settle(block: suspend () -> T): T = measure(Part.Settle, block)

        /** 像人一样一段一段打字。 */
        suspend fun <T> typing(block: suspend () -> T): T = measure(Part.Type, block)
    }
}
