package com.wangzan101.mika.core.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

class TailscaleNodeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @After fun done() = scope.cancel()

    private fun waitFor(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!check()) { check(System.currentTimeMillis() < until) { "timed out waiting for $what" }; Thread.sleep(20) }
    }

    /** 假的子进程:记下环境和收到的行,按 stdin 上的命令报状态,并替 Mika 打一个回环请求。 */
    private fun fakeBinary(log: File): File = tmp.newFile("fake.sh").apply {
        writeText("""
            #!/bin/sh
            env | grep '^MIKA_TS_' > "${log.absolutePath}.env"
            read first; echo "${'$'}first" >> "${log.absolutePath}"
            echo '{"state":"login","url":"https://login.tailscale.com/a/x"}'
            echo 'not json'
            echo '{"state":"funnel","url":"https://login.tailscale.com/f/funnel?node=n","user":"me@github"}'
            while read line; do
              echo "${'$'}line" >> "${log.absolutePath}"
              case "${'$'}line" in
                *ready*) echo '{"state":"ready","url":"https://mika.tail1.ts.net/","user":"me@github"}' ;;
                *logout*) echo '{"state":"loggedOut"}'; exit 0 ;;
              esac
            done
        """.trimIndent() + "\n")
        setExecutable(true)
    }

    @Test fun eventsBecomeStatesNetworkReachesTheProcessAndLogoutClearsState() {
        val log = tmp.newFile("log")
        val state = tmp.newFolder("state").also { File(it, "tailscaled.state").writeText("x") }
        val node = TailscaleNode(fakeBinary(log), state, scope, { HttpResponse.empty(200) })
        node.start("""{"ifaces":[],"default":"","dns":["192.168.1.1"]}""")
        waitFor("funnel") { node.state.value is TailscaleNode.State.Funnel }
        assertEquals(TailscaleNode.State.Funnel("https://login.tailscale.com/f/funnel?node=n", "me@github"), node.state.value)
        assertTrue(log.readText().contains("\"net\":{\"ifaces\":[]"))
        val env = File(log.absolutePath + ".env").readText()
        assertTrue(env.contains("MIKA_TS_DIR=${state.absolutePath}"))
        assertTrue(Regex("MIKA_TS_UPSTREAM=127\\.0\\.0\\.1:\\d+").containsMatchIn(env))

        node.networkChanged("""{"ready":1}""")
        waitFor("ready") { node.state.value is TailscaleNode.State.Ready }
        assertEquals(TailscaleNode.State.Ready("https://mika.tail1.ts.net", "me@github"), node.state.value)

        node.logout()
        assertEquals(TailscaleNode.State.Off, node.state.value)
        assertTrue(log.readText().contains("{\"logout\":true}"))
        assertFalse(state.exists())
    }

    @Test fun stopEndsTheProcessAndAnUnexpectedExitIsRetried() {
        val count = tmp.newFile("count")
        val bin = tmp.newFile("dies.sh").apply {
            writeText("#!/bin/sh\necho x >> \"${count.absolutePath}\"\necho '{\"state\":\"error\",\"message\":\"boom\"}'\nexit 3\n"); setExecutable(true)
        }
        val node = TailscaleNode(bin, tmp.newFolder("s"), scope, { HttpResponse.empty(200) })
        node.start("{}")
        waitFor("restart") { count.readLines().size >= 2 }
        assertEquals(TailscaleNode.State.Failed("boom"), node.state.value)
        node.stop()
        assertEquals(TailscaleNode.State.Off, node.state.value)
    }

    @Test fun aProcessThatExitsBeforeReadingItsNetworkStillReportsItsOwnError() {
        val count = tmp.newFile("count")
        val bin = tmp.newFile("dies-fast.sh").apply {
            writeText("#!/bin/sh\necho x >> \"${count.absolutePath}\"\necho '{\"state\":\"error\",\"message\":\"boom\"}'\nexit 3\n"); setExecutable(true)
        }
        val node = TailscaleNode(bin, tmp.newFolder("s"), scope, { HttpResponse.empty(200) })
        // 网络信息大过管道缓冲区，子进程不读就退出时写第一行会 Broken pipe；
        // 不能因此跳过读取它退出前打出的错误
        node.start("{\"pad\":\"" + "x".repeat(256 * 1024) + "\"}")
        waitFor("restart") { count.readLines().size >= 2 }
        assertEquals(TailscaleNode.State.Failed("boom"), node.state.value)
        node.stop()
    }

    @Test fun aBinaryThatCannotStartIsAFailureNotACrash() {
        val node = TailscaleNode(File(tmp.root, "missing"), tmp.newFolder("s"), scope, { HttpResponse.empty(200) })
        node.start("{}")
        waitFor("failed") { node.state.value is TailscaleNode.State.Failed }
        node.stop()
    }

    @Test fun ingressOnlyTakesRequestsCarryingTheSecretAndNeverLooksLoopback() {
        var seen: HttpRequest? = null
        val node = TailscaleNode(File("/nonexistent"), tmp.newFolder("s"), scope, { seen = it; HttpResponse.empty(204) })
        fun req(headers: Map<String, String>) = HttpRequest("POST", "/mcp", headers, ByteArray(0), InetAddress.getLoopbackAddress())
        assertEquals(403, node.ingress(req(mapOf("authorization" to "Bearer t"))).status)
        assertEquals(403, node.ingress(req(mapOf("x-mika-tailscale" to "wrong"))).status)
        assertEquals(null, seen)

        val ok = node.ingress(req(mapOf("x-mika-tailscale" to node.secretForTest(), "x-mika-caller" to "203.0.113.7", "authorization" to "Bearer t")))
        assertEquals(204, ok.status)
        val r = seen!!
        assertFalse(r.remote.isLoopbackAddress)
        assertTrue(r.remote.isAnyLocalAddress)
        assertEquals("relay|203.0.113.7", r.source)
        assertEquals(null, r.header("x-mika-tailscale"))
        assertEquals("Bearer t", r.header("authorization"))

        node.ingress(req(mapOf("x-mika-tailscale" to node.secretForTest(), "x-mika-caller" to "1.2.3.4|evil")))
        assertEquals("relay|?", seen!!.source)
    }

    @Test fun loopbackEndpointAnswersThroughRealHttp() {
        val log = tmp.newFile("log")
        val bin = tmp.newFile("idle.sh").apply {
            writeText("#!/bin/sh\nenv | grep '^MIKA_TS_' > \"${log.absolutePath}\"\nwhile read l; do :; done\n"); setExecutable(true)
        }
        val node = TailscaleNode(bin, tmp.newFolder("s"), scope, { HttpResponse.json(200, "{\"path\":\"${it.path}\"}") })
        node.start("{}")
        waitFor("env") { log.readText().contains("MIKA_TS_SECRET") }
        val env = log.readLines().associate { it.substringBefore('=') to it.substringAfter('=') }
        val c = URI("http://${env.getValue("MIKA_TS_UPSTREAM")}/mcp").toURL().openConnection() as HttpURLConnection
        c.setRequestProperty("X-Mika-Tailscale", env.getValue("MIKA_TS_SECRET"))
        assertEquals(200, c.responseCode)
        assertEquals("{\"path\":\"/mcp\"}", c.inputStream.readBytes().decodeToString())
        node.stop()
    }
}
