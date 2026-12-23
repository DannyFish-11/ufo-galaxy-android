package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TextCutTest {
    private val emoji = "🎉"
    private val loneHigh = 0xD83C.toChar().toString()

    @Test fun aCutInsideAnEmojiStepsBackOneUnit() {
        assertEquals("ab", "ab$emoji tail".takeWhole(3))
        assertEquals("ab$emoji ", "ab$emoji tail".takeWhole(5))
    }

    /** 退了会空(上限为 1、开头就是 emoji)时不退:这一处仍是半个字符,但调用方不会拿到空串。 */
    @Test fun aOneUnitCutIsLeftAlone() {
        assertEquals(loneHigh, emoji.takeWhole(1))
    }

    @Test fun everythingElseIsTake() {
        val s = "a$emoji b"
        for (max in 0..s.length + 3) {
            val expected = if (max == 2) "a" else s.take(max)
            assertEquals("max=$max", expected, s.takeWhole(max))
        }
        assertEquals("", "".takeWhole(5))
        // 切点后面不是低代理(本来就畸形的文字):照旧,不多削
        assertEquals("a$loneHigh", "a$loneHigh".takeWhole(5))
        assertEquals("a$loneHigh", "a${loneHigh}b".takeWhole(2))
    }

    @Test fun wholeEndCountsFromTheGivenStart() {
        val s = "xx ab$emoji tail"
        assertEquals(5, s.wholeEnd(3, 3))
        assertEquals(s.length, s.wholeEnd(3, 100))
        assertEquals(s.length, s.wholeEnd(s.length, 1))
    }

    @Test fun takeLastWholeStepsForwardOutOfAnEmoji() {
        assertEquals(" tail", "ab$emoji tail".takeLastWhole(6))
        assertEquals("$emoji tail", "ab$emoji tail".takeLastWhole(7))
        assertEquals("", "ab".takeLastWhole(0))
        assertEquals("ab", "ab".takeLastWhole(5))
    }
}
