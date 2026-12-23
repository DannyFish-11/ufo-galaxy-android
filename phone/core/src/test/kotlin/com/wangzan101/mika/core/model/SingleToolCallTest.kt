package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/**
 * 调用方声明每轮只执行一个工具调用时,三种协议都请求关掉并行调用;没声明、没带工具时不发;
 * 服务端 400 点名不认这个字段时去掉重发,这个模型之后都不带。
 */
class SingleToolCallTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private val caps = Capabilities(true, false, 128000, false)
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
    private val tools = listOf(ToolSpec("phone_tap", "d", """{"type":"object"}"""))
    private fun base() = server.url("/v1").toString().trimEnd('/')
    private fun sent(): JsonObject = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun rejected(field: String) =
        MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unrecognized request argument: $field","param":"$field"}}""")

    private suspend fun <T> single(block: suspend () -> T): T = withContext(SingleToolCall()) { block() }

    @Test fun openAiCompatSendsParallelFalseAndDropsItWhenRejected() = runTest {
        val m = OpenAiCompatModel(base(), "sk", "m", caps, OkHttpClient())
        val okBody = """{"choices":[{"message":{"content":"a"}}]}"""

        server.enqueue(json(okBody))
        m.complete("s", user, tools)
        assertFalse(sent().containsKey("parallel_tool_calls"))
        server.enqueue(json(okBody))
        single { m.complete("s", user, emptyList()) }
        assertFalse(sent().containsKey("parallel_tool_calls"))

        server.enqueue(rejected("parallel_tool_calls"))
        server.enqueue(json(okBody))
        server.enqueue(json(okBody))
        single { m.complete("s", user, tools) }
        single { m.complete("s", user, tools) }
        assertEquals("false", sent()["parallel_tool_calls"]!!.jsonPrimitive.content)
        assertFalse(sent().containsKey("parallel_tool_calls"))
        assertFalse(sent().containsKey("parallel_tool_calls"))
    }

    @Test fun anthropicSendsDisableParallelAndDropsItWhenRejected() = runTest {
        val m = AnthropicModel(server.url("/").toString().trimEnd('/'), "sk-ant", "claude-x", caps, OkHttpClient())
        val okBody = """{"content":[{"type":"text","text":"a"}],"stop_reason":"end_turn"}"""

        server.enqueue(json(okBody))
        m.complete("s", user, tools)
        assertFalse(sent().containsKey("tool_choice"))

        server.enqueue(rejected("tool_choice.disable_parallel_tool_use"))
        server.enqueue(json(okBody))
        server.enqueue(json(okBody))
        single { m.complete("s", user, tools) }
        single { m.complete("s", user, tools) }
        val choice = sent()["tool_choice"]!!.jsonObject
        assertEquals("auto", choice["type"]!!.jsonPrimitive.content)
        assertEquals("true", choice["disable_parallel_tool_use"]!!.jsonPrimitive.content)
        assertFalse(sent().containsKey("tool_choice"))
        assertFalse(sent().containsKey("tool_choice"))
    }

    @Test fun responsesSendsParallelFalseAndDropsItWhenRejected() = runTest {
        val m = ResponsesModel(base(), BearerToken.fixed("k"), "gpt-x", caps, OkHttpClient())
        fun done() = MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("""data: {"type":"response.completed","response":{"status":"completed"}}""" + "\n\n")

        server.enqueue(done())
        m.complete("s", user, tools)
        assertFalse(sent().containsKey("parallel_tool_calls"))

        server.enqueue(rejected("parallel_tool_calls"))
        server.enqueue(done())
        server.enqueue(done())
        single { m.complete("s", user, tools) }
        single { m.complete("s", user, tools) }
        assertEquals("false", sent()["parallel_tool_calls"]!!.jsonPrimitive.content)
        assertFalse(sent().containsKey("parallel_tool_calls"))
        assertFalse(sent().containsKey("parallel_tool_calls"))
    }
}
