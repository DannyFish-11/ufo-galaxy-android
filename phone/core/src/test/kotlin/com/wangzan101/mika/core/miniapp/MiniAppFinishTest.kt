package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.FakeModel
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.screen.vision.LocScreen
import com.wangzan101.mika.core.testing.answerReply
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/**
 * 小应用存好、写好之后，模型拿 end_not_done 来「收尾」：「任务已完成，无需结束失败。」，任务就记成没办成（真机验收 E1）。
 * 这时先提醒一次：end_not_done 是没办成；办成了就直接用文字回答。再调一次才按没办成结束。
 */
class MiniAppFinishTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    private fun call(id: String, name: String, args: String) =
        ModelReply(listOf(Part.ToolCall(id, name, args)), StopReason.ToolUse, null)

    private fun endNotDone(id: String, message: String) = call(id, "end_not_done", """{"message":"$message"}""")

    private fun add(id: String, app: String) = call(id, "miniapp_run", """{"id":"$app","action":"add","params":{"amount":32,"note":"午饭"}}""")

    private fun ledger() =
        store.create(parseManifest(LEDGER_JSON).getOrThrow(), mapOf("ui/index.html" to LEDGER_HTML.toByteArray()), AppOrigin.Own, null).id

    private fun run(vararg replies: ModelReply): Pair<FakeModel, TaskState> = runWithin(null, *replies)

    /** [maxSteps] 为 null 时用默认步数。 */
    private fun runWithin(maxSteps: Int?, vararg replies: ModelReply): Pair<FakeModel, TaskState> {
        val spec = RunSpec(RunId("r1"), "午饭花了 32 块", "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val model = FakeModel(*replies)
        val tools = toolDispatcher(LocScreen(), runSpec = spec, miniapps = port)
        val loop = if (maxSteps == null) AgentLoop(model, tools, "B") else AgentLoop(model, tools, "B", maxSteps = maxSteps)
        val end = runBlocking { loop.run(spec.goal) }
        return model to end
    }

    private fun nudged(model: FakeModel, request: Int) =
        model.requests[request].flatMap { it.parts }.filterIsInstance<Part.Text>().any { Feedback["loop.end_not_done_after_change"] in it.text }

    @Test fun endNotDoneRightAfterAWriteIsQuestionedOnceAndTheAnswerStands() {
        val app = ledger()
        val (model, end) = run(add("c1", app), endNotDone("c2", "任务已完成，无需结束失败。"), answerReply("记进账本了：午饭 32 元"))
        assertTrue("提醒了一次", nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals("记进账本了：午饭 32 元", (end as TaskState.Succeeded).answer)
    }

    @Test fun callingItAgainEndsAsNotDone() {
        val app = ledger()
        val (model, end) = run(add("c1", app), endNotDone("c2", "预算功能没有"), endNotDone("c3", "预算功能没有"))
        assertEquals(3, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun aFailedCallAfterTheWriteEndsAtOnce() {
        val app = ledger()
        val (model, end) = run(add("c1", app),
            call("c2", "miniapp_run", """{"id":"$app","action":"nope","params":{}}"""),
            endNotDone("c3", "没有这个动作"))
        assertEquals(3, model.requests.size)
        assertFalse(nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun withoutAMiniAppWriteNothingChanges() {
        val (model, end) = run(endNotDone("c1", "做不到"))
        assertEquals(1, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    // 反问用掉的正好是最后一步：收尾那一轮仍看得到提醒，用文字回答就按办成
    @Test fun questionedOnTheLastStepTheCloseoutAnswerStands() {
        val app = ledger()
        val (model, end) = runWithin(2, add("c1", app), endNotDone("c2", "任务已完成，无需结束失败。"), answerReply("记进账本了：午饭 32 元"))
        assertTrue("提醒了一次", nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals("记进账本了：午饭 32 元", (end as TaskState.Succeeded).answer)
    }

    // 收尾那一轮再调 end_not_done：当场按没办成结束，原因照旧，不再反问
    @Test fun endNotDoneAgainInTheCloseoutEndsAsNotDoneWithItsReason() {
        val app = ledger()
        val (model, end) = runWithin(2, add("c1", app), endNotDone("c2", "预算功能没有"), endNotDone("c3", "预算功能没有"))
        assertEquals(3, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
        assertTrue((end as TaskState.Failed).reason, "预算功能没有" in end.reason)
    }
}
