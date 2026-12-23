package com.wangzan101.mika.i18n

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale

class ClockFormatTest {
    private fun plain(s: String) = s.replace(' ', ' ').replace(' ', ' ')

    @After fun reset() {
        ClockFormat.uses24Hour = { true }
        UiText.source = null
    }

    @Test
    fun secondsFollowTheHourCycle() {
        val t = LocalTime.of(21, 30, 5)
        assertEquals("21:30:05", ClockFormat.formatTime(t, use24Hour = true, Locale.US, withSeconds = true))
        assertEquals("9:30:05 PM", plain(ClockFormat.formatTime(t, use24Hour = false, Locale.US, withSeconds = true)))
    }

    /** 界面上的钟点跟系统小时制和界面语言走,不再写死 24 小时制。 */
    @Test
    fun clockUsesSystemHourCycleAndUiLanguage() {
        val at = 21L * 3_600_000 + 30 * 60_000 // 1970-01-01 21:30 UTC
        UiText.source = ResFileTexts.english
        ClockFormat.uses24Hour = { false }
        assertEquals("9:30 PM", plain(ClockFormat.clock(at, ZoneOffset.UTC)))
        assertEquals("1970-01-01 9:30 PM", plain(ClockFormat.dateTime(at, ZoneOffset.UTC)))
        UiText.source = ResFileTexts.chinese
        assertEquals("下午9:30", ClockFormat.clock(at, ZoneOffset.UTC))
        ClockFormat.uses24Hour = { true }
        assertEquals("21:30", ClockFormat.clock(at, ZoneOffset.UTC))
    }
}
