package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.network.GatewayDiscovery
import com.ufo.galaxy.shared.protocol.A2A
import com.ufo.galaxy.shared.protocol.A2AEnvelope
import com.ufo.galaxy.shared.protocol.A2ALink
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.AloneJudge
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.frontdesk.StoppedByUser
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.remote.TailscaleNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 真的 WebSocket、真的配对接口,对面是一台照线上帧说话的假电脑。 */
class CrossDeviceTest {
    @get:Rule val dir = TemporaryFolder()

    private val computer = FakeComputer()
    private val phone = FakePhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun close() {
        scope.cancel()
        computer.server.shutdown()
    }

    /** 装好以后第一次用时,这个目录还不存在。 */
    private val folder get() = java.io.File(dir.root, "cross-device")

    private fun device(lostAfterMs: Long = 30_000, network: PrivateNetwork? = null, store: CrossDeviceStore = CrossDeviceStore(folder, PlainCipher),
                       nearby: suspend (String, String) -> GatewayDiscovery.Found? = { _, _ -> null }) =
        CrossDevice(store, phone, scope, name = "Test phone", osVersion = "16", network = network, lostAfterMs = lostAfterMs, reachWaitMs = 1_500, nearby = nearby)

    /** 内网那个程序的替身:记下每次起来拿到的目的地、会合服务器、钥匙,给出的本机口直接通到假电脑;App 关掉 stdin 就退。 */
    private val joins by lazy { dir.newFile("joins") }

    /** 在浏览器里登录好了才有这个文件,里面是从那个账号的内网里通到的本机口。 */
    private val account get() = java.io.File(dir.root, "account")
    private fun privateNetwork(store: CrossDeviceStore): PrivateNetwork {
        val program = dir.newFile("tailnet.sh").apply {
            writeText("""
                #!/bin/sh
                read network
                echo "${'$'}MIKA_TS_TARGET ${'$'}MIKA_TS_CONTROL ${'$'}{TS_AUTHKEY:-none} ${'$'}{MIKA_TS_SECRET:-closed} ${'$'}network" >> "${joins.absolutePath}"
                if [ "${'$'}MIKA_TS_CONTROL" = "$OFFICIAL" ] && [ ! -f "${account.absolutePath}" ]; then
                  echo '{"state":"login","url":"https://login.example/a/1"}'
                  while [ ! -f "${account.absolutePath}" ]; do sleep 0.05; done
                fi
                echo "{\"state\":\"ready\",\"url\":\"127.0.0.1:${'$'}([ -f "${account.absolutePath}" ] && cat "${account.absolutePath}" || echo ${computer.server.port})\"}"
                while read line; do case "${'$'}line" in *logout*) echo '{"state":"loggedOut"}'; break;; esac; done
                echo stopped >> "${joins.absolutePath}"
            """.trimIndent() + "\n")
            setExecutable(true)
        }
        return PrivateNetwork(store, { dial -> TailscaleNode(program, java.io.File(dir.root, "identity"), scope, dial = dial) }, { "{}" }, {})
    }

    private fun CrossDevice.pairNow() = runBlocking {
        assertNull(pair(listOf(computer.address), "ABC123") {})
        withTimeout(10_000) { state.first { it is CrossDeviceState.Connected } }
        Unit
    }

    /** 电脑装好桥接 Agent 之后,话才交得过去。 */
    private fun CrossDevice.waitReady() {
        val until = System.nanoTime() + 5_000_000_000
        while (!ready() && System.nanoTime() < until) Thread.sleep(10)
        assertTrue(ready())
    }

    @Test
    fun `pairing registers with the issued token and reports what the phone can do`() {
        val device = device()
        assertEquals(CrossDeviceState.NotPaired, device.state.value)
        device.pairNow()

        val register = computer.next("device_register")
        assertEquals("token-1", register.str("token"))
        assertEquals("android", register.str("platform"))
        assertTrue(computer.paths.last().endsWith("/ws/device/" + device.deviceId()))
        assertEquals("the address that worked for pairing goes first, whatever the computer thinks its own is",
            "ws://127.0.0.1:${computer.server.port}/ws/device/${device.deviceId()}", CrossDeviceStore(folder, PlainCipher).account()!!.paths.first().url)
        assertEquals("files go to the address that answered",
            "ws://127.0.0.1:${computer.server.port}/ws/device/${device.deviceId()}", device.address())
        val report = computer.next("capability_report")
        assertEquals("bridge/1", report.str("bridge_agent"))
        assertTrue(report["self_description"].toString().contains("battery"))
        assertEquals("0.5", (computer.next("heartbeat")["payload"]!!.jsonObject["state"]!!.jsonObject["battery"]).toString())
    }

    @Test
    fun `what was said on the phone before is handed over once and the next line is answered by the computer`() = runBlocking {
        phone.lines += SpokenLine("user", "my dentist is on Friday", 100)
        phone.lines += SpokenLine("assistant", "noted", 100)
        phone.doing = JsonArray(listOf(buildJsonObject { put("task_id", "r1"); put("goal", "call a taxi"); put("step", 3) }))
        val device = device()
        device.pairNow()
        computer.installAgent()
        val handedOver = computer.nextA2A(A2A.Kind.CONTEXT_HANDOFF)
        assertEquals(listOf("my dentist is on Friday", "noted"), computer.dialog(handedOver))
        assertEquals("what the phone is doing goes along", phone.doing, handedOver.body["tasks"])
        device.waitReady()

        val steps = mutableListOf<String>()
        val asked = async(Dispatchers.IO) { device.ask("chat", "when is my dentist?") { steps += it } }
        val said = computer.nextA2A(A2A.Kind.CONVERSATION)
        assertEquals("when is my dentist?", said.body.str("text"))
        computer.say("checking", progress = true)
        computer.say("Friday", inReplyTo = said.msgId)
        assertEquals("Friday", withTimeout(5_000) { asked.await() })
        assertEquals(listOf("checking"), steps)
        assertTrue("already known lines are not sent twice", computer.a2a.none { it.kind == A2A.Kind.CONTEXT_HANDOFF })
    }

    @Test
    fun `while the computer works on one thing the next line goes out and each answer finds its own`() = runBlocking {
        val device = device()
        device.pairNow()
        computer.installAgent()
        device.waitReady()
        val steps = mutableListOf<String>()
        val job = async(Dispatchers.IO) { device.ask("chat", "sort my photos") { synchronized(steps) { steps += "job: $it" } } }
        val first = computer.nextSaid()
        val aside = async(Dispatchers.IO) { device.ask("chat", "how is the weather?") { synchronized(steps) { steps += "aside: $it" } } }
        val second = computer.nextSaid()
        assertEquals("how is the weather?", second.body.str("text"))
        computer.say("thinking", inReplyTo = second.msgId, progress = true)
        computer.say("needs your OK", inReplyTo = first.msgId, progress = true)
        computer.say("sunny", inReplyTo = second.msgId)
        assertEquals("sunny", withTimeout(5_000) { aside.await() })
        assertTrue(job.isActive)
        computer.say("done", inReplyTo = first.msgId)
        assertEquals("done", withTimeout(5_000) { job.await() })
        assertEquals(listOf("aside: thinking", "job: needs your OK"), steps)

        computer.say("the rest needs your OK", inReplyTo = first.msgId, progress = true)
        waitUntil { phone.arrivals.isNotEmpty() }
        assertEquals("nobody waits for it any more, so it is told", "the rest needs your OK", phone.arrivals.single().second)
    }

    @Test
    fun `pressing stop reaches the computer and leaving does not`() = runBlocking {
        val device = device()
        device.pairNow()
        computer.installAgent()
        device.waitReady()
        val left = scope.launch { device.ask("chat", "count the files") {} }
        computer.nextSaid()
        left.cancelAndJoin()
        val stopped = scope.launch { device.ask("chat", "sort my photos") {} }
        val said = computer.nextA2A(A2A.Kind.CONVERSATION)
        assertEquals("sort my photos", said.body.str("text"))
        stopped.cancel(StoppedByUser())
        assertEquals(said.msgId, computer.nextA2A(A2A.Kind.CONVERSATION).body.str("stop"))
    }

    @Test
    fun `while disconnected the phone answers itself and hands those lines over after reconnecting`() = runBlocking {
        val device = device()
        device.pairNow()
        computer.installAgent()
        device.waitReady()
        computer.refuseConnections = true
        computer.drop()
        withTimeout(5_000) { device.state.first { it !is CrossDeviceState.Connected } }
        assertNull(device.ask("chat", "hello?") {})

        phone.lines += SpokenLine("user", "said offline", System.currentTimeMillis())
        computer.refuseConnections = false
        withTimeout(20_000) { device.state.first { it is CrossDeviceState.Connected } }
        computer.installAgent()
        computer.nextA2A(A2A.Kind.AGENT_INSTALLED)
        val handed = generateSequence { computer.nextA2A(A2A.Kind.CONTEXT_HANDOFF) }.map(computer::dialog).first { it.isNotEmpty() }
        assertEquals(listOf("said offline"), handed)
        assertEquals(2, phone.connections)
    }

    @Test
    fun `an answer that comes after the wait was given up lands in the conversation it was asked in`() = runBlocking {
        val device = device(lostAfterMs = 200)
        device.pairNow()
        computer.installAgent()
        device.waitReady()
        val asked = async(Dispatchers.IO) { runCatching { device.ask("holiday", "plan the trip") {} } }
        val said = computer.nextA2A(A2A.Kind.CONVERSATION)
        computer.refuseConnections = true
        computer.drop()
        assertTrue(withTimeout(10_000) { asked.await() }.isFailure)

        computer.refuseConnections = false
        withTimeout(20_000) { device.state.first { it is CrossDeviceState.Connected } }
        computer.say("three days in Kyoto", inReplyTo = said.msgId)
        waitUntil { phone.arrivals.isNotEmpty() }
        assertEquals("holiday" to "three days in Kyoto", phone.arrivals.single())
    }

    @Test
    fun `a whole goal runs on the phone and single actions answer over the same connection`() {
        val device = device()
        device.pairNow()
        computer.installAgent()
        device.waitReady()
        computer.send(A2A.Kind.DELEGATE_GOAL, buildJsonObject { put("goal", "book a table") }, taskId = "t1")
        val result = computer.nextA2A(A2A.Kind.DELEGATE_RESULT)
        assertEquals("t1", result.taskId)
        assertEquals("did: book a table", result.body.str("summary"))
        assertEquals(listOf("book a table"), phone.goals.toList())

        computer.frame("""{"type":"command","command_id":"c1","command":"battery","params":{}}""")
        val ok = computer.next("command_result")
        assertEquals("c1", ok.str("command_id"))
        assertEquals(Json.parseToJsonElement("""{"success":true,"level":50}"""), ok["payload"])
        computer.frame("""{"type":"command","command_id":"c2","command":"fly","params":{}}""")
        assertEquals("false", computer.next("command_result")["success"].toString())
        computer.frame("""{"type":"decision_request","payload":{"decision_id":"d1"}}""")
        waitUntil { phone.questions.isNotEmpty() }
    }

    @Test
    fun `at home the private network is joined once with the key from pairing and then rests`() = runBlocking {
        computer.network = ""","tailnet_join":{"control_url":"https://hs.example","auth_key":"key-1"}"""
        val store = CrossDeviceStore(folder, PlainCipher)
        val device = device(network = privateNetwork(store), store = store)
        device.pairNow()
        assertEquals("embedded", computer.claimed!!.str("tailnet"))
        waitUntil { joins.readLines().size == 2 }
        assertEquals(listOf("100.64.0.1:9000 https://hs.example key-1 closed {\"net\":{}}", "stopped"), joins.readLines())
        assertEquals(CrossDeviceState.Connected("lan"), device.state.value)
        assertEquals("the key works once and is not kept", CenterNetwork("https://hs.example", joined = true), store.account()?.network)
    }

    @Test
    fun `away from home the phone goes through its own private network and files take the same way`() = runBlocking {
        val store = CrossDeviceStore(folder, PlainCipher)
        store.save(CenterAccount("token-1", listOf(CenterPath("tailscale", "ws://100.64.0.1:9000/ws/device/${store.deviceId()}", 2)),
            network = CenterNetwork("https://hs.example")))
        val device = device(network = privateNetwork(store), store = store)
        device.enable()
        withTimeout(10_000) { device.state.first { it == CrossDeviceState.Connected("tailscale") } }
        assertEquals("ws://127.0.0.1:${computer.server.port}/ws/device/${device.deviceId()}", device.address())
        assertEquals("no key needed any more", "none", joins.readLines().single().split(' ')[2])
        device.disable()
        waitUntil { joins.readLines().last() == "stopped" }
    }

    /** 在家配好对之后,电脑登录了 Tailscale。 */
    private fun pairedWithASignedInComputer(store: CrossDeviceStore) = device(network = privateNetwork(store), store = store).also { device ->
        device.pairNow()
        assertEquals("the computer is not in the network yet", AwayState.ComputerFirst, device.away.value)
        computer.signedIn()
        runBlocking { withTimeout(5_000) { device.away.first { it == AwayState.SignIn() } } }
    }

    private suspend fun CrossDevice.signInAs(port: Int): List<String> {
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        signIn { opened += it }
        withTimeout(5_000) { away.first { it == AwayState.Waiting("https://login.example/a/1") } }
        signIn { opened += it }
        account.writeText("$port")
        withTimeout(10_000) { away.first { it !is AwayState.Waiting } }
        return opened
    }

    @Test
    fun `with a Tailscale account both sides sign in once and then the phone also connects away from home`() = runBlocking {
        val store = CrossDeviceStore(folder, PlainCipher)
        computer.lanOnly = true
        val device = pairedWithASignedInComputer(store)
        assertFalse("nothing starts until somebody signs in", joins.exists() && joins.readText().isNotEmpty())
        assertEquals("a second tap opens the page again", listOf("https://login.example/a/1", "https://login.example/a/1"), device.signInAs(computer.server.port))
        assertEquals(AwayState.Ready, device.away.value)
        assertEquals("100.64.0.1:9000 $OFFICIAL none closed {\"net\":{}}", joins.readLines().first())
        waitUntil { joins.readLines().last() == "stopped" }
        assertEquals("at home it rests again", CrossDeviceState.Connected("lan"), device.state.value)

        // 出门:局域网的地址都不通了,只剩内网那条
        store.save(store.account()!!.let { a -> a.copy(paths = a.paths.filter { it.kind == "tailscale" }) })
        computer.drop()
        withTimeout(15_000) { device.state.first { it == CrossDeviceState.Connected("tailscale") } }
        Unit
    }

    @Test
    fun `signing in with another account is said and can be done again`() = runBlocking {
        val store = CrossDeviceStore(folder, PlainCipher)
        val device = pairedWithASignedInComputer(store)
        device.signInAs(port = 1)
        assertEquals(AwayState.SignIn(wrongAccount = true), device.away.value)
        assertFalse(store.account()!!.network!!.joined)
        assertTrue(account.delete())
        device.signInAs(computer.server.port)
        assertEquals(AwayState.Ready, device.away.value)
    }

    /** 上手时先登录 Tailscale,之后才连电脑。 */
    private fun signedInBeforePairing(port: Int, store: CrossDeviceStore) = device(network = privateNetwork(store), store = store).also { device ->
        assertEquals(AwayState.SignIn(), device.away.value)
        runBlocking { device.signInAs(port) }
        assertEquals(AwayState.SignedIn, device.away.value)
        waitUntil { joins.readLines().last() == "stopped" }
        assertTrue("remembered after a restart", CrossDeviceStore(folder, PlainCipher).signedInAhead())
        device.pairNow()
        assertEquals(AwayState.ComputerFirst, device.away.value)
        computer.signedIn()
    }

    @Test
    fun `signing in before there is a computer is enough and is not asked for again`() = runBlocking {
        val device = signedInBeforePairing(computer.server.port, CrossDeviceStore(folder, PlainCipher))
        withTimeout(10_000) { device.away.first { it == AwayState.Ready } }
        waitUntil { joins.readLines().let { it.size == 4 && it.last() == "stopped" } }
        assertEquals("checked against the computer without a browser", "100.64.0.1:9000 $OFFICIAL none closed {\"net\":{}}", joins.readLines()[2])
    }

    @Test
    fun `signing in ahead with another account comes out once the computer is there`() = runBlocking {
        val device = signedInBeforePairing(port = 1, CrossDeviceStore(folder, PlainCipher))
        withTimeout(10_000) { device.away.first { it == AwayState.SignIn(wrongAccount = true) } }
        Unit
    }

    @Test
    fun `a sign-in from before pairing that has run out waits for a tap`() = runBlocking {
        val store = CrossDeviceStore(folder, PlainCipher)
        store.setSignedInAhead(true)
        val device = device(network = privateNetwork(store), store = store)
        device.pairNow()
        computer.signedIn()
        waitUntil { !store.signedInAhead() && joins.exists() && joins.readLines().isNotEmpty() }
        withTimeout(5_000) { device.away.first { it == AwayState.SignIn() } }
        Unit
    }

    @Test
    fun `when the sign-in has run out the phone asks for it again`() = runBlocking {
        val store = CrossDeviceStore(folder, PlainCipher)
        store.save(CenterAccount("token-1", listOf(CenterPath("tailscale", "ws://100.64.0.1:9000/ws/device/${store.deviceId()}", 2)),
            network = CenterNetwork(OFFICIAL, signIn = true, joined = true)))
        val device = device(network = privateNetwork(store), store = store)
        assertEquals(AwayState.Ready, device.away.value)
        device.enable()
        withTimeout(10_000) { device.away.first { it == AwayState.SignIn() } }
        device.signInAs(computer.server.port)
        withTimeout(15_000) { device.state.first { it == CrossDeviceState.Connected("tailscale") } }
        Unit
    }

    @Test
    fun `turning it off brings the conversation back first`() = runBlocking {
        val device = device()
        device.pairNow()
        computer.installAgent()
        device.waitReady()
        val off = async(Dispatchers.IO) { device.disable() }
        assertEquals("true", computer.nextA2A(A2A.Kind.CONTEXT_RETURN).body["request"].toString())
        computer.send(A2A.Kind.CONTEXT_RETURN, buildJsonObject {
            put("summary", "")
            put("turns", JsonArray(listOf(buildJsonObject { put("role", "user"); put("text", "said on the computer") })))
        })
        withTimeout(4_000) { off.await() }
        assertEquals(listOf("user" to "said on the computer"), phone.returns.single())
        assertEquals(CrossDeviceState.Off, device.state.value)
        assertFalse(device.start())
    }

    @Test
    fun `a computer that no longer knows this phone asks for pairing again instead of retrying`() = runBlocking {
        val device = device()
        device.pairNow()
        computer.rejectToken = true
        computer.drop()
        withTimeout(10_000) { device.state.first { it == CrossDeviceState.NeedsPairing } }
        val tries = computer.paths.size
        Thread.sleep(2_500)
        assertEquals(tries, computer.paths.size)
    }

    @Test
    fun `forgetting the computer also takes this phone off the computer's list`() = runBlocking {
        val device = device()
        device.pairNow()
        device.unpair()
        assertEquals(device.deviceId(), computer.left!!.str("device_id"))
        assertEquals("token-1", computer.left!!.str("token"))
        assertEquals(CrossDeviceState.NotPaired, device.state.value)
    }

    @Test
    fun `a computer that cannot be reached is forgotten all the same`() = runBlocking {
        val device = device()
        device.pairNow()
        computer.server.shutdown()
        withTimeout(20_000) { device.unpair() }
        assertNull(CrossDeviceStore(folder, PlainCipher).account())
    }

    @Test
    fun `the pairing and the phone's own number survive a restart`() {
        val device = device()
        device.pairNow()
        val again = CrossDeviceStore(folder, PlainCipher)
        assertEquals("token-1", again.account()?.token)
        assertTrue(again.enabled())
        assertEquals(device.deviceId(), again.deviceId())
        again.clear()
        assertNull(CrossDeviceStore(folder, PlainCipher).account())
        assertEquals(device.deviceId(), CrossDeviceStore(folder, PlainCipher).deviceId())
    }

    /** 判断的那个模型:认「打开」两个字;[asked] 记下问过什么。 */
    private class Light(private val answer: String = "") : ChatModel {
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            val said = messages.single().parts.filterIsInstance<Part.Text>().single().text
            asked += said
            return ModelReply(listOf(Part.Text(answer.ifEmpty { if ("open" in said) "PHONE" else "COMPUTER" })), StopReason.EndTurn, null)
        }
    }

    /** 接好了的手机,和它此刻的前台说一句;[started] 是在手机上开了工的话,[starts] 为假时开不了工。 */
    private inner class Talking(val light: Light = Light(), starts: Boolean = true) {
        val device = device().apply { pairNow(); computer.installAgent(); waitReady() }
        val started = java.util.concurrent.CopyOnWriteArrayList<String>()
        val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) { said += delta }
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? {
                assertEquals(DeskTools.DISPATCH, name)
                if (!starts) return buildJsonObject { put("status", "failed") }
                started += arguments.str("words")
                return buildJsonObject { put("status", "started"); put("task_id", "t1") }
            }
        }
        fun say(text: String, prior: List<Turn> = emptyList()) = scope.async {
            CenterBrain(device, "chat", null, AloneJudge(light) {}, { _, answer -> answer() }, { "on the phone" }, { "not delivered" }) { "offline" }.apply { seed(prior) }.reply(text, ctx)
        }
        fun give(asked: A2AEnvelope) = computer.send(A2A.Kind.CONVERSATION, buildJsonObject { put("in_reply_to", asked.msgId); put("taken", true) })
    }

    @Test
    fun `what the phone can do alone starts on the phone once the computer lets go of it`() = runBlocking {
        val t = Talking()
        val reply = t.say("open the flashlight", listOf(Turn("hello", "hi there", "done")))
        val asked = computer.nextSaid()
        assertEquals("the computer hears it too", "open the flashlight", asked.body.str("text"))
        assertEquals(asked.msgId, computer.nextA2A(A2A.Kind.CONVERSATION).body.str("take"))
        assertTrue("nothing starts before the computer lets go", t.started.isEmpty())
        t.give(asked)
        withTimeout(5_000) { reply.await() }
        assertEquals(listOf("open the flashlight"), t.started)
        assertEquals(listOf("on the phone"), t.said)
        assertTrue("hi there" in t.light.asked.single())

        phone.lines += SpokenLine("assistant", "the flashlight is on", System.currentTimeMillis() + 1)
        t.device.catchUp("another chat")
        t.device.catchUp("chat")
        t.device.catchUp("chat")
        assertEquals(listOf("the flashlight is on"), computer.dialog(computer.nextA2A(A2A.Kind.CONTEXT_HANDOFF)))
        assertNull("told once", computer.a2a.poll(500, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `the computer keeps what it has already started and everything the phone cannot do alone`() = runBlocking {
        val t = Talking()
        val kept = t.say("open the flashlight")
        val first = computer.nextSaid()
        assertEquals(first.msgId, computer.nextA2A(A2A.Kind.CONVERSATION).body.str("take"))
        computer.say("done from here", inReplyTo = first.msgId)
        withTimeout(5_000) { kept.await() }
        t.give(first) // 迟到的不算

        for (text in listOf("play music on the computer", QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "the flashlight"), "open it"))) {
            val reply = t.say(text)
            computer.say("ok", inReplyTo = computer.nextSaid().msgId)
            withTimeout(5_000) { reply.await() }
        }
        assertEquals(listOf("done from here", "ok", "ok"), t.said)
        assertTrue(t.started.isEmpty() && phone.arrivals.isEmpty())
    }

    @Test
    fun `a task the phone could not start goes back to the computer`() = runBlocking {
        val t = Talking(starts = false)
        val reply = t.say("open the flashlight")
        val asked = computer.nextSaid()
        computer.nextA2A(A2A.Kind.CONVERSATION)
        t.give(asked)
        computer.say("then I will", inReplyTo = computer.nextSaid().msgId)
        withTimeout(5_000) { reply.await() }
        assertEquals(listOf("then I will"), t.said)
    }

    @Test
    fun `only a clear yes counts`() = runBlocking {
        for (answer in listOf("COMPUTER", "PHONE or COMPUTER", "I think PHONE", "nonsense")) assertFalse(AloneJudge(Light(answer)) {}.canDo("open it", emptyList()))
        for (answer in listOf("PHONE", "`phone`\n")) assertTrue(AloneJudge(Light(answer)) {}.canDo("open it", emptyList()))
    }

    @Test
    fun `without a connection the phone's own brain answers`() = runBlocking {
        val said = StringBuilder()
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) { said.append(delta) }
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
        }
        val own = object : DeskBrain {
            override suspend fun reply(userText: String, ctx: ReplyContext) = ctx.say("local: $userText")
            override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) = Unit
            override suspend fun notice(text: String, ctx: ReplyContext) = Unit
            override fun remember(assistantText: String) = Unit
            override fun seed(prior: List<Turn>) = Unit
        }
        CenterBrain(device(), "chat", own, null, { _, answer -> answer() }, { "on the phone" }, { "not delivered" }) { "offline" }.reply("hi", ctx)
        assertEquals("local: hi", said.toString())
        assertEquals("offline", runCatching { CenterBrain(device(), "chat", null, null, { _, answer -> answer() }, { "on the phone" }, { "not delivered" }) { "offline" }.reply("hi", ctx) }.exceptionOrNull()?.message)
    }

    @Test
    fun `photos and files go to the computer with the sentence, and it says so when they did not`() = runBlocking {
        val t = Talking()
        val sentence = com.wangzan101.mika.core.agent.AttachmentLines.compose("open this", listOf("/workspace/inbox/a.jpg" to "2 KB"))
        val reply = t.say(sentence)
        val asked = computer.nextSaid()
        assertEquals("open this", asked.body.str("text"))
        assertEquals("[\"id-a.jpg\"]", asked.body["files"].toString())
        computer.say("a cat", inReplyTo = asked.msgId)
        withTimeout(5_000) { reply.await() }
        assertEquals("a cat", t.said.last())
        assertTrue("a sentence with files is never left to the phone alone", t.light.asked.isEmpty() && t.started.isEmpty())

        phone.stuck = "not sent"
        assertEquals("not sent", runCatching { withTimeout(5_000) { t.say(sentence).await() } }.exceptionOrNull()?.message)
        // 刚断开:手机的前台看不到文件,不能让它对着空话瞎答
        val gone = runCatching {
            CenterBrain(device(), "chat", null, null, { _, answer -> answer() }, { "" }, { "not delivered" }) { "offline" }.reply(sentence, t.ctx)
        }
        assertEquals("not delivered", gone.exceptionOrNull()?.message)
    }

    @Test
    fun `addresses can be typed loosely and unencrypted ones only inside the home network`() {
        assertEquals("http://192.168.1.5:9000", CenterAddress.normalize(" 192.168.1.5 "))
        assertEquals("http://192.168.1.5:8000", CenterAddress.normalize("192.168.1.5:8000/"))
        assertEquals("https://pc.example", CenterAddress.normalize("https://pc.example"))
        assertNull(CenterAddress.normalize("two words"))
        assertEquals(listOf("http://10.0.0.2:9000"), CenterAddress.candidates("ABC123", "10.0.0.2"))
        assertEquals(emptyList<String>(), CenterAddress.candidates("ABC123", "http://pc.example"))
        val card = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"candidates":[{"kind":"lan","url":"ws://192.168.1.9:9000/ws/device/pc"}]}""".toByteArray())
        assertEquals(listOf("http://192.168.1.9:9000"), CenterAddress.candidates("galaxy://pair?c=$card&s=x", ""))
    }

    @Test
    fun `the agent that moved to another computer is found again and nobody pairs twice`() {
        val other = FakeComputer()
        try {
            val looked = java.util.concurrent.CopyOnWriteArrayList<String>()
            val device = device(nearby = { agent, token ->
                looked += "$agent $token"
                GatewayDiscovery.Found("127.0.0.1", other.server.port)
            })
            device.pairNow()
            computer.next("heartbeat")
            computer.frame("""{"type":"heartbeat_ack","payload":{"agent_id":"1e7df8aa0011","candidates":[{"kind":"lan","url":"ws://127.0.0.1:${computer.server.port}/ws/device/pc","priority":1}]}}""")
            waitUntil { CrossDeviceStore(folder, PlainCipher).account()?.agentId != null }
            computer.server.shutdown()

            assertEquals("the same token works there", "token-1", other.next("device_register").str("token"))
            assertEquals("1e7df8aa0011 token-1", looked.first())
            assertEquals("ws://127.0.0.1:${other.server.port}/ws/device/${device.deviceId()}", CrossDeviceStore(folder, PlainCipher).account()!!.paths.first().url)
        } finally {
            other.server.shutdown()
        }
    }

    @Test
    fun `another agent at the old address does not end the pairing while ours is nearby`() {
        val other = FakeComputer()
        try {
            val device = device(nearby = { _, _ -> GatewayDiscovery.Found("127.0.0.1", other.server.port) })
            computer.agent = "1e7df8aa0011"
            device.pairNow()
            computer.rejectToken = true
            computer.drop()
            other.next("device_register")
            runBlocking { withTimeout(5_000) { device.state.first { it is CrossDeviceState.Connected } } }
        } finally {
            other.server.shutdown()
        }
    }

    @Test
    fun `its name on the private network is its own and the same the computer expects`() =
        assertEquals("galaxy-phone-46001a", PrivateNetwork.hostnameFor("android-46001A2b-7b0e-4d0e-9b55-0a1b2c3d4e5f"))

    private fun waitUntil(what: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000
        while (!what() && System.nanoTime() < until) Thread.sleep(10)
        assertTrue(what())
    }

    private companion object {
        const val OFFICIAL = PrivateNetwork.OFFICIAL
    }

    private class FakeComputer {
        /** 电脑还没进内网。 */
        @Volatile var lanOnly = false
        val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
        val a2a = LinkedBlockingQueue<A2AEnvelope>()
        private val frames = LinkedBlockingQueue<JsonObject>()
        @Volatile var claimed: JsonObject? = null
        @Volatile var left: JsonObject? = null
        /** 配对回话里关于内网的那几个字段。 */
        @Volatile var network = ""
        @Volatile var agent = ""
        @Volatile var refuseConnections = false
        @Volatile var rejectToken = false
        @Volatile private var socket: WebSocket? = null
        private var link: A2ALink? = null

        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path == "/api/v1/pair/claim") claimed = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    if (path == "/api/v1/pair/leave") {
                        left = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        return MockResponse().setBody("""{"success":true}""")
                    }
                    if (path == "/health") return MockResponse().setBody("{}")
                    if (path == "/api/v1/pair/claim" && lanOnly) return MockResponse().setBody(
                        """{"success":true,"capability_token":"token-1","gateway_device_id":"pc","candidates":[{"kind":"lan","url":"ws://127.0.0.1:$port/ws/device/pc","priority":1}]}""")
                    if (path == "/api/v1/pair/claim") return MockResponse().setBody(
                        """{"success":true,"capability_token":"token-1","gateway_device_id":"pc","agent_id":"$agent","candidates":[{"kind":"lan","url":"ws://192.0.2.2:$port/ws/device/pc","priority":1},{"kind":"lan","url":"ws://127.0.0.1:$port/ws/device/pc","priority":2},{"kind":"tailscale","url":"ws://100.64.0.1:9000/ws/device/pc","priority":3}]$network}""")
                    if (refuseConnections) return MockResponse().setResponseCode(503)
                    paths += path
                    return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket }
                        override fun onMessage(webSocket: WebSocket, text: String) = heard(webSocket, text)
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                    })
                }
            }
            start()
        }
        val address get() = "http://127.0.0.1:${server.port}"

        private fun heard(from: WebSocket, text: String) {
            val frame = Json.parseToJsonElement(text).jsonObject
            when (frame.str("type")) {
                "device_register" -> {
                    frames += frame
                    from.send(if (rejectToken) """{"type":"device_register_ack","success":false,"error_code":"INGRESS_AUTHENTICATION_FAILED"}"""
                        else """{"type":"device_register_ack","success":true}""")
                }
                "a2a" -> {
                    val got = link(frame.str("device_id")).accept(checkNotNull(A2AEnvelope.fromJson(frame["payload"]!!.jsonObject)))
                    got.ack?.let { from.send(it.toAipFrame(frame.str("device_id")).toString()) }
                    a2a += got.deliver
                }
                else -> frames += frame
            }
        }

        private fun link(device: String) = link ?: A2ALink("s1", "center", "agent:$device").also { link = it; id = device }
        private var id = ""

        fun send(kind: String, body: JsonObject, taskId: String = "") {
            socket!!.send(link!!.make(kind, body, taskId = taskId).toAipFrame(id).toString())
        }

        fun installAgent() {
            link(paths.last().substringAfterLast('/'))
            send(A2A.Kind.AGENT_DISPATCH, buildJsonObject { put("bridge_version", "bridge/1") })
        }

        fun nextSaid(): A2AEnvelope = generateSequence { nextA2A(A2A.Kind.CONVERSATION) }.first { it.body.str("text").isNotEmpty() }

        fun say(text: String, inReplyTo: String = "", progress: Boolean = false) = send(A2A.Kind.CONVERSATION, buildJsonObject {
            put("role", "assistant"); put("text", text); put("in_reply_to", inReplyTo); put("success", true)
            if (progress) put("progress", true)
        })

        /** 下一次心跳回执里带上现在的地址和登录用的会合服务器。 */
        fun signedIn() = frame("""{"type":"heartbeat_ack","payload":{"sign_in":"$OFFICIAL","candidates":[{"kind":"lan","url":"ws://127.0.0.1:${server.port}/ws/device/pc","priority":1},{"kind":"tailscale","url":"ws://100.64.0.1:9000/ws/device/pc","priority":2}]}}""")

        fun frame(text: String) { socket!!.send(text) }
        fun drop() { socket!!.close(1001, "going away") }

        fun next(type: String): JsonObject = generateSequence { frames.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("no $type frame") }
            .first { it.str("type") == type }
        fun nextA2A(kind: String): A2AEnvelope = generateSequence { a2a.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("no $kind") }
            .first { it.kind == kind }
        fun dialog(env: A2AEnvelope) = (env.body["dialog"] as JsonArray).map { (it as JsonObject).str("text") }
    }
}
