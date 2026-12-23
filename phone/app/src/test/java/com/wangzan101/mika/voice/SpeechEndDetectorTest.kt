package com.wangzan101.mika.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechEndDetectorTest {
    /** 每 50ms 一个音量,和录音器的块一样;返回第一次说「说完了」时的毫秒数,没说为 null。 */
    private fun SpeechEndDetector.feed(vararg spans: Pair<Float, Long>, from: Long = 0L): Long? {
        var t = from
        for ((level, ms) in spans) {
            val end = t + ms
            while (t < end) {
                if (onLevel(level, t)) return t
                t += 50
            }
        }
        return null
    }

    @Test fun endsAfterAPauseFollowingSpeech() {
        val at = SpeechEndDetector().feed(0.01f to 500L, 0.3f to 2_000L, 0.02f to 3_000L)
        // 2.5 秒开始安静,1.5 秒后收尾
        assertTrue(at != null && at in 3_950L..4_100L)
    }

    @Test fun shortPausesBetweenWordsDoNotEndIt() {
        val d = SpeechEndDetector()
        assertTrue(d.feed(0.3f to 1_000L, 0.02f to 1_000L, 0.3f to 1_000L, 0.02f to 1_000L, 0.3f to 1_000L) == null)
    }

    @Test fun backgroundHumBetweenQuietAndSpeechKeepsListening() {
        // 说过话之后音量停在两个门槛之间(比如还在小声说):不算安静
        assertTrue(SpeechEndDetector().feed(0.3f to 500L, 0.06f to 5_000L) == null)
    }

    @Test fun nothingSaidStopsAfterTheNoSpeechLimit() {
        val d = SpeechEndDetector()
        assertTrue(d.feed(0.02f to 7_900L) == null)
        assertTrue(d.onLevel(0.02f, 8_000L))
    }

    @Test fun speechResetsTheSilenceClock() {
        val d = SpeechEndDetector()
        d.feed(0.3f to 500L, 0.02f to 1_400L)
        assertFalse(d.onLevel(0.3f, 1_900L))
        assertFalse(d.onLevel(0.02f, 3_000L))
        assertTrue(d.onLevel(0.02f, 4_500L))
    }
}
