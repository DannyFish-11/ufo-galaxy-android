package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.calls.VolcRealtimeEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 服务端没给 functionCall 的 id 时会话自己合成一个。合成的编号每路会话都要是新的:通话重试会新建一路会话,
 * 而安全闸(VoiceCallRequest)按 callId 认重放、跨重试不重置——两路会话都从 "gemini-tool-1" 数起,重试后头几次派单就被当成重放拒掉。
 */
class GeminiLiveCallIdsTest {
    private class FakeSocket : WebSocket {
        override fun request(): Request = Request.Builder().url("https://example.invalid/").build()
        override fun queueSize(): Long = 0
        override fun send(text: String): Boolean = true
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() {}
    }

    /** 开一路会话,收一次不带 id 的工具调用,返回它拿到的 callId。 */
    private suspend fun TestScope.firstFallbackCallId(): String {
        val session = GeminiLiveSession("gemini-3.8-live", "Kore", "sys", emptyList())
        val socket = FakeSocket()
        val received = mutableListOf<VolcRealtimeEvent>()
        val collecting = backgroundScope.launch { session.events.collect { received += it } }
        val opened = Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1).code(101).message("").build()
        session.listener.onOpen(socket, opened)
        session.listener.onMessage(socket, """{"setupComplete":{}}""")
        session.listener.onMessage(socket, """{"toolCall":{"functionCalls":[{"name":"desk_read","args":{}}]}}""")
        val call = withTimeout(5_000) {
            while (received.none { it is VolcRealtimeEvent.FunctionCall }) delay(10)
            received.first { it is VolcRealtimeEvent.FunctionCall } as VolcRealtimeEvent.FunctionCall
        }
        session.close()
        collecting.cancel()
        return call.callId
    }

    @Test fun fallbackCallIdsDoNotRepeatAcrossSessions() = runTest {
        assertNotEquals(firstFallbackCallId(), firstFallbackCallId())
    }
}
