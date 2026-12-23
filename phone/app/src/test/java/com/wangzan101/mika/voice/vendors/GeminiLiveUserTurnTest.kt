package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.calls.VolcRealtimeEvent
import com.wangzan101.mika.calls.VolcRealtimeEvent.UserSpeaking
import com.wangzan101.mika.calls.VolcRealtimeEvent.UserSpeechEnded
import com.wangzan101.mika.calls.VolcRealtimeEvent.UserTranscript
import com.wangzan101.mika.calls.VolcRealtimeProtocol
import com.wangzan101.mika.core.frontdesk.DeskTools
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveUserTurnTest {
    private val events = mutableListOf<VolcRealtimeEvent>()
    private val turn = GeminiLiveUserTurn { events += it }

    private fun take(): List<VolcRealtimeEvent> = events.toList().also { events.clear() }
    private fun final(text: String) = UserTranscript(text, isFinal = true)
    private fun draft(text: String) = UserTranscript(text, isFinal = false)

    @Test fun piecesAddUpAndTheWholeSentenceIsFinalBeforeTheToolCall() {
        turn.onChunk("Open the map ")
        turn.onInterim("and find")
        turn.onChunk("and find a cafe")
        assertEquals(listOf(UserSpeaking, draft("Open the map "), draft("Open the map and find"),
            draft("Open the map and find a cafe")), take())
        turn.onToolCall()
        assertEquals(listOf(UserSpeechEnded, final("Open the map and find a cafe")), take())
        turn.onModelOutput()
        turn.onTurnComplete()
        assertTrue(take().isEmpty())
    }

    @Test fun aToolCallAheadOfTheWordsOpensTheTurnAndTheWordsCloseIt() {
        turn.onToolCall()
        assertEquals(listOf(UserSpeaking), take())
        turn.onChunk("Call me a cab")
        assertEquals(listOf(UserSpeechEnded, final("Call me a cab")), take())
    }

    @Test fun lateWordsNeverAnnounceASpeakerOverTheReply() {
        turn.onModelOutput()
        turn.onChunk("What time is it")
        assertEquals(listOf(UserSpeechEnded, final("What time is it")), take())
        turn.onChunk(" now")
        turn.onTurnComplete()
        assertEquals(listOf(UserTranscript(" now", isFinal = true, isCurrentTurn = false)), take())
    }

    @Test fun wordsThatCutInSurviveTheEndOfTheReplyTheyCutOff() {
        turn.onChunk("Tell me a story")
        turn.onModelOutput()
        take()
        turn.onChunk("No, ")
        turn.onInterrupted()
        assertEquals(listOf(UserSpeaking, draft("No, ")), take())
        turn.onTurnComplete()
        turn.onChunk("play music")
        turn.onModelOutput()
        assertEquals(listOf(draft("No, play music"), UserSpeechEnded, final("No, play music")), take())
    }

    @Test fun cuttingInOnTheGreetingStartsASpokenTurn() {
        turn.onTyped()
        turn.onModelOutput()
        turn.onChunk("Set a ")
        turn.onInterrupted()
        turn.onTurnComplete()
        turn.onChunk("timer")
        assertEquals(listOf(UserSpeaking, draft("Set a "), draft("Set a timer")), take())
    }

    @Test fun typedWordsBackTheirOwnToolCall() {
        turn.onChunk("hi")
        turn.onModelOutput()
        turn.onTyped()
        turn.onInterrupted()
        turn.onTurnComplete()
        take()
        turn.onToolCall()
        assertTrue(take().isEmpty())
    }

    @Test fun phoneCallsGetThePhoneToolsAndInAppCallsTheDeskTools() {
        fun names(phone: Boolean) = GeminiLiveProtocol.tools(phone, "en").map { it["name"]!!.jsonPrimitive.content }.toSet()
        assertEquals(setOf(VolcRealtimeProtocol.DTMF_FUNCTION, DeskTools.ASK_OWNER), names(phone = true))
        assertEquals(VolcRealtimeProtocol.deskToolNames, names(phone = false))
    }
}
