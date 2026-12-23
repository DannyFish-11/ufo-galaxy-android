package com.wangzan101.mika.core.cap.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 整页正文按 PageRead 分段:每段至多 maxChars 个 UTF-16 单元,切点不落在一对代理中间。 */
class PageReadSegmentTest {
    private val emoji = "🎉"

    @Test fun aCutInsideAnEmojiLeavesTheWholeEmojiToTheNextSegment() {
        val page = "促销 $emoji 全场"
        val first = PageRead(maxChars = 4, offset = 0).segment(page)
        assertEquals("促销 ", first.text)
        assertTrue(first.truncated)
        assertEquals(3, first.nextOffset)
        val next = PageRead(maxChars = 4, offset = 3).segment(page)
        assertEquals("$emoji 全", next.text)
        assertEquals(7, next.nextOffset)
        val last = PageRead(maxChars = 4, offset = 7).segment(page)
        assertEquals("场", last.text)
        assertFalse(last.truncated)
        assertNull(last.nextOffset)
    }

    @Test fun aCutOutsideAnEmojiIsWhereItAlwaysWas() {
        val page = "促销 $emoji 全场"
        val (text, next) = PageRead(maxChars = 5, offset = 0).segment(page)
        assertEquals("促销 $emoji", text)
        assertEquals(5, next)
        val whole = PageRead(maxChars = 8, offset = 0).segment(page)
        assertEquals(page, whole.text)
        assertNull(whole.nextOffset)
        val tiny = PageRead(maxChars = 1, offset = 1).segment(page)
        assertEquals("销", tiny.text)
        assertEquals(2, tiny.nextOffset)
    }

    /** 一段只许一个单元、下一段正从 emoji 起头:退了就空了、nextOffset 停在原地,这时不退。 */
    @Test fun aOneUnitSegmentDoesNotGetStuckOnAnEmoji() {
        val seg = PageRead(maxChars = 1, offset = 3).segment("促销 $emoji 全场")
        assertEquals(1, seg.text.length)
        assertEquals(4, seg.nextOffset)
    }

    @Test fun anOffsetPastTheEndGivesAnEmptyLastSegment() {
        val seg = PageRead(maxChars = 100, offset = 50).segment("促销 $emoji 全场")
        assertEquals("", seg.text)
        assertFalse(seg.truncated)
        assertNull(seg.nextOffset)
    }

    @Test fun pagingThroughAnEmojiRichTextLosesNothingAndNeverSplitsACharacter() {
        val text = "第一段 😀 中间 $emoji$emoji 结尾 👍🏿 尾。".repeat(3) + "🙂"
        for (max in 2..9) {
            val segments = mutableListOf<String>()
            var next: Int? = 0
            var reads = 0
            while (next != null) {
                val seg = PageRead(max, next).segment(text)
                segments += seg.text
                assertTrue("max=$max 这一段超过上限", seg.text.length <= max)
                assertEquals("max=$max 读完了还报有下一段", seg.nextOffset != null, seg.truncated)
                next = seg.nextOffset
                assertTrue("max=$max 读不完", ++reads <= text.length)
            }
            segments.forEach { s ->
                assertFalse("max=$max 段尾是半个高代理", s.isNotEmpty() && s.last().isHighSurrogate())
                assertFalse("max=$max 段首是半个低代理", s.isNotEmpty() && s.first().isLowSurrogate())
            }
            assertEquals("max=$max", text, segments.joinToString(""))
        }
    }
}
