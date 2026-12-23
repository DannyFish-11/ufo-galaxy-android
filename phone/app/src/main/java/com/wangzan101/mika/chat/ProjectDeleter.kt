package com.wangzan101.mika.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/**
 * 删掉一个项目会连带什么:有多少条对话、多少个运行中或排队中的任务、绑在这些对话上的定时任务数(定时计划保留),
 * 以及项目外、由这些对话派活开的子对话数(保留,删完回到对话列表里)。
 */
data class ProjectDeleteImpact(val conversations: Int, val runningTasks: Int, val schedules: Int, val keptChildren: Int = 0)

/**
 * 删掉一个项目:停掉项目内所有对话在跑或排队的任务并等它们收尾,删除项目内对话历史和项目定义,
 * 然后删除项目共享工作区(`p-<projectId>`)并清理对应导入记录。定时计划保留。
 */
class ProjectDeleter(
    private val projects: ProjectStore,
    private val conversations: ConversationStore,
    private val active: StateFlow<List<String>>,
    private val cancelTasks: (conversationId: String) -> Unit,
    private val schedulesOf: (conversationId: String) -> List<String>,
    private val deleteProjectWorkspace: suspend (projectId: String) -> Unit,
    private val stopWaitMs: Long = 15_000,
    private val io: CoroutineContext = Dispatchers.IO,
    private val forgetRemoteTasks: (String) -> Unit = {},
    private val onDeleted: suspend (projectId: String, conversationIds: List<String>) -> Unit = { _, _ -> },
) {
    fun impact(projectId: String): ProjectDeleteImpact {
        val memberIds = memberConversationIds(projectId)
        val memberSet = memberIds.toSet()
        val runningCount = active.value.count { it in memberSet }
        val scheduleCount = memberIds.sumOf { id -> runCatching { schedulesOf(id).size }.getOrDefault(0) }
        val kept = memberIds.flatMap { id -> runCatching { conversations.deskChildren(id) }.getOrDefault(emptyList()) }.toSet() - memberSet
        return ProjectDeleteImpact(memberIds.size, runningCount, scheduleCount, kept.size)
    }

    suspend fun delete(projectId: String) {
        val memberIds = withContext(io) { memberConversationIds(projectId) }
        val memberSet = memberIds.toSet()
        val activeMembers = active.value.filter { it in memberSet }
        if (activeMembers.isNotEmpty()) {
            activeMembers.forEach(cancelTasks)
            withTimeoutOrNull(stopWaitMs) { active.first { current -> current.none { it in memberSet } } }
        }
        val deletedIds = withContext(io) {
            // 停完任务后重新收集一次成员(期间可能有新落盘的旁文件)，然后删记录与项目定义
            val allMembers = (memberIds + memberConversationIds(projectId)).distinct()
            for (id in allMembers) {
                forgetRemoteTasks(id)
                conversations.delete(id)
            }
            projects.delete(projectId)
            allMembers
        }
        try { deleteProjectWorkspace(projectId) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        try { onDeleted(projectId, deletedIds) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    fun memberConversationIds(projectId: String): List<String> =
        conversations.projectConversationIds(projectId, active.value)
}
