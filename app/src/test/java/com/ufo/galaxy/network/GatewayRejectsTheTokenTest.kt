package com.ufo.galaxy.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 网关不认令牌:说一次、停止重连。对着真的 WebSocket 服务端跑。 */
class GatewayRejectsTheTokenTest {

    private val server = MockWebServer()
    private var client: GalaxyWebSocketClient? = null

    @After
    fun tearDown() {
        client?.destroy()
        server.shutdown()
    }

    private class Heard : GalaxyWebSocketClient.Listener {
        val rejected = CopyOnWriteArrayList<String>()
        val errors = CopyOnWriteArrayList<String>()
        val once = CountDownLatch(1)
        override fun onConnected() = Unit
        override fun onDisconnected() = Unit
        override fun onMessage(message: String) = Unit
        override fun onError(error: String) { errors += error }
        override fun onAuthRejected(reason: String) { rejected += reason; once.countDown() }
    }

    private fun connectTo(token: String, onOpen: (WebSocket) -> Unit): Heard {
        repeat(3) {
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)
            }))
        }
        server.start()
        val heard = Heard()
        client = GalaxyWebSocketClient(
            serverUrl = server.url("/ws/device/p").toString().replaceFirst("http", "ws"),
            crossDeviceEnabled = true,
            offlineQueue = OfflineTaskQueue(prefs = null),
            gatewayToken = token,
        ).also { it.addListener(heard); it.connect() }
        assertTrue("没报「令牌不认」", heard.once.await(10, TimeUnit.SECONDS))
        Thread.sleep(2_500) // 第一次重连的退避是一秒多:真要重连,这段时间里早连上来了
        return heard
    }

    @Test
    fun `auth_failed followed by the close is reported once and stops reconnecting`() {
        val heard = connectTo("v1.dead.sig") {
            it.send("""{"type":"auth_failed","reason":"invalid_token"}""")
            it.close(4401, "invalid_token")
        }
        assertEquals(listOf("invalid_token"), heard.rejected.toList())
        assertEquals(1, server.requestCount)
        assertTrue(heard.errors.toString(), heard.errors.any { it.startsWith(GalaxyWebSocketClient.AUTH_REJECTED_ERROR) })
    }

    @Test
    fun `the close alone is enough and so is having no token at all`() {
        val heard = connectTo("") { it.close(4401, "not_authenticated") }
        assertEquals(listOf("not_authenticated"), heard.rejected.toList())
        assertEquals(1, server.requestCount)
    }
}
