package com.wangzan101.mika.core.mcp

import com.wangzan101.mika.core.remote.ExternalDesk
import com.wangzan101.mika.core.remote.HttpRequest
import com.wangzan101.mika.core.remote.RemoteAccess
import com.wangzan101.mika.core.remote.RemoteEndpoints
import com.wangzan101.mika.core.remote.TokenClients
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

class McpGrantTest {
    private val clients = TokenClients()
    private val desk = FakeDesk()
    private val access = RemoteAccess(token = { "shared" }, grants = clients::grantFor, protocol = McpEndpoint)
    private val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", protocol = McpEndpoint, desk = desk, tokenClients = clients)

    private fun issue() = clients.newToken().also { clients.issue(it, TokenClients.FROM_MESSAGE) }

    // 和网关转来的请求一样:同一来源,没有 User-Agent。
    private fun post(token: String, method: String, params: String, extra: Map<String, String> = emptyMap()): JsonObject {
        val headers = mapOf("content-type" to "application/json", "authorization" to "Bearer $token") + extra
        val body = """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
        val req = HttpRequest("POST", "/mcp", headers, body.toByteArray(),
            InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)), source = "relay|203.0.113.42")
        val response = access.handle(req) { endpoints.handle(it) }
        assertEquals(200, response.status)
        return Json.parseToJsonElement(response.body.decodeToString()).jsonObject.getValue("result").jsonObject
    }

    private fun initialize(token: String, name: String) =
        post(token, "initialize", """{"protocolVersion":"2025-11-25","clientInfo":{"name":"$name"}}""")

    private fun send(token: String, new: Boolean = false, modernName: String? = null): Pair<String, String> {
        val meta = modernName?.let {
            """"_meta":{"${McpRpc.META_VERSION}":"${McpRpc.MODERN}","${McpRpc.META_CLIENT}":{"name":"$it"},"${McpRpc.META_CAPABILITIES}":{}},"""
        }.orEmpty()
        val headers = if (modernName == null) emptyMap() else mapOf(
            "mcp-protocol-version" to McpRpc.MODERN, "mcp-method" to "tools/call", "mcp-name" to "mika_send",
        )
        val result = post(token, "tools/call", """{$meta"name":"mika_send","arguments":{"text":"hi","new":$new}}""", headers)
        val conversation = result.getValue("structuredContent").jsonObject.getValue("conversation").jsonPrimitive.content
        return conversation to (desk.sent.last()[0] as ExternalDesk.Caller).label
    }

    @Test fun interleavedHandshakesKeepNamesAndLatestConversationsSeparate() {
        val a = issue()
        val b = issue()
        initialize(a, "A")
        assertEquals("c1" to "A", send(a, new = true))
        initialize(b, "B")
        assertEquals("c2" to "B", send(b, new = true))
        assertEquals("c1" to "A", send(a))
        assertEquals(ExternalDesk.Caller("grant:${clients.grantFor(a)}", "A"), desk.sent.last()[0])
        assertEquals("c2" to "B", send(b))
    }

    @Test fun modernClientsCanShareOrChangeNamesWithoutSwitchingConversations() {
        val a = issue()
        val b = issue()
        assertEquals("c1" to "desk", send(a, modernName = "desk"))
        assertEquals("c2" to "desk", send(b, modernName = "desk"))
        assertEquals(2, endpoints.activity.value.recentClients)
        assertEquals("c1" to "renamed", send(a, modernName = "renamed"))
        assertEquals("c2" to "desk", send(b, modernName = "desk"))
        assertEquals(2, endpoints.activity.value.recentClients)
    }

    @Test fun sharedTokenKeepsItsNameAndAnUnnamedGrantStartsSeparately() {
        initialize("shared", "legacy")
        assertEquals("c1" to "legacy", send("shared"))
        val own = issue()
        assertEquals("c2" to "AI", send(own))
        initialize(own, "other")
        assertEquals("c1" to "legacy", send("shared"))
        assertEquals(ExternalDesk.Caller("mcp:legacy", "legacy"), desk.sent.last()[0])
        assertEquals("c2" to "other", send(own))
    }
}
