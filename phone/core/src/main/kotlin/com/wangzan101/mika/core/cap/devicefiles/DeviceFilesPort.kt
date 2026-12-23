package com.wangzan101.mika.core.cap.devicefiles

import com.wangzan101.mika.core.workspace.DeviceFilePage
import com.wangzan101.mika.core.workspace.DeviceFileImport
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.workspace.DeviceFileSearchResult

/**
 * Platform access to user-visible device files. Null path lists accessible roots.
 * Check platform permissions and allowed roots on every call; never expose app-private files.
 * List pages must be stable and contain at most [limit] entries.
 * Import only regular files into the named conversation's workspace, under its tree lock,
 * with size and storage limits and no overwrite. Remove partial files on failure or cancellation.
 * Return the actual /workspace path and size; throw SandboxError with a safe message on expected errors.
 */
interface DeviceFilesPort {
    /** May change while the task is running on a device with only Download access. */
    val available: Boolean get() = true
    suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage
    suspend fun importFile(path: String, workspace: String): DeviceFileImport
    suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult
    suspend fun updateDirectoryDescription(path: String, description: String): String =
        throw com.wangzan101.mika.core.workspace.SandboxError("unsupported", "Folder descriptions are unavailable.", true)
}
