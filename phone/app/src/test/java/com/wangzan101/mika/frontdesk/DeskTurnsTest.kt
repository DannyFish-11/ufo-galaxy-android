package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskLedger
import com.wangzan101.mika.core.frontdesk.DeskTaskPort
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DispatchOutcome
import com.wangzan101.mika.core.frontdesk.ReplyContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 前台一轮(聊天页和外部入口共用的那一份)。 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskTurnsTest {
    @get:Rule val tmp = TemporaryFolder()

    private object NoPort : DeskTaskPort {
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?) = DispatchOutcome.Failed("none")
        override fun state(taskId: String): StateFlow<TaskState>? = null
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    private class SaysBrain(val words: String) : DeskBrain {
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say(words) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private fun TestScope.turns(store: ConversationStore) = DeskTurns(
        store, { id, words -> DeskToolExecutor(NoPort, DeskLedger(), words, { 0L }, id) }, { _, _ -> },
        backgroundScope, StandardTestDispatcher(testScheduler),
    )

    @Test fun externalWriteFailureIsVisibleWithoutLosingLocalUiFallback() = runTest {
        // 用普通文件代替对话目录，让写入确定失败。
        val line = turns(ConversationStore(tmp.newFile())).line("c")
        val turn = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(turn) }.exceptionOrNull()
        assertEquals(true, failure is java.io.IOException)
        line.persist(turn.copy(via = null))
    }

    @Test fun externalPersistOfDeletedConversationFailsWhileChatPersistStaysSilent() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("旧话", "旧回话", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val line = turns.line("c")
        store.delete("c")
        val external = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(external) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        line.persist(external.copy(via = null))
        assertTrue(store.turns("c").isEmpty())
    }

    @Test fun everyEntryGetsTheSameLineSoOneConversationHasOneQueue() = runTest {
        val turns = turns(ConversationStore(tmp.newFolder()))
        assertSame(turns.line("c"), turns.line("c"))
        assertSame(turns.line("c").queue, turns.line("c").queue)
    }

    @Test fun wordsFromAnotherAssistantAreStoredWithWhereTheyCameFrom() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("在 Galaxy 里说的", "好", DeskTurn.STATUS))
        val line = turns(store).line("c")
        val brain = SaysBrain("好的,我去查。")
        val outcome = line.queue.withLock { line.reply(brain, "帮我比较三款扫地机器人", "desk-1", 5L, object : DeskTurnSink {}, via = "Claude") }
        assertEquals("好的,我去查。", outcome.spoken)
        // 存下的按时刻排,这一轮按用户的话找
        val saved = store.turns("c").single { it.runId == "desk-1" }
        assertEquals("Claude", saved.via)
        assertEquals("帮我比较三款扫地机器人", saved.userText)
        assertEquals("好的,我去查。", saved.outcome)
        // 垫给前台的是存下的轮次,在 Mika 里说的也在
        assertEquals(listOf("在 Galaxy 里说的"), brain.seeded.single().map { it.userText })
    }

    /** 按步说话的前台:每一项是一步说的话(空串是这一步没开口)。 */
    private class RoundsBrain(val rounds: List<String>) : DeskBrain {
        override suspend fun reply(userText: String, ctx: ReplyContext) {
            rounds.forEachIndexed { i, words -> if (i > 0) ctx.nextRound(); if (words.isNotEmpty()) ctx.say(words) }
        }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) {}
    }

    // 一轮只留一句回话:看到工具结果后又开口,就换掉前面几步说的;后面不开口,前面说的就是回话
    @Test fun aTurnKeepsTheWordsOfTheLastRoundThatSpoke() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val live = mutableListOf<String>()
        val sink = object : DeskTurnSink { override suspend fun said(now: String) { live += now } }
        suspend fun turn(id: String, vararg rounds: String) =
            line.queue.withLock { line.reply(RoundsBrain(rounds.toList()), "看下我的主页", id, 1L, sink) }.spoken
        assertEquals("已经开始了:点「我」进主页,读昵称和数据。", turn("d1", "我来接着操作。", "", "已经开始了:点「我」进主页,读昵称和数据。"))
        assertEquals("好,我去查。", turn("d2", "好,我去查。", ""))
        assertEquals("已经开始了:点「我」进主页,读昵称和数据。", store.turns("c").single { it.runId == "d1" }.outcome)
        // 聊天页上同样是换掉,不是接在后面
        assertEquals("已经开始了:点「我」进主页,读昵称和数据。", live[1])
    }

    // 删除后旧入口的迟到回话不写回;删后复用编号时换新入口,迟到的删除通知不把新入口丢掉
    @Test fun deletingAConversationDropsLateRepliesAndStartsAFreshLineWhenTheIdIsReused() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("旧话", "旧回话", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val stale = turns.line("c")
        assertEquals(0L, stale.epoch)

        // 删除通知还没被收走(没 runCurrent):按旧代次写回也不该把对话写回来
        store.delete("c")
        val fresh = turns.line("c")
        assertNotSame(stale, fresh)
        assertTrue(fresh.epoch > stale.epoch)
        stale.persist(Turn("迟到的回话", "旧", DeskTurn.STATUS))
        assertTrue(store.turns("c").isEmpty())

        // 删后新触发的计划在原编号下留下结果;新入口照常写入,旧入口的回话仍被丢弃
        store.append("c", Turn("定时结果", "早上好", "succeeded"), runEpoch = store.epoch("c"))
        stale.persist(Turn("迟到的回话", "旧", DeskTurn.STATUS))
        fresh.persist(Turn("新话", "新回话", DeskTurn.STATUS))
        assertEquals(listOf("定时结果", "新话"), store.turns("c").map { it.userText })
        // 迟到的删除通知只丢掉旧入口,新入口还在
        assertSame(fresh, turns.line("c"))
    }

    /** 电脑答的不排队;电脑临了接不上、改由手机答的一句照样排队,「取消」认得出是它说的。 */
    @Test fun aReplyThatFallsBackToThePhoneTakesItsTurn() = runTest {
        val line = turns(ConversationStore(tmp.newFolder())).line("c")
        val elsewhere = object : DeskBrain by SaysBrain("") { override val alongside = true }
        val saidNow = mutableListOf<String?>()
        line.queue.lock()
        backgroundScope.launch { line.inTurn(elsewhere) { saidNow += "computer" } }
        backgroundScope.launch { line.onItsOwn("取消刚才那件") { saidNow += line.words.saidNow("取消刚才那件") } }
        runCurrent()
        assertEquals(listOf<String?>("computer"), saidNow)
        line.queue.unlock()
        runCurrent()
        assertEquals(listOf<String?>("computer", "取消刚才那件"), saidNow)
        assertEquals(null, line.words.saidNow("取消刚才那件"))
    }

    /** 一个窗口里说的话,说完存下之前别的窗口也看得见:原话先在,答的字跟着长,存下了就拿掉。 */
    @Test fun everyWindowSeesWhatIsBeingSaidInTheConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val more = CompletableDeferred<Unit>()
        val brain = object : DeskBrain by SaysBrain("") {
            override val alongside = true
            override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say("明天"); more.await(); ctx.say("有雨。") }
        }
        line.queue.lock() // 前面那件还没做完,电脑答的这句照样马上答
        val said = async { line.say(brain, "明天天气", "desk-1", 5L) }
        runCurrent()
        assertEquals(listOf(LiveTurn("desk-1", "明天天气", 5L, "明天")), line.live.value)
        assertTrue(store.turns("c").isEmpty())
        more.complete(Unit)
        assertEquals("明天有雨。", said.await().spoken)
        assertTrue(line.live.value.isEmpty())
        assertEquals("明天有雨。", store.turns("c").single { it.runId == "desk-1" }.outcome)
    }

    /** 停下:不管哪个窗口里说的,没回完的都停,说出来的那部分留着。 */
    @Test fun stoppingTheLineKeepsWhatWasAlreadySaid() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val brain = object : DeskBrain by SaysBrain("") {
            override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say("说了一半"); awaitCancellation() }
        }
        val said = backgroundScope.launch { line.say(brain, "讲个长故事", "desk-1", 5L) }
        runCurrent()
        line.stop()
        runCurrent()
        assertTrue(said.isCancelled)
        assertTrue(line.live.value.isEmpty())
        assertEquals("说了一半", store.turns("c").single().outcome)
    }
}
