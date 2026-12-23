package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.device.*
import com.wangzan101.mika.core.mcp.FakeRemoteTasks
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/** 亮屏/解锁:手机工具本身,和 HTTP 接口(/api/v1/device…)上的令牌、浏览器、设备权限门。 */
class PhoneDeviceToolsTest {
    private var writes = 0
    private val store = object : DeviceAccessStore {
        override val enabled = true
        override val credentialConfigured = false
        override val attemptBlocked = false
        override fun credential(): DeviceCredential? = null
        override fun beginAttempt(credential: DeviceCredential) = false
        override fun completeAttempt(credential: DeviceCredential) = Unit
    }
    private val port = object : DeviceAccessPort {
        override suspend fun state() = DeviceState(true, false, false, false, true, true)
        override suspend fun wake(): Boolean { writes++; return true }
        override suspend fun dismiss(): Boolean { writes++; return true }
        override suspend fun probeCredential(kind: CredentialKind) = CredentialProbe(false)
        override suspend fun enter(credential: DeviceCredential): Boolean { writes++; return false }
    }
    private val tools = PhoneTools(device = DeviceAccess(port, store))

    @Test fun deviceAccessAddsOnlyThreeCredentialFreeTools() = runTest {
        assertEquals(0, PhoneTools().tools.size)
        assertEquals(listOf(DeviceTools.STATE, DeviceTools.WAKE, DeviceTools.UNLOCK), tools.tools.map { it.name })
        assertTrue(tools.has("mika_device_state"))
        assertTrue(tools.has("mika_wake_device"))
        assertTrue(tools.has("mika_unlock_device"))
        val result = tools.call("mika_unlock_device", JsonObject(emptyMap()))
        assertEquals(JsonPrimitive("unlocked"), result["status"])
        assertEquals(0, writes)
        assertFalse(result.toString().contains("password"))
    }

    @Test fun credentialsAndUnknownArgumentsAreRejectedBeforeExecution() = runTest {
        for (name in listOf("mika_device_state", "mika_wake_device", "mika_unlock_device")) {
            try {
                tools.call(name, JsonObject(mapOf("pin" to JsonPrimitive("123456"))))
                fail("unexpected argument accepted")
            } catch (e: RemoteToolError) { assertFalse(e.message!!.contains("123456")) }
        }
        assertEquals(0, writes)
    }

    @Test fun deviceRoutesUseTheExistingTokenAndBrowserGuards() {
        val host = RemoteHost(FakeRemoteTasks(), { "test-token" }, 0, false, "test", device = DeviceAccess(port, store))
        fun call(token: String?, origin: String? = null): HttpResponse {
            val headers = mutableMapOf("content-type" to "application/json")
            token?.let { headers["authorization"] = "Bearer $it" }
            origin?.let { headers["origin"] = it }
            return host.handle(HttpRequest("POST", "/api/v1/device/unlock", headers, "{}".toByteArray(), java.net.InetAddress.getLoopbackAddress()))
        }
        assertEquals(401, call(null).status)
        assertEquals(401, call("incorrect").status)
        assertEquals(403, call("test-token", "https://example.com").status)
        val ok = call("test-token")
        assertEquals(200, ok.status)
        assertTrue(ok.body.toString(Charsets.UTF_8).contains("\"unlocked\""))
        assertEquals(0, writes)
    }

    @Test fun requestsWithoutDeviceAccessNeverSeeOrReachScreenRoutes() {
        val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", device = DeviceAccess(port, store))
        val from = java.net.InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        fun post(path: String, deviceAccess: Boolean) = endpoints.handle(HttpRequest("POST", path,
            mapOf("content-type" to "application/json"), "{}".toByteArray(), from), deviceAccess)
        fun get(path: String, deviceAccess: Boolean) = endpoints.handle(HttpRequest("GET", path, emptyMap(), ByteArray(0), from), deviceAccess)
        val shown = get("/api/v1", true).body.toString(Charsets.UTF_8)
        assertTrue(shown.contains("device_state") && shown.contains("device_control"))
        val hidden = get("/api/v1", false).body.toString(Charsets.UTF_8)
        assertTrue(hidden.contains("tasks"))
        assertFalse(hidden.contains("device_state"))
        assertFalse(hidden.contains("device_control"))
        // 没有设备权限时亮屏/解锁这两条路不存在
        for (path in listOf("/api/v1/device/wake", "/api/v1/device/unlock")) {
            val r = post(path, false)
            assertEquals(path, 404, r.status)
            assertFalse(r.body.toString(Charsets.UTF_8).contains("\"unlocked\""))
        }
        assertEquals(200, post("/api/v1/device/unlock", true).status)
        assertEquals(503, get("/api/v1/device", false).status)
        assertEquals(200, get("/api/v1/device", true).status)
        assertEquals(0, writes)
    }
}
