package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.calls.PhoneCallPort
import com.wangzan101.mika.core.calls.PhoneCallTask
import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.CredentialProbe
import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.device.DeviceAccessPort
import com.wangzan101.mika.core.device.DeviceAccessStore
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.core.device.DeviceState
import com.wangzan101.mika.core.mcp.FakeRemoteTasks
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.util.Base64

/** HTTP 接口(CLI 用)走一遍:手机工具、上传附件、取结果文件、分块导出(每块都在网关的单条消息上限以内)。 */
class RemoteHttpFlowTest {
    @get:Rule val temp = TemporaryFolder()
    private val writes = mutableListOf<String>()
    private val calls = object : PhoneCallPort {
        override suspend fun state() = buildJsonObject { put("phase", "idle") }
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?): JsonObject {
            writes += "dial:$number"; return buildJsonObject { put("ok", true) }
        }
        override suspend fun answer(callId: String) = buildJsonObject { put("ok", true) }
        override suspend fun hangup(callId: String) = buildJsonObject { put("ok", true) }
        override suspend fun takeover() = buildJsonObject { put("ok", true) }
    }
    private val store = object : DeviceAccessStore {
        override val enabled = true
        override val credentialConfigured = false
        override val attemptBlocked = false
        override fun credential(): DeviceCredential? = null
        override fun beginAttempt(credential: DeviceCredential) = false
        override fun completeAttempt(credential: DeviceCredential) = Unit
    }
    private val device = object : DeviceAccessPort {
        override suspend fun state() = DeviceState(false, true, false, false, true, true)
        override suspend fun wake(): Boolean { writes += "wake"; return true }
        override suspend fun dismiss() = true
        override suspend fun probeCredential(kind: CredentialKind) = CredentialProbe(false)
        override suspend fun enter(credential: DeviceCredential) = false
    }

    private val fake = FakeRemoteTasks()
    private val attached = mutableListOf<List<String>>()
    private val files = object : RemoteTaskFiles {
        override val uploads by lazy { PendingUploads(temp.newFolder()) }
        override fun start(conversation: String, goal: String, files: List<Upload>, launch: (String) -> RemoteTask) = error("unused")
        override fun read(taskId: String, file: TaskFile, offset: Long) = "hello".toByteArray().copyOfRange(offset.toInt(), 5)
    }
    private val tasks = object : RemoteTasks by fake {
        override val fileAccess = files
        override fun scope(owner: String): RemoteTasks {
            val scoped = fake.scope(owner)
            return object : RemoteTasks by scoped {
                override val fileAccess = files.scope(owner)
                override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): StartOutcome {
                    attached += attachments
                    return scoped.start(goal, conversation, requestId, emptyList())
                }
            }
        }
    }
    private var events: List<com.wangzan101.mika.core.run.record.RunEvent> = emptyList()
    private val records = object : RunExportSource {
        override fun load(id: String) = if (fake.tasks.containsKey(id))
            RunExportLookup.Found(RunExportRecord(id, "mcp-c", null, null, events)) else RunExportLookup.Missing
    }
    private val endpoints by lazy { RemoteEndpoints(tasks, "test", device = DeviceAccess(device, store), calls = calls,
        records = records) }

    private fun http(method: String, path: String, body: String? = null): Pair<Int, JsonObject> {
        val r = endpoints.handle(HttpRequest(method, "/api/v1$path", mapOf("content-type" to "application/json"),
            (body ?: "").toByteArray(), InetAddress.getLoopbackAddress()))
        return r.status to Json.parseToJsonElement(r.body.decodeToString()).jsonObject
    }

    private fun start(goal: String, attachments: List<String> = emptyList()): String {
        val ids = attachments.joinToString(",") { "\"$it\"" }
        val (code, task) = http("POST", "/tasks", """{"goal":"$goal","attachments":[$ids]}""")
        assertEquals(201, code)
        return task.getValue("task_id").jsonPrimitive.content
    }

    @Test fun httpReachesThePhoneTools() {
        val caps = http("GET", "").second.getValue("capabilities").jsonArray.map { it.jsonPrimitive.content }
        assertTrue(caps.containsAll(listOf("device_control", "calls")))
        assertEquals(200, http("POST", "/device/wake", "{}").first)
        assertEquals("idle", http("GET", "/calls").second.getValue("phase").jsonPrimitive.content)
        assertEquals(200, http("POST", "/calls/dial", """{"number":"10086"}""").first)
        assertEquals(listOf("wake", "dial:10086"), writes)
        // 参数校验和手机工具同一份:未知字段拒绝,不碰手机
        val (code, error) = http("POST", "/device/wake", """{"pin":"1234"}""")
        assertEquals(400, code)
        assertEquals("invalid_argument", error.getValue("error").jsonObject.getValue("code").jsonPrimitive.content)
        assertEquals(listOf("wake", "dial:10086"), writes)
    }

    @Test fun uploadsAttachAndResultFilesDownloadInChunks() {
        val (created, upload) = http("POST", "/uploads", """{"name":"a.txt","size":2}""")
        assertEquals(201, created)
        val id = upload.getValue("upload_id").jsonPrimitive.content
        val data = Base64.getEncoder().encodeToString(byteArrayOf(1, 2))
        assertEquals("2", http("POST", "/uploads/$id", """{"offset":0,"data":"$data"}""").second.getValue("next_offset").jsonPrimitive.content)
        val task = start("use it", listOf(id))
        assertEquals(listOf(listOf(id)), attached)

        fake.tasks[task] = fake.tasks.getValue(task).copy(files = listOf(TaskFile("out", "out.txt", 5)))
        val chunk = endpoints.handle(HttpRequest("GET", "/api/v1/tasks/$task/files/out", emptyMap(), byteArrayOf(),
            InetAddress.getLoopbackAddress(), query = "offset=1")).body.decodeToString().let { Json.parseToJsonElement(it).jsonObject }
        assertEquals("ello", String(Base64.getDecoder().decode(chunk.getValue("data").jsonPrimitive.content)))
        assertEquals("5", chunk.getValue("size").jsonPrimitive.content)

        val (code, export) = http("GET", "/tasks/$task/export")
        assertEquals(200, code)
        assertEquals(task, export.getValue("task_id").jsonPrimitive.content)
    }

    @Test fun largeExportsArriveInChunksUnderTheRelayLimit() {
        val task = start("big")
        events = List(300) { com.wangzan101.mika.core.run.record.RunEvent.Observed(it.toLong(), it, "屏幕".repeat(2000)) }
        val whole = http("GET", "/tasks/$task/export").second.toString().toByteArray()
        assertTrue(whole.size > 2 * RemoteTaskService.EXPORT_CHUNK_BYTES)

        val joined = java.io.ByteArrayOutputStream()
        var offset: Long? = 0
        var chunks = 0
        while (offset != null) {
            val raw = endpoints.handle(HttpRequest("GET", "/api/v1/tasks/$task/export", emptyMap(), byteArrayOf(),
                InetAddress.getLoopbackAddress(), query = "offset=$offset")).body
            assertTrue(raw.size < RelayLimit)
            val chunk = Json.parseToJsonElement(raw.decodeToString()).jsonObject
            joined.write(Base64.getDecoder().decode(chunk.getValue("data").jsonPrimitive.content))
            offset = chunk.getValue("next_offset").jsonPrimitive.content.toLongOrNull()
            chunks++
        }
        assertTrue(chunks > 2)
        assertEquals(Json.parseToJsonElement(whole.decodeToString()), Json.parseToJsonElement(joined.toByteArray().decodeToString()))
    }

    private companion object { const val RelayLimit = 1_048_576 }
}
