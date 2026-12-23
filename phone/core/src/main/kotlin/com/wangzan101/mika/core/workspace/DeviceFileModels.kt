package com.wangzan101.mika.core.workspace

const val DEVICE_DOWNLOAD_ROOT = "/folders/download"

/** A device-visible entry. [path] is an opaque identifier understood by this port. */
data class DeviceFileEntry(
    val name: String, val path: String, val isDirectory: Boolean,
    val size: Long? = null, val modifiedAt: Long? = null, val writable: Boolean = false,
    val displayLocation: String? = null, val description: String? = null, val recursive: Boolean = false,
    /** Provider identity for deduplicating overlapping trees. Never sent to the model. */
    val identity: String = path,
)
data class DeviceFilePage(
    val entries: List<DeviceFileEntry>, val nextCursor: String? = null, val truncated: Boolean = nextCursor != null,
)

data class DeviceFileImport(val path: String, val size: Long)
data class DeviceFileSearchQuery(
    val path: String?,
    val name: String?,
    val extension: String?,
    val modifiedAfter: Long?,
    val modifiedBefore: Long?,
    val maxDepth: Int,
    val maxEntries: Int,
    val timeoutMs: Int,
    val includeDirectories: Boolean = false,
    val paths: List<String> = emptyList(),
    val maxResults: Int = 100,
)
data class DeviceFileSearchResult(
    val entries: List<DeviceFileEntry>, val visited: Int, val truncated: Boolean, val reason: String? = null,
    val searched: List<String> = emptyList(), val skipped: Map<String, String> = emptyMap(),
    val failed: Map<String, String> = emptyMap(),
)
