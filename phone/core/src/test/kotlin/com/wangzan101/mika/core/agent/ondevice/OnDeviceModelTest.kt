package com.wangzan101.mika.core.agent.ondevice

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.RetryPolicy
import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.learn.replay.Notes
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手机自己的模型接在同一个循环和前台上:换掉的只有「回答从哪来」,别的都是真的。 */
class OnDeviceModelTest {
    /** 替 llama-server:按 [answer] 答,记下问了什么。 */
    private class Server(override val contextTokens: Int = 4096, val answer: (String) -> String) : OnDeviceServer {
        val asked = mutableListOf<List<OnDeviceServer.Ask>>()
        val schemas = mutableListOf<JsonObject>()
        val prompts get() = asked.map { it.last().text }
        override suspend fun ask(messages: List<OnDeviceServer.Ask>, schema: JsonObject, maxTokens: Int, temperature: Double): String {
            asked += messages
            schemas += schema
            return answer(messages.last().text)
        }
    }

    private fun step(type: String, intent: String, parameters: String = "{}") =
        """{"action_type":"$type","intent":"$intent","parameters":$parameters}"""

    /** 清单里叫 [name] 的那个元素的编号。 */
    private fun number(prompt: String, name: String) = Regex("""\[(\d+)] \S* "$name"""").find(prompt)!!.groupValues[1]

    private class Down(val error: ModelError) : ChatModel {
        var calls = 0
        override val name = "cloud"
        override val capabilities = Capabilities(toolCalls = true, vision = true, contextTokens = 128_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply { calls++; throw error }
    }

    /** 装着备忘录的手机。 */
    private fun phone(screen: ScreenPort): ScreenPort = object : ScreenPort by screen {
        override suspend fun listApps() = listOf("com.notes" to "备忘录")
    }

    private val notesPlan: (String) -> String = { p ->
        when {
            "No app is open yet" in p -> step("open_app", "打开备忘录", """{"package":"com.notes"}""")
            "\"新笔记\"" !in p -> step("tap", "新建", """{"element":"${number(p, "新建")}"}""")
            "type_text" !in p -> step("type", "正文", """{"text":"买牛奶","submit":"false"}""")
            else -> step("finish", "写好了")
        }
    }

    @Test fun doesAWholeTaskThroughTheSharedLoop() = runTest {
        val screen = Notes.screen()
        val server = Server(answer = notesPlan)
        val result = AgentLoop(OnDeviceModel(server), toolDispatcher(phone(screen)), "BASE").run("在备忘录里记一条:买牛奶")
        assertTrue("$result", result is TaskState.Succeeded)
        assertEquals("写好了", (result as TaskState.Succeeded).answer)
        assertEquals(listOf("新建"), screen.taps)
        assertEquals(listOf("买牛奶"), screen.typed)
        // 列 App、读屏由代码定,只有四个决定问了模型
        assertEquals(4, server.asked.size)
        assertTrue(server.asked.all { m -> m.sumOf { OnDeviceModel.tokens(it.text) } < server.contextTokens })
    }

    @Test fun takesOverMidTaskOnlyWhenTheOtherModelCannotBeReached() = runTest {
        val screen = Notes.screen()
        val cloud = Down(ModelError.Network())
        val ok = AgentLoop(cloud, toolDispatcher(phone(screen)), "BASE", modelFallbacks = listOf(OnDeviceModel(Server(answer = notesPlan)))).run("在备忘录里记一条:买牛奶")
        assertTrue("$ok", ok is TaskState.Succeeded)
        assertEquals(listOf("买牛奶"), screen.typed)
        // 断网:重试一次就换,后面的步不再每步都去碰一次
        assertEquals(2, cloud.calls)

        val local = Server(answer = notesPlan)
        val bad = AgentLoop(Down(ModelError.Auth()), toolDispatcher(phone(Notes.screen())), "BASE", modelFallbacks = listOf(OnDeviceModel(local))).run("在备忘录里记一条:买牛奶")
        assertFalse("$bad", bad is TaskState.Succeeded)
        assertTrue(local.asked.isEmpty())
    }

    @Test fun stopsInsteadOfRepeatingATapThatDoesNothing() = runTest {
        val screen = Notes.screen().apply { links.clear() }
        val server = Server(answer = { p ->
            if ("No app is open yet" in p) step("open_app", "打开", """{"package":"com.notes"}""")
            else step("tap", "新建", """{"element":"${number(p, "新建")}"}""")
        })
        val result = AgentLoop(OnDeviceModel(server), toolDispatcher(phone(screen)), "BASE").run("在备忘录里新建一条")
        assertFalse("$result", result is TaskState.Succeeded)
        assertEquals(3, screen.taps.size)
    }

    @Test fun onlyOffersWhatIsReallyThere() = runTest {
        val server = Server(answer = notesPlan)
        AgentLoop(OnDeviceModel(server), toolDispatcher(phone(Notes.screen())), "BASE").run("在备忘录里记一条:买牛奶")
        // 还没打开 App:只能打开装了的 App;进了 App:编号只到列出来的个数
        assertTrue("com.notes" in server.schemas[0].toString() && "tap" !in server.schemas[0].toString())
        val listed = Regex("""(?m)^\[\d+]""").findAll(server.prompts[1]).count()
        assertTrue("\"$listed\"" in server.schemas[1].toString() && "\"${listed + 1}\"" !in server.schemas[1].toString())
    }

    private val deskTools = listOf(DeskTools.DISPATCH, DeskTools.ANSWER).map { ToolSpec(it, "", "{}") }
    private fun said(text: String) = Message(Role.User, listOf(Part.Text(text)), Author.User)

    @Test fun deskChatsOrStartsATaskWithTheOwnersWords() = runTest {
        val chat = OnDeviceModel(Server(answer = { """{"kind":"reply","text":"在呢","goal":""}""" })).complete("", listOf(said("在吗")), deskTools)
        assertEquals(listOf<Part>(Part.Text("在呢")), chat.parts)

        val act = OnDeviceModel(Server(answer = { """{"kind":"act","text":"这就去","goal":"在备忘录里记一条:买牛奶"}""" }))
            .complete("", listOf(said("要买牛奶"), Message(Role.Assistant, listOf(Part.Text("好")), Author.Mika), said("那帮我记一下")), deskTools)
        val call = act.parts.filterIsInstance<Part.ToolCall>().single()
        assertEquals(DeskTools.DISPATCH, call.name)
        val args = Json.parseToJsonElement(call.argsJson) as JsonObject
        assertEquals("那帮我记一下", args.text("words"))
        assertEquals("在备忘录里记一条:买牛奶", args.text("note"))
    }

    @Test fun deskPassesTheAnswerOnToTheOneTaskThatWaits() = runTest {
        val server = Server(answer = { error("not asked") })
        val board = Message(Role.User, listOf(Part.Text("- task_id t7 · 记笔记 · needs_you · waiting on the user for: 写什么?")), Author.Mika, uncached = true)
        val call = OnDeviceModel(server).complete("", listOf(said("帮我记笔记"), said("买牛奶"), board), deskTools).parts.filterIsInstance<Part.ToolCall>().single()
        assertEquals(DeskTools.ANSWER, call.name)
        assertTrue("t7" in call.argsJson && "买牛奶" in call.argsJson)
    }

    @Test fun refusesSideJobsAndLeavesTheOriginalErrorInPlace() = runTest {
        val local = OnDeviceModel(Server(answer = { error("not asked") }))
        val e = runCatching { RetryingChatModel(listOf(Down(ModelError.Network()), local), RetryPolicy.NONE).complete("", listOf(said("起个标题")), emptyList()) }.exceptionOrNull()
        assertTrue("$e", e is ModelError.Network)
    }

    @Test fun talksToLlamaServerWithSchemaImageAndKey() = runTest {
        val web = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"{\"a\":1}"}}]}"""))
            enqueue(MockResponse().setResponseCode(503).setBody("loading"))
            start()
        }
        val server = LlamaServer(OkHttpClient(), 4096) { LlamaServer.Endpoint(web.url("/").toString().trimEnd('/'), "k1") }
        val schema = JsonObject(emptyMap())
        assertEquals("""{"a":1}""", server.ask(listOf(OnDeviceServer.Ask("user", "看", "QUJD")), schema, 10, 0.0))
        val sent = web.takeRequest()
        assertEquals("/v1/chat/completions", sent.path)
        assertEquals("Bearer k1", sent.getHeader("Authorization"))
        val body = sent.body.readUtf8()
        assertTrue("data:image/jpeg;base64,QUJD" in body && "json_schema" in body)
        val e = runCatching { server.ask(listOf(OnDeviceServer.Ask("user", "x")), schema, 10, 0.0) }.exceptionOrNull()
        assertEquals(503, (e as ModelError.Server).status)
        web.shutdown()
    }
}
