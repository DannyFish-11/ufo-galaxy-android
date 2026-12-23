package com.wangzan101.mika.i18n

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/**
 * 界面上显示钟点的统一做法:取界面语言的短时间格式,再换成系统设置的 12/24 小时制,上午/下午放哪边跟语言走。
 * 只管给人看的文字;日志、文件名、给模型看的时间不走这里。
 */
object ClockFormat {
    /** 系统此刻是不是 24 小时制。App 启动时装上读系统设置的实现;单测里默认 24 小时制。 */
    @Volatile
    var uses24Hour: () -> Boolean = { true }

    /** [locale] 的钟点格式,换成 [use24Hour] 要的小时制;[withSeconds] 时带秒。引号里的字面文字(如加拿大法语的 'h')原样保留。 */
    fun timePattern(locale: Locale, use24Hour: Boolean, withSeconds: Boolean = false): String {
        val base = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, locale)
        val hasDayPeriod = unquoted(base).any { it in DAY_PERIOD }
        val out = StringBuilder()
        var quoted = false
        var i = 0
        while (i < base.length) {
            val ch = base[i]
            if (ch == '\'') {
                quoted = !quoted
                out.append(ch)
                i++
                continue
            }
            if (quoted) {
                out.append(ch)
                i++
                continue
            }
            var j = i
            while (j < base.length && base[j] == ch) j++
            when (ch) {
                in HOURS -> out.append(
                    when {
                        use24Hour -> "HH"
                        (ch == 'h' || ch == 'K') && j - i >= 2 -> "hh"
                        else -> "h"
                    },
                )
                in DAY_PERIOD -> if (!use24Hour) out.append('a')
                'm' -> out.append(base, i, j).append(if (withSeconds) ":ss" else "")
                else -> out.append(base, i, j)
            }
            i = j
        }
        val pattern = out.toString().trim { it.isWhitespace() || Character.isSpaceChar(it) }
        return when {
            use24Hour || hasDayPeriod -> pattern
            dayPeriodLeads(locale) -> "a$pattern"
            else -> "$pattern a"
        }
    }

    fun formatTime(time: LocalTime, use24Hour: Boolean, locale: Locale, withSeconds: Boolean = false): String =
        DateTimeFormatter.ofPattern(timePattern(locale, use24Hour, withSeconds), locale).format(time)

    /** 某一刻在 [zone] 的钟点,按界面语言和系统小时制写。 */
    fun clock(atMs: Long, zone: ZoneId = ZoneId.systemDefault(), withSeconds: Boolean = false): String =
        formatTime(Instant.ofEpochMilli(atMs).atZone(zone).toLocalTime(), uses24Hour(), uiLocale(), withSeconds)

    /** 「2026-03-05 下午3:20」:日期用数字,钟点按 [clock]。 */
    fun dateTime(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "${DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))} ${clock(atMs, zone)}"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val HOURS = setOf('h', 'H', 'k', 'K')
    private val DAY_PERIOD = setOf('a', 'b', 'B')

    /** 中日韩的 12 小时制把上午/下午写在前面(「上午9:05」)。只在这种语言默认 24 小时制、要补上午/下午时用。 */
    private fun dayPeriodLeads(locale: Locale) = locale.language in setOf("zh", "ja", "ko")

    internal fun unquoted(pattern: String): String =
        pattern.split('\'').filterIndexed { i, _ -> i % 2 == 0 }.joinToString("")
}
