package com.wangzan101.mika.core.remote

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 处理一次请求的那段时间里,对方关掉连接看得到;对方还在时盯着也不碍下一个请求。 */
class ConnectionWatchTest {
    private val loopback = InetAddress.getLoopbackAddress()

    private fun post(socket: Socket, path: String) {
        socket.getOutputStream().write("POST $path HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n".toByteArray())
        socket.getOutputStream().flush()
    }

    @Test fun aClientThatClosesTheConnectionIsSeenGone() {
        val gone = AtomicReference<Boolean?>(null)
        val done = CountDownLatch(1)
        val server = MiniHttpServer(InetSocketAddress(loopback, 0), handler = { req ->
            gone.set(runBlocking { withTimeoutOrNull(5_000) { req.watch!!.awaitGone() } != null })
            done.countDown()
            HttpResponse.empty(200)
        })
        server.start()
        try {
            Socket(loopback, server.port).use { post(it, "/mcp"); Thread.sleep(200) }
            assertTrue(done.await(10, TimeUnit.SECONDS))
            assertEquals(true, gone.get())
        } finally {
            server.stop()
        }
    }

    @Test fun watchingDoesNotEatTheNextRequest() {
        val server = MiniHttpServer(InetSocketAddress(loopback, 0), handler = { req ->
            // 盯一小会儿:对方一直在,没放弃
            val gone = runBlocking { withTimeoutOrNull(300) { req.watch!!.awaitGone() } != null }
            HttpResponse(200, "${req.path}:$gone".toByteArray())
        })
        server.start()
        try {
            Socket(loopback, server.port).use { s ->
                s.soTimeout = 5_000
                post(s, "/a")
                val first = readResponse(s)
                post(s, "/b")
                val second = readResponse(s)
                assertTrue(first, first.endsWith("/a:false"))
                assertTrue(second, second.endsWith("/b:false"))
                assertFalse(s.isClosed)
            }
        } finally {
            server.stop()
        }
    }

    private fun readResponse(s: Socket): String {
        val input = s.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
        val length = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
        val body = ByteArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }
        return head.toString() + String(body)
    }
}
