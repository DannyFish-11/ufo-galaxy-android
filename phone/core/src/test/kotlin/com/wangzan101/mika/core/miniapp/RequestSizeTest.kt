package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.ContextBuilder
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.screen.vision.LocScreen
import com.wangzan101.mika.core.testing.answerReply
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/**
 * 设计稿 §17：没有小应用、以及有 30 个小应用时，同一个与小应用无关的任务的请求大小差别不超过入口说明加 600 token。
 * 走真的请求拼装（AgentLoop 开局交给模型的系统提示、消息、工具定义），只是模型换成记下请求的假模型。
 */
class RequestSizeTest {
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

    /** 记下开局那一次请求的假模型。 */
    private class Recorder : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
        var tokens = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            if (tokens == 0) tokens = TokenEstimate.of(system) + TokenEstimate.of(messages) +
                tools.sumOf { TokenEstimate.of(it.name) + TokenEstimate.of(it.description) + TokenEstimate.of(it.parametersJsonSchema) }
            return answerReply("好了")
        }
    }

    private val task = "定个 9 点的闹钟"

    /** 用户在场的任务开局一次请求的大小；[withMiniApps] 时装上小应用工具、给开局索引（和 App 里 MiniApps.index 同一个 ContextBuilder.miniAppIndex）。 */
    private fun requestTokens(withMiniApps: Boolean): Int = runBlocking {
        val spec = RunSpec(RunId("r1"), task, "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val d = if (withMiniApps) toolDispatcher(LocScreen(), runSpec = spec, miniapps = port) else toolDispatcher(LocScreen(), runSpec = spec)
        val index = if (withMiniApps) ContextBuilder.miniAppIndex(port.list(), task, store.clock()) else null
        val model = Recorder()
        AgentLoop(model, d, "B", miniapps = index).run(task)
        model.tokens
    }

    private val samples = listOf(
        MiniAppSamples.LEDGER_JSON to MiniAppSamples.LEDGER_HTML,
        MiniAppSamples.PRICE_WATCH_JSON to MiniAppSamples.PRICE_WATCH_HTML,
        MiniAppSamples.PARCEL_JSON to MiniAppSamples.PARCEL_HTML,
    )

    /** 三个样板轮流装 [n] 个，名字各不相同。 */
    private fun install(n: Int) = repeat(n) { i ->
        val (json, html) = samples[i % samples.size]
        val m = parseManifest(json).getOrThrow().let { it.copy(name = "${it.name} ${i + 1}") }
        store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null)
    }

    @Test fun thirtyAppsCostAtMostTheEntryNotePlus600() {
        val off = requestTokens(withMiniApps = false)
        val none = requestTokens(withMiniApps = true)
        install(30)
        assertEquals(30, store.list().size)
        val thirty = requestTokens(withMiniApps = true)
        // 入口：开着小应用、一个都没有时比不开多出来的。量下来约 210 =
        // 名字 miniapp_open 3 + 短说明 prompts/entries/miniapp_open.md 60 + 参数（id、file 和共用的 reason）107 + 能力分组那一行 40；
        // 参数和分组行是每个入口工具都付的结构开销，「几十 token」说的是短说明
        val entry = none - off
        println("request tokens: off=$off, 0 apps=$none (entry $entry), 30 apps=$thirty (index ${thirty - none})")
        assertTrue("entry $entry", entry in 1..ENTRY_CEILING)
        assertTrue("30 apps add ${thirty - none} over 0 apps", thirty - none <= MiniAppIndex.BUDGET_TOKENS)
        assertTrue("30 apps vs off: ${thirty - off}", thirty - off <= ENTRY_CEILING + MiniAppIndex.BUDGET_TOKENS)
    }

    /** 入口工具的短说明就是设计稿 §10.1 的「入口说明（几十 token）」，和手机、网页、沙箱入口同一个量级。 */
    @Test fun entryNoteStaysInTheTensOfTokens() {
        val note = TokenEstimate.of(Prompts.entry("miniapp_open"))
        assertTrue("entry note $note", note in 1..ENTRY_NOTE_CEILING)
    }

    private companion object {
        /** 入口工具整体（名字、短说明、参数、分组行）的上限：量得约 210，留一点余量；短说明退回全文（多约 180）就会超。 */
        const val ENTRY_CEILING = 250
        const val ENTRY_NOTE_CEILING = 100
    }
}
