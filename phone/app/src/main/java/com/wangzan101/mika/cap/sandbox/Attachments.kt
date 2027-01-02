package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.workspace.SandboxTree
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.wangzan101.mika.core.workspace.GatedFile
import com.wangzan101.mika.core.workspace.SandboxPaths
import com.wangzan101.mika.core.workspace.WorkspaceFileGate
import com.wangzan101.mika.core.cap.sandbox.SANDBOX_WORKSPACE_MAX_BYTES
import com.wangzan101.mika.core.cap.sandbox.ShareRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * 附加进来的一批文件:[added] 是 (沙箱路径, 大小),[rejected] 是没收下的文件名(太大或读不了)。
 * [discard] 删掉这批新建的副本:消息最后没发出去(草稿留着、用户会再发)时调用。
 */
data class ImportResult(
    val added: List<Pair<String, Long>>,
    val rejected: List<String>,
    val failures: List<AttachmentFailure> = rejected.map { AttachmentFailure(it, AttachmentFailureReason.IO_ERROR) },
    val discard: suspend () -> Unit = {},
)

data class AttachmentFailure(val name: String, val reason: AttachmentFailureReason)

enum class AttachmentFailureReason { TOO_LARGE, LOW_DEVICE_SPACE, WORKSPACE_LIMIT, IO_ERROR }

/** 单文件与工作区两道存储上限;设置里调档后由调用方注入,默认与历史写死值一致。 */
data class AttachmentLimits(
    val maxFileBytes: Long = Attachments.MAX_BYTES,
    val workspaceMaxBytes: Long = SANDBOX_WORKSPACE_MAX_BYTES,
) {
    companion object { val DEFAULT = AttachmentLimits() }
}

/** 用户在聊天里附加的文件:复制进当前对话工作区的 inbox/,沙箱里在 /workspace/inbox/。 */
object Attachments {
    const val MAX_BYTES = 200L shl 20
    const val MIN_FREE = 500L shl 20
    private const val CHECK_EVERY = 16L shl 20
    private const val MAX_NAME = 120
    private const val TAG = "MikaAttachments"

    /** 去掉路径分隔符、控制字符和格式字符,保留中文与空格,不超过 120 字;什么都不剩时叫 attachment。 */
    fun safeName(display: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < display.length) {
            val cp = display.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '/'.code || cp == '\\'.code || ShareRules.hiddenChar(cp)) continue
            sb.appendCodePoint(cp)
        }
        val name = sb.toString().trim().trimStart('.')
        // 文件系统按字节算长度:中文名 120 字也可能超过 255 字节;截短时保留扩展名
        return ShareRules.fitName(name.ifEmpty { "attachment" }, maxChars = MAX_NAME)
    }

    /** 名字里没有「.」时接上按类型认出的扩展名 [ext];已有扩展名或 [ext] 为空时原样返回。 */
    fun withExtension(name: String, ext: String?): String = if ('.' in name || ext.isNullOrBlank()) name else "$name.$ext"

    /**
     * 提供方给的类型里能说明文件是什么的那一个(去掉参数、转小写);不带「/」、带通配符、
     * 或是 application/octet-stream 时为 null。和分享进来的附件(SharedDraftImporter)用同一条规则。
     */
    fun specificType(mime: String?): String? =
        mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') && '*' !in it && it != "application/octet-stream" }

    /** 内容地址的类型对应的扩展名(image/jpeg 是 jpg);读不到类型或认不出时为 null。 */
    fun typeExtension(context: Context, uri: Uri): String? =
        specificType(runCatching { context.contentResolver.getType(uri) }.getOrNull())?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }

    /** 已有同名文件时加「 (2)」「 (3)」……,扩展名留在最后。 */
    fun numbered(name: String, n: Int): String = WorkspaceFileGate.numbered(name, n)

    /**
     * 复制到 [workspace] 下的 inbox/,名字没有扩展名时按类型补上(见 [withExtension]);每个文件 ≤ [AttachmentLimits.maxFileBytes](超过的删掉、记进 rejected)。
     * 每个文件开始前(复制中每 16 MB 也)看一次空间:手机可用空间低于 500 MB、或工作区超过 [AttachmentLimits.workspaceMaxBytes] 就不收。
     * 经 [gate] 在 inbox/ 里新建(不覆盖、按句柄核实):inbox 被沙箱里的命令换成链接也写不出去;有任何文件被拒时,按句柄清理本批新建的副本。
     * 全部收下时,结果的 [ImportResult.discard] 可在消息没发出去时删掉这批副本。
     */
    suspend fun importInto(
        context: Context, uris: List<Uri>, workspace: File, gate: WorkspaceFileGate, tree: SandboxTree,
        freeBytes: () -> Long = { workspace.usableSpace }, workspaceBytes: () -> Long = { 0L },
        limits: AttachmentLimits = AttachmentLimits.DEFAULT,
    ): ImportResult = tree.shared { withContext(Dispatchers.IO) { // 写进 files/sandbox/:和重置互斥
        val sources = uris.asSequence().map { uri ->
            nameOf(context, uri) to {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open attachment")
            }
        }
        val result = importBatch(workspace, gate, sources, freeBytes, workspaceBytes, limits, logFailure = { base, e ->
            MikaLog.w(TAG, "Attachment import failed for \"$base\" (${e.javaClass.simpleName}: ${e.message})")
        })
        result.copy(discard = { tree.shared { withContext(Dispatchers.IO) { result.discard() } } })
    } }

    private fun roomFailure(freeBytes: () -> Long, workspaceBytes: () -> Long, limits: AttachmentLimits): AttachmentFailureReason? = when {
        freeBytes() < MIN_FREE -> AttachmentFailureReason.LOW_DEVICE_SPACE
        workspaceBytes() > limits.workspaceMaxBytes -> AttachmentFailureReason.WORKSPACE_LIMIT
        else -> null
    }

    internal suspend fun importOne(
        workspace: File, gate: WorkspaceFileGate, base: String,
        freeBytes: () -> Long, workspaceBytes: () -> Long, open: () -> InputStream,
        onCopied: (Pair<String, Long>) -> Unit = {},
        logFailure: (Exception) -> Unit = {}, limits: AttachmentLimits = AttachmentLimits.DEFAULT,
    ): ImportResult = importBatch(
        workspace, gate, sequenceOf(base to open), freeBytes, workspaceBytes, limits,
        onCopied = onCopied, logFailure = { _, error -> logFailure(error) },
    )

    internal suspend fun importBatch(
        workspace: File, gate: WorkspaceFileGate, sources: Sequence<Pair<String, () -> InputStream>>,
        freeBytes: () -> Long, workspaceBytes: () -> Long, limits: AttachmentLimits,
        onCopied: (Pair<String, Long>) -> Unit = {},
        logFailure: (String, Exception) -> Unit = { _, _ -> },
    ): ImportResult {
        val created = mutableListOf<GatedFile>()
        var keep = false
        try {
            val added = mutableListOf<Pair<String, Long>>()
            val failures = mutableListOf<AttachmentFailure>()
            for ((base, open) in sources) {
                currentCoroutineContext().ensureActive()
                try {
                    val room = { roomFailure(freeBytes, workspaceBytes, limits) }
                    room()?.let { throw AttachmentLimitException(it) }
                    val file = copyOne(workspace, gate, base, room, open, limits.maxFileBytes) { error -> logFailure(base, error) }
                    created += file
                    added += file.entry()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logFailure(base, e)
                    val reason = (e as? AttachmentLimitException)?.reason ?: AttachmentFailureReason.IO_ERROR
                    failures += AttachmentFailure(base, reason)
                }
            }
            if (failures.isNotEmpty()) return ImportResult(emptyList(), failures.map { it.name }, failures)
            currentCoroutineContext().ensureActive()
            added.forEach(onCopied)
            keep = true
            val names = created.map { it.name }
            return ImportResult(added, emptyList(), discard = {
                for (name in names) {
                    try { gate.delete(workspace, "$INBOX/$name") } catch (e: Exception) { logFailure(name, e) }
                }
            })
        } finally {
            for (file in created) {
                if (!keep) file.discard { error -> logFailure(file.name, error) }
                file.close()
            }
        }
    }

    private class AttachmentLimitException(val reason: AttachmentFailureReason) : IOException("Attachment storage limit reached: $reason")

    /** Keep the exact handles until the phone accepts the task, so a failed batch leaves no partial input. */
    suspend fun <T> withTaskFiles(
        sources: List<Pair<String, File>>, workspace: File, gate: WorkspaceFileGate, tree: SandboxTree,
        room: () -> Boolean, limits: AttachmentLimits = AttachmentLimits.DEFAULT,
        launch: (List<Pair<String, Long>>) -> T,
    ): T = tree.shared {
        val created = mutableListOf<GatedFile>()
        try {
            for ((name, source) in sources) {
                if (!room()) throw IOException("Not enough space for task attachments")
                created += copyOne(workspace, gate, safeName(name), { if (room()) null else AttachmentFailureReason.IO_ERROR }, { source.inputStream() }, limits.maxFileBytes)
            }
            launch(created.map { it.entry() })
        } catch (e: Throwable) {
            created.forEach { it.delete() }
            throw e
        } finally { created.forEach { it.close() } }
    }

    private suspend fun copyOne(
        workspace: File, gate: WorkspaceFileGate, base: String, room: () -> AttachmentFailureReason?,
        open: () -> InputStream, maxFileBytes: Long = MAX_BYTES, logCleanupFailure: (Exception) -> Unit = {},
    ): GatedFile {
        val (_, g) = gate.createNumbered(workspace, INBOX, base, max = 1000)
        var size = 0L
        try {
            open().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val r = input.read(buf)
                    if (r < 0) break
                    size += r
                    if (size > maxFileBytes) throw AttachmentLimitException(AttachmentFailureReason.TOO_LARGE)
                    if (size % CHECK_EVERY < r) room()?.let { throw AttachmentLimitException(it) }
                    g.write(if (r == buf.size) buf else buf.copyOf(r))
                }
            }
            return g
        } catch (e: Throwable) {
            try { g.discard(logCleanupFailure) } finally { g.close() }
            throw e
        }
    }

    private fun GatedFile.discard(logFailure: (Exception) -> Unit) {
        try { delete() } catch (e: Exception) { logFailure(e) }
    }

    private fun GatedFile.entry() = "${SandboxPaths.WORKSPACE}/$INBOX/$name" to currentSize()

    private const val INBOX = "inbox"

    /** 存下来、发出去时用的名字:来源没报扩展名的按类型补上。 */
    fun nameOf(context: Context, uri: Uri): String =
        withExtension(safeName(displayName(context, uri) ?: uri.lastPathSegment ?: "attachment"), typeExtension(context, uri))

    private fun displayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
}
