package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.safety.guard.GuardCode
import com.wangzan101.mika.core.safety.guard.GuardVerdict
import com.wangzan101.mika.core.safety.guard.Severity
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自绘/反自动化界面（微信、GitHub 客户端等）注入无效时的结局文案：要告诉用户「该应用不响应自动化」，
 * 而不是只说「读不到控件」这种症状。
 */
class StopRulesTest {
    @Test fun treeBlindNoProgressSaysAppUnresponsive() {
        val v = GuardVerdict(GuardCode.NoProgress, Severity.Stop, buildJsonObject { put("treeBlind", true) })
        assertTrue(StopRules.guard(v).reason.contains("不响应"))
    }

    @Test fun plainNoProgressKeepsGenericMessage() {
        val v = GuardVerdict(GuardCode.NoProgress, Severity.Stop, buildJsonObject { put("unchanged", 3) })
        assertTrue(StopRules.guard(v).reason.contains("画面一直没有变化"))
    }

    /** 每个守卫码都有自己的说明,不落到笼统的「触发了操作保护」。 */
    @Test fun everyGuardCodeHasItsOwnReason() {
        for (code in GuardCode.entries) {
            val end = StopRules.guard(GuardVerdict(code, Severity.Stop, buildJsonObject { }))
            assertTrue("$code", end.reason.contains(code.wire))
            assertTrue("$code", (end.code as FailureCode.GuardStop).code == code)
        }
        val circling = listOf(GuardCode.SameState, GuardCode.StateCycle).map { StopRules.guard(GuardVerdict(it, Severity.Stop, buildJsonObject { })) }
        assertTrue(circling.all { (it.code as FailureCode.GuardStop).why == GuardWhy.Circling })
    }
}
