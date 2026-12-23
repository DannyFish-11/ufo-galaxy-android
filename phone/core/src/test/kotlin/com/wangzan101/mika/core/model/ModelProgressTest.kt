package com.wangzan101.mika.core.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** 只截一直没动静的调用：每发一个请求、收到回复、流里来一行都算进展。 */
class ModelProgressTest {
    @Test fun aCallThatNeverMovesEndsAfterTheQuietTime() = runTest {
        val started = currentTime
        assertNull(untilQuiet(150_000L) { CompletableDeferred<String>().await() })
        assertEquals(150_000L, currentTime - started)
    }

    @Test fun aCallThatKeepsMovingIsWaitedFor() = runTest {
        val reply = untilQuiet(150_000L) {
            repeat(10) { delay(100_000L); currentCoroutineContext()[ModelProgress]?.tick() }
            "好"
        }
        assertEquals("好", reply)
        assertEquals(1_000_000L, currentTime)
    }

    @Test fun aCallThatAnswersInTimeIsUntouched() = runTest {
        assertEquals("好", untilQuiet(150_000L) { delay(149_000L); "好" })
    }

    /** 适配器的请求经 HttpSupport：发请求、收到回复、正文来字节都记进展（不分流的和流式的一样）。 */
    @Test fun httpRequestsCountAsProgress() = runBlocking {
        MockWebServer().use { server ->
            val body = buildJsonObject {
                putJsonArray("choices") { add(buildJsonObject { put("finish_reason", "stop"); putJsonObject("message") { put("content", "好") } }) }
            }.toString()
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"好\"}}]}\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
            server.start()
            val model = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
                Capabilities(true, false, 32000, false), OkHttpClient())
            val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
            val progress = ModelProgress()
            withContext(progress) { model.complete("s", user, emptyList()) }
            // 发请求、收到回复、正文至少一块
            val plain = progress.ticks
            assertTrue("$plain", plain >= 3L)
            withContext(progress) { model.completeStreaming("s", user, emptyList()) {} }
            assertTrue("${progress.ticks}", progress.ticks >= plain + 3)
        }
    }

    /**
     * 不分流的正文慢慢来(每 300 毫秒才来一小块,一共要 3 秒多),比静默窗口(1 秒)长得多:
     * 每次读都在来字节(OkHttp 的读超时也不触发),算一直在动,调用照样等到、拿到完整回答。
     */
    @Test fun aSlowlyArrivingBodyIsNotCut() = runBlocking {
        MockWebServer().use { server ->
            val answer = "好".repeat(120)
            val body = buildJsonObject {
                putJsonArray("choices") { add(buildJsonObject { put("finish_reason", "stop"); putJsonObject("message") { put("content", answer) } }) }
            }.toString()
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body).throttleBody(40, 300, TimeUnit.MILLISECONDS))
            server.start()
            val model = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
                Capabilities(true, false, 32000, false), OkHttpClient())
            val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
            val started = System.nanoTime()
            val reply = untilQuiet(1_000L) { model.complete("s", user, emptyList()) }
            assertTrue("body should take longer than the quiet window", System.nanoTime() - started > 2_000_000_000L)
            assertEquals(answer, (reply!!.parts.single() as Part.Text).text)
        }
    }
}
