package com.ufo.galaxy.config

import com.ufo.galaxy.config.DevicePairingClient.RenewResult
import com.ufo.galaxy.data.InMemoryAppSettings
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 配对令牌自己续:到期前换新并立刻交给连接层;续不了了就要人重新配对,网络不通只是下次再试。 */
class PairingTokenKeeperTest {

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000

    private fun token(expiresInMs: Long, tag: String = "a"): String {
        val claims = JSONObject().put("exp", (now + expiresInMs) / 1000.0).put("jti", tag).toString()
        return "v1.${Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toByteArray())}.sig"
    }

    private fun settings(token: String) = InMemoryAppSettings(
        gatewayToken = token,
        gatewayHost = "192.168.1.5",
        gatewayPort = 9000,
        useTls = false,
        deviceId = "phone-1",
        gatewayCandidatesJson = """[
            {"kind":"lan","url":"ws://192.168.1.5:9000/ws/device/phone-1","priority":1},
            {"kind":"tailscale","url":"wss://desk.ts.net/ws/device/phone-1","priority":2}
        ]""",
    )

    private val applied = mutableListOf<String>()
    private val asked = mutableListOf<String>()

    private fun keeper(s: InMemoryAppSettings, answer: (String) -> RenewResult) = PairingTokenKeeper(
        settings = s,
        deviceId = { "phone-1" },
        onRenewed = { applied += it },
        renewAt = { base, _, _ -> asked += base; answer(base) },
        nowMs = { now },
    )

    @Test
    fun `a fresh token or a hand-typed one is left alone`() = runBlocking {
        for (t in listOf(token(6 * 24 * hour + hour), "my-static-api-token", "")) {
            assertEquals(PairingTokenKeeper.Outcome.NOT_NEEDED, keeper(settings(t)) { error("不该去问") }.renewIfDue())
        }
    }

    @Test
    fun `a renewed token is stored and handed to the connection at once`() = runBlocking {
        val s = settings(token(6 * 24 * hour - hour)) // 7 天的令牌用过一天就换新
        val fresh = token(7 * 24 * hour, "b")
        assertEquals(PairingTokenKeeper.Outcome.RENEWED, keeper(s) { RenewResult.Renewed(fresh) }.renewIfDue())
        assertEquals(fresh, s.gatewayToken)
        assertEquals(listOf(fresh), applied)
    }

    @Test
    fun `away from home the next path is tried`() = runBlocking {
        val s = settings(token(hour))
        val k = keeper(s) {
            if (it.startsWith("https://desk.ts.net")) RenewResult.Renewed(token(7 * 24 * hour, "b"))
            else RenewResult.Unreachable("network_error")
        }
        assertEquals(PairingTokenKeeper.Outcome.RENEWED, k.renewIfDue())
        assertEquals(listOf("http://192.168.1.5:9000", "https://desk.ts.net"), asked)
    }

    @Test
    fun `no network keeps the token and does not ask the person to pair again`() = runBlocking {
        val old = token(hour)
        val s = settings(old)
        val k = keeper(s) { RenewResult.Unreachable("network_error") }
        assertEquals(PairingTokenKeeper.Outcome.FAILED, k.renewIfDue())
        assertEquals(old, s.gatewayToken)
        assertFalse(k.needsRepair.value)
    }

    @Test
    fun `an expired or refused token asks for pairing until it is done`() = runBlocking {
        val expired = keeper(settings(token(-hour))) { error("过期的不用去问") }
        assertEquals(PairingTokenKeeper.Outcome.NEEDS_REPAIR, expired.renewIfDue())
        assertTrue(expired.needsRepair.value)

        val removed = keeper(settings(token(hour))) { RenewResult.Rejected("这台设备已被移除或拉黑") }
        assertEquals(PairingTokenKeeper.Outcome.NEEDS_REPAIR, removed.renewIfDue())
        removed.onPaired()
        assertFalse(removed.needsRepair.value)
    }

    @Test
    fun `pairing again while a renewal is on its way wins`() = runBlocking {
        val s = settings(token(hour))
        val paired = token(7 * 24 * hour, "new-pairing")
        val k = keeper(s) { s.gatewayToken = paired; RenewResult.Renewed(token(7 * 24 * hour, "late")) }
        assertEquals(PairingTokenKeeper.Outcome.NOT_NEEDED, k.renewIfDue())
        assertEquals(paired, s.gatewayToken)
        assertTrue(applied.isEmpty())
    }

    @Test
    fun `renewing talks to the gateway's renew endpoint and tells a refusal from a bad network`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"capability_token":"v1.new.sig"}"""))
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"success":false,"error":"令牌无效"}"""))
            server.enqueue(MockResponse().setResponseCode(403).setBody("<html>请先登录酒店 Wi-Fi</html>"))
            val client = DevicePairingClient(restBaseUrl = server.url("/").toString())

            assertEquals(RenewResult.Renewed("v1.new.sig"), client.renew("phone-1", "v1.old.sig"))
            val request = server.takeRequest()
            assertEquals("/api/v1/pair/renew", request.path)
            val sent = JSONObject(request.body.readUtf8())
            assertEquals("phone-1", sent.getString("device_id"))
            assertEquals("v1.old.sig", sent.getString("token"))

            assertEquals(RenewResult.Rejected("令牌无效"), client.renew("phone-1", "v1.old.sig"))
            assertTrue(client.renew("phone-1", "v1.old.sig") is RenewResult.Unreachable)
        }
    }
}
