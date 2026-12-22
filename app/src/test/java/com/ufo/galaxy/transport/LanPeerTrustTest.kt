package com.ufo.galaxy.transport

import com.ufo.galaxy.data.InMemoryAppSettings
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 局域网直连认人:不带手机自己令牌的帧不办;不是配对过的网关,不把令牌给它。 */
class LanPeerTrustTest {

    private val settings = InMemoryAppSettings(
        gatewayToken = "v1.mine.sig",
        gatewayCandidatesJson = """[{"kind":"lan","url":"ws://192.168.1.5:9000/ws/device/p","priority":1}]""",
    )
    private val trust = LanPeerTrust(settings)

    @Test
    fun `only the gateway this phone paired with is trusted with the token`() {
        assertTrue(trust.isKnownGateway("192.168.1.5"))
        assertFalse(trust.isKnownGateway("192.168.1.66"))
        assertFalse(trust.isKnownGateway(""))
    }

    @Test
    fun `an unpaired phone admits nobody`() {
        val unpaired = LanPeerTrust(InMemoryAppSettings(gatewayToken = ""))
        assertFalse(unpaired.admits(JSONObject().put("type", "task_assign").put("token", "")))
        assertFalse(unpaired.admits(JSONObject().put("type", "task_assign")))
    }

    @Test
    fun `a stranger on the LAN cannot make the phone do anything`() {
        val inbox = LinkedBlockingQueue<String>()
        TcpDirectServer(onMessage = { inbox.put(it) }, admits = trust::admits).use { server ->
            val port = server.start(0)
            val task = JSONObject().put("type", "task_assign").put("payload", JSONObject().put("goal", "打开支付"))
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 5_000
                DataOutputStream(s.getOutputStream()).run { write(TcpFrameCodec.encode(task.toString())); flush() }
                assertEquals("没带令牌的要断开", -1, s.getInputStream().read())
            }
            assertNull(inbox.poll(300, TimeUnit.MILLISECONDS))

            Socket("127.0.0.1", port).use { s ->
                val mine = task.put("token", "v1.mine.sig")
                DataOutputStream(s.getOutputStream()).run { write(TcpFrameCodec.encode(mine.toString())); flush() }
                assertTrue(inbox.poll(5, TimeUnit.SECONDS)!!.contains("task_assign"))
            }
        }
    }
}
