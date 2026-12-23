package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectDeleterTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun projectDeletionIncludesHiddenChildrenOnlyWhenTheyBelongToTheProject() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val dir = tmp.newFolder("chats")
        val p1 = projects.create("科研").getOrThrow()
        val p2 = projects.create("日常").getOrThrow()
        ConversationStore(dir).apply {
            append("parent", Turn("安排任务", "已完成", "desk"))
            setProject("parent", p1.id)
            for (id in listOf("member", "archived", "legacy", "other")) {
                setDeskParent(id, "parent")
                append(id, Turn(id, "已完成", "succeeded"))
            }
            setProject("member", p1.id)
            setProject("archived", p1.id)
            setArchived("archived", true)
            // 旧版本派出的子对话没有项目旁文件;也可能明确属于另一个项目。
            setProject("other", p2.id)
        }
        val conversations = ConversationStore(dir)
        assertEquals(listOf("parent"), conversations.list(includeArchived = true).map { it.id })

        val active = MutableStateFlow<List<String>>(emptyList())
        val cleaned = mutableListOf<String>()
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = {}, schedulesOf = { id -> if (id == "member") listOf("schedule") else emptyList() },
            deleteProjectWorkspace = {}, io = EmptyCoroutineContext,
            onDeleted = { _, ids -> cleaned += ids },
        )
        val impact = deleter.impact(p1.id)
        deleter.delete(p1.id)

        val reloaded = ConversationStore(dir)
        assertEquals(setOf("legacy", "other"), reloaded.list(includeArchived = true).map { it.id }.toSet())
        assertEquals(ProjectDeleteImpact(conversations = 3, runningTasks = 0, schedules = 1, keptChildren = 2), impact)
        assertEquals(setOf("parent", "member", "archived"), cleaned.toSet())
        assertTrue(reloaded.turns("member").isEmpty())
        assertTrue(reloaded.turns("archived").isEmpty())
        assertNull(reloaded.projectId("member"))
        assertNull(reloaded.projectId("archived"))
        assertNull(projects.get(p1.id))
        assertEquals(p2.id, reloaded.projectId("other"))
        assertEquals(p2, projects.get(p2.id))
    }

    @Test fun impactAndDeleteStopActiveMembersDeleteHistoryAndRemoveProjectWorkspace() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p1 = projects.create("科研").getOrThrow()
        val p2 = projects.create("日常").getOrThrow()

        conversations.append("c1", Turn("q1", "a1", "succeeded"))
        conversations.setProject("c1", p1.id)
        conversations.append("c2", Turn("q2", "a2", "succeeded"))
        conversations.setProject("c2", p1.id)
        conversations.append("other", Turn("q3", "a3", "succeeded"))
        conversations.setProject("other", p2.id)

        val active = MutableStateFlow(listOf("c1", "other"))
        val cancelled = mutableListOf<String>()
        val deletedWorkspaces = mutableListOf<String>()
        var onDeletedArgs: Pair<String, List<String>>? = null
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = { cancelled += it },
            schedulesOf = { id -> if (id == "c2") listOf("sched-1", "sched-2") else emptyList() },
            deleteProjectWorkspace = { deletedWorkspaces += it },
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { pid, ids -> onDeletedArgs = pid to ids },
        )

        assertEquals(ProjectDeleteImpact(conversations = 2, runningTasks = 1, schedules = 2), deleter.impact(p1.id))

        val emittedDeletion = async { projects.deletions.take(1).let { flow ->
            var got: String? = null
            flow.collect { got = it }
            got
        } }
        runCurrent()

        val job = launch { deleter.delete(p1.id) }
        runCurrent()
        assertEquals(listOf("c1"), cancelled)
        assertTrue(deletedWorkspaces.isEmpty())

        active.value = listOf("other")
        job.join()

        assertEquals(p1.id, emittedDeletion.await())
        assertNull(projects.get(p1.id))
        assertEquals(listOf("other"), conversations.list().map { it.id })
        assertNull(conversations.projectId("c1"))
        assertNull(conversations.projectId("c2"))
        assertEquals(listOf(p1.id), deletedWorkspaces)
        assertEquals(p1.id, onDeletedArgs?.first)
        assertEquals(setOf("c1", "c2"), onDeletedArgs?.second?.toSet())
        assertFalse(projects.get(p2.id) == null)
    }

    /**
     * 项目里的任务超过等待上限(15 秒)还没收尾:成员对话照样删掉。之后旧任务才写回它的取消回合
     * (运行创建时记下的是删前的代次),不会复活成没有项目归属的孤儿对话;项目外的对话不受影响。
     */
    @Test fun memberTaskThatOutlivesTheWaitCannotWriteBackAnOrphanConversation() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p = projects.create("科研").getOrThrow()
        conversations.append("m1", Turn("q1", "a1", "succeeded"))
        conversations.setProject("m1", p.id)
        conversations.append("m2", Turn("q2", "a2", "succeeded"))
        conversations.setProject("m2", p.id)
        conversations.append("other", Turn("q3", "a3", "succeeded"))
        val staleEpoch = conversations.epoch("m1")
        val otherEpoch = conversations.epoch("other")

        val active = MutableStateFlow(listOf("m1"))
        val job = launch {
            ProjectDeleter(
                projects, conversations, active,
                cancelTasks = {}, schedulesOf = { emptyList() }, deleteProjectWorkspace = {},
                io = EmptyCoroutineContext,
            ).delete(p.id)
        }
        runCurrent()
        // 等待上限到了(生产默认 15 秒,这里用虚拟时间),任务还没收尾,照样删
        advanceTimeBy(15_001)
        job.join()
        assertNull(projects.get(p.id))
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })

        // 旧成员任务这时才收尾:这一轮被代次拒收,不会变成没有项目的孤儿对话
        conversations.append("m1", Turn("q1", "", "cancelled", runId = "r-old"), runEpoch = staleEpoch)
        conversations.append("m2", Turn("q2", "", "cancelled", runId = "r-old-2"), runEpoch = staleEpoch)
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })
        assertNull(conversations.projectId("m1"))

        // 项目外、没删过的对话照常写
        conversations.append("other", Turn("q4", "a4", "succeeded"), runEpoch = otherEpoch)
        assertEquals(listOf("q3", "q4"), conversations.turns("other").map { it.userText })
    }

    /** 新对话发出首句、任务还在跑:有 `.project` 旁文件,首轮等任务收尾才写进对话文件,它也是项目里的对话。 */
    @Test fun deleteAlsoStopsAndRemovesAMemberWhoseFirstTurnIsNotSavedYet() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p = projects.create("科研").getOrThrow()
        val p2 = projects.create("日常").getOrThrow()
        // 和 ChatViewModel.begin 一样:交给服务之前先写旁文件
        conversations.setProject("fresh", p.id)
        // 别的项目里同样还没存下首轮的,不算
        conversations.setProject("elsewhere", p2.id)
        conversations.append("other", Turn("q", "a", "succeeded"))

        val active = MutableStateFlow(listOf("fresh", "elsewhere", "other"))
        val cancelled = mutableListOf<String>()
        var onDeletedArgs: Pair<String, List<String>>? = null
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = { cancelled += it },
            schedulesOf = { emptyList() },
            deleteProjectWorkspace = {},
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { pid, ids -> onDeletedArgs = pid to ids },
        )

        assertEquals(listOf("fresh"), deleter.memberConversationIds(p.id))
        assertEquals(ProjectDeleteImpact(conversations = 1, runningTasks = 1, schedules = 0), deleter.impact(p.id))

        val job = launch { deleter.delete(p.id) }
        runCurrent()
        assertEquals(listOf("fresh"), cancelled)
        // 任务停下时照常补写这一轮,然后才退出
        conversations.append("fresh", Turn("q", "", "cancelled"))
        active.value = listOf("elsewhere", "other")
        job.join()

        assertNull(projects.get(p.id))
        assertNull(conversations.projectId("fresh"))
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })
        assertEquals(listOf("fresh"), onDeletedArgs?.second)
        assertEquals(p2.id, conversations.projectId("elsewhere"))
    }
}
