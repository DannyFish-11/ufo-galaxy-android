package com.wangzan101.mika.media

import android.media.session.PlaybackState
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.voice.VoicePlayback
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class ChatMediaReadAloudTest {
    @Test fun mediaControlsCoverLoadingPlaybackAndSegmentGapsOnlyWhileReading() {
        val states = listOf(VoicePlayback.Loading, VoicePlayback.Playing, VoicePlayback.Loading, VoicePlayback.Idle)
        assertEquals(
            listOf(PlaybackState.STATE_BUFFERING, PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, null),
            states.map { it.readingMediaState(reading = true) },
        )
        assertNull(VoicePlayback.Error("offline").readingMediaState(reading = true))
        assertNull(VoicePlayback.Playing.readingMediaState(reading = false))
    }

    @Test fun applicationEntryPropagatesSynthesisFailureAndAllowsRetry() = runTest {
        val media = ChatMedia(MikaApp())
        val failure = IOException("voice service offline")
        var attempts = 0
        val synthesize: suspend (String) -> Unit = {
            if (++attempts == 1) throw failure
        }

        try {
            media.speak("first", synthesize)
            fail("The chat error handler must receive synthesis failures")
        } catch (e: IOException) {
            assertSame(failure, e)
        }
        media.speak("retry", synthesize)
        assertEquals(2, attempts)
    }

    @Test fun applicationEntryPreservesCancellation() = runTest {
        val media = ChatMedia(MikaApp())
        val cancellation = CancellationException("stopped")
        try {
            media.speak("answer") { throw cancellation }
            fail("Cancellation must propagate")
        } catch (e: CancellationException) {
            assertSame(cancellation, e)
        }
    }
}
