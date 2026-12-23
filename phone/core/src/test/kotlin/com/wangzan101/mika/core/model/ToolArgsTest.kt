package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 历史里不是合法 JSON 对象的工具参数,四家回传时都换成 `{}`;合法的原样发。 */
class ToolArgsTest {
    private val bad = listOf("""{"ref":"a"""", "", "not json", """["a"]""", "123")

    @Test fun onlyJsonObjectsSurvive() {
        for (s in bad) {
            assertEquals(s, "{}", ToolArgs.wire(s))
            assertTrue(s, ToolArgs.obj(s).isEmpty())
        }
        assertEquals("""{"ref":"a"}""", ToolArgs.wire("""{"ref":"a"}"""))
        assertEquals("a", ToolArgs.obj("""{"ref":"a"}""")["ref"]!!.jsonPrimitive.content)
    }

    private fun history(args: String) = listOf(
        Message(Role.User, listOf(Part.Text("hi")), Author.User),
        Message(Role.Assistant, listOf(Part.ToolCall("c1", "phone_tap", args)), Author.Mika),
        Message(Role.Tool, listOf(Part.ToolResult("c1", "bad args", isError = true)), Author.Mika),
    )

    @Test fun stringProtocolsSendEmptyObjectForBrokenArgs() = runTest {
        val caps = Capabilities(true, false, 128000, false)
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"choices":[{"message":{"content":"a"}}]}"""))
            OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "sk", "m", caps, OkHttpClient()).complete("s", history("""{"ref":"""), emptyList())
            val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val call = sent["messages"]!!.jsonArray.map { it.jsonObject }.first { it.containsKey("tool_calls") }
            assertEquals("{}", call["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content)
        } finally { server.shutdown() }

        val body = ResponsesModel("http://x/v1", BearerToken.fixed("k"), "gpt-x", caps, OkHttpClient()).body("s", history("""{"ref":"""), emptyList())
        val item = body["input"]!!.jsonArray.map { it.jsonObject }.first { it["type"]?.jsonPrimitive?.content == "function_call" }
        assertEquals("{}", item["arguments"]!!.jsonPrimitive.content)
    }
}
