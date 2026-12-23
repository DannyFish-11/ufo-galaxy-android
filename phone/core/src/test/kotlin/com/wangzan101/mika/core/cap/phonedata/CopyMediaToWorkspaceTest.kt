package com.wangzan101.mika.core.cap.phonedata

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.sandbox.FakeSandbox
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.execute
import com.wangzan101.mika.core.workspace.DeviceFileImport
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 相册里找到的照片按 id 直接进本对话的工作区,不经图库界面。 */
class CopyMediaToWorkspaceTest {
    private val port = object : PhoneDataPort {
        override suspend fun read(kind: String, args: JsonObject) = buildJsonObject {
            put("ok", true); put("files", buildJsonArray { add(buildJsonObject { put("id", "41"); put("name", "receipt.jpg") }) })
        }
        override suspend fun write(kind: String, args: JsonObject) = error("no writes")
        override suspend fun sendSms(to: String, text: String, sim: String?) = error("no sms")
    }
    private val copied = mutableListOf<Pair<String, String>>()
    private val media = MediaImporter { id, workspace ->
        if (id == "404") throw IllegalArgumentException("No media item 404")
        copied += id to workspace
        DeviceFileImport("/workspace/inbox/receipt-${id.substringAfterLast('/')}.jpg", 1000L)
    }

    private fun call(name: String, args: JsonObject) = Part.ToolCall("c$name", name, args.toString())
    private fun dispatcher() = toolDispatcher(FakeScreen(), sandbox = FakeSandbox(), workspace = { "conv1" }, phoneData = port, mediaImporter = media)

    @Test fun copiesFoundMediaIntoTheConversationWorkspace() = runTest {
        val d = dispatcher()
        d.execute(call("phone_data_read", buildJsonObject { put("kind", "media"); put("type", "image") }))
        assertTrue(d.offeredNow().any { it.name == "copy_media_to_workspace" })
        val r = d.execute(call("copy_media_to_workspace", buildJsonObject {
            put("ids", buildJsonArray { add("41"); add("content://media/external/file/42"); add("404") })
        })).content
        assertEquals(JsonPrimitive(true), r["ok"])
        assertEquals(2, r["copied"]!!.jsonPrimitive.int)
        val files = r["files"]!!.jsonArray.map { it.jsonObject }
        assertEquals("/workspace/inbox/receipt-41.jpg", files[0]["path"]!!.jsonPrimitive.content)
        assertTrue(files[2]["error"]!!.jsonPrimitive.content.contains("404"))
        assertEquals(listOf("41" to "conv1", "content://media/external/file/42" to "conv1"), copied)
    }

    @Test fun notOfferedWithoutAnImporter() = runTest {
        val d = toolDispatcher(FakeScreen(), sandbox = FakeSandbox(), workspace = { "conv1" }, phoneData = port)
        d.execute(call("phone_data_read", buildJsonObject { put("kind", "media") }))
        assertTrue(d.offeredNow().none { it.name == "copy_media_to_workspace" })
    }
}
