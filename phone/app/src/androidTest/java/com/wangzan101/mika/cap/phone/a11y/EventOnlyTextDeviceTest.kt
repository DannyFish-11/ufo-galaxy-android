package com.wangzan101.mika.cap.phone.a11y

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 真机测试:节点上没有文字、只用事件报文字的控件,读屏读得到、跟着变,清空后不留旧字。需要内置助手在运行、Mika 无障碍已开启。 */
@RunWith(AndroidJUnit4::class)
class EventOnlyTextDeviceTest {
    @Test fun textReportedOnlyByEventsIsReadAndCleared() = runBlocking<Unit> {
        val agent = DeviceSupport.newAgent()
        try {
            DeviceSupport.startTestActivity(agent.display.displayId, EventOnlyTextActivity::class.java)
            suspend fun digits() = agent.screen.snapshot().elements.map { it.name }.filter { n -> n.isNotEmpty() && n.all { it == '7' } }
            suspend fun awaitDigits(want: List<String>) {
                repeat(20) { if (digits() == want) return; delay(150) }
                assertEquals(want, digits())
            }
            repeat(20) { if (agent.screen.snapshot().elements.none { it.clickable }) delay(200) }
            awaitDigits(emptyList())
            assertTrue(agent.screen.tapXY(360, 250) is ActionResult.Ok)
            awaitDigits(listOf("7"))
            agent.screen.tapXY(360, 250)
            awaitDigits(listOf("77"))
            agent.screen.longPressXY(360, 250, 900)
            awaitDigits(emptyList())
        } finally { agent.release() }
    }
}
