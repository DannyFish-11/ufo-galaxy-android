package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.core.testing.answerReply
import com.wangzan101.mika.core.testing.assertAnswered
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 被输出上限截断的回复里带的工具调用不执行。 */
class TruncatedToolCallTest {
    private val events = mutableListOf<RunEvent>()
    private val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
    private val listApps = Part.ToolCall("apps", "phone_list_apps", "{}")
    private fun loop(model: FakeModel) = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 10, sink = sink)
    private fun executed() = events.filterIsInstance<RunEvent.ToolResult>().map { it.tool }

    @Test fun truncatedCallIsNotRunAndModelRetries() = runTest {
        val model = FakeModel(
            ModelReply(listOf(listApps), StopReason.MaxTokens, null),
            ModelReply(listOf(listApps), StopReason.ToolUse, null),
            answerReply("完成"),
        )
        assertAnswered("完成", loop(model).run("看看装了哪些 App"))
        val returned = model.requests[1].flatMap { it.parts }.filterIsInstance<Part.ToolResult>().single()
        assertEquals("apps", returned.callId)
        assertTrue(returned.isError)
        assertTrue(ReplyCalls.TRUNCATED_CALL in returned.content)
        // 只有第二次完整的调用真的执行了
        assertEquals(listOf("phone_list_apps"), executed())
        assertTrue(events.filterIsInstance<RunEvent.State>().any { it.name == ReplyCalls.TRUNCATED_CALL })
    }

    @Test fun repeatedTruncationEndsTheRun() = runTest {
        val cut = ModelReply(listOf(listApps), StopReason.MaxTokens, null)
        val model = FakeModel(cut, cut, cut, answerReply("不该到这里"))
        val end = loop(model).run("看看装了哪些 App")
        assertEquals(3, model.requests.size)
        assertTrue(executed().isEmpty())
        assertFalse(end.toString().contains("不该到这里"))
    }
}
