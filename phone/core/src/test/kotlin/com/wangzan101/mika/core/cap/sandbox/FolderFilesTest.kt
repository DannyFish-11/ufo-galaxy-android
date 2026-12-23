package com.wangzan101.mika.core.cap.sandbox

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.run.*
import com.wangzan101.mika.core.tool.ActionPass
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.workspace.SandboxError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class FolderFilesTest {
    private val fake = FakeSandbox()
    private val port = object : FolderFiles {
        var bytes = "日语学习：每天练习十分钟。".toByteArray()
        var expected: String? = null
        var writes = 0
        override fun read(path: String) = bytes
        override fun write(path: String, content: ByteArray, expectedHash: String?, append: Boolean): ByteArray {
            writes++; expected = expectedHash; bytes = if (append) bytes + content else content; return bytes
        }
    }
    private val sandbox = object : SandboxPort by fake { override val folderFiles = port }
    private fun spec(origin: RunOrigin = RunOrigin.Ui, attendance: Attendance = Attendance.Present, readOnly: Boolean = false, groupChat: Boolean = false) =
        RunSpec(RunId("test"), "test", "test", provenance = RunProvenance(origin, attendance, groupChat, ownerParent = origin == RunOrigin.Child), readOnly = readOnly)
    private fun dispatcher(spec: RunSpec = spec()) = toolDispatcher(FakeScreen(), web = com.wangzan101.mika.core.cap.web.FakeWebPort(), sandbox = sandbox,
        deviceFiles = com.wangzan101.mika.core.cap.devicefiles.DeviceFilesTest.Port(), runSpec = spec, workspace = { "notes" })
    private fun call(name: String, args: JsonObject) = Part.ToolCall("test", name, args.toString())

    @Test fun downloadRequiresImportEvenForText() = runTest {
        val d = dispatcher()
        val read = d.execute(call("read_file", buildJsonObject { put("path", "/folders/download/study.md") }), ActionPass()).content
        assertEquals(JsonPrimitive("import_required"), read["error"])
        val write = d.execute(call("write_file", buildJsonObject {
            put("path", "/folders/download/study.md"); put("content", "x")
        }), ActionPass()).content
        assertEquals(JsonPrimitive("import_required"), write["error"])
        assertEquals(0, port.writes)
    }

    @Test fun readsUnicodeAndPassesRevisionToWrite() = runTest {
        val d = dispatcher()
        val read = d.execute(call("read_file", buildJsonObject { put("path", "/folders/test/study.md"); put("limit", 4) }), ActionPass()).content
        assertEquals("日", read["content"]!!.jsonPrimitive.content)
        assertEquals(3, read["nextOffset"]!!.jsonPrimitive.int)
        val hash = read["sha256"]!!.jsonPrimitive.content
        assertEquals(FolderFiles.hash(port.bytes), hash)
        val result = d.execute(call("write_file", buildJsonObject {
            put("path", "/folders/test/study.md"); put("content", "复习あいうえお"); put("expectedSha256", hash)
        }), ActionPass()).content
        assertEquals(JsonPrimitive(true), result["ok"])
        assertEquals(hash, port.expected)
        assertEquals("复习あいうえお", port.bytes.toString(Charsets.UTF_8))
    }

    @Test fun folderAccessIsForOwnerTasksOnly() = runTest {
        // 机主自己的任务(手机上、私聊渠道、定时)都能用;群聊、电脑、子任务不能
        for (s in listOf(spec(RunOrigin.Channel), spec(RunOrigin.Trigger, Attendance.Unattended), spec(attendance = Attendance.Unattended)))
            assertTrue(dispatcher(s).definitions().any { it.name == "list_device_files" })
        for (s in listOf(spec(RunOrigin.Channel, groupChat = true), spec(RunOrigin.Mcp), spec(RunOrigin.Child))) {
            val d = dispatcher(s)
            assertFalse(d.definitions().any { it.name == "list_device_files" })
            val r = d.execute(call("write_file", buildJsonObject { put("path", "/folders/test/a.md"); put("content", "x") }), ActionPass()).content
            assertNotEquals(JsonPrimitive(true), r["ok"])
        }
        assertEquals(0, port.writes)
        assertFalse(dispatcher(spec(readOnly = true)).definitions().any { it.name == "write_file" })
        assertTrue(dispatcher().definitions().any { it.name == "list_device_files" })
    }

    @Test fun exportsGeneratedTextWithoutSendingItToDownloads() = runTest {
        fake.workspaceDir("notes").resolve("summary.md").writeText("# 学习计划\n先练发音，再练书写。")
        val r = dispatcher().execute(call("share_file", buildJsonObject {
            put("path", "/workspace/summary.md"); put("folderPath", "/folders/test/summary.md")
        }), ActionPass()).content
        assertEquals(r.toString(), JsonPrimitive(true), r["ok"])
        assertEquals(JsonPrimitive("/folders/test/summary.md"), r["savedAs"])
        assertTrue(fake.shared.isEmpty())
        assertEquals(1, port.writes)
        fake.workspaceDir("notes").resolve("binary.bin").writeBytes(byteArrayOf(0, 1))
        val refused = dispatcher().execute(call("share_file", buildJsonObject {
            put("path", "/workspace/binary.bin"); put("folderPath", "/folders/test/binary.bin")
        }), ActionPass()).content
        assertEquals(JsonPrimitive("not_text"), refused["error"])
        assertNull(refused["savedAs"])
        assertEquals(1, port.writes)
    }

    @Test fun rejectsTraversalAndOversizeBeforeWriting() = runTest {
        for (path in listOf("/sdcard/x", "/folders/a/../b", "/folders/a//b", "/folders/a/.", "/folders/a/a\\b", "/folders/a/x\u0000")) {
            try { FolderFiles.parts(path); fail(path) } catch (_: SandboxError) { }
        }
        val result = dispatcher().execute(call("write_file", buildJsonObject {
            put("path", "/folders/test/large.md"); put("content", "中".repeat(FolderFiles.MAX_BYTES / 3 + 1))
        }), ActionPass()).content
        assertEquals(JsonPrimitive("file_too_large"), result["error"])
        assertEquals(0, port.writes)
    }
}
