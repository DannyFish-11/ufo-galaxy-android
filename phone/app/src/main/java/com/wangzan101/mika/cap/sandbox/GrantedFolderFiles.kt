package com.wangzan101.mika.cap.sandbox

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.SystemClock
import android.provider.DocumentsContract as Docs
import com.wangzan101.mika.core.workspace.DeviceFileEntry
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.workspace.DeviceFileSearchResult
import com.wangzan101.mika.core.workspace.DeviceFilePage
import com.wangzan101.mika.core.cap.sandbox.FolderFiles
import com.wangzan101.mika.core.workspace.SandboxError
import com.wangzan101.mika.settings.DeviceDirectoryStore
import com.wangzan101.mika.settings.DeviceDirectoryStore.WriteAccess
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val EXTERNAL = "com.android.externalstorage.documents"
private const val DOWNLOADS = "com.android.providers.downloads.documents"

/** Labels never participate in routing. Unknown providers are contacted only for explicit searches. */
internal fun folderLocation(authority: String?, id: String, path: String): String = when {
    authority == EXTERNAL && ':' in id -> id.replaceFirst(":", " / ")
    authority == DOWNLOADS && id.startsWith("raw:/storage/") -> "Download / " + id.substringAfter("/Download/", id.substringAfterLast('/'))
    else -> "${authority.orEmpty()} · ${path.takeLast(8)}"
}

/** Keep just the next page and one lookahead, even when the provider ignores SQL sorting and limits. */
internal fun folderPage(entries: Sequence<DeviceFileEntry?>, cursor: String?, limit: Int): DeviceFilePage {
    val selected = java.util.TreeMap<String, DeviceFileEntry?>()
    var omitted = false
    for (entry in entries) {
        if (entry == null) { omitted = true; continue }
        val name = entry.name
        if (cursor != null && name <= cursor) continue
        selected[name] = if (selected.containsKey(name)) null else entry
        if (selected.size > limit + 1) selected.pollLastEntry()
    }
    val page = selected.entries.take(limit)
    val next = if (selected.size > limit) page.last().key else null
    return DeviceFilePage(page.mapNotNull { it.value }, next, next != null || omitted || page.any { it.value == null })
}

/** SAF grants are the authority. Display locations are never used for access. */
class GrantedFolderFiles(
    private val context: Context,
    private val store: DeviceDirectoryStore = DeviceDirectoryStore.get(context),
) : FolderFiles {
    private val resolver get() = context.contentResolver
    data class Grant(val uri: Uri, val path: String, val name: String, val access: WriteAccess, val available: Boolean,
                     val displayLocation: String) {
        val writable get() = access.writable
    }
    private data class Tree(val uri: Uri, val parts: List<String>, val root: Doc, val access: WriteAccess)
    private data class Doc(val id: String, val name: String, val mime: String, val flags: Int, val size: Long?, val modified: Long?) {
        val directory get() = mime == Docs.Document.MIME_TYPE_DIR
        val writable get() = flags and (if (directory) Docs.Document.FLAG_DIR_SUPPORTS_CREATE else Docs.Document.FLAG_SUPPORTS_WRITE) != 0
    }

    /** Discover scope from persisted permissions alone, without querying remote providers. */
    fun roots(): Map<String, Boolean> = permissions().associate {
        rootPath(it.uri) to (it.uri.authority == EXTERNAL || it.uri.authority == DOWNLOADS)
    }

    fun grants(): List<Grant> = synchronized(lock) {
        permissions().map { permission ->
            val uri = permission.uri
            val path = rootPath(uri)
            val id = Docs.getTreeDocumentId(uri)
            val doc = try { metadata(document(uri, id)) } catch (_: Exception) { null }
            Grant(uri, path, doc?.name ?: id.substringAfterLast('/'), access(path, permission.isWritePermission, doc),
                doc?.directory == true, folderLocation(uri.authority, id, path))
        }
    }

    private fun access(root: String, writeGranted: Boolean, doc: Doc?) =
        store.writeAccess(root, writeGranted, doc?.directory == true && doc.writable)

    /** Write policy changes and writes share the same process-wide lock, including across task instances. */
    fun setWriteEnabled(path: String, enabled: Boolean) = synchronized(lock) {
        val tree = guarded { resolveRoot(path) }
        if (enabled && tree.access == WriteAccess.ProviderReadOnly)
            fail("folder_access_denied", "The provider only allows read access to this folder.")
        store.setWriteEnabled(path, enabled)
    }

    fun requireRoot(path: String) {
        guarded { resolveRoot(path) }
    }

    private fun resolveRoot(path: String): Tree {
        if (path == FolderFiles.DOWNLOAD) fail("invalid_folder", "Choose a listed root folder.")
        val tree = resolveGrant(path)
        if (tree.parts.isNotEmpty() || !tree.root.directory) fail("invalid_folder", "Choose a listed root folder.")
        return tree
    }

    fun authorize(uri: Uri, flags: Int, replacing: String? = null) = synchronized(lock) {
        guarded { authorizeTree(uri, flags) }
        if (replacing != null && replacing != rootPath(uri)) revokeRoot(replacing)
    }

    private fun authorizeTree(uri: Uri, flags: Int) {
        if (!Docs.isTreeUri(uri)) fail("invalid_folder", "Choose a folder using the system picker.")
        val modes = flags and accessFlags
        if (modes and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) fail("folder_access_denied", "The provider did not grant read access.")
        if (!metadata(document(uri, Docs.getTreeDocumentId(uri))).directory) fail("invalid_folder", "Choose a folder.")
        resolver.takePersistableUriPermission(uri, modes)
        // Taking a narrower grant does not remove a previously persisted write permission.
        if (modes and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0 && permissions().any { it.uri == uri && it.isWritePermission })
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    fun revoke(uri: Uri) = synchronized(lock) { revokeRoot(rootPath(uri)) }

    private fun revokeRoot(root: String) {
        permissions().firstOrNull { rootPath(it.uri) == root }?.let { permission ->
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                (if (permission.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            resolver.releasePersistableUriPermission(permission.uri, flags)
        }
        store.forgetFolder(root)
    }

    fun list(path: String, cursor: String? = null, limit: Int = 200): DeviceFilePage = guarded {
        val tree = resolveGrant(path)
        val parent = descend(tree)
        if (!parent.directory) fail("not_a_directory", "The selected path is not a folder.")
        val uri = Docs.buildChildDocumentsUriUsingTree(tree.uri, parent.id)
        resolver.query(uri, columns, null, null, null)?.use { rows ->
            val children = sequence {
                while (rows.moveToNext()) {
                    val doc = row(rows)
                    yield(childPath(path, doc.name)?.let { child ->
                        DeviceFileEntry(doc.name, child, doc.directory, doc.size, doc.modified, tree.access.writable && doc.writable)
                    })
                }
            }
            val page = folderPage(children, cursor, limit)
            if (rows.extras.getBoolean(Docs.EXTRA_LOADING)) page.copy(truncated = true) else page
        } ?: throw IOException("Cannot list folder")
    }

    override fun read(path: String): ByteArray = guarded {
        val tree = resolveGrant(path)
        val doc = descend(tree)
        readText(document(tree.uri, doc.id), doc)
    }

    /** Open under the live grant lock. The importer owns the stream and may copy binary files of any supported MIME type. */
    fun openForImport(path: String): InputStream = guarded {
        val tree = resolveGrant(path)
        val doc = descend(tree)
        if (doc.directory) fail("not_a_file", "Choose a file inside the granted folder.")
        if (doc.flags and Docs.Document.FLAG_VIRTUAL_DOCUMENT != 0)
            fail("virtual_document", "This document has no original byte stream. Export it as a file first.")
        resolver.openInputStream(document(tree.uri, doc.id)) ?: throw IOException("Cannot open document")
    }

    suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult = withContext(Dispatchers.IO) {
        val after = query.modifiedAfter
        val before = query.modifiedBefore
        if (query.maxDepth !in 0..10 || query.maxEntries !in 1..5000 || query.timeoutMs !in 1..5000 ||
            (after != null && after < 0) || (before != null && before < 0) ||
            (after != null && before != null && after > before))
            fail("invalid", "Invalid search limits or modification time range.")
        val signal = CancellationSignal()
        val deadline = SystemClock.elapsedRealtime() + query.timeoutMs
        val timer = launch(Dispatchers.Default) { delay(query.timeoutMs.toLong()); signal.cancel() }
        try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { signal.cancel() }
                continuation.resumeWith(runCatching { guarded { search(query, signal, deadline) } })
            }
        } finally { timer.cancel() }
    }

    private data class SearchDirectory(val id: String, val path: String, val level: Int)

    private fun search(query: DeviceFileSearchQuery, signal: CancellationSignal, deadline: Long): DeviceFileSearchResult {
        val entries = mutableListOf<DeviceFileEntry>()
        val from = query.modifiedAfter ?: Long.MIN_VALUE
        val until = query.modifiedBefore ?: Long.MAX_VALUE
        var visited = 0
        var reason: String? = null
        fun result(limit: String? = reason) = DeviceFileSearchResult(entries, visited, limit != null, limit)
        fun checkTime() {
            if (SystemClock.elapsedRealtime() >= deadline) throw OperationCanceledException()
            signal.throwIfCanceled()
        }
        try {
            checkTime()
            val root = requireNotNull(query.path)
            val tree = resolveGrant(root, signal)
            val base = descend(tree, signal = signal)
            if (!base.directory) fail("not_a_directory", "Choose a directory to search.")
            val pending = ArrayDeque<SearchDirectory>()
            pending.add(SearchDirectory(base.id, root, 0))
            val discovered = mutableSetOf(base.id)
            while (pending.isNotEmpty()) {
                checkTime()
                val dir = pending.removeFirst()
                val uri = Docs.buildChildDocumentsUriUsingTree(tree.uri, dir.id)
                resolver.query(uri, columns, null, null, null, signal)?.use { cursor ->
                    if (cursor.extras.getBoolean(Docs.EXTRA_LOADING)) reason = "provider_loading"
                    val siblingNames = mutableSetOf<String>()
                    while (cursor.moveToNext()) {
                        checkTime()
                        if (visited >= query.maxEntries) return result("max_entries")
                        visited++
                        val child = row(cursor)
                        val path = childPath(dir.path, child.name)
                        if (path == null) {
                            reason = "invalid_entry_name"
                            continue
                        }
                        if (!siblingNames.add(child.name)) {
                            entries.removeAll { it.path == path }
                            pending.removeAll { it.path == path }
                            reason = "ambiguous_file"
                            continue
                        }
                        if (matchesNameAndType(child, query)) {
                            if (child.modified == null && (query.modifiedAfter != null || query.modifiedBefore != null)) {
                                reason = "modified_time_unavailable"
                            } else if (child.modified == null || child.modified in from..until) {
                                entries += DeviceFileEntry(child.name, path, child.directory, child.size, child.modified,
                                    writable = tree.access.writable && child.writable, identity = "${tree.uri.authority}:${child.id}")
                                if (entries.size >= query.maxResults) return result("max_results")
                            }
                        }
                        if (child.directory && discovered.add(child.id)) {
                            if (dir.level < query.maxDepth) pending.addLast(SearchDirectory(child.id, path, dir.level + 1))
                            else if (reason == null) reason = "max_depth"
                        }
                    }
                } ?: throw IOException("Cannot search folder")
            }
            checkTime()
        } catch (_: OperationCanceledException) {
            return result("timeout")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val code = (e as? SandboxError)?.code ?: "folder_io"
            return DeviceFileSearchResult(emptyList(), visited, false, failed = mapOf(requireNotNull(query.path) to code))
        }
        return result()
    }

    /** Display names are a single path component. A provider-supplied slash must never address another document. */
    private fun childPath(parent: String, name: String): String? {
        if ('/' in name) return null
        val path = "$parent/$name"
        try { FolderFiles.parts(path) } catch (_: SandboxError) { return null }
        return path
    }

    private fun matchesNameAndType(doc: Doc, query: DeviceFileSearchQuery): Boolean {
        if (doc.directory && !query.includeDirectories) return false
        if (query.name?.let { !doc.name.contains(it, ignoreCase = true) } == true) return false
        val extension = query.extension
        if (!extension.isNullOrEmpty() && !doc.name.endsWith("." + extension.trimStart('.'), ignoreCase = true)) return false
        return true
    }

    override fun write(path: String, content: ByteArray, expectedHash: String?, append: Boolean): ByteArray = guarded {
        checkText(content)
        val tree = resolveGrant(path)
        tree.access.requireWritable()
        if (tree.parts.isEmpty()) fail("not_a_file", "Choose a file inside the granted folder.")
        val parent = descend(tree, tree.parts.dropLast(1))
        if (!parent.directory) fail("not_a_directory", "The parent must be an existing folder.")
        val name = tree.parts.last()
        val existing = find(tree.uri, parent.id, name)
        val old = existing?.let {
            if (!it.writable || it.directory) fail("folder_access_denied", "This file cannot be changed.")
            readText(document(tree.uri, it.id), it)
        }
        if (old != null && (expectedHash == null || FolderFiles.hash(old) != expectedHash))
            fail("file_changed", "Read the current file and use its sha256 before updating it. Nothing was written.")
        if (old == null && expectedHash != null)
            fail("file_changed", "The previously read file no longer exists. Nothing was written.")
        val bytes = if (append && old != null) old + content else content
        checkText(bytes)
        if (existing == null && !parent.writable) fail("folder_access_denied", "This folder cannot create files.")
        // Resolve the live grant again immediately before mutation. Revocation and Mika writes share this lock.
        resolveGrant(path).access.requireWritable()
        val uri = existing?.let { document(tree.uri, it.id) } ?: Docs.createDocument(resolver,
            document(tree.uri, parent.id), if (name.endsWith(".md", true)) "text/markdown" else "text/plain", name)
            ?: fail("folder_write_failed", "The file could not be created.")
        commitVerifiedWrite(old, bytes,
            check = { if (metadata(uri).name != name) fail("folder_name_changed", "The provider changed the requested file name.") },
            write = { writeBytes(uri, it) },
            read = { readText(uri, metadata(uri)) },
            delete = { Docs.deleteDocument(resolver, uri) })
    }

    private fun writeBytes(uri: Uri, bytes: ByteArray) {
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("No output stream")
        stream.use { it.write(bytes); it.flush() }
    }

    private fun readText(uri: Uri, doc: Doc): ByteArray {
        if (doc.directory) fail("not_a_file", "List this folder instead of reading it as a file.")
        if ((doc.size ?: 0) > FolderFiles.MAX_BYTES) fail("file_too_large", "Granted-folder text files are limited to 1 MiB.")
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > FolderFiles.MAX_BYTES) fail("file_too_large", "Granted-folder text files are limited to 1 MiB.")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: throw IOException("No input stream")
        checkText(bytes)
        return bytes
    }

    private fun checkText(bytes: ByteArray) {
        if (bytes.size > FolderFiles.MAX_BYTES) fail("file_too_large", "Granted-folder text files are limited to 1 MiB.")
        if (bytes.any { it == 0.toByte() }) fail("not_text", "Only UTF-8 text files are supported in granted folders.")
        try { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)) }
        catch (_: java.nio.charset.CharacterCodingException) { fail("not_text", "Only UTF-8 text files are supported in granted folders.") }
    }

    private fun resolveGrant(path: String, signal: CancellationSignal? = null): Tree {
        val parts = FolderFiles.parts(path)
        val root = "/folders/${parts.first()}"
        val permission = permissions().firstOrNull { rootPath(it.uri) == root }
            ?: fail("folder_access_denied", "Folder access was removed. Ask the user to choose the folder again in Galaxy settings.")
        val uri = permission.uri
        val doc = metadata(document(uri, Docs.getTreeDocumentId(uri)), signal)
        return Tree(uri, parts.drop(1), doc, access(root, permission.isWritePermission, doc))
    }

    private fun descend(tree: Tree, parts: List<String> = tree.parts, signal: CancellationSignal? = null): Doc {
        var doc = tree.root
        for (part in parts) {
            if (!doc.directory) fail("not_a_directory", "A path segment is not a folder.")
            doc = find(tree.uri, doc.id, part, signal) ?: fail("file_not_found", "The file or folder does not exist.")
        }
        return doc
    }

    private fun find(tree: Uri, parent: String, name: String, signal: CancellationSignal? = null): Doc? {
        val uri = Docs.buildChildDocumentsUriUsingTree(tree, parent)
        // Providers may ignore the display-name filter. Check every returned row and fail closed on ambiguity.
        val args = Bundle().apply { putString(Docs.QUERY_ARG_DISPLAY_NAME, name) }
        val cursor = resolver.query(uri, columns, args, signal) ?: throw IOException("Cannot list folder")
        cursor.use {
            var match: Doc? = null
            var visited = 0
            while (cursor.moveToNext()) {
                signal?.throwIfCanceled()
                if (++visited > LOOKUP_LIMIT) fail("folder_too_large", "This folder has too many entries; choose a smaller subfolder.")
                val child = row(cursor)
                if (child.name != name) continue
                if (match != null) fail("ambiguous_file", "Several files have this name; rename them in the file manager first.")
                match = child
            }
            if (cursor.extras.getBoolean(Docs.EXTRA_LOADING)) fail("provider_loading", "The folder is still loading. Try again.")
            return match
        }
    }

    private fun metadata(uri: Uri, signal: CancellationSignal? = null): Doc = resolver.query(uri, columns, null, null, null, signal)?.use {
        if (!it.moveToFirst()) throw IOException("Missing document")
        row(it)
    } ?: throw IOException("Cannot read metadata")

    private fun row(cursor: Cursor) = Doc(
        cursor.getString(cursor.getColumnIndexOrThrow(Docs.Document.COLUMN_DOCUMENT_ID)),
        cursor.getString(cursor.getColumnIndexOrThrow(Docs.Document.COLUMN_DISPLAY_NAME)),
        cursor.getString(cursor.getColumnIndexOrThrow(Docs.Document.COLUMN_MIME_TYPE)),
        cursor.getInt(cursor.getColumnIndexOrThrow(Docs.Document.COLUMN_FLAGS)),
        cursor.optionalLong(Docs.Document.COLUMN_SIZE),
        cursor.optionalLong(Docs.Document.COLUMN_LAST_MODIFIED),
    )
    private fun Cursor.optionalLong(column: String): Long? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getLong(index).takeIf { it >= 0 }
    }
    private fun permissions() = resolver.persistedUriPermissions.filter { Docs.isTreeUri(it.uri) && it.isReadPermission }
    private fun document(tree: Uri, id: String) = Docs.buildDocumentUriUsingTree(tree, id)
    private fun rootPath(uri: Uri) = "/folders/" + FolderFiles.hash(uri.toString().toByteArray()).take(24)
    private fun <T> guarded(block: () -> T): T = synchronized(lock) {
        try { block() }
        catch (e: SandboxError) { throw e }
        catch (_: SecurityException) { fail("folder_access_denied", "The folder permission was removed or the provider denied access.") }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { fail("folder_io", "The folder could not be accessed. Check that it is still available.") }
    }
    private fun fail(code: String, message: String): Nothing = throw SandboxError(code, message, true)

    companion object {
        private val lock = Any()
        private const val LOOKUP_LIMIT = 2000
        private val accessFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private val columns = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME,
            Docs.Document.COLUMN_MIME_TYPE, Docs.Document.COLUMN_FLAGS, Docs.Document.COLUMN_SIZE, Docs.Document.COLUMN_LAST_MODIFIED)
    }
}
