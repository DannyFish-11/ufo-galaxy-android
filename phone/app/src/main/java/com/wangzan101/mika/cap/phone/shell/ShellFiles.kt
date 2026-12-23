package com.wangzan101.mika.cap.phone.shell

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Paths

/** Small Binder replies; paths are interpreted by the helper in its own mount namespace. */
internal object ShellFiles {
    private fun result(status: String) = Bundle().apply { putString("status", status) }
    private val flags = OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW

    private inline fun access(policy: DeviceFilePolicy, name: String? = null, block: (ParcelFileDescriptor) -> Bundle): Bundle {
        if (!policy.enabled) return result("denied")
        return try {
            // Resolve the storage alias without following a link supplied as a filename.
            val root = File(policy.root).canonicalFile
            val expected = if (name == null) root else File(root, name)
            val path = if (name == null) policy.root else "${policy.root}/$name"
            val fd = Os.open(path, flags, 0)
            try {
                val mode = Os.fstat(fd).st_mode
                if (name == null && !OsConstants.S_ISDIR(mode)) return result("not_directory")
                if (name != null && !OsConstants.S_ISREG(mode)) return result("not_file")
                ParcelFileDescriptor.dup(fd).use { copy ->
                    if (File("/proc/self/fd/${copy.fd}").canonicalFile != expected) return result("denied")
                    block(copy)
                }
            } finally { Os.close(fd) }
        } catch (e: Exception) { result(error(e)) }
    }

    private data class Item(val name: String, val size: Long, val modified: Long)

    private fun entry(path: java.nio.file.Path, policy: DeviceFilePolicy): Item? {
        // A temporary download may be renamed between readdir and lstat.
        val stat = try { Os.lstat(path.toString()) } catch (_: ErrnoException) { return null }
        val name = path.fileName.toString()
        if (!policy.allows(name, OsConstants.S_ISREG(stat.st_mode))) return null
        return Item(name, stat.st_size, stat.st_mtime * 1000)
    }

    private fun response(items: List<Item>) = result("ok").apply {
        putStringArrayList("names", ArrayList(items.map { it.name }))
        putLongArray("sizes", items.map { it.size }.toLongArray())
        putLongArray("modified", items.map { it.modified }.toLongArray())
    }

    fun list(afterName: String?, limit: Int, policy: DeviceFilePolicy): Bundle {
        if (limit !in 1..128 || (afterName != null && !policy.allows(afterName, true))) return result("invalid")
        return access(policy) { dir ->
            // Filter before selecting the page so neither names nor cursors can reveal subfolders.
            val selected = java.util.TreeMap<String, Item>()
            Files.newDirectoryStream(Paths.get("/proc/self/fd/${dir.fd}")).use { stream ->
                for (path in stream) {
                    val item = entry(path, policy) ?: continue
                    if (afterName != null && item.name <= afterName) continue
                    selected[item.name] = item
                    if (selected.size > limit + 1) selected.pollLastEntry()
                }
            }
            val page = selected.values.take(limit)
            response(page).apply { if (selected.size > limit) putString("next", page.last().name) }
        }
    }

    fun search(name: String?, extension: String?, after: Long, before: Long, maxResults: Int, budget: Int, timeout: Int,
        policy: DeviceFilePolicy,
    ): Bundle {
        if (maxResults !in 1..100 || budget !in 1..5000 || timeout !in 1..5000 ||
            (name?.length ?: 0) > 255 || (extension?.length ?: 0) > 255 || after < -1 || before < -1 ||
            (after >= 0 && before >= 0 && after > before)) return result("invalid")
        val deadline = android.os.SystemClock.elapsedRealtime() + timeout
        val matches = mutableListOf<Item>()
        var visited = 0
        var reason: String? = null
        val reply = access(policy) { dir ->
            Files.newDirectoryStream(Paths.get("/proc/self/fd/${dir.fd}")).use { stream ->
                for (path in stream) {
                    if (android.os.SystemClock.elapsedRealtime() >= deadline) { reason = "timeout"; break }
                    if (visited >= budget) { reason = "max_entries"; break }
                    visited++
                    val item = entry(path, policy) ?: continue
                    if (!name.isNullOrEmpty() && !item.name.contains(name, ignoreCase = true)) continue
                    if (!extension.isNullOrEmpty() && !item.name.endsWith("." + extension.trimStart('.'), ignoreCase = true)) continue
                    if (item.modified < after || before >= 0 && item.modified > before) continue
                    matches.add(item)
                    if (matches.size >= maxResults) { reason = "max_results"; break }
                }
            }
            response(matches).apply { putString("reason", reason) }
        }
        return reply.apply { putInt("visited", visited) }
    }

    fun open(name: String?, policy: DeviceFilePolicy): Bundle {
        if (name == null || !policy.allows(name, true)) return result("denied")
        return access(policy, name) { file ->
            result("ok").apply { putParcelable("fd", ParcelFileDescriptor.dup(file.fileDescriptor)) }
        }
    }

    private fun error(e: Exception): String = when (e) {
        is DirectoryIteratorException -> error(e.cause ?: e)
        is NoSuchFileException -> "not_found"
        is AccessDeniedException, is SecurityException -> "denied"
        is NotDirectoryException -> "not_directory"
        is ErrnoException -> when (e.errno) {
            OsConstants.ENOENT -> "not_found"
            OsConstants.EACCES, OsConstants.EPERM -> "denied"
            OsConstants.ENOTDIR -> "not_directory"
            else -> "io_error"
        }
        is IOException -> "io_error"
        else -> "io_error"
    }
}
