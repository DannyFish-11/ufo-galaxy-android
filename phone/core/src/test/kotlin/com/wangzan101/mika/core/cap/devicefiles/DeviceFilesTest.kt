package com.wangzan101.mika.core.cap.devicefiles

import com.wangzan101.mika.core.workspace.DeviceFileEntry
import com.wangzan101.mika.core.workspace.DeviceFilePage
import com.wangzan101.mika.core.workspace.DeviceFileImport
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.workspace.DeviceFileSearchResult
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.sandbox.FakeSandbox
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.run.*
import com.wangzan101.mika.core.tool.ActionPass
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.workspace.SandboxError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class DeviceFilesTest {
    internal class Port : DeviceFilesPort {
        var listed: Triple<String?, String?, Int>? = null
        var imported: Pair<String, String>? = null
        override var available = true
        var fail = false
        var saved: Pair<String, String>? = null
        override suspend fun updateDirectoryDescription(path: String, description: String): String {
            saved = path to description
            return description
        }
        var query: DeviceFileSearchQuery? = null
        override suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult {
            this.query = query
            return DeviceFileSearchResult(listOf(DeviceFileEntry("a.txt", "/folders/docs/a.txt", false)), 12, true, "max_entries")
        }
        override suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage {
            listed = Triple(path, cursor, limit)
            return DeviceFilePage(listOf(DeviceFileEntry("a.txt", "/folders/docs/a.txt", false, 3)), "next")
        }
        override suspend fun importFile(path: String, workspace: String): DeviceFileImport {
            if (fail) throw SandboxError("denied", "Access denied", true)
            imported = path to workspace
            return DeviceFileImport("/workspace/inbox/a.txt", 3)
        }
    }
    private fun call(name: String, args: String) = Part.ToolCall("1", name, args)
    private fun spec(origin: RunOrigin = RunOrigin.Ui, attendance: Attendance = Attendance.Present, readOnly: Boolean = false, groupChat: Boolean = false) =
        RunSpec(RunId("test"), "test", "test", provenance = RunProvenance(origin, attendance, groupChat), readOnly = readOnly)

    @Test fun availabilityIsLimitedToOwnerTasks() {
        val port = Port()
        fun names(spec: RunSpec) = toolDispatcher(FakeScreen(), deviceFiles = port, runSpec = spec).definitions().map { it.name }
        assertFalse(toolDispatcher(FakeScreen()).definitions().any { it.name == "list_device_files" })
        assertTrue("list_device_files" in names(spec()))
        assertTrue("copy_device_file" in names(spec()))
        assertFalse("copy_device_file" in names(spec(readOnly = true)))
        for (origin in listOf(RunOrigin.Channel, RunOrigin.Trigger)) assertTrue("list_device_files" in names(spec(origin)))
        assertTrue("list_device_files" in names(spec(attendance = Attendance.Unattended)))
        assertFalse("list_device_files" in names(spec(RunOrigin.Mcp)))
        assertFalse("list_device_files" in names(spec(RunOrigin.Channel, groupChat = true)))
        val child = toolDispatcher(FakeScreen(), web = com.wangzan101.mika.core.cap.web.FakeWebPort(), deviceFiles = port, runSpec = spec(RunOrigin.Child))
        assertFalse(child.definitions().any { it.name == "list_device_files" })
    }

    @Test fun discoveringGrantedFoldersOpensFileToolsAndInstructionsForTheNextTurn() = runTest {
        val docs = DeviceFileEntry("Docs", "/folders/docs", true)
        val download = DeviceFileEntry("Download", "/folders/download", true)
        val port = object : DeviceFilesPort by Port() {
            override suspend fun list(path: String?, cursor: String?, limit: Int) = DeviceFilePage(
                when (path) {
                    null -> listOf(download, docs)
                    "/folders" -> listOf(download)
                    docs.path -> emptyList()
                    else -> listOf(DeviceFileEntry("a.txt", "${download.path}/a.txt", false))
                },
            )

            override suspend fun search(query: DeviceFileSearchQuery) = if (query.path == null) {
                DeviceFileSearchResult(listOf(DeviceFileEntry("a.txt", "${docs.path}/a.txt", false)), 1, false)
            } else {
                DeviceFileSearchResult(emptyList(), 0, false, searched = listOfNotNull(query.path))
            }
        }
        val fileTools = setOf("read_file", "write_file", "edit_file", "share_file")
        suspend fun checkTurn(request: Part.ToolCall, opens: Boolean, sandbox: FakeSandbox = FakeSandbox()) {
            val tools = toolDispatcher(FakeScreen(), sandbox = sandbox, deviceFiles = port, runSpec = spec())
            tools.preload("查看手机文件夹", emptyList())
            assertTrue(tools.offeredNow().none { it.name in fileTools })
            val result = tools.execute(request, ActionPass())
            assertEquals("true", result.content.getValue("ok").jsonPrimitive.content)
            val next = tools.offeredNow()
            assertEquals(opens, "sandbox" in tools.expanded)
            assertEquals(if (opens) fileTools else emptySet<String>(), next.map { it.name }.intersect(fileTools))
            assertEquals(opens, tools.promptSections(next).any { "share_file with folderPath" in it })
        }
        checkTurn(call("list_device_files", "{}"), true)
        checkTurn(call("list_device_files", """{"path":"/folders/docs"}"""), true)
        checkTurn(call("search_device_files", "{}"), true)
        checkTurn(call("search_device_files", """{"path":"/folders/docs"}"""), true)
        checkTurn(call("list_device_files", """{"path":"/folders"}"""), false)
        checkTurn(call("list_device_files", """{"path":"/folders/download"}"""), false)
        checkTurn(call("search_device_files", """{"path":"/folders/download"}"""), false)
        checkTurn(call("list_device_files", "{}"), false, FakeSandbox(SandboxStatus.Unsupported("unsupported")))
    }

    @Test fun downloadOnlyToolsFollowConnectionWithoutASandbox() = runTest {
        val port = Port()
        val sandbox = FakeSandbox(SandboxStatus.Unsupported("unsupported"))
        val tools = toolDispatcher(FakeScreen(), deviceFiles = port, sandbox = sandbox)
        val names = setOf("list_device_files", "search_device_files", "copy_device_file", "update_device_directory_description")
        assertTrue(tools.definitions().map { it.name }.containsAll(names))
        assertFalse(tools.definitions().any { it.name == "read_file" })
        port.available = false
        assertFalse(tools.definitions().any { it.name in names })
        val copy = call("copy_device_file", """{"path":"/folders/download/note.txt"}""")
        tools.execute(copy, ActionPass())
        assertNull(port.imported)
        port.available = true
        tools.execute(copy, ActionPass())
        assertEquals("/folders/download/note.txt", port.imported?.first)
    }

    @Test fun searchForwardsFiltersAndReportsTruncation() = runTest {
        val port = Port()
        val dispatcher = toolDispatcher(FakeScreen(), deviceFiles = port)
        val response = dispatcher.execute(call("search_device_files", """{"path":"/folders/docs","name":"report","extension":"pdf","modified_after":"1700000000000","max_depth":2,"max_entries":12,"timeout_ms":500}"""), ActionPass()).content
        assertEquals(DeviceFileSearchQuery("/folders/docs", "report", "pdf", 1700000000000, null, 2, 12, 500), port.query)
        assertEquals("true", response.getValue("truncated").jsonPrimitive.content)
        assertEquals("max_entries", response.getValue("reason").jsonPrimitive.content)
        val match = response.getValue("entries").jsonArray.single().jsonObject
        assertEquals("/folders/docs/a.txt", match.getValue("path").jsonPrimitive.content)
        assertEquals("false", match.getValue("writable").jsonPrimitive.content)
    }

    @Test fun searchAcceptsMultipleFoldersOrAllAndDescriptionCanBeCleared() = runTest {
        val port = Port()
        val tools = toolDispatcher(FakeScreen(), deviceFiles = port)
        tools.execute(call("search_device_files", """{"paths":["/folders/a","/folders/b"]}"""), ActionPass())
        assertEquals(listOf("/folders/a", "/folders/b"), port.query?.paths)
        tools.execute(call("search_device_files", "{}"), ActionPass())
        assertNull(port.query!!.path)
        assertTrue(port.query!!.paths.isEmpty())
        tools.execute(call("update_device_directory_description", """{"path":"/folders/a","description":""}"""), ActionPass())
        assertEquals("/folders/a" to "", port.saved)
    }

    @Test fun listAndImportForwardArgumentsAndErrors() = runTest {
        val port = Port()
        val dispatcher = toolDispatcher(FakeScreen(), deviceFiles = port, workspace = { "conversation" })
        val list = dispatcher.execute(call("list_device_files", """{"path":"/folders/docs","cursor":"a","limit":2}"""), ActionPass()).content
        assertEquals(Triple("/folders/docs", "a", 2), port.listed)
        assertEquals("next", list.getValue("nextCursor").jsonPrimitive.content)
        assertEquals("/folders/docs/a.txt", list.getValue("entries").jsonArray.single().jsonObject.getValue("path").jsonPrimitive.content)
        val copied = dispatcher.execute(call("copy_device_file", """{"path":"/folders/docs/a.txt"}"""), ActionPass()).content
        assertEquals("/folders/docs/a.txt" to "conversation", port.imported)
        assertEquals("/workspace/inbox/a.txt", copied.getValue("path").jsonPrimitive.content)
        port.fail = true
        val failure = dispatcher.execute(call("copy_device_file", """{"path":"bad"}"""), ActionPass()).content
        assertEquals("denied", failure.getValue("error").jsonPrimitive.content)
    }
}
