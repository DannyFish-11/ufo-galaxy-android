package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.eval.RunFacts
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.run.Interaction
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunInbox
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.core.screen.observation.InputHints
import com.wangzan101.mika.core.screen.observation.ObsKind
import com.wangzan101.mika.core.screen.observation.Observation
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.HandBack
import com.wangzan101.mika.core.tool.HandBackOutcome
import com.wangzan101.mika.core.safety.verify.Verifier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.mika.core.assembly.toolDispatcher

private var seq = 0
private fun call(name: String, args: String = "{}") = Part.ToolCall("t${++seq}", name, args)
private fun tools(vararg calls: Part.ToolCall) = ModelReply(calls.toList(), StopReason.ToolUse, null)
private fun text(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
private const val ANSWER = "付好了"
private fun finish() = com.wangzan101.mika.core.testing.answerReply("付好了")
private const val FAIL = """{"checks": [{"criterion": "已付款", "status": "unmet", "quote": null}], "verdict": "fail", "reason": "接管被跳过,没有付款"}"""

@OptIn(ExperimentalCoroutinesApi::class)
class AgentLoopTakeoverTest {
    private class ListSink : RunSink {
        val events = mutableListOf<RunEvent>()
        override fun event(e: RunEvent) { events += e }
    }

    private fun takeover(args: String = """{"reason":"login","message":"请登录"}""") = call("hand_to_user", args)

    /** 跑到等待接管,交回 [back],返回结束状态和交回后的那次模型请求里的最后一条消息。 */
    private suspend fun TestScope.handBack(
        back: HandBack, main: FakeModel = FakeModel(tools(takeover()), finish()),
        verifier: Verifier? = null, sink: RunSink = RunSink.NONE,
    ): Pair<TaskState, AgentLoop> {
        val l = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE", sink = sink, verifier = verifier)
        val run = async { l.run("t") }
        advanceUntilIdle()
        assertTrue(l.state.value.toString(), l.state.value is TaskState.WaitingTakeover)
        l.resumeAfterTakeover(back)
        return run.await() to l
    }

    private fun FakeModel.takeoverResult(): JsonObject {
        val r = requests[1].withoutRuntime().last()
        assertEquals(Role.Tool, r.role)
        return Json.parseToJsonElement(r.parts.filterIsInstance<Part.ToolResult>().single().content).jsonObject
    }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun paymentFieldsCarriedToState() = runTest {
        val main = FakeModel(tools(takeover("""{"reason":"payment","message":"请付款","item":"咖啡豆 500g ×1","amount":"¥89.00","address":"上海市某路 1 号"}""")), finish())
        val l = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE")
        val run = async { l.run("t") }
        advanceUntilIdle()
        assertEquals(TaskState.WaitingTakeover("payment", "请付款", item = "咖啡豆 500g ×1", amount = "¥89.00", address = "上海市某路 1 号"), l.state.value)
        l.resumeAfterTakeover(HandBack(HandBackOutcome.complete))
        run.await()
    }

    @Test fun replyRecordedOnceOnNormalHandBack() = runTest {
        val sink = ListSink()
        handBack(HandBack(HandBackOutcome.complete), sink = sink)
        assertEquals(1, sink.events.count { it is RunEvent.ModelReply && it.tool == "hand_to_user" })
    }

    @Test fun completeResultHasNoteAndCounts() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val sink = ListSink()
        val (end, _) = handBack(HandBack(HandBackOutcome.complete, durationMs = 4200, inputCount = 3, stoppedAt = "订单详情"), main, sink = sink)
        com.wangzan101.mika.core.testing.assertAnswered(ANSWER, end)
        val r = main.takeoverResult()
        assertTrue(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("complete", r.s("outcome"))
        assertEquals("4200", r.s("durationMs")); assertEquals("3", r.s("inputCount")); assertEquals("订单详情", r.s("stoppedAt"))
        assertEquals(UserExchange.HANDBACK_NOTE, r.s("note"))
        assertNull(r["instruction"])
        val ev = sink.events.filterIsInstance<RunEvent.Takeover>().single()
        assertEquals(RunEvent.Takeover(ev.atMs, "login", "complete", 4200, 3), ev)
    }

    @Test fun skippedIsNotSuccess() = runTest {
        // 跳过后模型直接回答:付款是不可逆的事,另请核查;核查器拿到的动作清单写明接管被跳过,判不通过,回答标成未确认
        val main = FakeModel(tools(takeover("""{"reason":"payment","message":"请付款","amount":"¥89.00"}""")), finish(), finish(), finish())
        val checker = FakeModel(text(FAIL), text(FAIL), text(FAIL))
        val (end, _) = handBack(HandBack(HandBackOutcome.skipped), main, verifier = Verifier(checker, null))
        val r = main.takeoverResult()
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("skipped", r.s("outcome")); assertEquals("takeover_skipped", r.s("reason"))
        assertEquals("false", r.s("counts_as_failure")); assertEquals(UserExchange.NO_HANDBACK_NOTE, r.s("note"))
        val verifierPrompt = checker.requests.first().joinToString("\n") { m -> m.parts.filterIsInstance<Part.Text>().joinToString { it.text } }
        assertTrue(verifierPrompt, "hand_to_user(payment) 接管被跳过" in verifierPrompt)
        assertTrue(end.toString(), end is TaskState.Succeeded && !end.verified && end.unconfirmed.isNotEmpty())
    }

    @Test fun handBackWithRestoreFailureReturnsRecoverableToolError() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val message = "Could not reopen com.chat."
        val (end, _) = handBack(HandBack(HandBackOutcome.complete, appReturnFailure = message), main)

        com.wangzan101.mika.core.testing.assertAnswered(ANSWER, end)
        val result = main.takeoverResult()
        assertEquals("complete", result.s("outcome"))
        assertEquals("target_app_restore_failed", result.s("error"))
        assertEquals(message, result.s("message"))
        assertEquals("false", result.s("ok"))
        assertEquals("true", result.s("recoverable"))
        assertEquals("false", result.s("counts_as_failure"))
    }

    @Test fun waitingPastTheOldTimeoutKeepsTheSameRunAlive() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val l = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE")
        val run = async { l.run("t") }
        advanceUntilIdle()
        val waiting = l.state.value
        advanceTimeBy(16 * 60_000L)
        assertTrue(run.isActive)
        assertEquals(waiting, l.state.value)
        assertTrue(main.requests.size == 1)
        l.resumeAfterTakeover(HandBack(HandBackOutcome.complete))
        com.wangzan101.mika.core.testing.assertAnswered(ANSWER, run.await())
        assertEquals("complete", main.takeoverResult().s("outcome"))
    }

    @Test fun timeoutResultShape() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        handBack(HandBack(HandBackOutcome.timeout), main)
        val r = main.takeoverResult()
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("timeout", r.s("outcome")); assertEquals("takeover_timeout", r.s("reason"))
        assertEquals("false", r.s("counts_as_failure")); assertEquals(UserExchange.NO_HANDBACK_NOTE, r.s("note"))
        assertNull(r["durationMs"])
    }

    @Test fun userFinishedAddsVerifyOnlyRule() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        handBack(HandBack(HandBackOutcome.complete, userFinished = true), main)
        val r = main.takeoverResult()
        assertEquals("complete", r.s("outcome")); assertEquals("true", r.s("userFinished"))
        assertEquals(UserExchange.HANDBACK_NOTE, r.s("note"))
        assertEquals(UserExchange.USER_FINISHED_PROMPT, r.s("instruction"))
    }

    @Test fun takeoverResultPairsWithCall() = runTest {
        val c = takeover()
        val main = FakeModel(tools(c), finish())
        handBack(HandBack(HandBackOutcome.complete), main)
        val history = main.requests[1].withoutRuntime()
        val i = history.indexOfFirst { m -> m.parts.any { it is Part.ToolCall && it.id == c.id } }
        val result = history[i + 1].parts.filterIsInstance<Part.ToolResult>().single()
        assertEquals(c.id, result.callId)
        assertTrue(result.content, "\"outcome\":\"complete\"" in result.content)
        // 交回结果就是工具结果,后面不再另起一条用户消息
        assertEquals(i + 2, history.size)
    }

    @Test fun abortedCancelsTask() = runTest {
        val sink = ListSink()
        val (end, l) = handBack(HandBack(HandBackOutcome.aborted), sink = sink)
        // 取消了也留下这次模型回复,且记在等待接管之前
        val reply = sink.events.indexOfFirst { it is RunEvent.ModelReply && it.tool == "hand_to_user" }
        assertTrue(sink.events.toString(), reply >= 0)
        assertTrue(reply < sink.events.indexOfFirst { it is RunEvent.State && it.name == "waiting_takeover" })
        assertEquals(TaskState.Cancelled, end)
        assertEquals(TaskState.Cancelled, l.state.value)
    }

    @Test fun legacyNoteWrapperStillHandsBack() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val l = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE")
        val run = async { l.run("t") }
        advanceUntilIdle()
        l.resumeAfterTakeover(AgentLoop.USER_FINISHED_NOTE)
        run.await()
        val r = main.takeoverResult()
        assertEquals("complete", r.s("outcome")); assertEquals(UserExchange.USER_FINISHED_PROMPT, r.s("instruction"))
    }

    @Test fun unattendedRunReturnsStructuredUnavailableInsteadOfCancelling() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val sink = ListSink()
        val published = mutableListOf<Delivery.Ask>()
        val interaction = object : Interaction {
            override suspend fun publish(ask: Delivery.Ask): DeliveryState { published += ask; return DeliveryState.Delivered }
            override fun resolved(askId: String) = Unit
        }
        val spec = RunSpec(RunId("trigger-1"), "t", "thread", provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended))
        val l = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE", sink = sink, interaction = interaction)
        val end = l.run(spec, RunInbox())

        com.wangzan101.mika.core.testing.assertAnswered(ANSWER, end)
        assertTrue("unattended takeover must not publish an ask", published.isEmpty())
        assertTrue("unattended takeover must not emit waiting_takeover", sink.events.none { it is RunEvent.State && it.name == "waiting_takeover" })
        val ev = sink.events.filterIsInstance<RunEvent.Takeover>().single()
        assertEquals(RunEvent.Takeover(ev.atMs, "login", "unavailable", 0L, null), ev)
        val r = main.takeoverResult()
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("unavailable", r.s("outcome"))
        assertEquals("takeover_unavailable", r.s("error"))
        assertEquals("takeover_unavailable", r.s("reason"))
        assertEquals(UserExchange.UNATTENDED_TAKEOVER_MESSAGE, r.s("message"))
        assertEquals("false", r.s("recoverable"))
        assertEquals("false", r.s("counts_as_failure"))
        assertEquals(UserExchange.NO_HANDBACK_NOTE, r.s("note"))
    }

    @Test fun childRunReturnsStructuredUnavailableAndCanReportBlocker() = runTest {
        val blocked = call("end_not_done", """{"message":"登录需要人工接管，当前子任务无法完成","subtype":"blocked"}""")
        val main = FakeModel(tools(takeover()), tools(blocked))
        val spec = RunSpec(RunId("child-1"), "t", "thread", provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended), parent = RunId("parent-1"))
        val l = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE")
        val end = l.run(spec, RunInbox())

        assertTrue(end.toString(), end is TaskState.Failed && end.kind == FailKind.GaveUp)
        assertEquals("登录需要人工接管，当前子任务无法完成", (end as TaskState.Failed).reason)
        val r = main.takeoverResult()
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("takeover_unavailable", r.s("error"))
        assertEquals("unavailable", r.s("outcome"))
        assertEquals(UserExchange.UNATTENDED_TAKEOVER_MESSAGE, r.s("message"))
    }

    @Test fun deliveryFailureReturnsStructuredUnavailableInsteadOfCancelling() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val sink = ListSink()
        val resolved = mutableListOf<String>()
        val interaction = object : Interaction {
            override suspend fun publish(ask: Delivery.Ask) = DeliveryState.Failed
            override fun resolved(askId: String) { resolved += askId }
        }
        val dispatcher = toolDispatcher(FakeScreen())
        val spec = RunSpec(RunId("chan-1"), "t", "thread", provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable))
        val l = AgentLoop(main, dispatcher, "BASE", sink = sink, interaction = interaction)
        val end = l.run(spec, RunInbox())

        com.wangzan101.mika.core.testing.assertAnswered(ANSWER, end)
        assertEquals(1, resolved.size)
        assertTrue("delivery failure must not emit waiting_takeover", sink.events.none { it is RunEvent.State && it.name == "waiting_takeover" })
        val ev = sink.events.filterIsInstance<RunEvent.Takeover>().single()
        assertEquals("unavailable", ev.outcome)
        val probe = Observation(ObsKind.Read, "手机号\n13800138000\n已登录", inputs = InputHints(listOf("13800138000")))
        assertEquals("手机号\n13800138000\n已登录", dispatcher.evidence(fresh = false).ledger.add(probe, step = 2, atMs = 2L)?.text)
        assertEquals("手机号\n13800138000\n已登录", RunFacts.ledger(sink.events, dispatcher.index).add(probe, step = 2, atMs = 2L)?.text)
        val r = main.takeoverResult()
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("takeover_unavailable", r.s("error"))
        assertEquals(UserExchange.TAKEOVER_DELIVERY_FAILED_MESSAGE, r.s("message"))
        assertEquals("false", r.s("counts_as_failure"))
    }

    @Test fun presentRunStillWaitsAndCompletesTakeoverNormally() = runTest {
        val main = FakeModel(tools(takeover()), finish())
        val sink = ListSink()
        val published = mutableListOf<Delivery.Ask>()
        var stateDuringPublish: TaskState? = null
        val dispatcher = toolDispatcher(FakeScreen())
        lateinit var l: AgentLoop
        val interaction = object : Interaction {
            override suspend fun publish(ask: Delivery.Ask): DeliveryState {
                stateDuringPublish = l.state.value
                published += ask
                return DeliveryState.Delivered
            }
            override fun resolved(askId: String) = Unit
        }
        val spec = RunSpec(RunId("ui-1"), "t", "thread", provenance = RunProvenance(RunOrigin.Ui, Attendance.Present))
        l = AgentLoop(main, dispatcher, "BASE", sink = sink, interaction = interaction)
        val run = async { l.run(spec, RunInbox()) }
        advanceUntilIdle()
        assertEquals(1, published.size)
        assertTrue(stateDuringPublish.toString(), stateDuringPublish is TaskState.WaitingTakeover)
        assertTrue(l.state.value.toString(), l.state.value is TaskState.WaitingTakeover)
        l.resumeAfterTakeover(HandBack(HandBackOutcome.complete, durationMs = 1500, inputCount = 2))
        val end = run.await()
        com.wangzan101.mika.core.testing.assertAnswered(ANSWER, end)
        val replyIndex = sink.events.indexOfFirst { it is RunEvent.ModelReply && it.tool == "hand_to_user" }
        val waitingIndex = sink.events.indexOfFirst { it is RunEvent.State && it.name == "waiting_takeover" }
        val takeoverIndex = sink.events.indexOfFirst { it is RunEvent.Takeover && it.outcome == "complete" }
        assertTrue(sink.events.toString(), replyIndex >= 0 && replyIndex < waitingIndex && waitingIndex < takeoverIndex)
        val probe = Observation(ObsKind.Read, "手机号\n13800138000\n已登录", inputs = InputHints(listOf("13800138000")))
        assertEquals("手机号\n已登录", RunFacts.ledger(sink.events, dispatcher.index).add(probe, step = 2, atMs = 2L)?.text)
        val r = main.takeoverResult()
        assertTrue(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("complete", r.s("outcome"))
    }
}
