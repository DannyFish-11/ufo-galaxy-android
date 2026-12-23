package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.OutputLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 触发点刚好不低于 [trigger] 的最小窗口(触发点随窗口单调不减)。 */
internal fun windowFor(trigger: Int): Int {
    var lo = 1
    var hi = 100_000_000
    while (lo < hi) {
        val mid = (lo + hi) / 2
        if (ContextLimits.of(mid).trigger >= trigger) hi = mid else lo = mid + 1
    }
    return lo
}

/** 还没校准时整份请求的估算(消息 + 固定开销,乘 [ContextCompressor.UNCALIBRATED_SCALE])。 */
internal fun uncalibrated(ms: List<Message>, overhead: Int = 0) = UsageMeter.of(ms, overhead, ContextCompressor.UNCALIBRATED_SCALE)

class ContextLimitsTest {
    @Test fun smallLocalWindow32k() {
        val l = ContextLimits.of(32_000)
        // 输出预留 8K(窗口的四分之一),余量 6K(可用的四分之一)
        assertEquals(24_000, l.usable)
        assertEquals(6_000, l.margin)
        assertEquals(18_000, l.trigger)
        assertEquals(12_000, l.target)
        // 固定开销 11K 算在整份请求里,不再从触发点里扣第二次:消息还有 7K 可用,不会一开局就压
        assertTrue(l.trigger - 11_000 >= 7_000)
    }

    @Test fun commonWindow128k() {
        val l = ContextLimits.of(128_000)
        // 不知道模型的回复上限:预留默认的 32K(窗口的四分之一也是 32K)
        assertEquals(96_000, l.usable)
        assertEquals(83_000, l.trigger)
        assertEquals(48_000, l.target)
    }

    @Test fun hugeWindow1m() {
        val l = ContextLimits.of(1_000_000)
        assertEquals(968_000, l.usable)
        assertEquals(955_000, l.trigger)
        assertEquals(484_000, l.target)
    }

    @Test fun outputReserveIsTheRequestsMaxOutput() {
        // 预留和请求里的回复上限是同一个数(OutputLimit):资料写明的小上限照用,大上限封顶,小窗口不超过四分之一
        for ((window, maxOutput) in listOf(200_000 to 8_000, 1_000_000 to 128_000, 32_000 to 64_000, 200_000 to null)) {
            assertEquals("$window/$maxOutput", window - OutputLimit.of(window, maxOutput), ContextLimits.of(window, maxOutput = maxOutput).usable)
        }
        assertEquals(192_000, ContextLimits.of(200_000, maxOutput = 8_000).usable)
        assertEquals(1_000_000 - OutputLimit.CAP, ContextLimits.of(1_000_000, maxOutput = 128_000).usable)
    }

    @Test fun triggerNeverBelowFloorNorAboveUsable() {
        for (w in listOf(100, 1_000, 4_096, 8_192, 32_000, 128_000, 1_000_000)) {
            val l = ContextLimits.of(w)
            assertTrue("$w", l.trigger >= w * ContextLimits.MIN_TRIGGER_SHARE && l.trigger <= l.usable)
            assertTrue("$w", l.target < l.trigger)
        }
        // 按模型给的触发点:限在下限和可用窗口之间;目标跟着降
        assertEquals(16_000, ContextLimits.of(32_000, triggerOverride = 1_000).trigger)
        assertEquals(24_000, ContextLimits.of(32_000, triggerOverride = 99_999).trigger)
        val low = ContextLimits.of(1_000_000, triggerOverride = 600_000)
        assertEquals(600_000, low.trigger)
        assertEquals(484_000, low.target)
        assertEquals(0, ContextLimits.of(0).trigger)
    }
}
