package com.wangzan101.mika.calls

import com.wangzan101.mika.core.model.Pcm16
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class OpenAiCallProtocolTest {
    @Test fun streamingConversionIsIndependentOfChunkBoundaries() {
        val input = ByteArray(640) { (it * 17).toByte() }
        val whole = Pcm16.Upsampler16To24().convert(input, input.size)
        val stream = Pcm16.Upsampler16To24()
        val pieces = input.toList().chunked(10).flatMap {
            stream.convert(it.toByteArray(), it.size).toList()
        }
        assertEquals(960, whole.size)
        assertArrayEquals(whole, pieces.toByteArray())
        assertArrayEquals(byteArrayOf(10, 0, 30, 0, 50, 0),
            Pcm16.Upsampler16To24().convert(byteArrayOf(30, 0, 60, 0), 4))
    }

    @Test fun connectUrlFollowsTheConfiguredEndpoint() {
        assertEquals("https://api.openai.com/v1/realtime?model=gpt-realtime-2.1",
            OpenAiCallProtocol.url(OpenAiCallProtocol.ENDPOINT, "gpt-realtime-2.1").toString())
        // 地址自带 model 的照用,不再追加
        assertEquals("https://token-plan.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-audio-3.0-realtime-plus",
            OpenAiCallProtocol.url("wss://token-plan.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-audio-3.0-realtime-plus", "gpt-realtime").toString())
    }

    @Test fun compatibleServersKeepTheirOwnTranscriptionModel() {
        fun transcription(endpoint: String) = Json.parseToJsonElement(OpenAiCallProtocol.configure(VolcRealtimeConfig(),
            OpenAiCallProtocol.transcriptionModel(OpenAiCallProtocol.url(endpoint, "m")))).jsonObject["session"]!!
            .jsonObject["audio"]!!.jsonObject["input"]!!.jsonObject["transcription"]!!.jsonObject
        assertEquals(OpenAiCallProtocol.TRANSCRIBE_MODEL, transcription(OpenAiCallProtocol.ENDPOINT)["model"]?.jsonPrimitive?.content)
        assertEquals(JsonObject(emptyMap()), transcription("wss://localai.example.com/v1/realtime"))
    }

    @Test fun openAiStringErrorCodesUseTheExistingCredentialAndQuotaMessages() {
        fun kind(code: String) = OpenAiCallProtocol.errorKind(buildJsonObject { put("code", code) })
        assertEquals(VolcRealtimeException.Kind.AUTH, kind("invalid_api_key"))
        assertEquals(VolcRealtimeException.Kind.RATE_LIMITED, kind("insufficient_quota"))
        assertEquals(VolcRealtimeException.Kind.PROVIDER, kind("unknown"))
    }

    @Test fun phoneSessionUsesOpenAiHandshakeAudioTranscriptsAndTools() = runBlocking {
        val server = MockWebServer()
        val socket = CompletableDeferred<WebSocket>()
        val messages = Channel<JsonObject>(16)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket.complete(webSocket)
                webSocket.send("""{"type":"session.created"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                messages.trySend(Json.parseToJsonElement(text).jsonObject)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        server.start()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("api.openai.com", request.url.host)
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath + "?" + request.url.encodedQuery)).build())
        }.build()
        try {
            withTimeout(6000) {
                val connection = async(Dispatchers.IO) {
                    VolcRealtimeClient(http, OpenAiCallProtocol.ENDPOINT).connect(
                        VolcRealtimeCredentials(apiKey = "test-only"),
                        VolcRealtimeConfig("hello", "marin", "gpt-realtime", true, protocol = CallVoiceProtocol.OPENAI_REALTIME))
                }
                val peer = socket.await()
                val update = messages.receive()
                assertEquals("session.update", update["type"]!!.jsonPrimitive.content)
                val settings = update["session"]!!.jsonObject
                assertEquals("realtime", settings["type"]!!.jsonPrimitive.content)
                assertEquals("24000", settings["audio"]!!.jsonObject["input"]!!.jsonObject["format"]!!.jsonObject["rate"]!!.jsonPrimitive.content)
                assertNotNull(settings["tools"])
                assertFalse(connection.isCompleted)
                peer.send("""{"type":"session.updated"}""")
                val session = connection.await()
                val request = server.takeRequest(1, TimeUnit.SECONDS)!!
                assertEquals("/v1/realtime?model=gpt-realtime-2.1", request.path)
                assertEquals("Bearer test-only", request.getHeader("Authorization"))
                assertNull(request.getHeader("X-Api-Key"))
                assertTrue(session.setMuted(true))
                assertFalse(session.sendPcm16(ByteArray(640)))
                assertTrue(session.setMuted(false))
                assertTrue(session.sendGreeting("hello"))
                assertEquals("response.create", messages.receive()["type"]!!.jsonPrimitive.content)
                // 给模型的提示:一条 system 文字项再请它回话,不是「照念」
                assertTrue(session.sendCue("[提示] 主人回复：七点"))
                val cue = messages.receive()
                assertEquals("conversation.item.create", cue["type"]!!.jsonPrimitive.content)
                val cueItem = cue["item"]!!.jsonObject
                assertEquals("message", cueItem["type"]!!.jsonPrimitive.content)
                assertEquals("system", cueItem["role"]!!.jsonPrimitive.content)
                val cueContent = cueItem["content"]!!.jsonArray.single().jsonObject
                assertEquals("input_text", cueContent["type"]!!.jsonPrimitive.content)
                assertEquals("[提示] 主人回复：七点", cueContent["text"]!!.jsonPrimitive.content)
                val respond = messages.receive()
                assertEquals("response.create", respond["type"]!!.jsonPrimitive.content)
                assertFalse(respond.toString().contains("verbatim"))
                // 只当背景:加一条 system 文字项,不请它开口(下一条就是音频)
                assertTrue(session.sendContext("[提示] 任务已完成"))
                assertEquals("system", messages.receive()["item"]!!.jsonObject["role"]!!.jsonPrimitive.content)
                assertTrue(session.sendPcm16(ByteArray(640)))
                assertEquals(960, Base64.getDecoder().decode(messages.receive()["audio"]!!.jsonPrimitive.content).size)
                peer.send("""{"type":"input_audio_buffer.speech_started","item_id":"u"}""")
                peer.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"u","transcript":"hello"}""")
                // Tool calls are taken from response.done only: answering earlier would send response.create
                // while this response is still active and OpenAI rejects that with an error that ends the call.
                peer.send("""{"type":"response.function_call_arguments.done","response_id":"r","call_id":"c","name":"send_dtmf","arguments":"{\"digits\":\"1\"}"}""")
                peer.send("""{"type":"error","error":{"type":"invalid_request_error","code":"invalid_item_id","message":"Item to truncate not found"}}""")
                peer.send("""{"type":"response.output_audio_transcript.delta","response_id":"r","delta":"OK"}""")
                peer.send("""{"type":"response.output_audio.delta","response_id":"r","item_id":"answer","content_index":0,"delta":"YWI="}""")
                peer.send("""{"type":"response.done","response":{"id":"r","status":"completed","output":[{"type":"function_call","name":"send_dtmf","call_id":"c","arguments":"{\"digits\":\"1\"}"}]}}""")
                val observed = Channel<VolcRealtimeEvent>(16)
                val collector = launch { session.events.collect { observed.send(it) } }
                val events = List(7) { observed.receive() }
                assertEquals(VolcRealtimeEvent.UserSpeaking, events[0])
                assertEquals("hello", (events[1] as VolcRealtimeEvent.UserTranscript).text)
                assertEquals(VolcRealtimeEvent.AssistantTranscript("OK"), events[3])
                assertArrayEquals("ab".toByteArray(), (events[5] as VolcRealtimeEvent.Audio).pcm)
                assertEquals("c", (events[6] as VolcRealtimeEvent.FunctionCall).callId)
                assertTrue(session.sendToolResult("c", buildJsonObject { put("ok", true) }))
                assertEquals("function_call_output", messages.receive()["item"]!!.jsonObject["type"]!!.jsonPrimitive.content)
                assertEquals("response.create", messages.receive()["type"]!!.jsonPrimitive.content)
                // A result can finish after the caller has interrupted its originating turn.
                peer.send("""{"type":"response.done","response":{"id":"second","status":"completed","output":[{"type":"function_call","name":"send_dtmf","call_id":"c2","arguments":"{\"digits\":\"2\"}"}]}}""")
                assertEquals("c2", (observed.receive() as VolcRealtimeEvent.FunctionCall).callId)
                // LocalAI sends a whole reply as one delta: larger than a Volc frame, published in one-second chunks.
                val reply = ByteArray(VolcRealtimeProtocol.MAX_OUTPUT_BYTES * 5 / 2) { it.toByte() }
                peer.send("""{"type":"response.output_audio.delta","response_id":"second","item_id":"long","content_index":0,"delta":"${Base64.getEncoder().encodeToString(reply)}"}""")
                val chunks = mutableListOf<VolcRealtimeEvent.Audio>()
                while (chunks.size < 3) (observed.receive() as? VolcRealtimeEvent.Audio)?.let(chunks::add)
                assertEquals(listOf(48_000, 48_000, 24_000), chunks.map { it.pcm.size })
                assertArrayEquals(reply, chunks.fold(ByteArray(0)) { all, chunk -> all + chunk.pcm })
                // LocalAI omits item_id on speech_started; the committed item names the turn, so its transcript can authorize tools.
                peer.send("""{"type":"input_audio_buffer.speech_started"}""")
                assertEquals(VolcRealtimeEvent.UserSpeaking, observed.receive())
                peer.send("""{"type":"input_audio_buffer.committed","item_id":"local-turn","previous_item_id":"TODO"}""")
                assertEquals(VolcRealtimeEvent.InputAudioCommitted, observed.receive())
                peer.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"local-turn","transcript":"Wetter in Klagenfurt"}""")
                val local = observed.receive() as VolcRealtimeEvent.UserTranscript
                assertEquals("Wetter in Klagenfurt", local.text)
                assertTrue(local.isCompleteFinal && local.isCurrentTurn && !local.hasUnresolvedPriorTurn)
                assertEquals(VolcRealtimeEvent.UserSpeechEnded, observed.receive())
                peer.send("""{"type":"input_audio_buffer.speech_started","item_id":"next-caller-turn"}""")
                assertEquals(VolcRealtimeEvent.UserSpeaking, observed.receive())
                assertTrue(session.sendToolResult("c2", buildJsonObject { put("ok", true) }))
                assertEquals("c2", messages.receive()["item"]!!.jsonObject["call_id"]!!.jsonPrimitive.content)
                assertTrue(session.sendPcm16(ByteArray(640)))
                assertEquals("input_audio_buffer.append", messages.receive()["type"]!!.jsonPrimitive.content)
                session.close()
                session.awaitClosed()
                collector.join()
            }
        } finally {
            server.shutdown()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    // OpenAI 方言:speech_started(不带 item_id)和带 item_id 的转写开始是同一轮的两个开始标记,
    // 不能把它当成「被顶掉的匿名轮」——否则之后每一轮都登记不了转写,工具永远被拒(#1192)
    @Test fun anonymousSpeechStartNamedByTheTranscriptionStartNeverBlocksLaterTurns() = runBlocking {
        val frames = (1..3).flatMap {
            listOf(
                """{"type":"input_audio_buffer.speech_started"}""",
                """{"type":"conversation.item.input_audio_transcription.started","item_id":"u$it"}""",
                """{"type":"conversation.item.input_audio_transcription.completed","item_id":"u$it","transcript":"turn $it"}""",
            )
        }
        val finals = observeOpenAi(frames).filterIsInstance<VolcRealtimeEvent.UserTranscript>()
        assertEquals(listOf("turn 1", "turn 2", "turn 3"), finals.map { it.text })
        assertTrue(finals.all { it.isCompleteFinal && it.isCurrentTurn && !it.hasUnresolvedPriorTurn })
    }

    private suspend fun observeOpenAi(frames: List<String>): List<VolcRealtimeEvent> {
        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"session.created"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (Json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.content != "session.update") return
                webSocket.send("""{"type":"session.updated"}""")
                frames.forEach { webSocket.send(it) }
                webSocket.send("""{"type":"input_audio_buffer.committed"}""")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        server.start()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath + "?" + request.url.encodedQuery)).build())
        }.build()
        try {
            return withTimeout(6000) {
                val session = VolcRealtimeClient(http, OpenAiCallProtocol.ENDPOINT).connect(
                    VolcRealtimeCredentials(apiKey = "test-only"),
                    VolcRealtimeConfig("hello", "marin", "gpt-realtime", true, protocol = CallVoiceProtocol.OPENAI_REALTIME))
                try {
                    session.events.takeWhile { it != VolcRealtimeEvent.InputAudioCommitted }.toList()
                } finally {
                    session.close()
                    session.awaitClosed()
                }
            }
        } finally {
            server.shutdown()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }
}
