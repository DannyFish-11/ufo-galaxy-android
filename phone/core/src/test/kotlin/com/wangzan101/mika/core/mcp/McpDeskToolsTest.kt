package com.wangzan101.mika.core.mcp

import com.wangzan101.mika.core.remote.ClientHolds
import com.wangzan101.mika.core.remote.ConnectionWatch
import com.wangzan101.mika.core.remote.ExternalDesk
import com.wangzan101.mika.core.remote.HttpRequest
import com.wangzan101.mika.core.remote.HttpResponse
import com.wangzan101.mika.core.remote.RemoteOAuth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Base64

class McpDeskToolsTest {
    private val desk = FakeDesk()

    private fun rpc(oauth: RemoteOAuth.ClientRef? = null) = McpRpc(McpDeskTools(desk, oauth), "0.1.test")

    private fun call(name: String, args: String, client: String? = "claude-ai", oauth: RemoteOAuth.ClientRef? = null): JsonObject {
        val meta = client?.let { """"_meta":{"io.modelcontextprotocol/protocolVersion":"${McpRpc.MODERN}","io.modelcontextprotocol/clientInfo":{"name":"$it","version":"1"},"io.modelcontextprotocol/clientCapabilities":{}},""" }.orEmpty()
        val headers = if (client != null) mapOf("mcp-protocol-version" to McpRpc.MODERN, "mcp-method" to "tools/call", "mcp-name" to name) else emptyMap()
        val r: HttpResponse = rpc(oauth).handle(HttpRequest("POST", "/mcp",
            mapOf("content-type" to "application/json", "accept" to "application/json") + headers,
            """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{$meta"name":"$name","arguments":$args}}""".toByteArray(),
            InetAddress.getLoopbackAddress()))
        return Json.parseToJsonElement(r.body.toString(Charsets.UTF_8)).jsonObject["result"]!!.jsonObject
    }

    private fun JsonObject.text() = this["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    // 对方只拿到「Mika 是什么、怎么用」:交用户要什么、不写怎么做;不给后台工具清单,不列 Mika 的内部规矩
    @Test fun onlyThreeToolsAndInstructionsThatHandOverWhatNotHow() {
        val tools = McpDeskTools(desk)
        assertEquals(listOf("mika_send", "mika_read", "mika_file"), tools.definitions().map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertEquals(McpDeskTools.INSTRUCTIONS, tools.instructions)
        assertTrue(tools.instructions.contains("without expanding it"))
        assertTrue(tools.instructions.contains("Do not add anything the user did not say"))
        assertTrue(tools.instructions.contains("Do not shorten or reword"))
        assertFalse(tools.instructions.contains("phone_"))
        assertFalse(tools.instructions.contains("Payments"))
    }

    @Test fun sendPassesTheWordsAndShowsTheConversationAsText() {
        val r = call("mika_send", """{"text":"帮我比较三款扫地机器人"}""")
        assertFalse(r["isError"]!!.jsonPrimitive.boolean)
        val (caller, text, conversation, new, attachments, waitMs) = desk.sent.single().let { Six(it) }
        assertEquals(ExternalDesk.Caller("mcp:claude-ai", "claude-ai"), caller)
        assertEquals("帮我比较三款扫地机器人", text)
        assertEquals(null, conversation)
        assertEquals(false, new)
        assertEquals(emptyList<String>(), attachments)
        // 等多久由手机定,不由对方填
        assertEquals(ClientHolds.START_MS, waitMs)
        assertTrue(r.text().startsWith("User (via claude-ai): 帮我比较三款扫地机器人\nGalaxy: 好的,我去查。"))
        assertTrue(r.text().endsWith("conversation: c1 · cursor: cur1"))
        assertEquals("cur1", r["structuredContent"]!!.jsonObject["cursor"]!!.jsonPrimitive.content)
    }

    @Test fun anAuthorizedClientIsKnownByItsGrantNotItsName() {
        val oauth = RemoteOAuth.ClientRef("abc", "Claude")
        call("mika_send", """{"text":"hi","new":true}""", oauth = oauth)
        val sent = desk.sent.single()
        assertEquals(ExternalDesk.Caller("oauth:abc", "Claude"), sent[0])
        assertEquals(true, sent[3])
        call("mika_send", """{"text":"hi","new":true}""", client = "Claude")
        val next = call("mika_send", """{"text":"continue"}""", client = null, oauth = oauth)
        assertEquals("c1", next["structuredContent"]!!.jsonObject["conversation"]!!.jsonPrimitive.content)
        assertEquals(ExternalDesk.Caller("oauth:abc", "Claude"), desk.sent.last()[0])
    }

    @Test fun readFollowsOneConversationOrListsThemAll() {
        val r = call("mika_read", """{"conversation":"c1","cursor":"cur1"}""")
        assertEquals(listOf(ExternalDesk.Caller("mcp:claude-ai", "claude-ai"), "c1", "cur1", ClientHolds.START_MS), desk.reads.single())
        assertTrue(r.text().startsWith("(nothing new)"))
        val list = call("mika_read", "{}").text()
        assertEquals("- c1 · 比较扫地机器人 · via Claude · in progress: - task_id t1 · 比较 · running\n- c2 · 早上的闹钟 · in Galaxy", list)
    }

    @Test fun imagesComeBackAsImagesOtherFilesAsChunks() {
        val img = call("mika_file", """{"conversation":"c1","file_id":"img"}""")
        val content = img["content"]!!.jsonArray
        assertEquals("image", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)), content[1].jsonObject["data"]!!.jsonPrimitive.content)
        val doc = call("mika_file", """{"conversation":"c1","file_id":"doc","offset":0}""")["structuredContent"]!!.jsonObject
        assertEquals("hello", String(Base64.getDecoder().decode(doc["data"]!!.jsonPrimitive.content)))
        assertEquals(5L, doc["next_offset"]!!.jsonPrimitive.content.toLong())
    }

    @Test fun sendingAFileStartsAnUpload() {
        val r = call("mika_file", """{"name":"a.pdf","size":10}""")
        assertEquals("u1", r["structuredContent"]!!.jsonObject["upload_id"]!!.jsonPrimitive.content)
        assertEquals(listOf("a.pdf" to 10L), desk.created)
        val next = call("mika_file", """{"upload_id":"u1","offset":0,"data":"${Base64.getEncoder().encodeToString(ByteArray(4))}"}""")
        assertEquals(4L, next["structuredContent"]!!.jsonObject["next_offset"]!!.jsonPrimitive.content.toLong())
    }

    @Test fun aRefusalIsOneSentenceForTheUser() {
        desk.refuse = "Galaxy 还没设置模型,请在手机上打开 Galaxy 设置。"
        val r = call("mika_send", """{"text":"hi"}""")
        assertTrue(r["isError"]!!.jsonPrimitive.boolean)
        assertEquals("Galaxy 还没设置模型,请在手机上打开 Galaxy 设置。", r.text())
    }

    // 对方不能自己定等多久:没有这个参数,填了算错参数
    @Test fun theCallerCannotSetTheWait() {
        val schemas = McpDeskTools(desk).definitions().map { it.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject.keys }
        assertTrue(schemas.none { "wait_s" in it })
    }

    // 对方中途放弃(关掉连接):不再等,记下它等了多久;这次之后,手机按它学到的时长攥
    @Test fun aClientThatGivesUpIsLetGoAndRemembered() = kotlinx.coroutines.runBlocking {
        val slow = object : ExternalDesk by desk {
            var gaveUp: Long? = null
            override fun holdMs(caller: ExternalDesk.Caller) = 60_000L
            override fun gaveUp(caller: ExternalDesk.Caller, afterMs: Long) { gaveUp = afterMs }
            override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
                kotlinx.coroutines.delay(waitMs)
                return desk.read(caller, conversation, cursor, waitMs)
            }
        }
        val watch = ConnectionWatch { w -> Thread { Thread.sleep(50); w.markGone() }.start() }
        val started = System.nanoTime()
        val failed = runCatching { McpDeskTools(slow, watch = watch).call("mika_read", Json.parseToJsonElement("""{"conversation":"c1"}""").jsonObject, "x") }
        assertTrue(failed.isFailure)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        assertTrue(slow.gaveUp!! in 40L..5_000L)
    }

    @Test fun holdsAreLearnedPerClientAndKept() {
        val f = java.io.File.createTempFile("holds", ".json").also { it.delete() }
        val holds = ClientHolds(f)
        assertEquals(ClientHolds.START_MS, holds.holdMs("oauth:today"))
        holds.gaveUp("oauth:today", 10_000)
        assertEquals(7_500L, holds.holdMs("oauth:today"))
        // 放弃得比起点还晚的,照样用起点
        holds.gaveUp("oauth:slow", 120_000)
        assertEquals(ClientHolds.START_MS, holds.holdMs("oauth:slow"))
        assertEquals(ClientHolds.START_MS, holds.holdMs("oauth:other"))
        // 换进程不用再学
        assertEquals(7_500L, ClientHolds(f).holdMs("oauth:today"))
        f.delete()
    }

    @Test fun throughTheDoorTheGrantedClientReachesTheDesk() {
        val endpoints = com.wangzan101.mika.core.remote.RemoteEndpoints(FakeRemoteTasks(), "0.1.test", protocol = McpEndpoint, desk = desk)
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"mika_send","arguments":{"text":"在吗"}}}"""
        val req = HttpRequest("POST", "/mcp", mapOf("content-type" to "application/json", "accept" to "application/json"), body.toByteArray(),
            InetAddress.getLoopbackAddress()).ownedBy(com.wangzan101.mika.core.remote.RemoteOwnership.NETWORK, RemoteOAuth.ClientRef("abc", "Claude"))
        val r = Json.parseToJsonElement(endpoints.handle(req).body.toString(Charsets.UTF_8)).jsonObject["result"]!!.jsonObject
        assertFalse(r["isError"]!!.jsonPrimitive.boolean)
        assertEquals(ExternalDesk.Caller("oauth:abc", "Claude"), desk.sent.single()[0])
    }

    private class Six(l: List<Any?>) {
        val a = l[0]; val b = l[1]; val c = l[2]; val d = l[3]; val e = l[4]; val f = l[5]
        operator fun component1() = a
        operator fun component2() = b
        operator fun component3() = c
        operator fun component4() = d
        operator fun component5() = e
        operator fun component6() = f
    }
}
