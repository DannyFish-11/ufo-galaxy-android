package com.wangzan101.mika.core.cap.devicefiles

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.*
import com.wangzan101.mika.core.workspace.DEVICE_DOWNLOAD_ROOT
import com.wangzan101.mika.core.workspace.DeviceFileEntry
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.workspace.SandboxError
import kotlinx.serialization.json.*
import java.io.IOException

internal const val DEVICE_FILES = "device_files"

internal class DeviceFilesCapability(val port: DeviceFilesPort, val workspace: () -> String) : Capability {
    override val id = DEVICE_FILES
    override val dynamicAvailability = true
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = DeviceFilesGroup.tools
    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(id))) else emptyList()
    companion object { val KEY = CapabilityKey<DeviceFilesCapability>(DEVICE_FILES) }
}

private interface DeviceFileTool : AgentTool {
    override val capability get() = DEVICE_FILES
    override val offScreen get() = true
    override fun available(ctx: ToolContext) = ctx[DeviceFilesCapability.KEY]?.port?.available == true
}

private suspend fun guardDeviceFiles(block: suspend () -> ToolExecution): ToolExecution = try { block() }
catch (e: SandboxError) { fail(e.code, e.message ?: e.code, e.recoverable) }
catch (e: SecurityException) { fail("device_access_denied", "Device file access was denied.") }
catch (e: IOException) { fail("device_file_io", "Could not access or copy the file.") }

// An empty granted folder is still a destination. Download files need importing first.
private fun fileFollowUps(entries: List<DeviceFileEntry>, scopes: List<String>): List<Verb> {
    fun granted(path: String) = path.startsWith("/folders/") &&
        path != DEVICE_DOWNLOAD_ROOT && !path.startsWith("$DEVICE_DOWNLOAD_ROOT/")
    return if (scopes.any(::granted) || entries.any { granted(it.path) }) listOf(Verb.ReadFile) else emptyList()
}

private object ListDeviceFiles : DeviceFileTool {
    override val verb = Verb.ListDeviceFiles
    override val label = "查看设备文件"
    override val risk = Risk.Read
    override val def = ToolDef("list_device_files", Prompts.tool("list_device_files"), mapOf(
        "path" to str("Directory identifier from a previous listing; omit to list accessible roots."),
        "cursor" to str("Cursor returned by the preceding listing."),
        "limit" to int("Maximum entries, 1-100 (default 100).", 1, 100),
    ), emptyList())
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = guardDeviceFiles {
        val path = a.str("path", max = 4096)
        val cursor = a.str("cursor", max = 4096)
        val limit = a.int("limit", 1, 100) ?: 100
        val page = ctx[DeviceFilesCapability.KEY]!!.port.list(path, cursor, limit)
        ToolExecution(buildJsonObject {
            put("ok", true)
            put("entries", JsonArray(page.entries.map { entry -> buildJsonObject {
                put("name", entry.name); put("path", entry.path); put("isDirectory", entry.isDirectory)
                entry.size?.let { put("size", it) }
                put("writable", entry.writable)
                entry.displayLocation?.let { put("displayLocation", it) }
                entry.description?.let {
                    put("description", it)
                    put("readable", true)
                    put("recursive", entry.recursive)
                }
            } }))
            put("truncated", page.truncated)
            page.nextCursor?.let { put("nextCursor", it) }
        }, followUpTools = fileFollowUps(page.entries, listOfNotNull(path)))
    }
}

private object UpdateDirectoryDescription : DeviceFileTool {
    override val verb = Verb.UpdateDeviceDirectoryDescription
    override val risk = Risk.Write
    override val def = ToolDef("update_device_directory_description", Prompts.tool("update_device_directory_description"), mapOf("path" to str("Existing directory identifier."), "description" to str("Short directory description.")), listOf("path", "description"))
    override suspend fun execute(a: Args, ctx: ToolContext) = guardDeviceFiles {
        val path = a.str("path", max = 4096)!!
        val saved = ctx[DeviceFilesCapability.KEY]!!.port.updateDirectoryDescription(path, a.str("description", min = 0, max = 500)!!)
        ToolExecution(buildJsonObject { put("ok", true); put("path", path); put("description", saved) })
    }
}

private object CopyDeviceFile : DeviceFileTool {
    override val verb = Verb.CopyDeviceFile
    override val label = "复制设备文件"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("copy_device_file", Prompts.tool("copy_device_file"), mapOf(
        "path" to str("File path returned by a device folder listing or search."),
    ), listOf("path"))
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = guardDeviceFiles {
        val source = a.str("path", max = 4096)!!
        val files = ctx[DeviceFilesCapability.KEY]!!
        val imported = files.port.importFile(source, files.workspace())
        ToolExecution(buildJsonObject {
            put("ok", true); put("path", imported.path); put("bytesCopied", imported.size)
        }, followUpTools = listOf(Verb.ReadFile))
    }
}

private object SearchDeviceFiles : DeviceFileTool {
    override val verb = Verb.SearchDeviceFiles
    override val label = "搜索设备文件"
    override val risk = Risk.Read
    override val def = ToolDef("search_device_files", Prompts.tool("search_device_files"), mapOf(
        "path" to str("One listed directory. Omit both path and paths to search all local folders."),
        "paths" to strArray("Multiple listed directories, instead of path.", 64),
        "name" to str("Case-insensitive filename substring."),
        "extension" to str("File extension, with or without a leading dot."),
        "modified_after" to str("Inclusive Unix timestamp in milliseconds."), "modified_before" to str("Inclusive Unix timestamp in milliseconds."),
        "max_depth" to int("Maximum directory depth, 0-10 (default 3).", 0, 10),
        "max_entries" to int("Maximum visited entries, 1-5000 (default 1000).", 1, 5000),
        "timeout_ms" to int("Time budget in milliseconds, 1-5000 (default 2000).", 1, 5000),
    ), emptyList())
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = guardDeviceFiles {
        fun timestamp(key: String): Long? = a.str(key, max = 19)?.let { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: throw SandboxError("invalid", "Invalid timestamp.", true) }
        val path = a.str("path", max = 4096)
        val paths = a.strList("paths", 1, 64, itemMax = 4096).orEmpty()
        val after = timestamp("modified_after")
        val before = timestamp("modified_before")
        if (path != null && paths.isNotEmpty() || after != null && before != null && after > before)
            throw SandboxError("invalid", "Use path or paths and a valid time range.", true)
        val query = DeviceFileSearchQuery(
            path, a.str("name", max = 255), a.str("extension", max = 255), after, before,
            a.int("max_depth", 0, 10) ?: 3, a.int("max_entries", 1, 5000) ?: 1000,
            a.int("timeout_ms", 1, 5000) ?: 2000, paths = paths,
        )
        val result = ctx[DeviceFilesCapability.KEY]!!.port.search(query)
        ToolExecution(buildJsonObject {
            put("ok", result.failed.isEmpty())
            put("visited", result.visited)
            put("truncated", result.truncated)
            put("searched", JsonArray(result.searched.map { JsonPrimitive(it) }))
            put("skipped", JsonObject(result.skipped.mapValues { JsonPrimitive(it.value) }))
            put("failed", JsonObject(result.failed.mapValues { JsonPrimitive(it.value) }))
            result.reason?.let { put("reason", it) }
            put("entries", JsonArray(result.entries.map { entry -> buildJsonObject {
                put("name", entry.name)
                put("path", entry.path)
                put("writable", entry.writable)
            } }))
        }, followUpTools = fileFollowUps(result.entries, result.searched))
    }
}

internal object DeviceFilesGroup {
    val tools: List<AgentTool> = listOf(ListDeviceFiles, SearchDeviceFiles, CopyDeviceFile, UpdateDirectoryDescription)
}
