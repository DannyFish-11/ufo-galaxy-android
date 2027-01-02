package com.wangzan101.mika.chat

import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.model.Usage
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.core.run.record.RunMetrics
import com.wangzan101.mika.core.run.record.RunMetricsStore
import com.wangzan101.mika.core.model.usage.ConversationUsage
import com.wangzan101.mika.core.model.usage.RequestComposition
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.agent.GeneratedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ConversationStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedOrCancelledBranchDoesNotPublishHistoryOrRemoveItsFile() {
        val dir = tmp.newFolder()
        val kept = KeptFiles.History(tmp.newFolder(), "mika.attachfiles")
        val store = ConversationStore(dir, kept)
        val card = SharedFile("report.txt", uri = "content://mika.attachfiles/kept/source/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/report.txt")
        val file = requireNotNull(kept.file(card.uri)).apply { parentFile!!.mkdirs(); writeText("report") }
        store.append("source", Turn("make report", "done", "succeeded"), listOf(card))

        assertThrows(CancellationException::class.java) {
            store.branch("source", "cancelled", 0, checkActive = { throw CancellationException() })
        }
        val temp = File(dir, "failed.json.tmp")
        assertTrue(temp.mkdir())
        assertFalse(store.branch("source", "failed", 0))
        assertFalse(temp.exists())
        assertFalse(store.exists("cancelled"))
        assertFalse(store.exists("failed"))
        assertEquals(listOf(card), store.records("source").single().second)
        assertEquals("report", file.readText())
    }

    // 前台派出去的后台任务编号随那一轮存下,读回来不变;没有这一项的旧记录读成空
    @Test fun turnTasksRoundTrip() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val turn = Turn("帮我订票", "好的,在办", "succeeded", atMs = 1, deskTasks = listOf("c1", "c2"))
        store.append("p", turn)
        assertEquals(listOf(turn), ConversationStore(dir).turns("p"))
        File(dir, "old.json").writeText("""[{"userText":"问题","outcome":"结果","status":"succeeded"}]""")
        assertEquals(emptyList<String>(), ConversationStore(dir).turns("old").single().deskTasks)
        // 没有任务编号就不写这一项
        store.append("plain", Turn("问题", "结果", "succeeded"))
        assertFalse("deskTasks" in File(dir, "plain.json").readText())
    }

    // 前台派活开的子对话记着它的前台对话,不出现在对话列表里;删掉子对话连同这条关联一起删
    @Test fun deskChildrenHiddenFromList() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("帮我订票", "在办", "succeeded"))
        store.append("c1", Turn("订明早的票", "订好了", "succeeded"))
        assertNull(store.deskParent("c1"))
        store.setDeskParent("c1", "p")
        assertEquals("p", store.deskParent("c1"))
        assertEquals("p", ConversationStore(dir).deskParent("c1"))
        assertEquals(listOf("p"), ConversationStore(dir).list(includeArchived = true).map { it.id })
        assertNull(store.deskParent("p"))
        store.delete("c1")
        assertFalse(File(dir, "c1.desk_parent").exists())
    }

    // 给用户看的对话:藏着的子对话换成它所属的聊天;记当前对话、重启后读回来也照这个,以前记成子对话的也换回来
    @Test fun shownConversationMapsHiddenDeskChildToParent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("帮我订票", "在办", "desk"))
        store.append("c1", Turn("订明早的票", "订好了", "succeeded"))
        store.setDeskParent("c1", "p")
        assertEquals("p", store.shownConversation("c1"))
        assertEquals("p", store.shownConversation("p"))
        store.setCurrent(CurrentChat.Open("c1"))
        assertEquals(CurrentChat.Open("p"), store.currentChat())
        File(dir, "current").writeText("c1") // 以前的版本记下的是子对话
        assertEquals(CurrentChat.Open("p"), ConversationStore(dir).currentChat())
        // 前台对话删了:子对话自己回到列表里,打开的就是它自己
        store.delete("p")
        assertEquals("c1", store.shownConversation("c1"))
    }

    // 子对话只在前台对话还在时藏起来:前台对话删了(或重启后找不到),子对话回到列表里,不会再也找不到
    @Test fun deskChildShownOnceParentIsGone() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("订明早的票", "订好了", "succeeded"))
        // 前台对话这一轮还没存下来,但这个进程里刚派过活:照样藏着
        store.setDeskParent("c1", "p")
        assertEquals(emptyList<String>(), store.list().map { it.id })
        store.append("p", Turn("帮我订票", "在办", "desk"))
        assertEquals(listOf("p"), ConversationStore(dir).list().map { it.id })
        store.delete("p")
        assertEquals(listOf("c1"), store.list().map { it.id })
        assertEquals(listOf("c1"), ConversationStore(dir).list().map { it.id })
        // 重启后前台对话从没存下来过:子对话也列出来
        store.append("c2", Turn("查天气", "晴", "succeeded"))
        store.setDeskParent("c2", "never-saved")
        assertTrue("c2" in ConversationStore(dir).list().map { it.id })
    }

    // 前台对话派活开的子对话:存下来了、没删掉的才算;别的前台对话的、没存下来的不算。删前台对话不连带删它们,确认框照这个写
    @Test fun deskChildrenListsSavedChildrenOfThatParent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("帮我订票", "在办", "desk"))
        store.append("c1", Turn("订明早的票", "订好了", "succeeded"))
        store.append("c2", Turn("查车次", "查到了", "succeeded"))
        store.append("x", Turn("别的", "好", "succeeded"))
        store.setDeskParent("c1", "p")
        store.setDeskParent("c2", "p")
        store.setDeskParent("x", "q")
        store.setDeskParent("unsaved", "p")
        assertEquals(setOf("c1", "c2"), store.deskChildren("p").toSet())
        assertEquals(setOf("c1", "c2"), ConversationStore(dir).deskChildren("p").toSet())
        assertEquals(listOf("x"), store.deskChildren("q"))
        assertEquals(emptyList<String>(), store.deskChildren("c1"))
        assertEquals(emptyList<String>(), store.deskChildren(""))
        store.delete("c2")
        assertEquals(listOf("c1"), store.deskChildren("p"))
        // 删掉前台对话:子对话留着,回到列表里
        store.delete("p")
        assertTrue("c1" in store.list().map { it.id })
    }

    @Test fun failedFileDeletionKeepsHistoryAndAllowsRetry() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("a", Turn("问题", "结果", "succeeded"))
        store.setCurrent(CurrentChat.Open("a"))
        val blocker = File(dir, "a.json.tmp")
        assertTrue(blocker.mkdir())
        val child = File(blocker, "keep")
        child.writeText("data")

        assertThrows(IOException::class.java) { store.delete("a") }
        assertEquals(CurrentChat.Open("a"), store.currentChat())
        assertEquals(listOf("a"), ConversationStore(dir).list().map { it.id })
        assertTrue(store.rename("a", "保留的对话"))
        assertTrue(child.isFile)

        assertTrue(child.delete())
        assertTrue(blocker.delete())
        store.delete("a")
        assertTrue(ConversationStore(dir).list().isEmpty())
        assertNull(store.currentChat())
    }

    @Test fun usageSurvivesHistoryPruningAndNeverChargesAnotherChat() {
        val dir = tmp.newFolder("chats")
        val store = ConversationStore(dir)
        val history = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME), keep = 1)
        store.append("a", Turn("one", "ok", "succeeded", runId = "r1"))
        history.append(RunMetrics(runId = "r1", allInputTokens = 80, allOutputTokens = 4))
        val live = store.meter("a")
        live.record(Usage(100, 10, 40), 1)
        history.append(RunMetrics(runId = "r2"))
        store.append("a", Turn("two", "ok", "succeeded", runId = "r2"))
        live.record(Usage(5, 1), 1)
        val saved = ConversationStore(dir).usageSnapshot("a")
        assertEquals(185L, saved.input)
        assertEquals(15L, saved.output)
        assertTrue(saved.partial)
        assertEquals(0.4, saved.cacheRate!!, 0.00001)
        assertTrue(store.branch("a", "b", 0, origin = BranchOrigin("a", 0, true, 1)))
        assertEquals(ConversationUsage(), store.usageSnapshot("b"))
        val branch = store.meter("b")
        branch.record(Usage(20, 3, cacheReported = true), 1)
        assertEquals(0.0, store.usageSnapshot("b").cacheRate!!, 0.0)
        assertEquals(saved, store.usageSnapshot("a"))
        store.delete("a")
        live.record(Usage(2, 1), 1)
        assertEquals(ConversationUsage(), store.usageSnapshot("a"))
        assertFalse(File(dir, "a.json.usage").exists())
    }

    @Test fun overlappingAuxiliaryCallsAccumulateOnce() {
        val store = ConversationStore(tmp.newFolder())
        val meter = store.meter("chat")
        val jobs = List(4) { Thread { repeat(10) { meter.record(Usage(6, 1), 1) } } }
        jobs.forEach(Thread::start)
        jobs.forEach(Thread::join)
        assertEquals(ConversationUsage(input = 240, output = 40), store.usageSnapshot("chat"))
    }

    @Test fun persistsAcrossInstances() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("查天气", "晴", "succeeded"))
        a.append(id, Turn("订票", "验证码\n\"过不去\"", "failed"))
        val b = ConversationStore(dir)
        assertEquals(listOf(Turn("查天气", "晴", "succeeded"), Turn("订票", "验证码\n\"过不去\"", "failed")), b.turns(id).map { it.copy(atMs = null) })
        assertEquals(emptyList<Turn>(), b.turns(b.newConversation()))
        assertNotEquals(id, b.newConversation())
    }

    @Test fun appendStampsNewTurnsAndPreservesExplicitTimes() {
        val dir = tmp.newFolder("times")
        var now = 1_000L
        val store = ConversationStore(dir, clock = { now })
        store.append("c", Turn("一", "甲", "succeeded"))
        now = 2_000L
        store.append("c", Turn("二", "乙", "succeeded", atMs = 42L))
        now = 3_000L
        store.append("c", Turn("三", "丙", "succeeded"))
        // 自带时刻的排回它被说出的位置
        assertEquals(listOf(42L, 1_000L, 3_000L), ConversationStore(dir).turns("c").map { it.atMs })
        val saved = Json.parseToJsonElement(java.io.File(dir, "c.json").readText()) as JsonArray
        assertEquals(listOf("42", "1000", "3000"), saved.map { (it as JsonObject).getValue("atMs").toString() })
    }

    /**
     * 通话里最后一轮挂断时才写,期间任务办好的那一行先写进来了:那一轮仍排在汇报前面,不跑到后面。
     * 同一时刻的按存进来的先后;没有时刻的老记录照旧在前。
     */
    @Test fun lateTurnGoesBackToWhenItWasSaid() {
        val dir = tmp.newFolder("late")
        val store = ConversationStore(dir, clock = { 0L })
        store.append("c", Turn("你能听到吗", "能听到", "desk", atMs = 887L))
        store.append("c", Turn("", "深圳今天多云", "desk_report", atMs = 946L))
        store.append("c", Turn("看下深圳天气", "正在查", "desk", atMs = 898L))
        store.append("c", Turn("", "同一时刻后到的", "desk_report", atMs = 946L))
        assertEquals(
            listOf("能听到", "正在查", "深圳今天多云", "同一时刻后到的"),
            ConversationStore(dir).turns("c").map { it.outcome },
        )
    }

    @Test fun oldTurnKeepsUnknownTimeWhenANewTurnIsAppended() {
        val dir = tmp.newFolder("old")
        java.io.File(dir, "c.json").writeText("""[{"userText":"旧","outcome":"好","status":"succeeded"}]""")
        val store = ConversationStore(dir, clock = { 99L })
        assertNull(store.turns("c").single().atMs)
        store.append("c", Turn("新", "也好", "succeeded"))
        val read = ConversationStore(dir).turns("c")
        assertEquals(listOf(null, 99L), read.map { it.atMs })
        val saved = Json.parseToJsonElement(java.io.File(dir, "c.json").readText()) as JsonArray
        assertFalse("atMs" in (saved[0] as JsonObject))
        assertEquals("99", (saved[1] as JsonObject).getValue("atMs").toString())
    }

    @Serializable
    private data class LegacyTurn(val userText: String, val outcome: String, val status: String)

    @Test fun oldReaderIgnoresTheNewOptionalTimeField() {
        val dir = tmp.newFolder("compat")
        ConversationStore(dir).append("c", Turn("问题", "答案", "succeeded", atMs = 123L))
        val raw = java.io.File(dir, "c.json").readText()
        val old = Json { ignoreUnknownKeys = true }.decodeFromString<List<LegacyTurn>>(raw)
        assertEquals(listOf(LegacyTurn("问题", "答案", "succeeded")), old)
    }

    /** 留在后台运行的那一页(站点)和它后来关掉的原因跟着那一轮存下;没留页的轮次不写这两个字段。 */
    @Test fun persistsKeptPage() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("播放课程,挂着别关", "开始播放了", "succeeded", runId = "r1", keptPage = "course.example.com"))
        a.append(id, Turn("谢谢", "不客气", "succeeded", runId = "r2"))
        assertEquals(listOf("course.example.com", null), ConversationStore(dir).turns(id).map { it.keptPage })
        a.updateTurn(id, "r1") { it.copy(keptPageClosed = "expired") }
        assertEquals("expired", ConversationStore(dir).turns(id).first().keptPageClosed)
        assertFalse("keptPage" in java.io.File(dir, "$id.json").readText().substringAfter("谢谢"))
    }

    /** 这一轮用过的能力组跟着存下(下一轮开局据此预先展开);没用过的不写这个字段。 */
    @Test fun persistsUsedGroups() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("打开设置", "好了", "succeeded", groups = listOf("phone", "web")))
        a.append(id, Turn("谢谢", "不客气", "succeeded"))
        assertEquals(listOf(listOf("phone", "web"), emptyList()), ConversationStore(dir).turns(id).map { it.groups })
        assertFalse("groups" in java.io.File(dir, "$id.json").readText().substringAfter("谢谢"))
    }

    /** 插话打断的那段回复和插话一一对应存下;没打断过的轮次不写这个字段,旧文件读出来是空的。 */
    @Test fun persistsInterruptedReplies() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("查天气", "明天多云", "succeeded", steers = listOf("改成查明天", "顺便看看后天"), interruptedReplies = listOf("今天晴", "")))
        a.append(id, Turn("谢谢", "不客气", "succeeded", steers = listOf("好")))
        val read = ConversationStore(dir).turns(id)
        assertEquals(listOf(listOf("今天晴", ""), emptyList()), read.map { it.interruptedReplies })
        assertEquals(listOf("改成查明天", "顺便看看后天"), read.first().steers)
        assertFalse("interruptedReplies" in java.io.File(dir, "$id.json").readText().substringAfter("谢谢"))
    }

    /** 取消占位结果的来源跟着存下;后续摘要清掉来源,旧文件和普通轮次读出来为空。 */
    @Test fun persistsOutcomeSystemType() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("查资料", "已取消", "cancelled", runId = "r1", outcomeSystemType = "task_cancelled"))
        a.append(id, Turn("谢谢", "已取消", "succeeded", runId = "r2"))
        assertEquals(listOf("task_cancelled", null), ConversationStore(dir).turns(id).map { it.outcomeSystemType })
        assertFalse("outcomeSystemType" in java.io.File(dir, "$id.json").readText().substringAfter("谢谢"))
        a.updateTurn(id, "r1") { it.copy(outcome = "找到两篇", outcomeSystemType = null) }
        assertEquals(null, ConversationStore(dir).turns(id).first().outcomeSystemType)
    }

    /** 插话之前已经说完的回复同样一一对应存下;没有时不写这个字段。 */
    @Test fun persistsFinishedReplies() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("查天气", "明天多云", "succeeded", steers = listOf("改成查明天"), finishedReplies = listOf("今天晴,最高 25 度。")))
        a.append(id, Turn("谢谢", "不客气", "succeeded", steers = listOf("好")))
        assertEquals(listOf(listOf("今天晴,最高 25 度。"), emptyList()), ConversationStore(dir).turns(id).map { it.finishedReplies })
        assertFalse("finishedReplies" in java.io.File(dir, "$id.json").readText().substringAfter("谢谢"))
    }

    /** 删对话:对话文件、标题、挪到一边的损坏文件、临时文件都删掉,列表里没有了,别的对话不动;删完发一次改动。 */
    @Test fun deleteRemovesTheConversationAndItsSidecars() = kotlinx.coroutines.runBlocking {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val other = store.newConversation()
        store.append(id, Turn("查天气", "晴", "succeeded"))
        store.setTitle(id, "天气")
        store.setPinned(id, true, at = 5L)
        store.setProject(id, "proj-sidecar")
        java.io.File(dir, "$id.json.corrupt-1").writeText("x")
        java.io.File(dir, "$id.json.tmp").writeText("x")
        store.append(other, Turn("订票", "好了", "succeeded"))
        val changes = mutableListOf<String>()
        val deletions = mutableListOf<String>()
        val job = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { store.changes.collect { changes += it } }
        val gone = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { store.deletions.collect { deletions += it } }
        store.delete(id)
        kotlinx.coroutines.yield()
        job.cancel()
        gone.cancel()
        assertEquals(listOf(id), changes)
        assertEquals(listOf(id), deletions)
        // 对话文件与旁文件都删了;代次文件留着,旧任务的补写靠它认出来已经删过
        assertEquals(setOf("$id.epoch", "$other.json"), dir.list()!!.toSet())
        assertEquals(listOf(other), store.list().map { it.id })
        assertEquals(emptyList<Turn>(), store.turns(id))
        assertEquals(null, store.title(id))
        assertEquals(null, store.pinnedAt(id))
    }

    /** 写分支来源写到一半留下的临时文件,删对话时一起删掉。 */
    @Test fun deleteRemovesAHalfWrittenBranchOrigin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val other = store.newConversation()
        store.append(id, Turn("查天气", "晴", "succeeded"))
        java.io.File(dir, "$id.branch.tmp").writeText("x")
        store.append(other, Turn("订票", "好了", "succeeded"))
        store.delete(id)
        assertEquals(setOf("$id.epoch", "$other.json"), dir.list()!!.toSet())
    }

    /** 用户改的名字说了算:后台起标题晚到也不盖掉;起好了的标题用户照样能改;空的不改。 */
    @Test fun renameByUserWinsOverAutoTitle() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("查一下明天上海的天气", "晴", "succeeded"))
        assertTrue(store.rename(id, "  天气  "))
        assertFalse(store.setTitle(id, "上海天气"))
        assertEquals("天气", ConversationStore(dir).title(id))

        val other = store.newConversation()
        store.append(other, Turn("订票", "好了", "succeeded"))
        assertTrue(store.setTitle(other, "订高铁票"))
        assertTrue(store.rename(other, "回家的票"))
        assertFalse(store.rename(other, "   "))
        assertEquals("回家的票", store.title(other))
        assertEquals(setOf("天气", "回家的票"), store.list().map { it.title }.toSet())

        store.delete(other)
        assertFalse(store.rename(other, "再改"))
    }

    /** 置顶记在 `.pin` 里(置顶的时间),重开还在;列表带上置顶时间,不改对话的先后;取消置顶就没了。 */
    @Test fun pinPersistsAndShowsInTheList() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("一", "好", "succeeded"))
        store.append("b", Turn("二", "好", "succeeded"))
        assertTrue(store.setPinned("a", true, at = 123L))
        val again = ConversationStore(dir)
        assertEquals(123L, again.pinnedAt("a"))
        assertEquals(null, again.pinnedAt("b"))
        assertEquals(mapOf("a" to 123L, "b" to null), again.list().associate { it.id to it.pinnedAt })
        assertTrue(again.setPinned("a", false))
        assertEquals(null, again.pinnedAt("a"))
        assertFalse(java.io.File(dir, "a.pin").exists())
        // 删掉的对话不再置顶回来
        again.delete("b")
        assertFalse(again.setPinned("b", true))
    }

    /** 删之后才到的补写(后台起好的标题、收尾后补的结局)不把对话写回来;再存进一轮就是重新用这个编号。 */
    @Test fun lateWritesDoNotReviveADeletedConversation() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("查天气", "晴", "succeeded", runId = "r1"))
        store.delete(id)
        assertFalse(store.setTitle(id, "天气"))
        store.updateTurn(id, "r1") { it.copy(outcome = "补上的") }
        // 只剩代次文件:对话文件没有写回来
        assertEquals(listOf("$id.epoch"), dir.list()!!.toList())
        assertEquals(emptyList<Turn>(), store.turns(id))

        // 不带代次的写入(对话页、提醒等)照旧是「再存进一轮就是重新用这个编号」
        store.append(id, Turn("再来", "好", "succeeded"))
        assertTrue(store.setTitle(id, "再来"))
        assertEquals(listOf("再来"), store.list().map { it.title })
    }

    /** 删对话时把代次持久加一:运行按旧代次收尾写回的那一轮被丢弃,不会把已删的对话写回来。 */
    @Test fun staleRunWriteDoesNotReviveADeletedConversation() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val runEpoch = store.epoch(id)
        store.append(id, Turn("查天气", "晴", "succeeded"))
        store.setProject(id, "proj-sidecar")

        store.delete(id)
        assertEquals(runEpoch + 1, store.epoch(id))

        store.append(id, Turn("查天气", "已停止", "cancelled", runId = "r1"), runEpoch = runEpoch)

        assertEquals(emptyList<Turn>(), store.turns(id))
        assertTrue(store.list(includeArchived = true).isEmpty())
        assertNull(store.projectId(id))
        assertFalse(java.io.File(dir, "$id.json").exists())
        // 墓碑还在:标题这类旁文件也写不回来
        assertFalse(store.setTitle(id, "天气"))
        assertFalse(java.io.File(dir, "$id.title").exists())
    }

    /** 删掉之后新触发的运行取到的是加过的新代次:照旧能在原对话编号下写出首条结果(定时计划不因删除失效)。 */
    @Test fun writeWithTheCurrentEpochStartsAFreshConversationAfterDelete() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val staleEpoch = store.epoch(id)
        store.append(id, Turn("每天查天气", "昨天晴", "succeeded"))
        store.delete(id)

        // 删后新触发的计划:创建运行时记下的是当前(新)代次
        val freshEpoch = store.epoch(id)
        store.append(id, Turn("每天查天气", "昨天晴", "succeeded", runId = "run-old"), runEpoch = staleEpoch)
        assertTrue(store.turns(id).isEmpty())

        store.append(id, Turn("每天查天气", "今天晴", "succeeded", runId = "run-new"), runEpoch = freshEpoch)
        assertEquals(listOf("今天晴"), store.turns(id).map { it.outcome })
        assertEquals(listOf(id), store.list().map { it.id })

        // 两个运行交错:旧运行再晚一步写回仍被拒收,新结果原样留着
        store.append(id, Turn("每天查天气", "旧运行补的", "cancelled", runId = "run-old"), runEpoch = staleEpoch)
        assertEquals(listOf("今天晴"), store.turns(id).map { it.outcome })
    }

    /** 代次跨进程留着:重新打开的 ConversationStore 没有进程内墓碑,旧代次的写回照样被拒。 */
    @Test fun staleEpochIsRejectedByANewStoreInstance() {
        val dir = tmp.newFolder("c")
        val first = ConversationStore(dir)
        val id = first.newConversation()
        val runEpoch = first.epoch(id)
        first.append(id, Turn("查天气", "晴", "succeeded"))
        first.delete(id)

        val reopened = ConversationStore(dir)
        assertEquals(runEpoch + 1, reopened.epoch(id))
        reopened.append(id, Turn("查天气", "补上的", "succeeded"), runEpoch = runEpoch)

        assertTrue(reopened.turns(id).isEmpty())
        assertTrue(reopened.list().isEmpty())
        assertFalse(java.io.File(dir, "$id.json").exists())
    }

    /** 历史删到一半失败(旁文件删不掉)时保留历史;重试删除把代次再推进一次,删完后旧代次仍是过期的。 */
    @Test fun failedDeleteKeepsHistoryAndTheEpochStaysMonotonic() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("查天气", "晴", "succeeded"))
        val runEpoch = store.epoch(id)
        val blocker = java.io.File(dir, "$id.json.tmp")
        assertTrue(blocker.mkdir())
        val child = java.io.File(blocker, "keep")
        child.writeText("data")

        assertThrows(IOException::class.java) { store.delete(id) }
        // 历史还在(主文件没删),代次已经推进:旧运行写回仍被拒
        assertEquals(listOf(id), store.list().map { it.id })
        assertTrue(store.epoch(id) > runEpoch)
        store.append(id, Turn("旧运行", "补上的", "succeeded"), runEpoch = runEpoch)
        assertEquals(listOf("查天气"), store.turns(id).map { it.userText })

        child.delete()
        assertTrue(blocker.delete())
        store.delete(id)
        assertFalse(java.io.File(dir, "$id.json").exists())
    }

    @Test fun corruptFileReadsAsEmpty() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        java.io.File(dir, "x.json").writeText("{not json")
        assertEquals(emptyList<Turn>(), s.turns("x"))
        s.append("x", Turn("a", "b", "cancelled"))
        assertEquals(1, s.turns("x").size)
    }

    @Test fun corruptFileIsMovedAsideNotOverwritten() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        java.io.File(dir, "x.json").writeText("{not json")
        s.append("x", Turn("a", "b", "cancelled"))
        val aside = dir.listFiles().orEmpty().filter { it.name.startsWith("x.json.corrupt-") }
        assertEquals(1, aside.size)
        assertEquals("{not json", aside.single().readText())
        assertEquals(listOf(Turn("a", "b", "cancelled")), s.turns("x").map { it.copy(atMs = null) })
        assertEquals(listOf("x"), s.list().map { it.id })
    }

    @Test fun listsConversationsNewestFirst() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        val a = s.newConversation()
        val b = s.newConversation()
        s.append(a, Turn("查天气", "晴", "succeeded"))
        s.append(b, Turn("订票", "好了", "succeeded"))
        s.append(b, Turn("改签", "好了", "succeeded"))
        java.io.File(dir, "$a.json").setLastModified(1_000)
        java.io.File(dir, "$b.json").setLastModified(2_000)
        java.io.File(dir, "broken.json").writeText("{")
        assertEquals(listOf(b to "订票", a to "查天气"), s.list().map { it.id to it.title })
    }

    @Test fun unverifiedTurnKeepsItsNote() {
        val dir = tmp.newFolder()
        val id = ConversationStore(dir).let { s -> s.newConversation().also { s.append(it, Turn("查余额", "余额 10 元", "unverified", note = "防截屏")) } }
        assertEquals(listOf(Turn("查余额", "余额 10 元", "unverified", note = "防截屏")), ConversationStore(dir).turns(id).map { it.copy(atMs = null) })
    }

    @Test fun turnKeepsItsRunId() {
        val dir = tmp.newFolder()
        val s = ConversationStore(dir)
        val id = s.newConversation()
        s.append(id, Turn("查天气", "晴", "succeeded", runId = "20261023-120000-abc123"))
        s.append(id, Turn("旧的", "好", "succeeded"))
        assertEquals(listOf("20261023-120000-abc123", null), ConversationStore(dir).turns(id).map { it.runId })
    }

    @Test fun memoryNotesStoredWithoutContentAndStripped() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val note = com.wangzan101.mika.core.learn.memory.MemoryNote(com.wangzan101.mika.core.learn.memory.NoteKind.added, "m1", "t1", null)
        val other = com.wangzan101.mika.core.learn.memory.MemoryNote(com.wangzan101.mika.core.learn.memory.NoteKind.pending, "m2", "t2", "m2")
        store.append("c1", Turn("点外卖", "ok", "succeeded", runId = "r1"))
        store.updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(note, other), usedMemory = listOf("m1", "m3")) }
        val raw = java.io.File(dir, "c1.json").readText()
        assertTrue(raw.contains("\"memoryId\":\"m1\""))
        assertFalse(raw.contains("text"))
        assertEquals(listOf(note, other), ConversationStore(dir).turns("c1").single().memoryNotes)
        store.stripMemory(setOf("m1"))
        val t = ConversationStore(dir).turns("c1").single()
        assertEquals(listOf(other), t.memoryNotes)
        assertEquals(listOf("m3"), t.usedMemory)
        store.stripMemory(null)
        assertTrue(ConversationStore(dir).turns("c1").single().memoryNotes.isEmpty())
    }

    @Test fun filesKeptPerTurn() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        val f = SharedFile("图.png", 1234, "Download/Galaxy/图.png", "content://media/external/downloads/7")
        a.append(id, Turn("画图", "好了", "succeeded"), listOf(f))
        a.append(id, Turn("再来", "好", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals(listOf(listOf(f), emptyList()), b.records(id).map { it.second })
        assertEquals(2, b.turns(id).size)
    }

    // 任务结束后补记忆提示、删记忆时,这一轮的文件卡片不能丢
    @Test fun filesSurviveNoteUpdatesAndStrip() {
        val dir = tmp.newFolder("d")
        val store = ConversationStore(dir)
        val f = SharedFile("表.csv", 10, "Download/Galaxy/表.csv", "content://media/external/downloads/8")
        store.append("c1", Turn("导出", "好了", "succeeded", runId = "r1"), listOf(f))
        val note = com.wangzan101.mika.core.learn.memory.MemoryNote(com.wangzan101.mika.core.learn.memory.NoteKind.added, "m1", "t1", null)
        store.updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(note)) }
        store.stripMemory(null)
        val r = ConversationStore(dir).records("c1").single()
        assertEquals(listOf(f), r.second)
        assertTrue(r.first.memoryNotes.isEmpty())
    }

    // 写过哪个对话就发出它的编号:存进一轮、改一轮、去掉记忆提示
    @Test fun announcesChangedConversations() = kotlinx.coroutines.test.runTest {
        val s = ConversationStore(tmp.newFolder("c"))
        val seen = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { s.changes.collect { seen += it } }
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { s.deletions.collect { deleted += it } }
        s.append("a", Turn("查天气", "晴", "succeeded", runId = "r1", usedMemory = listOf("m1")))
        s.append("b", Turn("订票", "好了", "succeeded"))
        s.updateTurn("a", "r1") { it.copy(outcome = "晴转多云") }
        s.updateTurn("a", "missing") { it }
        s.stripMemory(setOf("m1"))
        assertEquals(listOf("a", "b", "a", "a"), seen)
        // 只有删对话才发 deletions
        assertEquals(emptyList<String>(), deleted)
    }

    /** 从哪一页开始的对话:记在旁边的 .page 文件里,列表里带着;旧对话没有它照常读;删对话一起删掉。 */
    @Test fun pageOriginPersistsAndIsOptional() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val plain = a.newConversation()
        a.append(plain, Turn("查天气", "晴", "succeeded"))
        val paged = a.newConversation()
        assertTrue(a.setPageOrigin(paged, PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "搜索")))
        a.append(paged, Turn("挑一个", "好", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals(PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "搜索"), b.pageOrigin(paged))
        assertEquals(null, b.pageOrigin(plain))
        val listed = b.list().associateBy { it.id }
        assertEquals("shop.example.com", listed.getValue(paged).page?.host)
        assertEquals(null, listed.getValue(plain).page)
        // 对话文件的格式不变:没有多出来的字段
        assertFalse(java.io.File(dir, "$paged.json").readText().contains("shop.example.com"))
        // 坏了的 .page 当作没有
        java.io.File(dir, "$plain.page").writeText("{not json")
        assertEquals(null, b.pageOrigin(plain))
        b.delete(paged)
        assertFalse(java.io.File(dir, "$paged.page").exists())
        assertFalse(b.setPageOrigin(paged, PageOrigin("https://a.example/", "a.example")))
    }

    /**
     * 「用户此刻在哪个对话」也记下来:进程重启后胶囊据此接着那个对话,而不是靠文件时间猜最近的;
     * 新开还没说话的对话记成 [CurrentChat.Fresh];删掉它时一起清掉;这个文件不进对话列表。
     */
    @Test fun remembersTheConversationOnScreen() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("查天气", "晴", "succeeded"))
        assertEquals(null, a.currentChat())

        a.setCurrent(CurrentChat.Fresh)
        assertEquals(CurrentChat.Fresh, a.currentChat())
        // 新开的对话还没有对话文件,重启后照样读得回来
        assertEquals(CurrentChat.Fresh, ConversationStore(dir).currentChat())
        assertEquals(listOf(id), ConversationStore(dir).list().map { it.id })

        a.setCurrent(CurrentChat.Open(id))
        assertEquals(CurrentChat.Open(id), ConversationStore(dir).currentChat())
        assertEquals(CurrentChat.Open(id), ConversationStore(dir).current.value)
        // 记在旁边的 current 文件里,不动对话文件、不进列表
        assertEquals(setOf("$id.json", "current"), dir.list()!!.toSet())
        assertEquals(listOf(id), a.list().map { it.id })

        // 删掉这个对话:指向它的记录一起清掉,胶囊回落到最近那个
        a.delete(id)
        assertEquals(null, ConversationStore(dir).currentChat())
    }

    /** 分支复制到选定的那一轮(含在内),之后的不复制;源对话原样不动。 */
    @Test fun branchCopiesThroughTheChosenTurn() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded", atMs = 11L))
        store.append(source, Turn("二", "乙", "succeeded", atMs = 22L))
        store.append(source, Turn("三", "丙", "succeeded", atMs = 33L))
        val target = store.newConversation()
        assertTrue(store.branch(source, target, throughTurn = 1))
        assertEquals(
            listOf(Turn("一", "甲", "succeeded", atMs = 11L), Turn("二", "乙", "succeeded", atMs = 22L)),
            ConversationStore(dir).turns(target),
        )
        // 源对话仍是三轮
        assertEquals(listOf("一", "二", "三"), store.turns(source).map { it.userText })
    }

    /** 分支带走标题、网页来源和分支来源,不带走置顶。 */
    @Test fun branchCopiesTitlePageAndOriginButNotPin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("查天气", "晴", "succeeded"))
        store.setTitle(source, "原对话")
        store.setPinned(source, true, at = 1L)
        val page = PageOrigin("https://a.example/", "a.example", "示例")
        store.setPageOrigin(source, page)
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = true, at = 123L)
        assertTrue(store.branch(source, target, 0, title = "原对话 · 分支", origin = origin))
        val again = ConversationStore(dir)
        assertEquals("原对话 · 分支", again.title(target))
        assertEquals(page, again.pageOrigin(target))
        assertEquals(origin, again.branchOrigin(target))
        assertEquals(null, again.pinnedAt(target))
    }

    /** 源不存在、源文件损坏、轮次越界、目标已有对话文件:都返回 false,什么都不写。 */
    @Test fun branchRejectsBadInput() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.append(source, Turn("二", "乙", "succeeded"))
        val target = store.newConversation()

        assertFalse(store.branch("missing", target, 0))
        assertFalse(java.io.File(dir, "$target.json").exists())

        java.io.File(dir, "broken.json").writeText("{not json")
        assertFalse(store.branch("broken", target, 0))

        assertFalse(store.branch(source, target, throughTurn = 2))
        assertFalse(store.branch(source, target, throughTurn = -1))
        assertFalse(java.io.File(dir, "$target.json").exists())
        assertFalse(java.io.File(dir, "$target.branch").exists())

        store.append(target, Turn("已有", "好", "succeeded"))
        assertFalse(store.branch(source, target, 0))
        assertEquals(listOf("已有"), store.turns(target).map { it.userText })
    }

    /** 分支可以再分支,轮数按上一级的分支内容算,来源指向上一个对话。 */
    @Test fun branchOfBranchWorks() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.append(source, Turn("二", "乙", "succeeded"))
        store.append(source, Turn("三", "丙", "succeeded"))
        val middle = store.newConversation()
        assertTrue(store.branch(source, middle, 2, origin = BranchOrigin(source, 2, afterTurn = true, at = 1L)))
        val leaf = store.newConversation()
        assertTrue(store.branch(middle, leaf, 0, origin = BranchOrigin(middle, 0, afterTurn = true, at = 2L)))
        assertEquals(listOf("一"), store.turns(leaf).map { it.userText })
        assertEquals(middle, store.branchOrigin(leaf)?.parentId)
        assertEquals(source, store.branchOrigin(middle)?.parentId)
    }

    /** 删对话时分支来源一起删掉。 */
    @Test fun deleteRemovesBranchSidecar() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val target = store.newConversation()
        assertTrue(store.branch(source, target, 0, origin = BranchOrigin(source, 0, afterTurn = true, at = 1L)))
        val origin = java.io.File(dir, "$target.branch")
        assertTrue(origin.isFile)
        store.delete(target)
        assertFalse(origin.exists())
        assertEquals(null, store.branchOrigin(target))
    }

    /** 列表带上分支来源;普通对话、没有 .branch 的旧对话为 null。 */
    @Test fun listExposesBranchOrigin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = true, at = 9L)
        assertTrue(store.branch(source, target, 0, origin = origin))
        val listed = ConversationStore(dir).list().associateBy { it.id }
        assertEquals(origin, listed.getValue(target).branchOf)
        assertEquals(null, listed.getValue(source).branchOf)
    }

    /** 从用户消息重新问:只复制这一轮之前的轮次,来源记 after=false。 */
    @Test fun branchBeforeCopiesOnlyEarlierTurns() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.append(source, Turn("二", "乙", "succeeded"))
        store.append(source, Turn("三", "丙", "succeeded"))
        val page = PageOrigin("https://a.example/", "a.example", "示例")
        store.setPageOrigin(source, page)
        val target = store.newConversation()
        val origin = BranchOrigin(source, 1, afterTurn = false, at = 2L)

        assertTrue(store.branchBefore(source, target, beforeTurn = 1, title = "原对话 · 分支", origin = origin))

        assertEquals(listOf("一"), ConversationStore(dir).turns(target).map { it.userText })
        assertEquals(origin, store.branchOrigin(target))
        assertEquals(page, store.pageOrigin(target))
        assertEquals(listOf("一", "二", "三"), store.turns(source).map { it.userText })
    }

    /** 第一轮之前没有轮次:分支是空的,不进侧栏;标题和来源已经写好,第一句话存进来后接着用。 */
    @Test fun branchBeforeTheFirstTurnMakesAnEmptyBranch() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = false, at = 3L)

        assertTrue(store.branchBefore(source, target, beforeTurn = 0, title = "一 · 分支", origin = origin))

        assertEquals(emptyList<Turn>(), store.turns(target))
        assertTrue(java.io.File(dir, "$target.json").isFile)
        assertTrue(store.list().none { it.id == target })
        assertEquals("一 · 分支", store.title(target))
        assertEquals(origin, store.branchOrigin(target))
        store.append(target, Turn("换个问法", "另一个答", "succeeded"))
        assertEquals(listOf("换个问法"), store.turns(target).map { it.userText })
        assertTrue(store.list().any { it.id == target })
    }

    /** 重新问也拒绝坏输入:源不存在、轮次越界、目标已有文件。 */
    /** 人格绑定读得回来;切换只记变化,同一个再写不重复记;null 表示回到默认。 */
    @Test fun personaBindingRoundTripsAndRecordsSwitches() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        assertNull(store.persona(id))
        assertTrue(store.setPersona(id, "p1", at = 10L))
        assertEquals("p1", ConversationStore(dir).persona(id)?.personaId)
        assertEquals(emptyList<PersonaSwitch>(), store.persona(id)?.history)
        assertTrue(store.setPersona(id, "p2", at = 20L))
        assertEquals(listOf(PersonaSwitch(20L, "p1", "p2")), store.persona(id)?.history)
        assertTrue(store.setPersona(id, "p2", at = 30L))
        assertEquals(1, store.persona(id)?.history?.size)
        assertTrue(store.setPersona(id, null))
        assertNull(store.persona(id))
        assertFalse(java.io.File(dir, "$id.persona").exists())
    }

    /** 分支复制当前人格,不复制切换记录;删对话连旁文件一起删。 */
    @Test fun personaBindingFollowsBranchesAndDeletion() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.append(source, Turn("二", "乙", "succeeded"))
        store.setPersona(source, "p1", at = 10L)
        store.setPersona(source, "p2", at = 20L)
        val target = store.newConversation()
        assertTrue(store.branch(source, target, throughTurn = 0))
        assertEquals("p2", store.persona(target)?.personaId)
        assertEquals(emptyList<PersonaSwitch>(), store.persona(target)?.history)
        store.delete(source)
        assertFalse(java.io.File(dir, "$source.persona").exists())
    }

    /** 不合法的人格 id 不写;旁文件里的坏 id 当没有。 */
    @Test fun personaBindingRejectsBadIds() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        assertFalse(store.setPersona(id, "../escape"))
        assertNull(store.persona(id))
        java.io.File(dir, "$id.persona").writeText("""{"current":"../escape"}""")
        assertNull(store.persona(id))
    }

    /** 归档的对话默认不进侧栏;要全部时用 includeArchived;换个实例也还在,取消归档后回来。 */
    @Test fun archivedConversationsHiddenUntilRequested() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.append("b", Turn("订票", "好了", "succeeded"))

        assertTrue(store.setArchived("a", true, at = 123L))
        assertEquals(123L, store.archivedAt("a"))
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(setOf("a", "b"), store.list(includeArchived = true).map { it.id }.toSet())
        assertEquals(123L, store.list(includeArchived = true).first { it.id == "a" }.archivedAt)

        val reopened = ConversationStore(dir)
        assertEquals(123L, reopened.archivedAt("a"))
        assertEquals(listOf("b"), reopened.list().map { it.id })

        assertTrue(reopened.setArchived("a", false))
        assertNull(reopened.archivedAt("a"))
        assertEquals(setOf("a", "b"), reopened.list().map { it.id }.toSet())
    }

    /** 取消归档记下恢复时间;删对话时一起删。 */
    @Test fun unarchiveRecordsTheRestoreTime() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.setArchived("a", true, at = 1L)

        assertTrue(store.setArchived("a", false, at = 456L))
        assertEquals(456L, store.restoredAt("a"))
        assertEquals(456L, ConversationStore(dir).list(includeArchived = true).single().restoredAt)

        store.delete("a")
        assertFalse(File(dir, "a.restored").exists())
        assertNull(ConversationStore(dir).restoredAt("a"))
    }

    /** 删掉归档的对话时,旁文件一起删;用新实例看,免得进程里的删除记录挡住。 */
    @Test fun deleteRemovesArchiveSidecar() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.setArchived("a", true, at = 1L)
        assertTrue(File(dir, "a.archive").isFile)

        store.delete("a")

        assertFalse(File(dir, "a.archive").exists())
        assertNull(ConversationStore(dir).archivedAt("a"))
        assertTrue(ConversationStore(dir).list(includeArchived = true).isEmpty())
    }

    /** 从归档的对话分出来的分支是新的、活跃的,不继承归档。 */
    @Test fun branchDoesNotInheritArchive() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.setArchived(source, true, at = 1L)
        val target = store.newConversation()

        assertTrue(store.branch(source, target, 0))

        assertNull(store.archivedAt(target))
        assertTrue(store.list().any { it.id == target })
        assertTrue(store.list().none { it.id == source })
    }

    /** 归档旁文件读不懂时当作没归档,不挡住列表。 */
    @Test fun corruptArchiveFileIsTreatedAsActive() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("查天气", "晴", "succeeded"))
        File(dir, "a.archive").writeText("not-a-time")

        assertNull(store.archivedAt("a"))
        assertEquals(listOf("a"), store.list().map { it.id })
    }

    /** 归档的对话来了新的一轮就自动取消归档;只改已有那一轮、只改标题不算。 */
    @Test fun appendClearsArchiveButEditingAnExistingTurnDoesNot() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.setArchived("a", true, at = 1L)

        store.updateTurn("a", runId = "missing") { it }
        store.setTitle("a", "天气")
        assertEquals(1L, store.archivedAt("a"))

        store.append("a", Turn("那明天呢", "也晴", "succeeded"))

        assertNull(store.archivedAt("a"))
        assertTrue(store.list().any { it.id == "a" })
    }

    @Test fun generatedAudiosSurviveReopen() {
        val dir = tmp.newFolder("audio")
        val store = ConversationStore(dir)
        val audios = listOf(
            GeneratedAudio("/workspace/out/audio/line.wav", 1_200L, "你好", 42L),
            GeneratedAudio("/workspace/out/audio/two.mp3", null, null, null),
        )
        store.append("a", Turn("说一段", "好", "succeeded", audios = audios))
        assertEquals(audios, ConversationStore(dir).turns("a").single().audios)
    }

    @Test fun projectSidecarPersistsInheritsOnBranchAndCleansOnDelete() {
        val dir = tmp.newFolder("project-sidecar")
        val store = ConversationStore(dir)
        val a = store.newConversation()
        store.append(a, Turn("第一轮", "好了", "succeeded"))
        assertTrue(store.setProject(a, "proj-1"))
        assertFalse(store.setProject(a, "../bad"))
        assertEquals("proj-1", ConversationStore(dir).projectId(a))
        assertEquals("proj-1", store.list().single { it.id == a }.projectId)

        val branched = store.newConversation()
        assertTrue(store.branch(a, branched, 0))
        assertEquals("proj-1", ConversationStore(dir).projectId(branched))

        // 删除源对话连带清掉它的 .project 旁文件,分支保留
        store.delete(a)
        assertNull(store.projectId(a))
        assertFalse(File(dir, "$a.project").exists())
        assertFalse(store.setProject(a, "proj-2"))
        assertEquals("proj-1", store.projectId(branched))

        // 解绑回到独立对话
        assertTrue(store.setProject(branched, null))
        assertNull(store.projectId(branched))
        assertFalse(File(dir, "$branched.project").exists())
    }

    // 通话里说的轮次记着是哪一通;通话记录同编号替换、按接通时刻排,重开读回来不变,删对话连同记录一起删
    @Test fun callRecordsRoundTrip() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val turn = Turn("几点了", "九点", "desk", atMs = 300, callId = "a")
        store.append("p", turn)
        assertEquals("a", ConversationStore(dir).turns("p").single().callId)
        store.append("plain", Turn("问题", "结果", "succeeded"))
        assertFalse("callId" in File(dir, "plain.json").readText())

        store.recordCall("p", ConversationCall("b", 500))
        store.recordCall("p", ConversationCall("a", 200))
        store.recordCall("p", ConversationCall("a", 200, 400, ConversationCall.END_IDLE, spoke = true))
        val calls = ConversationStore(dir).calls("p")
        assertEquals(listOf("a", "b"), calls.map { it.id })
        assertEquals(400L, calls.first().endMs)
        assertEquals(ConversationCall.END_IDLE, calls.first().endReason)
        assertEquals(emptyList<ConversationCall>(), store.calls("plain"))

        store.delete("p")
        assertEquals(emptyList<ConversationCall>(), ConversationStore(dir).calls("p"))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".calls") })
    }

    @Test fun generatedVideosSurviveReopen() {
        val dir = tmp.newFolder("video")
        val store = ConversationStore(dir)
        val videos = listOf(
            com.wangzan101.mika.core.agent.GeneratedVideo("/workspace/out/video/take.mp4", 5_000L, 1280, 720, "海边日落", 42L),
            com.wangzan101.mika.core.agent.GeneratedVideo("/workspace/out/video/raw.mp4"),
        )
        store.append("a", Turn("生成一段", "好", "succeeded", videos = videos))
        assertEquals(videos, ConversationStore(dir).turns("a").single().videos)
    }

    @Test fun miniAppMarksSurviveReopen() {
        val dir = tmp.newFolder("miniapp")
        val store = ConversationStore(dir)
        val marks = listOf(
            com.wangzan101.mika.core.miniapp.MiniAppMark("ledger-3f9a", "记账"),
            com.wangzan101.mika.core.miniapp.MiniAppMark("ledger-3f9a", "记账", batch = 7L),
        )
        store.append("a", Turn("记一笔午饭 18", "记好了", "succeeded", miniapps = marks))
        assertEquals(marks, ConversationStore(dir).turns("a").single().miniapps)
        // 旧记录没有这一项:读出来是空的
        store.append("b", Turn("你好", "你好", "succeeded"))
        assertEquals(emptyList<com.wangzan101.mika.core.miniapp.MiniAppMark>(), ConversationStore(dir).turns("b").single().miniapps)
    }

    @Test fun deskChildUsageForwardsToActiveParentAndStopsAfterParentDelete() = runBlocking {
        val dir = tmp.newFolder("desk-usage")
        val store = ConversationStore(dir)
        store.setDeskParent("c1", "p")
        val firstUpdate = CompletableDeferred<ConversationUsage>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            store.observeUsage("p").collect { usage ->
                if (usage.input > 0 && !firstUpdate.isCompleted) firstUpdate.complete(usage)
            }
        }
        val comp = RequestComposition("gpt-main", 2, 128_000, 100, 50, 20, 30, 10)
        val childMeter = store.meter("c1")
        // 即使前台对话第一轮还没写盘（靠 liveDeskParents 识别），子任务用量和上下文也立即同步给父对话
        childMeter.request(comp)
        childMeter.record(Usage(120, 18, 80, cacheReported = true), 1)
        val expected1 = ConversationUsage(input = 120, output = 18, cached = 80, cacheReportedInput = 120, latest = comp)
        assertEquals(expected1, store.usageSnapshot("c1"))
        assertEquals(expected1, store.usageSnapshot("p"))
        assertEquals(expected1, withTimeout(5_000) { firstUpdate.await() })
        observer.cancel()

        // 父对话存盘并跨实例重开后继续转发；分支不继承子任务用量
        store.append("p", Turn("帮我查", "好", "desk"))
        val reopened = ConversationStore(dir)
        reopened.meter("c1").record(Usage(30, 5, 10, cacheReported = true), 1)
        val expected2 = ConversationUsage(input = 150, output = 23, cached = 90, cacheReportedInput = 150, latest = comp)
        assertEquals(expected2, reopened.usageSnapshot("p"))
        assertEquals(expected2, reopened.observeUsage("p").first())
        assertTrue(reopened.branch("p", "b", 0, origin = BranchOrigin("p", 0, true, 1)))
        assertEquals(ConversationUsage(), reopened.usageSnapshot("b"))

        // 删除父对话后，子对话继续记账不再写回父对话的 .usage
        reopened.delete("p")
        assertFalse(File(dir, "p.json.usage").exists())
        reopened.meter("c1").record(Usage(40, 6), 1)
        assertEquals(ConversationUsage(input = 190, output = 29, cached = 90, cacheReportedInput = 150, latest = comp), reopened.usageSnapshot("c1"))
        assertEquals(ConversationUsage(), reopened.usageSnapshot("p"))
        assertFalse(File(dir, "p.json.usage").exists())

        ConversationStore(dir).meter("c1").record(Usage(10, 2), 1)
        assertFalse(File(dir, "p.json.usage").exists())
    }

    // 前台派出的子对话自己没选主模型:开局跟着前台对话的选择(模型或模型组),前台改选后排队中的任务也跟着走
    @Test fun deskChildRunsOnTheParentsMainChoice() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        assertNull(store.runMainChoice("c1"))
        store.setSettings("p", ConversationSettings(ModelChoice.Group("group-1")))
        assertEquals(ModelChoice.Group("group-1"), store.runMainChoice("c1"))
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-x")))
        assertEquals(ModelChoice.Model("cfg-x"), store.runMainChoice("c1"))
        // 子对话没写旁文件,配置清理不会因为它把这份配置一直留着
        assertEquals(ConversationSettings(), store.settings("c1"))
    }

    // 前台对话的选择还没写进旁文件(通话里派活不经对话页发送):先认那一份,「跟随设置」也压过旧的旁文件
    @Test fun deskChildPrefersTheParentsUnsavedChoice() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-old")))
        store.setPendingMainChoice("p", ModelChoice.Model("cfg-x"))
        assertEquals(ModelChoice.Model("cfg-x"), store.runMainChoice("c1"))
        store.setPendingMainChoice("p", null)
        assertNull(store.runMainChoice("c1"))
    }

    // 自己单独选过的对话照用自己的;不是前台派出的对话不看别人
    @Test fun ownMainChoiceWinsAndPlainChatsIgnoreOthers() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-x")))
        store.setSettings("c1", ConversationSettings(ModelChoice.Model("cfg-own")))
        assertEquals(ModelChoice.Model("cfg-own"), store.runMainChoice("c1"))
        assertNull(store.runMainChoice("plain"))
    }

    @Test fun editTurnUserTextUpdatesOnlyTargetTurnAndPreservesFilesAndLaterTurns() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val f0 = SharedFile("a.txt", 10, "Download/Galaxy/a.txt", "content://a")
        store.append("c1", Turn("first prompt", "first reply", "succeeded", runId = "r0"), listOf(f0))
        store.append("c1", Turn("second prompt", "second reply", "succeeded", runId = "r1"))

        assertFalse(store.editTurnUserText("c1", 0, "   "))
        assertFalse(store.editTurnUserText("c1", 2, "nope"))
        assertFalse(store.editTurnUserText("missing", 0, "nope"))
        assertTrue(store.editTurnUserText("c1", 0, "edited first prompt"))
        assertTrue(store.editTurnUserText("c1", 0, "edited first prompt v2"))

        val records = ConversationStore(dir).records("c1")
        assertEquals(2, records.size)
        assertEquals("edited first prompt v2", records[0].first.userText)
        assertTrue(records[0].first.edited)
        assertEquals(listOf("first prompt", "edited first prompt"), records[0].first.editHistory)
        assertEquals("first reply", records[0].first.outcome)
        assertEquals("r0", records[0].first.runId)
        assertEquals(listOf(f0), records[0].second)
        assertEquals("second prompt", records[1].first.userText)
        assertFalse(records[1].first.edited)
        assertEquals("second reply", records[1].first.outcome)
    }

    @Test fun truncateFromDropsTargetAndLaterTurns() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("t0", "a0", "succeeded"))
        store.append("c1", Turn("t1", "a1", "succeeded"))
        store.append("c1", Turn("t2", "a2", "succeeded"))

        assertFalse(store.truncateFrom("c1", -1))
        assertFalse(store.truncateFrom("c1", 3))
        assertFalse(store.truncateFrom("missing", 0))

        assertTrue(store.truncateFrom("c1", 1))
        assertEquals(listOf("t0"), ConversationStore(dir).turns("c1").map { it.userText })

        assertTrue(store.truncateFrom("c1", 0))
        assertTrue(ConversationStore(dir).turns("c1").isEmpty())
    }

    // 编辑后重发:新的一轮留着改前版本,但不再是「编辑过还没重发」
    @Test fun resentTurnKeepsEditHistoryButIsNoLongerMarkedEdited() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("v1", "a1", "succeeded"))
        assertTrue(store.truncateFrom("c1", 0))
        store.carryEditHistory("c1", "v2", listOf("v1"))
        store.append("c1", Turn("v2", "a2", "succeeded"))

        val stored = ConversationStore(dir).turns("c1").single()
        assertEquals("v2", stored.userText)
        assertFalse(stored.edited)
        assertEquals(listOf("v1"), stored.editHistory)
    }

    // 列表读进程内摘要表:首次全量扫一次,之后各种写入就地更新,不再重读对话文件
    @Test fun listReadsSummaryTableAndWritesUpdateItInPlace() {
        val dir = tmp.newFolder()
        var reads = 0
        val s = ConversationStore(dir, readConversation = { reads++; it.readText() })
        s.append("a", Turn("查天气", "晴", "succeeded"))
        s.append("b", Turn("订票", "好了", "succeeded"))
        s.setDeskParent("child", "a")
        s.append("child", Turn("子任务", "好", "succeeded"))
        // 列表按对话文件的修改时间排,文件时间只精确到内核时钟刻度,c 可能和它们同一刻度写成:先把这几个改成更早的固定时间
        listOf("a", "b", "child").forEachIndexed { i, id -> java.io.File(dir, "$id.json").setLastModified(1_000L * (i + 1)) }
        assertEquals(setOf("a", "b"), s.list().map { it.id }.toSet())
        val loaded = reads

        s.rename("a", "天气")
        s.setPinned("b", true, at = 5)
        s.setArchived("b", true, at = 6)
        s.setProject("a", "p1")
        s.setSettings("a", ConversationSettings(ModelChoice.Model("cfg")))
        s.append("c", Turn("新对话", "好", "succeeded"))
        val listed = s.list(includeArchived = true).associateBy { it.id }
        assertEquals(loaded, reads)
        assertEquals("天气", listed.getValue("a").title)
        assertEquals("p1", listed.getValue("a").projectId)
        assertEquals(5L, listed.getValue("b").pinnedAt)
        assertEquals(6L, listed.getValue("b").archivedAt)
        assertEquals("c", s.list().first().id)
        assertFalse(s.list().any { it.id == "b" })
        assertEquals(listOf("child"), s.deskChildren("a"))
        assertEquals(setOf("cfg"), s.referencedModelConfigIds())

        s.delete("a")
        assertEquals(setOf("b", "c", "child"), s.list(includeArchived = true).map { it.id }.toSet())
        assertTrue(s.referencedModelConfigIds().isEmpty())
        // 新开的实例从盘上扫出同一份
        assertEquals(s.list(includeArchived = true), ConversationStore(dir).list(includeArchived = true))
    }
}
