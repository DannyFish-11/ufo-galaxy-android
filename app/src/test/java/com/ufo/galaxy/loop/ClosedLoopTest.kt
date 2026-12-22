package com.ufo.galaxy.loop

import com.ufo.galaxy.agent.AccessibilityExecutor
import com.ufo.galaxy.agent.EdgeExecutor
import com.ufo.galaxy.agent.NoOpImageScaler
import com.ufo.galaxy.inference.LocalGroundingService
import com.ufo.galaxy.inference.LocalPlannerService
import com.ufo.galaxy.inference.LocalPlannerService.PlanResult
import com.ufo.galaxy.inference.LocalPlannerService.PlanStep
import com.ufo.galaxy.local.LocalLoopResult
import com.ufo.galaxy.perception.UiSnapshotProvider
import com.ufo.galaxy.perception.UiStructuredSnapshot
import com.ufo.galaxy.perception.UiStructuredSnapshot.UiElement
import com.ufo.galaxy.protocol.TaskAssignPayload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手机的闭环:看一眼、做一步、再看一眼,由模型看着真实的屏幕决定下一步、宣布做完或承认做不了。
 * 人直接说的([LoopController])和中心派来的([EdgeExecutor])同一个问法。
 */
class ClosedLoopTest {

    /** 一块会变的假屏幕:每做成一个动作就换到下一屏。 */
    private class Phone(private val frozen: Boolean = false, private val works: (Int) -> Boolean = { true }) :
        AccessibilityExecutor, EdgeExecutor.ScreenshotProvider, UiSnapshotProvider {
        val actions = mutableListOf<AccessibilityExecutor.AccessibilityAction>()
        private var page = 0
        override fun execute(action: AccessibilityExecutor.AccessibilityAction): Boolean {
            actions += action
            val ok = works(actions.size)
            if (ok && !frozen) page++
            return ok
        }
        override fun captureJpeg() = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), page.toByte())
        override fun screenWidth() = 1000
        override fun screenHeight() = 2000
        override fun capture() = UiStructuredSnapshot(
            "app.page$page", 1000, 2000,
            listOf(UiElement(7, "第${page}屏的按钮", "", "Button", true, 100, 200, 300, 400))
        )
    }

    /** 按剧本回答「下一步做什么」,并记下每次被问到时看到了什么。 */
    private class Script(private vararg val steps: PlanStep?) : LocalPlannerService {
        val asked = mutableListOf<Triple<List<String>, List<String>, String?>>()
        override fun loadModel() = true
        override fun unloadModel() = Unit
        override fun isModelLoaded() = true
        override fun plan(goal: String, constraints: List<String>, screenshotBase64: String?) =
            throw AssertionError("会逐步决定的模型不该被要一份一次排完的计划")
        override fun replan(goal: String, constraints: List<String>, failedStep: PlanStep, error: String, screenshotBase64: String?) =
            throw AssertionError("闭环里没有重规划这回事:下一步本来就看着现在的屏幕定")
        override fun nextStep(goal: String, constraints: List<String>, history: List<String>, screenshotBase64: String?, structuredContext: String?): PlanResult {
            asked += Triple(constraints, history.toList(), structuredContext)
            val step = steps.getOrNull(asked.size - 1) ?: return PlanResult(emptyList(), "no answer")
            return PlanResult(listOf(step))
        }
    }

    private object NoGrounding : LocalGroundingService {
        override fun loadModel() = true
        override fun unloadModel() = Unit
        override fun isModelLoaded() = true
        override fun ground(intent: String, screenshotBase64: String, width: Int, height: Int): LocalGroundingService.GroundingResult =
            throw AssertionError("模型已经指明了元素,不该再问一次定位")
    }

    private fun step(action: String, intent: String = "", vararg p: Pair<String, String>) = PlanStep(action, intent, mapOf(*p))
    private fun tap(intent: String) = step("tap", intent, "element" to "7")

    private fun loop(planner: LocalPlannerService, phone: Phone, maxSteps: Int = 10) = LoopController(
        localPlanner = LocalPlanner(planner),
        executorBridge = ExecutorBridge(NoGrounding, phone, NoOpImageScaler(), uiSnapshotProvider = phone),
        screenshotProvider = phone,
        maxSteps = maxSteps,
        uiSnapshotProvider = phone,
        settlePollMs = 0
    )

    @Test
    fun `each step is decided from the screen the previous one produced`() = runBlocking {
        val phone = Phone()
        val planner = Script(tap("打开设置"), step("type", "输入名字", "text" to "小明"), step("finish", "名字改好了"))
        val r = loop(planner, phone).execute("把名字改成小明", listOf("别动头像"))

        assertEquals(LoopController.STATUS_SUCCESS, r.status)
        assertEquals(LoopController.STOP_TASK_COMPLETE, r.stopReason)
        assertEquals("名字改好了", r.answer)
        assertEquals("宣布完成不是一次操作", 2, phone.actions.size)
        val first = phone.actions[0] as AccessibilityExecutor.AccessibilityAction.Tap
        assertEquals("落点是模型选的那个元素的中心", 200 to 300, first.x to first.y)
        assertEquals(3, planner.asked.size)
        planner.asked.forEachIndexed { i, (constraints, history, elements) ->
            assertEquals(listOf("别动头像"), constraints)
            assertEquals("第 ${i + 1} 次问时已经做过的步数", i, history.size)
            assertTrue("看到的是做完上一步之后的屏幕", elements!!.contains("第${i}屏的按钮"))
        }
    }

    @Test
    fun `a step that failed is shown to the model, which tries another way`() = runBlocking {
        val phone = Phone(works = { it != 1 })
        val planner = Script(tap("点第一个"), step("back", "退回去"), step("finish", "好了"))
        val r = loop(planner, phone).execute("试试")
        assertEquals(LoopController.STOP_TASK_COMPLETE, r.stopReason)
        assertTrue(planner.asked[1].second.single().contains("FAILED"))
    }

    @Test
    fun `按了停止,手头这一步做完就停,下一件事照常能做`() = runBlocking {
        lateinit var controller: LoopController
        // 第二步执行到一半时人按了停止
        val phone = Phone(works = { if (it == 2) controller.stopByUser(); true })
        controller = loop(Script(tap("一"), tap("二"), tap("三"), step("finish", "行")), phone)
        val r = controller.execute("点三下")
        assertEquals(LoopController.STATUS_CANCELLED, r.status)
        assertEquals(LoopController.STOP_BY_USER, r.stopReason)
        assertEquals("第三下不该再点", 2, phone.actions.size)
        assertEquals(LoopStatus.Idle, controller.status.value)

        val next = loop(Script(tap("一"), step("finish", "行")), Phone())
        next.stopByUser()
        assertEquals("没在做事时按停止,不影响下一件", LoopController.STOP_TASK_COMPLETE, next.execute("点一下").stopReason)
    }

    @Test
    fun `正在做事时才有带停止的那条通知`() {
        assertNull(LocalRunNotice.lineFor(LoopStatus.Idle))
        assertEquals("正在做第 3 步", LocalRunNotice.lineFor(LoopStatus.Running("s", 3, 10, "tap")))
    }

    @Test
    fun `giving up ends as a failure with the reason the model saw`() = runBlocking {
        val phone = Phone()
        val r = loop(Script(step("give_up", "这台手机没装滴滴")), phone).execute("用滴滴叫车")
        assertEquals(LoopController.STATUS_FAILED, r.status)
        assertEquals(LoopController.STOP_GAVE_UP, r.stopReason)
        assertEquals("这台手机没装滴滴", r.error)
        assertTrue(phone.actions.isEmpty())
    }

    @Test
    fun `the budget stops a loop that never finishes, but finishing exactly at the budget counts`() = runBlocking {
        val taps = (1..9).map { tap("第 $it 次") }.toTypedArray()
        val over = loop(Script(*taps), Phone(), maxSteps = 3).execute("一直点")
        assertEquals(LoopController.STOP_MAX_STEPS, over.stopReason)
        assertEquals(3, over.steps.size)
        val exact = loop(Script(tap("一"), tap("二"), step("finish", "行")), Phone(), maxSteps = 2).execute("点两下")
        assertEquals(LoopController.STOP_TASK_COMPLETE, exact.stopReason)
        val once = loop(Script(tap("一"), tap("二")), Phone()).execute("点", stepLimit = 1)
        assertEquals(LoopController.STOP_MAX_STEPS, once.stopReason)
    }

    @Test
    fun `a screen that stops reacting ends the loop instead of tapping forever`() = runBlocking {
        val phone = Phone(frozen = true)
        val r = loop(Script(*(1..9).map { tap("点它") }.toTypedArray()), phone).execute("点")
        assertEquals(LoopController.STATUS_FAILED, r.status)
        assertEquals(LoopController.STOP_STAGNATION, r.stopReason)
        assertTrue(phone.actions.size < 9)
    }

    @Test
    fun `no answer from the model halfway is reported, not taken for success`() = runBlocking {
        val r = loop(Script(tap("一")), Phone()).execute("做两步")
        assertEquals(LoopController.STATUS_FAILED, r.status)
        assertNull(r.answer)
    }

    // ── 中心派来的任务(EdgeExecutor)──

    private fun edge(planner: LocalPlannerService, phone: Phone) = EdgeExecutor(
        screenshotProvider = phone, plannerService = planner, groundingService = NoGrounding,
        accessibilityExecutor = phone, imageScaler = NoOpImageScaler(), uiSnapshotProvider = phone
    )

    private fun task(max: Int = 10) =
        TaskAssignPayload(task_id = "t1", goal = "改名", constraints = emptyList(), max_steps = max, require_local_agent = true)

    @Test
    fun `a task from the center is done the same way and finish does not tap once more`() {
        val phone = Phone()
        val planner = Script(tap("打开设置"), tap("保存"), step("finish", "好了"))
        val r = edge(planner, phone).handleTaskAssign(task())
        assertEquals(LocalLoopResult.STATUS_SUCCESS, r.status)
        assertEquals(2, phone.actions.size)
        assertEquals(listOf(0, 1, 2), planner.asked.map { it.second.size })
        assertTrue(planner.asked[2].third!!.contains("第2屏的按钮"))
    }

    @Test
    fun `a task from the center that cannot be done says why`() {
        val phone = Phone()
        val r = edge(Script(step("give_up", "要先登录")), phone).handleTaskAssign(task())
        assertEquals(EdgeExecutor.STATUS_ERROR, r.status)
        assertEquals("要先登录", r.error)
        assertTrue(phone.actions.isEmpty())
    }

    @Test
    fun `typing and going back need no spot on the screen`() {
        val phone = Phone()
        val r = edge(Script(step("type", "输入", "text" to "你好"), step("back"), step("finish")), phone).handleTaskAssign(task())
        assertEquals(LocalLoopResult.STATUS_SUCCESS, r.status)
        assertEquals(2, phone.actions.size)
    }
}
