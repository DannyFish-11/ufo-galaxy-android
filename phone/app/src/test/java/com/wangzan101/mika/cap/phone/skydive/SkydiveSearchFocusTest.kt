package com.wangzan101.mika.cap.phone.skydive

import android.content.Intent
import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SkydiveSearchFocusTest {
    /** 唤起虚拟屏桌面带单顶与清顶复用标记;进搜索时附带搜索标志和递增编号。 */
    @Test fun homeStartCommandSetsReuseFlagsAndSearchExtras() {
        val expectedFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        assertEquals(expectedFlags, SkydiveStage.HOME_LAUNCH_FLAGS)
        val hex = "0x${expectedFlags.toString(16)}"

        val plain = SkydiveStage.homeStartCommand(7, "com.wangzan101.mika/.skydive.SkydiveHomeActivity", search = false)
        assertEquals("am start --display 7 -n com.wangzan101.mika/.skydive.SkydiveHomeActivity -f $hex", plain)

        val search = SkydiveStage.homeStartCommand(7, "com.wangzan101.mika/.skydive.SkydiveHomeActivity", search = true, searchId = 3)
        assertEquals(
            "am start --display 7 -n com.wangzan101.mika/.skydive.SkydiveHomeActivity -f $hex --ez ${SkydiveStage.EXTRA_SEARCH} true --ei ${SkydiveStage.EXTRA_SEARCH_ID} 3",
            search,
        )
    }

    /** 聚焦就绪在时限内到达返回成功(含启动命令返回前已回调的快路径),完成后不残留挂起等待者。 */
    @Test fun searchFocusSucceedsWhenMatchingCallbackArrives() = runTest {
        val gate = SearchFocusGate(timeoutMs = 1_200L)

        // 快路径:唤起尚未返回前桌面页已回报同编号就绪
        val fast = SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
            assertTrue(gate.notifyReady(token))
            true
        }
        assertTrue(fast is ActionResult.Ok)
        assertFalse(gate.hasPending)

        // 异步路径:唤起后片刻桌面页回报就绪
        var launchedToken = 0
        val pending = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
                launchedToken = token
                true
            }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        assertTrue(launchedToken > 0)
        assertTrue(gate.notifyReady(launchedToken))
        assertTrue(pending.await() is ActionResult.Ok)
        assertFalse(gate.hasPending)
    }

    /** 搜索框聚焦超时必须返回明确失败(不静默报成功),清理等待者,且旧请求的迟到回调不能顶替下一次就绪。 */
    @Test fun searchFocusTimeoutFailsCleanlyAndIgnoresStaleCallback() = runTest {
        val gate = SearchFocusGate(timeoutMs = 1_200L)
        var firstToken = 0

        val first = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
                firstToken = token
                true
            }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        advanceTimeBy(1_200L)
        runCurrent()

        val firstResult = first.await()
        assertEquals(ActionResult.Failed(SkydiveStage.SEARCH_FOCUS_TIMEOUT), firstResult)
        assertFalse(gate.hasPending)

        var secondToken = 0
        val second = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
                secondToken = token
                true
            }
        }
        runCurrent()
        assertTrue(secondToken > firstToken)

        // 上一次超时后的旧回调迟到:必须忽略,不能让第二次误以为已聚焦
        assertFalse(gate.notifyReady(firstToken))
        assertTrue(gate.hasPending)
        assertFalse(second.isCompleted)

        // 只有第二次对应编号的回调才算就绪
        assertTrue(gate.notifyReady(secondToken))
        assertTrue(second.await() is ActionResult.Ok)
        assertFalse(gate.hasPending)
    }

    /** 唤起命令失败、协程取消或舞台关闭时都应及时清理等待者并明确失败。 */
    @Test fun searchFocusCleansUpOnLaunchFailureCancellationAndClose() = runTest {
        val gate = SearchFocusGate(timeoutMs = 1_200L)

        // 非搜索模式不占用等待者
        assertTrue(SkydiveStage.launchHome(search = false, gate = gate) { _, _ -> true } is ActionResult.Ok)
        assertEquals(ActionResult.Failed("inject_failed"), SkydiveStage.launchHome(search = false, gate = gate) { _, _ -> false })
        assertFalse(gate.hasPending)

        // 搜索模式唤起失败
        assertEquals(ActionResult.Failed("inject_failed"), SkydiveStage.launchHome(search = true, gate = gate) { _, _ -> false })
        assertFalse(gate.hasPending)

        // 协程取消时清理挂起等待者
        val cancelled = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, _ -> true }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        cancelled.cancel()
        runCurrent()
        assertFalse(gate.hasPending)

        // 舞台关闭时立刻结束挂起等待者并拒绝后续等待
        val closing = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, _ -> true }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        gate.close()
        assertEquals(ActionResult.Failed(SkydiveStage.SEARCH_FOCUS_CANCELLED), closing.await())
        assertFalse(gate.hasPending)

        var startedAfterClose = false
        val afterClose = SkydiveStage.launchHome(search = true, gate = gate) { _, _ ->
            startedAfterClose = true
            true
        }
        assertEquals(ActionResult.Failed(SkydiveStage.SEARCH_FOCUS_CANCELLED), afterClose)
        assertFalse(startedAfterClose)
    }
}
