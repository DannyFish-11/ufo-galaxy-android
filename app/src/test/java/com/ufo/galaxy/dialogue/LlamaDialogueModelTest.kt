package com.ufo.galaxy.dialogue

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.ufo.galaxy.dialogue.LocalDialogueModel.Decision
import com.ufo.galaxy.inference.LocalModelClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手机本地模型听一句话:一次调用,带上下文,回答的形状由服务端按 schema 约束。 */
class LlamaDialogueModelTest {

    private val server = MockWebServer()

    @After
    fun tearDown() = server.shutdown()

    private fun model(ready: Boolean = true, context: Int = 4096) =
        LlamaDialogueModel(LocalModelClient(server.url("/").toString().trimEnd('/'), 5_000), { ready }, context)

    private fun answers(content: String) {
        val body = JsonObject().apply {
            add("choices", JsonParser.parseString("[{\"message\":{}}]"))
            getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("message").addProperty("content", content)
        }
        server.enqueue(MockResponse().setBody(body.toString()))
    }

    private fun turn(role: String, text: String) = PhoneDialogue.Turn(role, text, 1)

    @Test
    fun `it is asked once, with the conversation and a schema`() {
        answers("""{"kind":"act","text":"打开滴滴,叫车到公司"}""")
        val d = model().decide(listOf(turn("user", "我要去公司"), turn("assistant", "怎么去?")), "叫个车")
        assertEquals(Decision.Act("打开滴滴,叫车到公司"), d)
        assertEquals(1, server.requestCount)
        val sent = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
        val messages = sent.getAsJsonArray("messages").map { it.asJsonObject }
        assertEquals(listOf("system", "user", "assistant", "user"), messages.map { it["role"].asString })
        assertEquals("叫个车", messages.last()["content"].asString)
        assertEquals("json_schema", sent.getAsJsonObject("response_format")["type"].asString)
    }

    @Test
    fun `a plain sentence is still an answer, and a broken one is no answer`() {
        answers("你好呀")
        assertEquals(Decision.Reply("你好呀"), model().decide(emptyList(), "你好"))
        answers("""{"kind":"reply","text":""")
        assertNull(model().decide(emptyList(), "你好"))
        answers("""{"kind":"reply","text":"  "}""")
        assertNull(model().decide(emptyList(), "你好"))
    }

    @Test
    fun `not ready means nobody is asked, and a server error is no answer`() {
        assertNull(model(ready = false).decide(emptyList(), "你好"))
        assertEquals(0, server.requestCount)
        server.enqueue(MockResponse().setResponseCode(503))
        assertNull(model().decide(emptyList(), "你好"))
    }

    @Test
    fun `an old long conversation gives way so the new sentence always fits`() {
        answers("""{"kind":"reply","text":"好"}""")
        model(context = 1500).decide((1..12).map { turn("user", "第 $it 句" + "长".repeat(390)) }, "新的一句")
        val messages = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject.getAsJsonArray("messages")
        assertTrue(messages.size() in 3..5)
        assertTrue(messages[messages.size() - 2].asJsonObject["content"].asString.startsWith("第 12 句"))
    }
}
