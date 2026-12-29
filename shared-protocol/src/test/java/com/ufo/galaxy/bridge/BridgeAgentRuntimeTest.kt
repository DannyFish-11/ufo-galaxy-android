package com.ufo.galaxy.bridge

import com.ufo.galaxy.shared.protocol.A2A
import com.ufo.galaxy.shared.protocol.A2AEnvelope
import com.ufo.galaxy.shared.protocol.A2ALink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手机上的桥接 Agent:接入握手、上交上下文、对话桥接、委派目标、交还。中心那一端用同一套
 * [A2ALink](V2 `core/phone_bridge.py` 走的就是这套语义)。
 */
class BridgeAgentRuntimeTest {

    private val dev = "phone-1"
    private val session = "phone:phone-1"
    private val center = A2ALink(session, "center", "agent:$dev")
    private val wire = mutableListOf<JsonObject>()
    private var online = true
    private val replies = mutableListOf<Pair<String, Boolean>>()
    private val progressLines = mutableListOf<String>()
    private val goals = mutableListOf<Triple<String, String, List<String>>>()
    private var goalProgress: ((JsonObject) -> Unit)? = null
    private var goalDone: ((JsonObject) -> Unit)? = null
    private val returned = mutableListOf<Pair<String, List<String>>>()
    private val returnedTurns = mutableListOf<Pair<String, String>>()
    /** 断开期间手机自己说的、中心还没听过的几句。 */
    private var offline: String? = null

    private val host = object : BridgeAgentRuntime.Host {
        override fun handoffContext(resumed: Boolean): JsonObject? {
            val text = offline.also { offline = null } ?: if (resumed) return null else "帮我订明早的车"
            return buildJsonObject {
                put("dialog", buildJsonArray { add(buildJsonObject { put("role", "user"); put("text", text) }) })
                put("goal", "订车")
            }
        }
        override fun onReply(text: String, success: Boolean) { replies += text to success }
        override fun onProgress(text: String) { progressLines += text }
        override fun runGoal(taskId: String, goal: String, constraints: List<String>, progress: (JsonObject) -> Unit, done: (JsonObject) -> Unit) {
            goals += Triple(taskId, goal, constraints); goalProgress = progress; goalDone = done
        }
        override fun onReturned(summary: String, openItems: List<String>, turns: List<Pair<String, String>>) {
            returned += summary to openItems
            returnedTurns += turns
        }
    }

    private val bridge = BridgeAgentRuntime({ dev }, { s -> if (online) wire += Json.parseToJsonElement(s).jsonObject; online }, host)

    /** 中心发一条给手机;返回手机这一来一回发出去的帧(确认之外的)。 */
    private fun fromCenter(kind: String, body: JsonObject = JsonObject(emptyMap()), taskId: String = ""): List<A2AEnvelope> {
        wire.clear()
        bridge.onFrame(center.make(kind, body, taskId = taskId).toAipFrame(dev).toString())
        return drain()
    }

    /** 中心收下手机发出的帧:确认交给中心链路,其余按序交付并回确认。 */
    private fun drain(): List<A2AEnvelope> {
        val out = mutableListOf<A2AEnvelope>()
        for (f in wire.toList()) {
            assertEquals("a2a", (f["type"] as JsonPrimitive).content)
            val env = A2AEnvelope.fromJson(f["payload"]!!.jsonObject)!!
            assertEquals("手机只能以它自己的 Agent 说话", "agent:$dev", env.fromAgent)
            val got = center.accept(env)
            out += got.deliver
            got.ack?.let { bridge.onFrame(it.toAipFrame(dev).toString()) }
        }
        wire.clear()
        return out
    }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull

    @Test
    fun `the declared bridge version is the one v2 dispatches to`() {
        assertEquals("bridge/1", BridgeAgentRuntime.BRIDGE_VERSION)
    }

    @Test
    fun `before an agent is dispatched what the person says takes the old path`() {
        assertFalse(bridge.say("你好"))
        assertFalse(bridge.installed)
    }

    @Test
    fun `a dispatched agent installs itself and hands the local context over`() {
        val sent = fromCenter(A2A.Kind.AGENT_DISPATCH, buildJsonObject { put("bridge_version", "bridge/1"); put("autonomy", "ask") })
        assertTrue(bridge.installed)
        assertEquals(listOf(A2A.Kind.AGENT_INSTALLED, A2A.Kind.CONTEXT_HANDOFF), sent.map { it.kind })
        assertEquals("bridge/1", str(sent[0].body, "bridge_version"))
        assertEquals("订车", str(sent[1].body, "goal"))
        assertEquals("ask", str(bridge.spec, "autonomy"))
        assertTrue("确认之后中心的发件箱是空的", center.unacked().isEmpty())
    }

    @Test
    fun `a repeated dispatch after a reconnect does not hand the context over twice`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        val again = fromCenter(A2A.Kind.AGENT_DISPATCH)
        assertEquals(listOf(A2A.Kind.AGENT_INSTALLED), again.map { it.kind })
        assertEquals("true", str(again.single().body, "resumed"))
    }

    @Test
    fun `what the phone said on its own while cut off reaches the center on reconnect or before the next sentence`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        offline = "断网时说的"
        val again = fromCenter(A2A.Kind.AGENT_DISPATCH)
        assertEquals(listOf(A2A.Kind.AGENT_INSTALLED, A2A.Kind.CONTEXT_HANDOFF), again.map { it.kind })
        offline = "又断了一下"
        assertTrue(bridge.say("接着刚才的"))
        assertEquals("先补上下文,再说新的", listOf(A2A.Kind.CONTEXT_HANDOFF, A2A.Kind.CONVERSATION), drain().map { it.kind })
    }

    @Test
    fun `stopping names the sentence and is not something the person said`() {
        bridge.stop("too early")
        assertTrue(wire.isEmpty())
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        val asked = bridge.ask("整理照片")!!
        bridge.stop(asked)
        val stop = drain().last()
        assertEquals(A2A.Kind.CONVERSATION, stop.kind)
        assertEquals(asked, str(stop.body, "stop"))
        assertEquals("旧版中心按空话忽略", null, str(stop.body, "text"))
    }

    @Test
    fun `files go along with the sentence, or on their own`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        bridge.ask("看看这张", listOf("t1", "t2"))
        assertEquals("""["t1","t2"]""", drain().last().body["files"].toString())
        assertTrue(bridge.ask("", listOf("t3")) != null)
        assertEquals("""["t3"]""", drain().last().body["files"].toString())
        bridge.ask("没有东西")
        assertTrue("files" !in drain().last().body)
    }

    @Test
    fun `once installed what the person says goes to the central agent and the answer comes back`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        assertTrue(bridge.say("明早七点的车"))
        val up = drain()
        assertEquals(A2A.Kind.CONVERSATION, up.single().kind)
        assertEquals("明早七点的车", str(up.single().body, "text"))
        fromCenter(A2A.Kind.CONVERSATION, buildJsonObject { put("text", "订好了,七点在楼下"); put("success", true) })
        assertEquals(listOf("订好了,七点在楼下" to true), replies)
    }

    /** V2 `docs/DEVICE_CLIENT_REQUIREMENTS.md` A3:`progress: true` 的那句是进度,不是回答。 */
    @Test
    fun `a progress line from the center is shown as progress, not as the answer`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        bridge.say("帮我删掉电脑上的 a.txt")
        drain()
        fromCenter(
            A2A.Kind.CONVERSATION,
            buildJsonObject {
                put("role", "assistant"); put("text", "这一步要你点头才做:已在电脑面板上问你。"); put("progress", true); put("success", true)
            },
        )
        assertEquals(listOf("这一步要你点头才做:已在电脑面板上问你。"), progressLines)
        assertTrue("进度不当回答", replies.isEmpty())
        fromCenter(A2A.Kind.CONVERSATION, buildJsonObject { put("role", "assistant"); put("text", "删好了。"); put("success", true) })
        assertEquals(listOf("删好了。" to true), replies)
        fromCenter(A2A.Kind.CONVERSATION, buildJsonObject { put("text", "没删成。"); put("progress", false); put("success", false) })
        assertEquals("progress 为 false 也是回答", "没删成。" to false, replies.last())
        assertEquals(1, progressLines.size)
    }

    @Test
    fun `a duplicate answer is acknowledged again but shown once`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        val env = center.make(A2A.Kind.CONVERSATION, buildJsonObject { put("text", "好") })
        wire.clear()
        bridge.onFrame(env.toAipFrame(dev).toString())
        bridge.onFrame(env.toAipFrame(dev).toString())
        assertEquals(1, replies.size)
        assertEquals("两次都回确认", 2, wire.count { str(it["payload"]!!.jsonObject, "kind") == A2A.Kind.ACK })
    }

    @Test
    fun `a delegated goal runs on the phone and reports progress and result`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        fromCenter(A2A.Kind.DELEGATE_GOAL, buildJsonObject {
            put("goal", "打开滴滴叫车到公司")
            put("constraints", buildJsonArray { add(JsonPrimitive("不要付款")) })
        }, taskId = "dlg_1")
        assertEquals(Triple("dlg_1", "打开滴滴叫车到公司", listOf("不要付款")), goals.single())
        goalProgress!!(buildJsonObject { put("step", 1); put("total", 4) })
        goalDone!!(buildJsonObject { put("success", true); put("summary", "已叫车") })
        val up = drain()
        assertEquals(listOf(A2A.Kind.DELEGATE_PROGRESS, A2A.Kind.DELEGATE_RESULT), up.map { it.kind })
        assertTrue(up.all { it.taskId == "dlg_1" })
        assertFalse("进度不要确认", up[0].ackRequired)
        assertEquals("已叫车", str(up[1].body, "summary"))
    }

    @Test
    fun `an empty goal is answered instead of left hanging`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        val up = fromCenter(A2A.Kind.DELEGATE_GOAL, buildJsonObject { put("goal", " ") }, taskId = "dlg_2")
        assertEquals(A2A.Kind.DELEGATE_RESULT, up.single().kind)
        assertEquals("false", str(up.single().body, "success"))
        assertTrue(goals.isEmpty())
    }

    @Test
    fun `turning cross-device off asks for the context back and the phone carries on alone`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        assertTrue(bridge.requestReturn())
        assertEquals("true", str(drain().single().body, "request"))
        fromCenter(A2A.Kind.CONTEXT_RETURN, buildJsonObject {
            put("summary", "车订好了,明早七点")
            put("open_items", buildJsonArray { add(buildJsonObject { put("task_id", "dlg_9") }) })
            put("turns", buildJsonArray {
                add(buildJsonObject { put("role", "user"); put("text", "明早七点的车") })
                add(buildJsonObject { put("role", "assistant"); put("text", "订好了") })
                add(buildJsonObject { put("role", "assistant"); put("text", "") })
            })
        })
        assertEquals(listOf("车订好了,明早七点" to listOf("dlg_9")), returned)
        assertEquals("主线上最近的几句也回来了", listOf("user" to "明早七点的车", "assistant" to "订好了"), returnedTurns)
        assertFalse(bridge.installed)
        assertFalse("交还之后人说的话回到手机自己", bridge.say("再订一辆"))
    }

    @Test
    fun `frames that are not from the center are ignored`() {
        val forged = A2ALink(session, "agent:someone-else", "agent:$dev").make(A2A.Kind.AGENT_DISPATCH)
        bridge.onFrame(forged.toAipFrame(dev).toString())
        assertFalse(bridge.installed)
        assertTrue(wire.isEmpty())
    }

    @Test
    fun `what could not be sent while offline is resent after registering again`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        online = false
        assertTrue(bridge.say("断网时说的"))
        assertTrue(wire.isEmpty())
        online = true
        assertEquals(1, bridge.resendUnacked())
        assertEquals("断网时说的", str(drain().single().body, "text"))
        assertEquals("确认之后不再补发", 0, bridge.resendUnacked().also { wire.clear() })
    }

    @Test
    fun `a new dispatch in another session opens a new link`() {
        fromCenter(A2A.Kind.AGENT_DISPATCH)
        val again = A2ALink("phone:phone-1:2", "center", "agent:$dev")
        wire.clear()
        bridge.onFrame(again.make(A2A.Kind.AGENT_DISPATCH).toAipFrame(dev).toString())
        val sessions = wire.map { str(it["payload"]!!.jsonObject, "session_id") }.toSet()
        assertEquals(setOf("phone:phone-1:2"), sessions)
        val kinds = wire.map { str(it["payload"]!!.jsonObject, "kind") }
        assertTrue("新的一段要重新交接上下文", A2A.Kind.CONTEXT_HANDOFF in kinds)
    }

    @Test
    fun `what the last process left undone is reported under its old number once the agent is back`() {
        bridge.finishGoal("t-old", buildJsonObject { put("success", true) })
        assertTrue("Agent 还没装上,先留着", wire.isEmpty())
        val out = fromCenter(A2A.Kind.AGENT_DISPATCH)
        assertEquals("t-old", out.single { it.kind == A2A.Kind.DELEGATE_RESULT }.taskId)
        wire.clear()
        bridge.finishGoal("t-2", buildJsonObject { put("success", false) })
        assertEquals("t-2", drain().single().taskId)
    }
}
