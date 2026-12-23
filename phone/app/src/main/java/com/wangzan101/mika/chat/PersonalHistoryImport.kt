package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 个人助手退役后,它那份长期主对话(`files/personal/main-v1.json`)搬成侧栏里一条普通对话,原文都在。
 * 每次启动看一眼:旧文件在就搬(恢复旧备份带回来的也一样),搬完清理旧主对话和回放,保留恢复副本。
 * 对话编号沿用 [CONVERSATION_ID],以前指向个人助手的通知、记忆来源打开的就是这条对话。
 */
object PersonalHistoryImport {
    const val CONVERSATION_ID = "personal-main"

    @Serializable internal data class Message(val role: String, val text: String, val at: Long = 0)
    @Serializable internal data class State(val messages: List<Message> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    /** 搬了返回 true。读不出来的旧文件原样留着,不删。 */
    fun run(filesDir: File, store: ConversationStore, title: String): Boolean {
        val dir = File(filesDir, "personal")
        val file = File(dir, "main-v1.json").takeIf { it.isFile } ?: File(dir, "main-v1.json.bak").takeIf { it.isFile }
        if (file == null) {
            if (dir.isDirectory) cleanReplays(dir)
            return false
        }
        val state = runCatching { json.decodeFromString<State>(file.readText()) }.getOrNull() ?: return false
        val imported = store.import(CONVERSATION_ID, turns(state.messages))
        if (imported) store.rename(CONVERSATION_ID, title)
        File(dir, "main-v1.json").delete()
        File(dir, "main-v1.json.bak").delete()
        cleanReplays(dir)
        return imported
    }

    private fun cleanReplays(dir: File) {
        File(dir, "replays").deleteRecursively()
        dir.delete() // 仅删除空目录，保留旧版另存的 main-v1.json.unreadable-* 等文件。
    }

    /** 用户的每句话开一轮,后面跟着的助手回复(含任务结果)接在这一轮的回答里;最前面没有用户话的回复并进第一轮。 */
    internal fun turns(messages: List<Message>): List<Turn> {
        val out = mutableListOf<Turn>()
        val lead = mutableListOf<String>()
        for (m in messages) {
            val text = m.text.trim()
            if (text.isEmpty()) continue
            if (m.role == "user") {
                out += Turn(userText = text, status = "succeeded", atMs = m.at.takeIf { it > 0 })
            } else if (out.isEmpty()) {
                lead += text
            } else {
                val last = out.last()
                out[out.lastIndex] = last.copy(outcome = listOf(last.outcome, text).filter { it.isNotEmpty() }.joinToString("\n\n"))
            }
        }
        if (lead.isNotEmpty() && out.isNotEmpty()) {
            out[0] = out[0].copy(outcome = (lead + out[0].outcome).filter { it.isNotEmpty() }.joinToString("\n\n"))
        }
        return out
    }

}
