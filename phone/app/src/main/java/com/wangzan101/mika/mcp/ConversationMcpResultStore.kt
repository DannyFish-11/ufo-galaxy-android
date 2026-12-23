package com.wangzan101.mika.mcp

import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.core.cap.mcp.McpResultStore
import com.wangzan101.mika.core.workspace.SandboxPaths
import java.util.UUID

/**
 * 外部 MCP 工具的长结果和结果里的二进制(图片、音频、文件)写进当前任务工作区,模型可以用 read_file 等工具读。
 * 只写 `mcp-results/`,文件名里的 server/tool 只保留安全字符。
 */
class ConversationMcpResultStore(
    private val dirs: SandboxDirs,
    private val workspace: WorkspaceKey,
) : McpResultStore {
    constructor(dirs: SandboxDirs, conversationId: String) : this(dirs, WorkspaceKey.Conversation(conversationId))

    override fun save(serverId: String, toolName: String, content: String): String =
        write(serverId, toolName, "txt", content.toByteArray(Charsets.UTF_8))

    override fun saveBytes(serverId: String, toolName: String, bytes: ByteArray, mimeType: String): String =
        write(serverId, toolName, extension(mimeType), bytes)

    private fun write(serverId: String, toolName: String, ext: String, bytes: ByteArray): String {
        val ws = dirs.workspace(workspace)
        dirs.ensureBindSources(ws)
        val server = serverId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val tool = toolName.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val rel = "mcp-results/$server-$tool-${UUID.randomUUID()}.$ext"
        dirs.gate.createNew(ws, rel).use { it.write(bytes) }
        return "${SandboxPaths.WORKSPACE}/$rel"
    }

    companion object {
        private val EXTENSIONS = mapOf(
            "image/png" to "png", "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/webp" to "webp",
            "image/gif" to "gif", "image/svg+xml" to "svg", "image/bmp" to "bmp",
            "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/wav" to "wav", "audio/x-wav" to "wav",
            "audio/ogg" to "ogg", "audio/webm" to "webm", "audio/mp4" to "m4a", "audio/aac" to "aac", "audio/flac" to "flac",
            "application/pdf" to "pdf", "application/zip" to "zip", "application/json" to "json",
            "text/plain" to "txt", "text/csv" to "csv", "text/html" to "html",
        )

        /** 按 mime 给扩展名,让 read_file / 看图 / 播放这些工具认得出类型;不认识的用 bin。 */
        internal fun extension(mimeType: String): String =
            EXTENSIONS[mimeType.substringBefore(';').trim().lowercase()] ?: "bin"
    }
}
