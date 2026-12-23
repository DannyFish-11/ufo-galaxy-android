package com.wangzan101.mika.core.tool

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

class StepTimerTest {
    /** 手动推进的时钟:[pass] 走过多少毫秒。 */
    private class Clock {
        var nanos = 0L
        fun pass(ms: Long) { nanos += ms * 1_000_000 }
    }

    /** 等待套等待只量外层;没装计时器时照常执行、什么也不记;子步装自己的,不记进外层。 */
    @Test fun nestedSettleCountedOnceAndInnerTimerShadowsOuter() = runBlocking {
        val clock = Clock()
        val outer = StepTimer { clock.nanos }
        val inner = StepTimer { clock.nanos }
        assertEquals(7, StepTimer.settle { 7 })
        withContext(outer) {
            StepTimer.settle { clock.pass(30); StepTimer.settle { clock.pass(30) } }
            StepTimer.typing { clock.pass(20) }
            withContext(inner) { StepTimer.settle { clock.pass(40) } }
        }
        assertEquals(60L, outer.settleMs)
        assertEquals(20L, outer.typeMs)
        assertEquals(40L, inner.settleMs)
        assertEquals(0L, inner.typeMs)
    }

    /** 各项互不重叠:等界面里的读屏只算等界面,单独的读屏、截图、认字、动作各记各的。 */
    @Test fun partsDoNotOverlap() = runBlocking {
        val clock = Clock()
        val t = StepTimer { clock.nanos }
        withContext(t) {
            StepTimer.settle { clock.pass(30); StepTimer.measure(StepTimer.Part.Read) { clock.pass(30) } }
            StepTimer.measure(StepTimer.Part.Read) { clock.pass(20) }
            StepTimer.measure(StepTimer.Part.Shot) { clock.pass(21) }
            StepTimer.measure(StepTimer.Part.Ocr) { clock.pass(22) }
            StepTimer.measure(StepTimer.Part.Gesture) { clock.pass(23) }
        }
        assertEquals(60L, t.settleMs)
        assertEquals(20L, t.ms(StepTimer.Part.Read))
        assertEquals(21L, t.ms(StepTimer.Part.Shot))
        assertEquals(22L, t.ms(StepTimer.Part.Ocr))
        assertEquals(23L, t.ms(StepTimer.Part.Gesture))
    }
}
