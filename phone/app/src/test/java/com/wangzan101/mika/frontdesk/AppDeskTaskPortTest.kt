package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ui.DeskCards
import com.wangzan101.mika.chat.ui.Exchange
import com.wangzan101.mika.chat.ui.ExchangeStatus
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.GateReason
import com.wangzan101.mika.core.agent.GoalChecklist
import com.wangzan101.mika.core.agent.RunProgress
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.DispatchOutcome
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ui.StatusCopy
import com.wangzan101.mika.task.TaskCapacity
import com.wangzan101.mika.task.TaskCenterState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AppDeskTaskPortTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    private class FakeRun(override val conversationId: String, initial: TaskState, override val key: String = "run-$conversationId") : DeskRun {
        val flow = MutableStateFlow(initial)
        override val state: StateFlow<TaskState> get() = flow
        override val activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
        val steered = mutableListOf<String>()
        val answered = mutableListOf<String>()
        var cancelled = false
        var rid: String? = null
        override val runId: String? get() = rid
        override fun steer(words: String): Boolean { steered += words; return true }
        override fun answer(words: String) { answered += words }
        override fun cancel() { cancelled = true }
    }

    private data class Start(val words: String, val conversationId: String, val brief: String?)

    private inner class Rig(
        scope: TestScope, limit: Int = 2, timeoutMs: Long = 60_000,
        carryResult: (String, String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    ) {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val starts = mutableListOf<Start>()
        val port = AppDeskTaskPort(store, runs, { runs.value }, { w, c, b -> starts += Start(w, c, b) }, { limit },
            scope.backgroundScope, { "没开始" }, { "中断了" }, timeoutMs, carryResult = carryResult,
            appLabel = { if (it == "com.chat") "聊天" else it })
    }

    @Test fun cardAndBoardFollowTheDispatchedRunEvenWhenItRegistersLater() = runTest {
        val rig = Rig(this)
        var now = 100L
        val registry = DeskRegistry(rig.store, rig.port, DeskNotifier(rig.store) {}, { null },
            clock = { now }, context = backgroundScope.coroutineContext)
        val result = registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", "查日程") })
        val id = result["task_id"]!!.jsonPrimitive.content
        val turns = listOf(Exchange("查日程", emptyList(), ExchangeStatus.Working, live = true, deskReply = "", deskTasks = listOf(id)))
        val desk = registry.desk("p")
        val background = registry.background("p")
        fun card() = DeskCards.of(turns, desk.active.value).at(0).single()
        runCurrent()
        assertTrue(card().actions.isEmpty())
        assertNull(card().line)

        val goals = GoalChecklist(listOf("查日程", "核对时间"), emptySet(), stale = false)
        val progress = RunProgress.Task("", 0, 2, null, goals)
        val run = FakeRun(id, TaskState.Running(1, "phone_launch_app", tool = "phone_launch_app", progress = progress))
        val other = FakeRun("other", TaskState.Running(1, ""))
        rig.runs.value = listOf(other, run)
        runCurrent()
        assertEquals(tr(R.string.tool_open_app), card().line)
        assertTrue(card().actions.isEmpty())
        now = 200L
        other.activities.value = listOf(RunEvent.Activity(now, 1, "act", "phone_tap", "别的任务"))
        run.activities.value = listOf(RunEvent.Activity(now, 1, "act", "phone_launch_app", "com.chat"))
        runCurrent()
        val opened = card()
        assertEquals("打开 App · 聊天", opened.actions.single().text)
        assertEquals(opened.actions.last().text, opened.line)
        assertEquals(now, opened.updatedAt)

        now = 300L
        run.flow.value = TaskState.Running(2, "phone_launch_app", progress = progress, preview = "草稿")
        runCurrent()
        assertEquals(opened, card())
        assertFalse("0/2" in background.render("到哪了？")!!)
        run.activities.value += listOf(
            RunEvent.Activity(now, 2, "observe", "phone_observe", "com.chat", title = "日程 [20,40]"),
            RunEvent.Activity(now, 2, "observe", "web_observe", "网站 example.org", title = "天气"),
            RunEvent.Activity(now, 2, "act", "mcp_private__read", mcpConnector = "日历"),
        )
        runCurrent()
        val steps = listOf("打开 App · 聊天", "看了聊天的日程", "看了example.org的天气", "已调用 日历 MCP")
        assertEquals(steps, card().actions.map { it.text })
        assertEquals(steps.last(), card().line)
        val board = background.render("到哪了？")!!
        assertTrue(board, board.endsWith(steps.joinToString(" → ")))
        assertFalse(board, "phone_" in board || "mcp_private" in board || "别的任务" in board || "草稿" in board)

        // 下一轮已经开始时收到上一轮的动作。卡片补上这一步,当前进度仍是刚开始的那件事。
        run.flow.value = TaskState.Running(3, "phone_tap", tool = "phone_tap", reason = "选明天")
        runCurrent()
        run.activities.value += RunEvent.Activity(now, 2, "act", "phone_tap", "日历")
        runCurrent()
        assertEquals("点击 · 日历", card().actions.last().text)
        assertEquals("选明天", card().line)
        assertTrue(background.render("到哪了？")!!.endsWith("已调用 日历 MCP → 点击 · 日历 → 选明天"))

        run.flow.value = TaskState.Cancelled
        runCurrent()
        assertEquals(DeskTaskPhase.Cancelled, card().state)
        assertEquals(0, run.activities.subscriptionCount.value)
    }

    @Test fun liveProgressUsesTheConnectorAndLocalizedActionsWithoutRawToolNames() = runTest {
        val port = Rig(this).port
        val running = TaskState.Running(1, "mcp_private__read", tool = "mcp_private__read")
        assertNull(port.runningLine(running))
        assertEquals(StatusCopy.callingMcp("日历"), port.runningLine(running.copy(mcpConnector = "日历", narration = "查看")))
        for (progress in listOf(RunProgress.Batch(3), RunProgress.Replay(2, 5), RunProgress.WaitingForApp("日历"))) {
            assertEquals(StatusCopy.progress(progress), port.runningLine(running.copy(progress = progress)))
        }
        assertEquals("找日程", port.runningLine(running.copy(reason = "找日程 [10,20]")))
        assertEquals("查明天", port.runningLine(running.copy(narration = "查明天", reason = "找日程")))
    }

    @Test fun confirmationUsesTheActionAndObjectInsteadOfCapabilityIds() = runTest {
        val port = Rig(this).port
        val order = ConfirmationRequest(IrrevAction.order, "咖啡店", "大杯拿铁", "¥18", "com.chat")
        assertEquals("要你同意：下单 · 在 聊天 · 对象：咖啡店 · 内容：大杯拿铁 · 金额：¥18", port.confirmationPrompt(order))
        val dial = ConfirmationRequest(IrrevAction.other, "12345", "拨号 12345（SIM 1）", null, "calls")
        val prompt = port.confirmationPrompt(dial)
        assertTrue(prompt, "拨号 12345（SIM 1）" in prompt && "calls" !in prompt)
        fun reset(op: String): String {
            val target = "app $op com.chat"
            return port.confirmationPrompt(ConfirmationRequest(IrrevAction.delete, target, "修改手机数据:$target", null, "mika:phonedata"))
        }
        assertEquals("清除「聊天」的全部数据", reset("clear_data"))
        assertEquals("卸载「聊天」", reset("uninstall"))
    }

    // 收尾后补写的交代:等写好了才从子会话里那次运行的一轮读出来;停下的取交代,没办成的取原因后面补的进度
    @Test fun closingNoteWaitsForTheNoteOfThatRun() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val closing = MutableStateFlow<Set<String>>(emptySet())
        val port = AppDeskTaskPort(store, runs, { runs.value }, { _, _, _ -> }, { 2 }, backgroundScope, { "没开始" }, { "中断了" }, closing = closing)
        val stopped = (port.dispatch("比价", "", "p") as DispatchOutcome.Started).taskId
        val failed = (port.dispatch("订票", "", "p") as DispatchOutcome.Started).taskId
        val a = FakeRun(stopped, TaskState.Running(1, "")).also { it.rid = "r1" }
        val b = FakeRun(failed, TaskState.Running(1, "")).also { it.rid = "r2" }
        runs.value = listOf(a, b)
        runCurrent()
        store.append(stopped, Turn("更早一轮", "早先的交代", "cancelled", runId = "r0"))
        store.append(stopped, Turn("比价", com.wangzan101.mika.core.agent.Conversation.CANCELLED_OUTCOME, "cancelled", runId = "r1"))
        store.append(failed, Turn("订票", "没网\n已经登录", "failed", runId = "r2"))
        closing.value = setOf(stopped)
        a.flow.value = TaskState.Cancelled
        b.flow.value = TaskState.Failed("没网", FailKind.Environment)
        runCurrent()
        val note = async { port.closingNote(stopped, TaskState.Cancelled) }
        runCurrent()
        assertFalse(note.isCompleted)
        store.updateTurn(stopped, "r1") { it.copy(outcome = "搜到了 3 家,还没比价") }
        closing.value = emptySet()
        assertEquals("搜到了 3 家,还没比价", note.await())
        assertEquals("已经登录", port.closingNote(failed, TaskState.Failed("没网", FailKind.Environment)))
        // 这次运行没写成交代:不拿更早那一轮的
        store.updateTurn(stopped, "r1") { it.copy(outcome = com.wangzan101.mika.core.agent.Conversation.CANCELLED_OUTCOME) }
        assertNull(port.closingNote(stopped, TaskState.Cancelled))
    }

    @Test fun dispatchCreatesLinkedChildAndStartsWithBrief() = runTest {
        val rig = Rig(this)
        val outcome = rig.port.dispatch("帮我订明早的票", "用户偏好靠窗", "p")
        val child = (outcome as DispatchOutcome.Started).taskId
        assertEquals("p", rig.store.deskParent(child))
        assertEquals(listOf(Start("帮我订明早的票", child, "用户偏好靠窗")), rig.starts)
        // 每件活都进一个新建的空子会话,不会落进已有任务的会话被当成插话。
        val second = rig.port.dispatch("查天气", "", "p") as DispatchOutcome.Started
        assertTrue(second.taskId != child)
        assertNull(rig.starts.last().brief)
    }

    // 前台对话里早先发过的文件随任务进子会话,说明里列出路径,后台能直接打开。
    @Test fun dispatchCarriesEarlierFilesIntoChild() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val starts = mutableListOf<Start>()
        val carried = mutableListOf<Pair<String, String>>()
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { w, c, b -> starts += Start(w, c, b) }, { 2 },
            backgroundScope, { "没开始" }, { "中断了" }, carryFiles = { p, c -> carried += p to c; listOf("/workspace/inbox/a.pdf" to 2048L) })
        val child = (port.dispatch("检查这个 PDF", "用 pdf 技能", "p") as DispatchOutcome.Started).taskId
        assertEquals(listOf("p" to child), carried)
        val brief = starts.single().brief!!
        assertTrue(brief.startsWith("用 pdf 技能\n\n$CARRIED_FILES"))
        assertTrue("/workspace/inbox/a.pdf" in brief)
    }

    // 项目里的前台会话派出的子会话(两条派单路都一样)进同一个项目,任务用项目的共享工作区;不在项目里的照旧不绑。
    @Test fun childrenJoinTheParentsProject() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val pid = java.util.UUID.randomUUID().toString()
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { _, _, _ -> }, { 4 },
            backgroundScope, { "没开始" }, { "中断了" }, projectOf = { if (it == "p") pid else null })
        val plain = (port.dispatch("查天气", "", "p") as DispatchOutcome.Started).taskId
        val withFiles = (port.dispatchWithFiles("p") { "看看这个文件" } as DispatchOutcome.Started).taskId
        val elsewhere = (port.dispatch("查天气", "", "q") as DispatchOutcome.Started).taskId
        assertEquals(pid, store.projectId(plain))
        assertEquals(pid, store.projectId(withFiles))
        assertNull(store.projectId(elsewhere))
    }

    // 前台补的说明原样交给后台,不截
    @Test fun noteIsPassedWhole() = runTest {
        val rig = Rig(this)
        val note = "说".repeat(5_000)
        rig.port.dispatch("查天气", note, "p")
        assertEquals(note, rig.starts.single().brief)
    }

    // 接着上一件的结果派单:上一件交给用户的文件放进新任务,另起一段列出来
    @Test fun resultFilesOfTheEarlierTaskAreCarriedIntoTheNewOne() = runTest {
        val carried = mutableListOf<Pair<String, String>>()
        val rig = Rig(this, carryResult = { source, child -> carried += source to child; listOf("/workspace/inbox/对比.md" to 8_400L) })
        val out = rig.port.dispatch("挑一趟最便宜的", "", "p", resultOf = "t1") as DispatchOutcome.Started
        assertEquals(listOf("t1" to out.taskId), carried)
        val brief = rig.starts.single().brief!!
        assertTrue(brief, brief.startsWith(CARRIED_RESULT_FILES))
        assertTrue(brief, "/workspace/inbox/对比.md" in brief)
    }

    @Test fun queuedWhenParallelLimitReached() = runTest {
        val rig = Rig(this, limit = 1)
        rig.runs.value = listOf(FakeRun("other", TaskState.Running(1, "在做")))
        val outcome = rig.port.dispatch("查天气", "", "p")
        assertEquals(DispatchOutcome.Queued((outcome as DispatchOutcome.Queued).taskId, 1), outcome)
        assertEquals(1, rig.port.queuePosition(outcome.taskId))
    }

    // 刚派出、服务还没登记的也占着位置,接连派两件不会都当成开始了。
    // 上限是任务总数(不是手机座位数):已有一个在跑时,第二件照样预判为开始。
    @Test fun startedWhileUnderTaskTotal() = runTest {
        val rig = Rig(this, limit = com.wangzan101.mika.task.TaskCapacity.TOTAL)
        rig.runs.value = listOf(FakeRun("other", TaskState.Running(1, "在做")))
        assertTrue(rig.port.dispatch("查天气", "", "p") is DispatchOutcome.Started)
    }

    @Test fun unregisteredDispatchCountsTowardLimit() = runTest {
        val rig = Rig(this, limit = 1)
        assertTrue(rig.port.dispatch("查天气", "", "p") is DispatchOutcome.Started)
        assertEquals(1, (rig.port.dispatch("订票", "", "p") as DispatchOutcome.Queued).position)
    }

    // 进程刚启动、任务服务还没登记过任务时,预判用的就是登记处的任务总数上限:接连派两件都预判为开始。
    @Test fun freshStateLimitIsTheTaskTotal() = runTest {
        val rig = Rig(this, limit = TaskCenterState(lowRam = false).parallelLimit.value.max)
        val first = rig.port.dispatch("查天气", "", "p")
        val second = rig.port.dispatch("订票", "", "p")
        assertTrue("第一件:$first", first is DispatchOutcome.Started)
        assertTrue("第二件:$second", second is DispatchOutcome.Started)
    }

    // 上限就是登记处用的那个数(低内存设备更紧):派满之前都预判为开始,再派一件排第一。
    @Test fun freshStateLimitFollowsDeviceMemory() = runTest {
        for (lowRam in listOf(false, true)) {
            val rig = Rig(this, limit = TaskCenterState(lowRam).parallelLimit.value.max)
            repeat(TaskCapacity.max(lowRam)) {
                val outcome = rig.port.dispatch("查天气", "", "p")
                assertTrue("lowRam=$lowRam 第 ${it + 1} 件:$outcome", outcome is DispatchOutcome.Started)
            }
            val extra = rig.port.dispatch("订票", "", "p")
            assertEquals("lowRam=$lowRam:$extra", 1, (extra as? DispatchOutcome.Queued)?.position)
        }
    }

    @Test fun stateFollowsRegisteredRunUntilTerminal() = runTest {
        val rig = Rig(this)
        val child = (rig.port.dispatch("查天气", "", "p") as DispatchOutcome.Started).taskId
        val state = rig.port.state(child)!!
        assertEquals(TaskState.Idle, state.value)
        val run = FakeRun(child, TaskState.Running(1, "打开天气"))
        rig.runs.value = listOf(run)
        runCurrent()
        assertEquals(TaskState.Running(1, "打开天气"), state.value)

        run.flow.value = TaskState.WaitingInput("哪个城市?")
        assertTrue(rig.port.answer(child, "上海"))
        assertEquals(listOf("上海"), run.answered)
        assertFalse(rig.port.steer(child, "顺便看明天"))

        run.flow.value = TaskState.Running(2, "查上海")
        runCurrent()
        assertTrue(rig.port.steer(child, "顺便看明天"))
        assertTrue(rig.port.cancel(child))
        assertTrue(run.cancelled)

        run.flow.value = TaskState.Succeeded("晴")
        runCurrent()
        assertEquals(TaskState.Succeeded("晴"), state.value)
        rig.runs.value = emptyList()
        assertFalse(rig.port.cancel(child))
    }

    @Test fun queuePositionFollowsServiceQueue() = runTest {
        val rig = Rig(this, limit = 1)
        val child = (rig.port.dispatch("查天气", "", "p") as DispatchOutcome.Started).taskId
        val queued = TaskState.Held(GateReason.queued("排队"))
        rig.runs.value = listOf(FakeRun("a", TaskState.Running(1, "x")), FakeRun("b", queued), FakeRun(child, queued))
        assertEquals(2, rig.port.queuePosition(child))
        assertNull(rig.port.queuePosition("a"))
    }

    @Test fun neverRegisteredBecomesFailed() = runTest {
        val rig = Rig(this, timeoutMs = 1_000)
        val child = (rig.port.dispatch("查天气", "", "p") as DispatchOutcome.Started).taskId
        val state = rig.port.state(child)!!
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(TaskState.Failed("没开始", FailKind.Environment), state.value)
    }

    @Test fun startFailureReportsFailedAndLeavesNoChild() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { _, _, _ -> error("blocked") }, { 2 },
            backgroundScope, { "没开始" }, { "中断了" })
        assertEquals(DispatchOutcome.Failed("blocked"), port.dispatch("查天气", "", "p"))
    }

    // 重开会话时接回:不认识的编号为 null;挂在前台会话下、任务已不在的按子会话记下的结局给终态。
    @Test fun restoredChildUsesRecordedOutcome() = runTest {
        val rig = Rig(this)
        assertNull(rig.port.state("stranger"))
        rig.store.append("c1", Turn("查天气", "晴", "succeeded"))
        rig.store.setDeskParent("c1", "p")
        assertEquals(TaskState.Succeeded("晴"), rig.port.state("c1")!!.value)
        rig.store.append("c2", Turn("订票", "", "cancelled"))
        rig.store.setDeskParent("c2", "p")
        assertEquals(TaskState.Cancelled, rig.port.state("c2")!!.value)
    }

    // 进程中途没了的子会话:任务不在、也没记下结局,直接给中断的终态,不等登记、不会过一分钟后报「没开始」。
    @Test fun adoptedChildWithoutRunOrRecordIsInterruptedAtOnce() = runTest {
        val rig = Rig(this, timeoutMs = 1_000)
        rig.store.setDeskParent("c3", "p")
        val state = rig.port.state("c3")!!
        assertEquals(TaskState.Failed("中断了", FailKind.Interrupted), state.value)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(TaskState.Failed("中断了", FailKind.Interrupted), state.value)
    }

    // 接回的子会话不算「刚派出还没登记」的占位:上限 1 时也照样能开始新的。
    @Test fun adoptedChildDoesNotHoldASlot() = runTest {
        val rig = Rig(this, limit = 1)
        rig.store.setDeskParent("c3", "p")
        rig.port.state("c3")
        assertTrue(rig.port.dispatch("查天气", "", "p") is DispatchOutcome.Started)
    }

    // 接回时任务还在服务里:只按服务里那份计数,不再当成没登记的多算一次。
    // 端口只认它跟着的那次运行:子会话里收尾后再开的另一件(另一个运行)不算它在跟。
    @Test fun followedTaskOfIsBoundToTheRunItMirrors() = runTest {
        val rig = Rig(this)
        val child = (rig.port.dispatch("查天气", "", "p") as DispatchOutcome.Started).taskId
        assertNull(rig.port.followedTaskOf("k1"))
        val first = FakeRun(child, TaskState.Running(1, "打开天气"), key = "k1")
        rig.runs.value = listOf(first)
        runCurrent()
        assertEquals(child, rig.port.followedTaskOf("k1"))

        first.flow.value = TaskState.Succeeded("晴")
        runCurrent()
        rig.runs.value = listOf(FakeRun(child, TaskState.Running(1, "再查一次"), key = "k2"))
        runCurrent()
        assertNull(rig.port.followedTaskOf("k2"))
        assertNull(rig.port.followedTaskOf("nope"))
    }

    // 接回的:任务还在跑的跟着那次运行;已经收尾的不跟任何运行。
    @Test fun adoptedChildIsBoundOnlyWhileItsRunIsLive() = runTest {
        val rig = Rig(this)
        rig.runs.value = listOf(FakeRun("c5", TaskState.Running(1, "在做"), key = "k5"))
        rig.store.setDeskParent("c5", "p")
        rig.store.setDeskParent("c6", "p")
        rig.store.append("c6", Turn("查天气", "晴", "succeeded"))
        rig.port.state("c5")
        rig.port.state("c6")
        runCurrent()
        assertEquals("c5", rig.port.followedTaskOf("k5"))
        assertNull(rig.port.followedTaskOf("run-c6"))
    }

    @Test fun adoptedLiveChildIsCountedOnce() = runTest {
        val rig = Rig(this, limit = 2)
        rig.runs.value = listOf(FakeRun("c4", TaskState.Running(1, "在做")))
        rig.store.setDeskParent("c4", "p")
        assertEquals(TaskState.Running(1, "在做"), rig.port.state("c4")!!.value)
        assertTrue(rig.port.dispatch("查天气", "", "p") is DispatchOutcome.Started)
    }
    // 带文件派:先开好挂在前台会话下的子会话,文件放好后才开始,交给服务的是放好后给出的原话,没有说明
    @Test fun dispatchWithFilesOpensTheChildFirstAndStartsAfterPrepare() = runTest {
        val rig = Rig(this)
        var prepared: String? = null
        val outcome = rig.port.dispatchWithFiles("p") { child ->
            prepared = child
            assertEquals("p", rig.store.deskParent(child))
            assertTrue(rig.starts.isEmpty())
            "看合同\n附件:/workspace/inbox/a.pdf(1 B)"
        }
        val child = (outcome as DispatchOutcome.Started).taskId
        assertEquals(prepared, child)
        assertEquals(listOf(Start("看合同\n附件:/workspace/inbox/a.pdf(1 B)", child, null)), rig.starts)
        // 它和别的派单一样占并行位置
        assertTrue(rig.port.dispatch("查天气", "", "p") is DispatchOutcome.Started)
        assertTrue(rig.port.dispatch("订票", "", "p") is DispatchOutcome.Queued)
    }

    // 文件没放进去(或出错):不交给服务,子会话删掉
    @Test fun dispatchWithFilesThatFailToPrepareLeaveNoChild() = runTest {
        val rig = Rig(this)
        var child: String? = null
        val outcome = rig.port.dispatchWithFiles("p") { child = it; null }
        assertTrue(outcome is DispatchOutcome.Failed)
        assertTrue(rig.starts.isEmpty())
        assertNull(rig.store.deskParent(child!!))
        val thrown = rig.port.dispatchWithFiles("p") { error("disk full") }
        assertEquals(DispatchOutcome.Failed("disk full"), thrown)
        assertTrue(rig.starts.isEmpty())
    }
}
