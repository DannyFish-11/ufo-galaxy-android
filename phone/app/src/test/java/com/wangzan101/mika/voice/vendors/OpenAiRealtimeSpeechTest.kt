package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.core.model.ProviderRequestHeaders
import com.wangzan101.mika.calls.OpenAiCallProtocol
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.TtsCapabilities
import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.core.model.Pcm16
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Collections

class OpenAiRealtimeSpeechTest {
    @Test fun redirectedHandshakeKeepsCredentialsOnTheOriginalHost() = runBlocking {
        MockWebServer().use { source ->
            MockWebServer().use { other ->
                val url = source.url("/realtime").toString()
                source.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/foreign")))
                other.enqueue(MockResponse().setResponseCode(403))
                val headers = ProviderRequestHeaders(url, emptyMap(), mapOf(
                    "authorization" to "Custom {{apiKey}}", "X-Tenant" to "private",
                ))
                val failure = runCatching { VendorHttp.openSocket(url, headers = headers, apiKey = "key") }.exceptionOrNull()
                assertTrue(failure is ModelError)
                val handshake = source.takeRequest()
                assertEquals(listOf("Custom key"), handshake.headers.values("Authorization"))
                assertEquals("private", handshake.getHeader("X-Tenant"))
                assertEquals(0, other.requestCount)
            }
        }
    }

    @Test
    fun `session asks for audio only at 24 kHz and swaps speech-only voices`() {
        val session = Json.parseToJsonElement(OpenAiCallProtocol.speechSession(OpenAiCallProtocol.speechVoice("nova"), 3f))
            .jsonObject["session"]!!.jsonObject
        assertEquals("realtime", session.text("type"))
        assertEquals(listOf("audio"), session["output_modalities"]!!.jsonArray.map { it.jsonPrimitive.content })
        val output = session["audio"]!!.jsonObject["output"]!!.jsonObject
        assertEquals("audio/pcm", output["format"]!!.jsonObject.text("type"))
        assertEquals("24000", output["format"]!!.jsonObject["rate"]!!.jsonPrimitive.content)
        assertEquals("marin", output.text("voice"))
        assertEquals("1.5", output["speed"]!!.jsonPrimitive.content)
        // Realtime 自己有的声音、自定义声音原样
        assertEquals("coral", OpenAiCallProtocol.speechVoice("coral"))
        assertEquals("my-clone", OpenAiCallProtocol.speechVoice("my-clone"))

        val reply = Json.parseToJsonElement(OpenAiCallProtocol.readAloud("你好")).jsonObject
        assertEquals("response.create", reply.text("type"))
        val response = reply["response"]!!.jsonObject
        assertEquals("none", response.text("conversation"))
        assertTrue(response.text("instructions").endsWith("你好"))
    }

    @Test
    fun `audio deltas of each piece are joined into one wav`() = runBlocking {
        val first = ByteArray(480) { it.toByte() }
        val second = ByteArray(240) { (it * 3).toByte() }
        val sent = Collections.synchronizedList(mutableListOf<JsonObject>())
        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"session.created"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = Json.parseToJsonElement(text).jsonObject
                sent += frame
                if (frame.text("type") != "response.create") return
                for (pcm in listOf(first, second)) {
                    webSocket.send("""{"type":"response.output_audio.delta","delta":"${Base64.getEncoder().encodeToString(pcm)}"}""")
                }
                webSocket.send("""{"type":"response.output_audio_transcript.delta","delta":"hi"}""")
                webSocket.send("""{"type":"response.done","response":{"status":"completed"}}""")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        server.start()
        try {
            val model = OpenAiRealtimeSpeechModel(
                "gpt-realtime-2.1-mini", TtsCapabilities(), server.url("/v1/realtime?model=gpt-realtime-2.1-mini").toString(),
                mapOf("Authorization" to "Bearer test-only"), "cedar", OkHttpClient(),
            )
            val audio = model.synthesize(TtsRequest("Hello there."))

            assertEquals("audio/wav", audio.mime)
            val wav = Pcm16.parseWav(audio.bytes)!!
            assertEquals(24_000, wav.sampleRate)
            assertArrayEquals(first + second, Pcm16.toBytes(wav.samples))
            assertEquals(listOf("session.update", "response.create"), sent.map { it.text("type") })
            assertEquals("cedar", sent[0]["session"]!!.jsonObject["audio"]!!.jsonObject["output"]!!.jsonObject.text("voice"))
            assertEquals("Bearer test-only", server.takeRequest().getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test(expected = ModelError.Auth::class)
    fun `an invalid key error ends synthesis as an auth error`() {
        OpenAiRealtimeSpeech.event("""{"type":"error","error":{"code":"invalid_api_key","message":"bad key"}}""")
    }

    private fun JsonObject.text(key: String) = this[key]!!.jsonPrimitive.content
}
