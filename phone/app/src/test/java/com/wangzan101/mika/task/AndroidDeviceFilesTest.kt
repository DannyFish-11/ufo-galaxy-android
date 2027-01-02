package com.wangzan101.mika.task

import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.workspace.DeviceFileEntry
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.workspace.DeviceFileSearchResult
import com.wangzan101.mika.core.workspace.SandboxError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AndroidDeviceFilesTest {
    private val query = DeviceFileSearchQuery(null, null, null, null, null, 3, 20, 500)
    private val roots = mapOf("/folders/a" to true, "/folders/b" to true, "/folders/cloud" to false)
    private fun spec(
        origin: RunOrigin = RunOrigin.Ui, groupChat: Boolean = false, ownerParent: Boolean = false,
        readOnly: Boolean = false, capabilities: Set<String>? = null,
    ) = RunSpec(
        RunId("test"), "test", "test",
        provenance = RunProvenance(origin, Attendance.Present, groupChat, ownerParent),
        capabilities = capabilities, readOnly = readOnly,
    )

    @Test fun disconnectRemovesOnlyDownloadAndSameNameRootsKeepTheirDescriptions() {
        val grants = listOf(DeviceFileEntry("Notes", "/folders/a", true), DeviceFileEntry("Notes", "/folders/b", true))
        val first = rootPage(grants, true, null, 1) { "About $it" }
        assertEquals("About /folders/a", first.entries.single().description)
        val rest = rootPage(grants, false, first.nextCursor, 10) { "About $it" }
        assertEquals("About /folders/b", rest.entries.single().description)
        assertNull(rest.nextCursor)
        val connected = rootPage(grants, true, null, 10) { "About $it" }
        assertEquals("About /folders/download", connected.entries.last().description)
        assertFalse(connected.entries.last().recursive || connected.entries.last().writable)
    }

    @Test fun unsupportedAndRestrictedSandboxesExcludeTreeGrants() {
        assertFalse(allowsFolderGrants(SandboxStatus.Unsupported("unsupported"), spec()))
        assertFalse(allowsFolderGrants(SandboxStatus.Ready(false), spec(capabilities = setOf("sandbox"))))
        assertFalse(allowsFolderGrants(SandboxStatus.Ready(false), spec(capabilities = setOf("phone"))))
        assertTrue(allowsFolderGrants(SandboxStatus.NotInstalled, spec()))
        assertTrue(allowsFolderGrants(SandboxStatus.Ready(false), spec(capabilities = setOf("device_files"))))
        assertTrue(allowsFolderGrants(SandboxStatus.Ready(false), spec(capabilities = setOf("device_files", "sandbox"))))
    }

    @Test fun folderGrantsUseTheSameOwnerTaskRulesAsCoreDeviceFiles() {
        val ready = SandboxStatus.Ready(false)
        // Owner tasks: phone UI, owner private channel, scheduled trigger.
        for (s in listOf(spec(), spec(RunOrigin.Channel), spec(RunOrigin.Trigger, readOnly = false)))
            assertTrue("$s", allowsFolderGrants(ready, s) && allowsDeviceFiles(s))
        // Group chats, computer MCP tasks, and every child task (even of an owner task) never get device files.
        for (s in listOf(
            spec(RunOrigin.Channel, groupChat = true),
            spec(RunOrigin.Trigger, groupChat = true),
            spec(RunOrigin.Mcp),
            spec(RunOrigin.Child, ownerParent = true),
            spec(RunOrigin.Child, ownerParent = true, capabilities = setOf("phone", "web", "sandbox")),
            spec(readOnly = true),
        )) assertFalse("$s", allowsFolderGrants(ready, s) || allowsDeviceFiles(s))
        // A restricted run must opt into the device_files capability explicitly.
        assertFalse(allowsFolderGrants(ready, spec(capabilities = setOf("sandbox"))))
        assertFalse(allowsDeviceFiles(spec(capabilities = setOf("sandbox"))))
        assertFalse(allowsDeviceFiles(spec(readOnly = true, capabilities = setOf("device_files"))))
    }

    @Test fun offlineDownloadIsNotAdvertisedAsASearchRoot() {
        assertEquals(roots, deviceSearchRoots(roots, downloadAvailable = false))
        assertEquals(roots + ("/folders/download" to true), deviceSearchRoots(roots, downloadAvailable = true))
        assertTrue("/folders/download" !in deviceSearchRoots(emptyMap(), downloadAvailable = false))
    }

    @Test fun helperFilenamesAreValidatedAndMismatchedMetadataArraysAreIgnored() {
        val names = listOf(
            "report.pdf", "../escape.txt", "QQ/chat.txt", "dir\\x", ".", "..", "", "ctrl\u0001name",
            "null\u0000name", "notes.txt",
        )
        val entries = parseDownloadEntries(
            names,
            longArrayOf(10, 11, 12, 13, 14, 15, 16, 17, 18, 19),
            longArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 20),
        )
        assertEquals(listOf("report.pdf", "notes.txt"), entries.map { it.name })
        assertEquals(listOf("/folders/download/report.pdf", "/folders/download/notes.txt"), entries.map { it.path })
        assertEquals(listOf(10L, 19L), entries.map { it.size })
        assertEquals(listOf(1L, 20L), entries.map { it.modifiedAt })
        assertTrue(entries.none { it.isDirectory })
        val error = assertThrows(SandboxError::class.java) { parseDownloadEntries(null, null, null) }
        assertEquals("helper_error", error.code)
        val mismatched = parseDownloadEntries(listOf("a.txt", "b.txt"), longArrayOf(5), longArrayOf(1, 2))
        assertEquals(listOf(null, null), mismatched.map { it.size })
        assertEquals(listOf(1L, 2L), mismatched.map { it.modifiedAt })
        assertTrue(parseDownloadEntries(listOf("bad/name", ".."), null, null).isEmpty())
    }

    @Test fun helperFailureMessagesExplainHowToRecover() {
        assertTrue(helperStatusMessage("helper_unavailable").contains("Reconnect"))
        assertTrue(helperStatusMessage("helper_unavailable").contains("update Galaxy"))
        assertTrue(helperStatusMessage("helper_incompatible").contains("incompatible"))
        assertTrue(helperStatusMessage("helper_incompatible").contains("Update Galaxy"))
        assertTrue(helperStatusMessage("policy_unsynced").contains("not synced"))
        assertTrue(helperStatusMessage("policy_unsynced").contains("Toggle"))
        assertTrue(helperStatusMessage("policy_changed").contains("changed"))
        assertTrue(helperStatusMessage("policy_disabled").contains("turned off"))
        assertTrue(helperStatusMessage("denied").contains("denied"))
        assertEquals("Could not access the device file (unknown).", helperStatusMessage("unknown"))
    }

    @Test fun revokedGrantCannotFallBackToDownloadOrAnotherGrant() = runTest {
        val result = searchDirectories(query.copy(path = "/folders/removed/notes"),
            roots + ("/folders/download" to true), { 0L }) { error("unexpected read") }
        assertEquals("folder_access_denied", result.failed["/folders/removed/notes"])
        assertTrue(result.searched.isEmpty())
    }

    @Test fun sharedBudgetsDeduplicateOverlappingGrantsAndSkipRemoteProviders() = runTest {
        var time = 0L
        val result = searchDirectories(query, roots, { time }) { scope ->
            if (scope.path == "/folders/b") {
                assertEquals(10, scope.maxEntries)
                assertEquals(99, scope.maxResults)
                assertEquals(300, scope.timeoutMs)
            }
            time += 200
            val file = DeviceFileEntry("same.txt", "${scope.path}/same.txt", false, identity = "provider:123")
            DeviceFileSearchResult(listOf(file), 10, false)
        }
        assertEquals(listOf("/folders/a", "/folders/b"), result.searched)
        assertEquals("explicit_selection_required", result.skipped["/folders/cloud"])
        assertEquals(1, result.entries.size)
        assertEquals(20, result.visited)
    }

    @Test fun explicitRemoteSearchReportsRevokedFolderAndRemainingScope() = runTest {
        val request = query.copy(paths = listOf("/folders/a", "/folders/cloud", "/folders/b"))
        val result = searchDirectories(request, roots, { 0L }) { scope ->
            if (scope.path == "/folders/a") throw SandboxError("folder_access_denied", "Revoked", true)
            DeviceFileSearchResult(emptyList(), 20, true, "max_entries")
        }
        assertEquals("folder_access_denied", result.failed["/folders/a"])
        assertEquals(listOf("/folders/cloud"), result.searched)
        assertTrue(result.truncated)
        assertEquals("max_entries", result.skipped["/folders/b"])
    }
}
