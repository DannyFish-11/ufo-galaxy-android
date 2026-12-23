package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.mcp.McpEndpoint
import com.wangzan101.mika.core.mcp.FakeRemoteTasks
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

class RemoteHistoryApiTest {
    private var reads = 0
    private val source = object : RemoteHistory {
        private fun page(offset: Int, limit: Int): JsonObject {
            reads++
            return buildJsonObject { put("offset", offset); put("limit", limit) }
        }
        override fun conversations(offset: Int, limit: Int) = page(offset, limit)
        override fun turns(conversation: String, offset: Int, limit: Int) =
            if (conversation == "missing") null else page(offset, limit)
        override fun run(conversation: String, runId: String, offset: Int, limit: Int) = page(offset, limit)
        override fun body(conversation: String, runId: String, spanId: String, offset: Int, limit: Int) = page(offset, limit)
    }
    private val host = RemoteHost(FakeRemoteTasks(), { "test-owner" }, 0, false, "test", history = source, protocol = McpEndpoint)
    private val client = OkHttpClient()
    @Before fun start() = host.start()
    @After fun stop() { host.stop(); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }

    private fun get(path: String, token: String = "test-owner", origin: Boolean = false, post: Boolean = false): Pair<Int, JsonObject> {
        val b = Request.Builder().url("http://127.0.0.1:${host.boundPort}/api/v1$path").header("Authorization", "Bearer $token")
        if (origin) b.header("Origin", "http://example.test")
        if (post) b.post("{}".toRequestBody())
        return client.newCall(b.build()).execute().use { it.code to Json.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    /** 历史一直开着,只要连接本身认证过:错令牌、网页来源都读不到。 */
    @Test fun historyOnlyNeedsAnAuthenticatedConnection() {
        assertTrue(get("").second.getValue("history_enabled").jsonPrimitive.boolean)
        assertEquals(401, get("/history/conversations", token = "wrong").first)
        assertEquals(403, get("/history/conversations", origin = true).first)
        assertEquals(0, reads)
        assertEquals(200, get("/history/conversations").first)
        assertEquals(1, reads)
    }

    @Test fun routesOnlyBoundedReadsAndDoesNotMakePhoneTasksControllable() {
        val page = get("/history/conversations/c/runs/r?offset=40&limit=10")
        assertEquals(200, page.first)
        assertEquals(40, page.second.getValue("offset").jsonPrimitive.int)
        assertEquals(10, page.second.getValue("limit").jsonPrimitive.int)
        assertEquals(3000, get("/history/conversations/c/runs/r/bodies/0123456789abcdef").second.getValue("limit").jsonPrimitive.int)
        for (query in listOf("offset=-1", "limit=51", "limit=0", "limit=1&limit=2", "unknown=1"))
            assertEquals(query, 400, get("/history/conversations?$query").first)
        assertEquals(405, get("/history/conversations", post = true).first)
        assertEquals(404, get("/history/conversations/missing").first)
        assertEquals(404, get("/history/conversations/c/runs/r/bodies/not-a-span").first)
        assertEquals(404, get("/tasks/phone-only").first)
    }

    /** 经网关、Tailscale 来的请求和本地一样能读历史。 */
    @Test fun relayedRequestsReadHistoryToo() {
        val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", history = source, protocol = McpEndpoint)
        fun request(path: String) = HttpRequest("GET", path, emptyMap(), byteArrayOf(), InetAddress.getLoopbackAddress())
        val info = Json.parseToJsonElement(endpoints.handle(request("/api/v1")).body.decodeToString()).jsonObject
        assertTrue(info.getValue("capabilities").jsonArray.any { it.jsonPrimitive.content == "history" })
        assertTrue(info.getValue("history_enabled").jsonPrimitive.boolean)
        assertEquals(200, endpoints.handle(request("/api/v1/history/conversations")).status)
    }
}
