package com.wangzan101.mika.voice.vendors

import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import com.wangzan101.mika.calls.VolcRealtimeEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frame shapes verified against the live BidiGenerateContent API (2026-12); see PR notes. */
class GeminiLiveProtocolTest {
    private class RecordingWebSocket : WebSocket {
        private val request = Request.Builder().url("https://example.test/live").build()
        val sent = CopyOnWriteArrayList<String>()

        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String): Boolean = sent.add(text)
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() = Unit
    }

    @Test fun setupPutsVoiceUnderGenerationConfigAndEnablesTranscription() {
        val setup = Json.parseToJsonElement(GeminiLiveProtocol.setup("gemini-3.8-live", "prompt", "Kore"))
            .jsonObject["setup"]!!.jsonObject
        assertEquals("models/gemini-3.8-live", setup["model"]!!.jsonPrimitive.content)
        val generation = setup["generationConfig"]!!.jsonObject
        assertEquals("AUDIO", generation["responseModalities"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonPrimitive.content)
        // The current API rejects a top-level setup.speechConfig; the voice lives under generationConfig.
        assertEquals("Kore", generation["speechConfig"]!!.jsonObject["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject["voiceName"]!!.jsonPrimitive.content)
        // Without both, serverContent.inputTranscription/outputTranscription never arrive.
        assertTrue(setup.containsKey("inputAudioTranscription"))
        assertTrue(setup.containsKey("outputAudioTranscription"))
        assertEquals("prompt", setup["systemInstruction"]!!.jsonObject["parts"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test fun blankSystemPromptAndVoiceAreOmitted() {
        val setup = Json.parseToJsonElement(GeminiLiveProtocol.setup("model", "", "")).jsonObject["setup"]!!.jsonObject
        assertFalse(setup.containsKey("systemInstruction"))
        assertFalse(setup["generationConfig"]!!.jsonObject.containsKey("speechConfig"))
    }

    @Test fun typedWordsAndMicAudioRideAsRealtimeInputFrames() {
        val text = Json.parseToJsonElement(GeminiLiveProtocol.userText("hello")).jsonObject["realtimeInput"]!!.jsonObject
        assertEquals("hello", text["text"]!!.jsonPrimitive.content)
        val pcm = byteArrayOf(1, 0, -1, 0)
        val audio = Json.parseToJsonElement(GeminiLiveProtocol.userAudio(pcm, pcm.size)).jsonObject["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
        assertArrayEquals(pcm, Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content))
    }

    @Test fun audioPartsDecodePcmAndRejectAnythingElse() {
        val pcm = byteArrayOf(1, 0, 2, 0)
        val inline = buildJsonObject {
            put("mimeType", "audio/pcm;rate=24000")
            put("data", Base64.getEncoder().encodeToString(pcm))
        }
        assertArrayEquals(pcm, GeminiLiveProtocol.audio(inline))
        val otherMime = inline.toMutableMap().apply { put("mimeType", kotlinx.serialization.json.JsonPrimitive("audio/ogg")) }
        assertNull(GeminiLiveProtocol.audio(JsonObject(otherMime)))
        val oddLength = buildJsonObject {
            put("mimeType", "audio/pcm;rate=24000")
            put("data", Base64.getEncoder().encodeToString(byteArrayOf(1, 0, 2)))
        }
        assertNull(GeminiLiveProtocol.audio(oddLength))
    }

    @Test fun oversizedOrUnparsableFramesAreDroppedNotFatal() {
        assertNull(GeminiLiveProtocol.parse("{\"a\":" + "1".repeat(GeminiLiveProtocol.MAX_FRAME_CHARS) + "}"))
        assertNull(GeminiLiveProtocol.parse("not json at all"))
        assertEquals("{\"setupComplete\":{}}", GeminiLiveProtocol.parse("{\"setupComplete\":{}}")?.toString())
    }

    @Test fun toolSpecsRideTheSetupFrameAsFunctionDeclarations() {
        val spec = buildJsonObject {
            put("type", "function")
            put("name", "dispatch_task")
            put("description", "do it")
            putJsonObject("parameters") {
                put("type", "object")
                // The Live API's strict Schema rejects this key with a 1007 close; it must be stripped.
                put("additionalProperties", false)
            }
        }
        val setup = Json.parseToJsonElement(GeminiLiveProtocol.setup("m", "", "", listOf(spec)))
            .jsonObject["setup"]!!.jsonObject
        val decl = setup["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray[0].jsonObject
        assertEquals("dispatch_task", decl["name"]!!.jsonPrimitive.content)
        // The Live API's FunctionDeclaration has no "type" wrapper; the Volc-shaped spec must lose it.
        assertFalse(decl.containsKey("type"))
        assertFalse(decl["parameters"]!!.jsonObject.containsKey("additionalProperties"))
        // No tools declared -> no tools key at all.
        assertFalse(Json.parseToJsonElement(GeminiLiveProtocol.setup("m", "", ""))
            .jsonObject["setup"]!!.jsonObject.containsKey("tools"))
    }

    @Test fun functionCallPartsAreExtractedAndJunkRejected() {
        val part = buildJsonObject {
            put("functionCall", buildJsonObject {
                put("id", "c1")
                put("name", "open_app")
                putJsonObject("args") { put("app", "Kayak") }
            })
        }
        val parsed = GeminiLiveProtocol.functionCall(part)
        assertEquals("open_app", parsed!!["name"]!!.jsonPrimitive.content)
        assertNull(GeminiLiveProtocol.functionCall(buildJsonObject { put("text", "hi") }))
        assertNull(GeminiLiveProtocol.functionCall(buildJsonObject { put("functionCall", buildJsonObject { put("args", 1) }) }))
        assertNull(GeminiLiveProtocol.functionCall(null))
    }

    @Test fun toolCallCancellationReadsOnlyTheCancelledIds() {
        val frame = GeminiLiveProtocol.parse("""{"toolCallCancellation":{"ids":["c1","c2",7]}}""")!!
        assertEquals(listOf("c1", "c2"), GeminiLiveProtocol.toolCallCancellation(frame))
        assertNull(GeminiLiveProtocol.toolCallCancellation(buildJsonObject { put("serverContent", buildJsonObject {}) }))
    }

    @Test fun cancelledPendingCallCannotSendAStaleResponseAndOtherCallSurvives() = runBlocking {
        val session = GeminiLiveSession("model", "Kore", "", emptyList())
        val socket = RecordingWebSocket()
        val response = Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1)
            .code(101).message("Switching Protocols").build()
        val events = Channel<VolcRealtimeEvent>(Channel.UNLIMITED)
        val collector = launch { session.events.collect { events.send(it) } }
        try {
            session.listener.onOpen(socket, response)
            session.listener.onMessage(socket, """{"setupComplete":{}}""")
            session.listener.onMessage(socket, """{"toolCall":{"functionCalls":[{"id":"c1","name":"dispatch_task","args":{}},{"id":"c2","name":"open_app","args":{}}]}}""")
            assertEquals(VolcRealtimeEvent.UserSpeaking, withTimeout(1_000) { events.receive() })
            assertEquals("c1", (withTimeout(1_000) { events.receive() } as VolcRealtimeEvent.FunctionCall).callId)
            assertEquals("c2", (withTimeout(1_000) { events.receive() } as VolcRealtimeEvent.FunctionCall).callId)

            session.listener.onMessage(socket, """{"toolCallCancellation":{"ids":["c1"]}}""")
            assertEquals(setOf("c1"), (withTimeout(1_000) { events.receive() } as VolcRealtimeEvent.ToolCallCancellation).callIds)
            assertFalse(session.sendToolResult("c1", buildJsonObject { put("ok", true) }))
            assertTrue(session.sendToolResult("c2", buildJsonObject { put("ok", true) }))
            assertEquals(1, socket.sent.count { it.contains("\"toolResponse\"") })
        } finally {
            session.close()
            collector.join()
            events.close()
        }
    }

    @Test fun toolResponseFrameCarriesIdNameAndResult() {
        val frame = Json.parseToJsonElement(GeminiLiveProtocol.toolResponse("c1", "dispatch_task", buildJsonObject { put("ok", true) }))
            .jsonObject["toolResponse"]!!.jsonObject
        val resp = frame["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("c1", resp["id"]!!.jsonPrimitive.content)
        assertEquals("dispatch_task", resp["name"]!!.jsonPrimitive.content)
        assertEquals("true", resp["response"]!!.jsonObject["ok"]!!.jsonPrimitive.content)
    }
}
