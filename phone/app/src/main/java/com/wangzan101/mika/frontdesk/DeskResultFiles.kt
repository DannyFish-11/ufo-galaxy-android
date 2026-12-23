package com.wangzan101.mika.frontdesk

import android.content.Context
import android.net.Uri
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.core.cap.sandbox.ShareRules
import com.wangzan101.mika.core.frontdesk.DeskDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一件任务交给用户的文件(它的子会话最近一轮记下的,见 [DeskNotifier.taskOutput]),前台用到的两处:
 * 用户追问结果细节时前台整篇读文字文档([documents]);接着这件的结果派新任务时,把这些文件放进新任务的工作区([carry])。
 */
internal object DeskResultFiles {
    /** 按文字读给前台的文档;别的(图片、表格文件、压缩包……)只给名字。 */
    private val TEXT = setOf("md", "markdown", "txt", "csv", "tsv", "json", "html", "htm", "xml", "yaml", "yml", "log")

    fun documents(context: Context, conversations: ConversationStore, taskId: String): List<DeskDocument> =
        DeskNotifier.taskOutput(conversations, taskId).files.map { f ->
            val text = if (f.name.substringAfterLast('.', "").lowercase() in TEXT) {
                runCatching { context.contentResolver.openInputStream(Uri.parse(f.uri))?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            } else null
            DeskDocument(f.name, text)
        }

    /** 把任务 [sourceTask] 交给用户的文件复制进 [child] 的 /workspace/inbox/,返回放好的 (沙箱路径, 字节数);读不到的跳过。 */
    suspend fun carry(context: Context, conversations: ConversationStore, sourceTask: String, child: String): List<Pair<String, Long>> {
        val files = DeskNotifier.taskOutput(conversations, sourceTask).files
        if (files.isEmpty()) return emptyList()
        val dirs = SandboxDirs(context)
        val root = dirs.workspace(WorkspaceResolver.resolveFor(context, child))
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                files.mapNotNull { f ->
                    runCatching {
                        val input = context.contentResolver.openInputStream(Uri.parse(f.uri)) ?: return@runCatching null
                        input.use {
                            val (name, out) = dirs.gate.createNumbered(root, INBOX, ShareRules.fitName(f.name.takeIf(ShareRules::plainName) ?: "file"))
                            out.use { g -> "/workspace/$INBOX/$name" to it.copyTo(g.output()) }
                        }
                    }.getOrNull()
                }
            }
        }
    }

    private const val INBOX = "inbox"
}
