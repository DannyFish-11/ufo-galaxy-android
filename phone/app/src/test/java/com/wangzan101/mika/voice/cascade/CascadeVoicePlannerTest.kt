package com.wangzan101.mika.voice.cascade

import com.wangzan101.mika.calls.VolcRealtimeEvent
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.voice.SpeechEvent
import com.wangzan101.mika.voice.SpeechSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 外拨人设电话:计划器先定每句怎么回,模型回「不接」记号时整句不说。 */
@OptIn(ExperimentalCoroutinesApi::class)
class CascadeVoicePlannerTest {
    private class Listen(vararg texts: String) : (FeedRecorder) -> SpeechSession {
        private val queue = ArrayDeque(texts.toList())
        override fun invoke(feed: FeedRecorder): SpeechSession {
            feed.start()
            val text = queue.removeFirstOrNull() ?: ""
            return object : SpeechSession {
                val out = Channel<SpeechEvent>(Channel.UNLIMITED)
                override val events: Flow<SpeechEvent> = out.receiveAsFlow()
                override val live = false
                override fun release() { feed.stop(); out.trySend(SpeechEvent.Final(text)); out.close() }
                override fun cancel() { feed.cancel(); out.close() }
            }
        }
    }

    private class Brain(val answer: String) : DeskBrain {
        val replied = mutableListOf<String>()
        val heard = mutableListOf<String>()
        val remembered = mutableListOf<String>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { replied += userText; ctx.say(answer) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) { remembered += assistantText }
        override fun heard(userText: String) { heard += userText }
        override fun seed(prior: List<Turn>) {}
    }

    private class Planner(val decision: PlannedTurn) : TurnPlanner {
        val said = mutableListOf<String>()
        val prepared = mutableListOf<String>()
        override fun bind(prepare: (String) -> Unit) { prepare("准备好的话。"); prepared += "准备好的话。" }
        override suspend fun turn(heard: String) = decision
        override fun said(text: String) { said += text }
        override fun close() {}
    }

    private val synthesized = mutableListOf<String>()

    private fun TestScope.session(brain: DeskBrain, listen: Listen, planner: TurnPlanner? = null, marks: List<String> = emptyList()):
        Pair<CascadeVoiceSession, MutableList<VolcRealtimeEvent>> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = brain, listen = listen,
            speak = { synthesized += it; CascadeVoiceSession.PcmAudioOut(ByteArray(16_000), 16_000) },
            silenceMs = 500, bargeIn = true, dispatcher = dispatcher, clock = { testScheduler.currentTime },
            planner = planner, ignoreMarks = marks,
        )
        val events = mutableListOf<VolcRealtimeEvent>()
        launch(dispatcher) { session.events.collect { events += it } }
        return session to events
    }

    private fun CascadeVoiceSession.talk() {
        val pcm = Pcm16.toBytes(tone(400)) + ByteArray(16 * 2 * 700)
        pcm.toList().chunked(640).forEach { sendPcm16(it.toByteArray()) }
    }

    private fun List<VolcRealtimeEvent>.spoken() = filterIsInstance<VolcRealtimeEvent.AssistantTranscript>().joinToString("") { it.delta }

    @Test
    fun `a prepared line is spoken without asking the model and both sides are remembered`() = runTest {
        val brain = Brain("模型的话。")
        val planner = Planner(PlannedTurn.Say("准备好的话。"))
        val (session, events) = session(brain, Listen("有位"), planner)
        advanceUntilIdle()
        assertTrue("准备好的话。" in synthesized) // 接上就先合成
        session.talk()
        advanceUntilIdle()
        assertEquals("准备好的话。", events.spoken())
        assertEquals(emptyList<String>(), brain.replied)
        assertEquals(listOf("有位"), brain.heard)
        assertEquals(listOf("准备好的话。"), brain.remembered)
        assertEquals(listOf("准备好的话。"), planner.said)
        assertEquals(1, synthesized.count { it == "准备好的话。" })
        session.close()
    }

    @Test
    fun `a quiet turn says nothing but keeps what was heard`() = runTest {
        val brain = Brain("模型的话。")
        val (session, events) = session(brain, Listen("嗯"), Planner(PlannedTurn.Quiet))
        session.talk()
        advanceUntilIdle()
        assertEquals("", events.spoken())
        assertEquals(listOf("嗯"), brain.heard)
        assertEquals(emptyList<String>(), brain.replied)
        session.close()
    }

    @Test
    fun `a live turn speaks the filler then the model's reply`() = runTest {
        val brain = Brain("七点半有位。")
        val planner = Planner(PlannedTurn.Live("嗯，我看一下。"))
        val (session, events) = session(brain, Listen("几点有位"), planner)
        session.talk()
        advanceUntilIdle()
        assertEquals("嗯，我看一下。七点半有位。", events.spoken())
        assertEquals(listOf("几点有位"), brain.replied)
        assertEquals(listOf("嗯，我看一下。七点半有位。"), planner.said)
        session.close()
    }

    @Test
    fun `a reply that starts with the ignore mark is not spoken`() = runTest {
        val (session, events) = session(Brain("[忽略]"), Listen("妈你把电视关小点"), marks = listOf("[忽略]", "【忽略】"))
        session.talk()
        advanceUntilIdle()
        assertEquals("", events.spoken())
        session.close()
    }

    @Test
    fun `replies that only look like the mark at first are still spoken`() = runTest {
        val (session, events) = session(Brain("[停顿] 好的。"), Listen("你好"), marks = listOf("[忽略]"))
        session.talk()
        advanceUntilIdle()
        assertEquals("[停顿] 好的。", events.spoken())
        session.close()
    }
}
