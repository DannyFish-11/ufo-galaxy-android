package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.cap.sandbox.CommandResult
import com.wangzan101.mika.core.cap.sandbox.FakeSandbox
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSink
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.mika.core.assembly.toolDispatcher

private var n = 0
private fun call(name: String, args: JsonObject) = Part.ToolCall("s${++n}", name, args.toString())
private fun tools(c: Part.ToolCall) = ModelReply(listOf(c), StopReason.ToolUse, null)
private fun cmd(command: String) = tools(call("run_command", buildJsonObject { put("command", command) }))
private fun finish() = com.wangzan101.mika.core.testing.answerReply("算好了")
private fun toolResults(m: FakeModel): List<JsonObject> = m.requests.last().filter { it.role == Role.Tool }
    .flatMap { it.parts.filterIsInstance<Part.ToolResult>() }.map { Json.parseToJsonElement(it.content).jsonObject }

class AgentLoopSandboxTest {
    private val sb = FakeSandbox()
    private fun loop(model: FakeModel, gate: suspend ((TaskState?) -> Unit) -> Unit = {}) =
        AgentLoop(model, toolDispatcher(FakeScreen(), sandbox = sb), "BASE", gate = gate)

    @Test fun sandboxToolsSkipGate() = runTest {
        var gated = 0
        sb.next = { CommandResult(1, false, false, 10, "err", 0, false) }
        // 六条不同的失败命令:屏幕的失败熔断(连续 5 次失败)不算它们
        val m = FakeModel(*(1..6).map { cmd("false $it") }.toTypedArray(),
            tools(call("write_file", buildJsonObject { put("path", "a.txt"); put("content", "1") })), finish())
        val r = loop(m) { gated++ }.run("算一下")
        assertTrue(r.toString(), r is TaskState.Succeeded)
        assertEquals(0, gated)
        assertEquals(6, sb.runs.size)
        assertTrue(toolResults(m).none { it.containsKey("guard") })
    }

    @Test fun fiveIdenticalFailuresStop() = runTest {
        sb.next = { CommandResult(2, false, false, 10, "No such file", 0, false) }
        val m = FakeModel(cmd("python3 x.py"), repeatLast = true)
        val r = loop(m).run("跑脚本")
        assertTrue(r.toString(), r is TaskState.Failed)
        r as TaskState.Failed
        assertTrue(r.reason, r.reason.startsWith("已安全停止(sandbox_loop)"))
        assertEquals(FailKind.Guard, r.kind)
        assertEquals(5, sb.runs.size)
        val results = toolResults(m)
        assertTrue(results[1].containsKey("guard").not())
        val guard = results[2]["guard"]!!.jsonArray.single().jsonObject
        assertEquals("sandbox_loop", guard["code"]!!.jsonPrimitive.content)
        assertEquals("warn", guard["severity"]!!.jsonPrimitive.content)
    }

    @Test fun budgetExhausted() = runTest {
        sb.next = { CommandResult(0, false, false, 20 * 60_000L, "ok", 0, false) }
        val m = FakeModel(cmd("a"), cmd("b"), cmd("c"), finish())
        val r = loop(m).run("长任务")
        assertTrue(r is TaskState.Succeeded)
        assertEquals(2, sb.runs.size)
        val last = toolResults(m).last()
        assertEquals("sandbox_budget_exhausted", last["error"]!!.jsonPrimitive.content)
    }

    @Test fun timeoutCappedToRemainingBudget() = runTest {
        sb.next = { CommandResult(0, false, false, 25 * 60_000L, "ok", 0, false) }
        val m = FakeModel(cmd("a"), tools(call("run_command", buildJsonObject { put("command", "b"); put("timeoutSec", 600) })), cmd("c"), finish())
        loop(m).run("长任务")
        assertEquals(60_000L, sb.runs[0].timeoutMs)
        // 用了 25 分钟,只剩 5 分钟
        assertEquals(300_000L, sb.runs[1].timeoutMs)
        // 50 分钟后不再运行
        assertEquals(2, sb.runs.size)
    }

    // 命令跑成功（退出码 0）只说明命令跑完了，不说明改动落定了（curl、ls 也是 0）：之后老实说没办成的 end_not_done 当场结束、原因照旧，不被反问
    @Test fun endNotDoneAfterASuccessfulCommandEndsAtOnce() = runTest {
        sb.next = { CommandResult(0, false, false, 10, "<html>404</html>", 0, false) }
        val m = FakeModel(cmd("curl -s https://example.com/price"),
            tools(call("end_not_done", buildJsonObject { put("message", "页面打不开，读不到价格") })))
        val r = loop(m).run("看看现价")
        assertTrue(r.toString(), r is TaskState.Failed)
        assertTrue((r as TaskState.Failed).reason, "页面打不开，读不到价格" in r.reason)
        assertEquals(2, m.requests.size)
    }

    // #1125:采集结果重复,但中间的命令一直在取得新结果:不能按连续无新数据提前收尾
    @Test fun commandsMakingProgressKeepRepeatedCollectionFromClosingOut() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        sb.next = { CommandResult(0, false, false, 10, "测试 ${sb.runs.size} 通过", 0, false) }
        val m = FakeModel(
            tools(call("phone_observe", buildJsonObject { })),
            tools(call("phone_observe", buildJsonObject { })),
            cmd("python3 audit.py --test 1"),
            tools(call("phone_observe", buildJsonObject { })),
            cmd("python3 audit.py --test 2"),
            tools(call("phone_observe", buildJsonObject { })),
            finish(),
        )
        val end = AgentLoop(m, toolDispatcher(FakeScreen(), sandbox = sb), "BASE", sink = sink).run("做审计")
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals(2, sb.runs.size)
        assertTrue(events.none { it is RunEvent.State && it.name == "no_new_data" })
    }
}
