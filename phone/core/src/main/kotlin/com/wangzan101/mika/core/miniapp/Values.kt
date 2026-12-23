package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * 列值转换：动作参数（JSON）→ 库里存的值，库里的值 → 给界面和模型的 JSON（设计稿 §6.3）。
 * 存法：money 整数分、time 毫秒、date yyyy-MM-dd、bool 0/1、json 紧凑文本、file data/files/ 下的相对路径。
 * JSON null 一律存 NULL；必填由动作检查，这里不管。
 */
object Values {
    /**
     * 把 [v] 转成 [col] 列要存的值。失败时消息是一句英文、以列名 [name] 开头，如 `amount: expected a number`。
     * time 的 ISO 本地时间按 [zone] 解释，"now" 取 [nowMs]；date 的 "today" 是 [zone] 里 [nowMs] 那天。
     */
    fun toDb(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Result<Any?> {
        if (v is JsonNull) return Result.success(null)
        if (col.type == ColType.json) return Result.success(Json.encodeToString(JsonElement.serializer(), v))
        val p = v as? JsonPrimitive
        val text = p?.content?.trim()
        val value: Any? = when (col.type) {
            ColType.text -> p?.content
            ColType.number -> text?.let(::decimal)?.toDouble()?.takeIf { it.isFinite() }
            // 按十进制原文换算到分，避免 1.005 这类二进制误差；用 scaleByPowerOfTen 只改小数位，
            // movePointRight 会把负的小数位补成整数（1e100000000 时就是上亿位）
            ColType.money -> text?.let(::decimal)?.let { roundToLong(it.scaleByPowerOfTen(2)) }
            ColType.bool -> when (text) {
                "true", "1" -> 1L
                "false", "0" -> 0L
                else -> null
            }
            ColType.time -> text?.let { time(it, nowMs, zone) }
            ColType.date -> text?.let { date(it, nowMs, zone) }
            ColType.enum -> text?.takeIf { p.isString && it in col.values }
            ColType.ref -> text?.let(::decimal)?.let { runCatching { it.longValueExact() }.getOrNull() }
            ColType.file -> text?.takeIf { p.isString && isRelativePath(it) }
            ColType.json -> error("handled above")
        }
        return if (value != null) Result.success(value) else Result.failure(IllegalArgumentException("$name: ${expected(col)}"))
    }

    /** 库里的值转回 JSON；money 输出元，bool 输出 true/false，json 解析回原结构。类型对不上（旧数据）时按原值给出。 */
    fun fromDb(col: ColumnDecl, v: Any?): JsonElement = when {
        v == null -> JsonNull
        col.type == ColType.money && v is Number -> JsonPrimitive(v.toLong() / 100.0)
        col.type == ColType.bool && v is Number -> JsonPrimitive(v.toLong() != 0L)
        (col.type == ColType.time || col.type == ColType.ref) && v is Number -> JsonPrimitive(v.toLong())
        col.type == ColType.number && v is Number -> JsonPrimitive(v.toDouble())
        col.type == ColType.json && v is String ->
            runCatching { Json.parseToJsonElement(v) }.getOrElse { JsonPrimitive(v) }
        v is Number -> JsonPrimitive(v)
        v is ByteArray -> JsonPrimitive("<${v.size} bytes>")
        else -> JsonPrimitive(v.toString())
    }

    /**
     * 别人库里已经存着的值（导入的 data.db）按写入时的同一套 [toDb] 再过一遍：先按存法还原成动作参数会给的样子，
     * 再转成要存的值。存储类型不对、枚举不在选项里、bool 不是 0/1、日期或 JSON 写坏了、文件路径越界都失败；
     * 日期还得已经是规范写法（库里的 "today" 不是日期）。消息和 [toDb] 一样以列名 [name] 开头。
     */
    fun fromStored(name: String, col: ColumnDecl, v: Any?): Result<Any?> {
        if (v == null) return Result.success(null)
        val input: JsonElement? = when (col.type) {
            ColType.text, ColType.date, ColType.enum, ColType.file -> (v as? String)?.let(::JsonPrimitive)
            ColType.json -> (v as? String)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            // 存的是分，还原成元的十进制原文，免得经过 Double 丢精度
            ColType.money -> (v as? Long)?.let { JsonPrimitive(BigDecimal.valueOf(it, 2).toPlainString()) }
            ColType.number -> (v as? Number)?.let(::JsonPrimitive)
            ColType.bool, ColType.time, ColType.ref -> (v as? Long)?.let(::JsonPrimitive)
        }
        val fail = { Result.failure<Any?>(IllegalArgumentException("$name: ${expected(col)}")) }
        if (input == null) return fail()
        // 时刻和日期都已是存法，用不到"现在"和时区；固定成 0 和 UTC，结果不随设备变
        val out = toDb(name, col, input, 0L, ZoneOffset.UTC)
        return if (col.type == ColType.date && out.getOrNull() != v) fail() else out
    }

    /**
     * 列声明的缺省值换成库里存的值；没写缺省值为 null。缺省值本身不合法（如 enum 改了 values）
     * 时抛 IllegalArgumentException，迁移靠这个整体回滚。"today" 按 [zone] 算。
     */
    fun defaultOf(col: ColumnDecl, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Any? =
        col.default?.let { toDb("default", col, it, nowMs, zone).getOrThrow() }

    /**
     * [col] 的缺省值是否随写入的时刻变（time 的 "now"、"today"，date 的 "today"）。不另列关键词：
     * 按两个不同的时刻各换算一次，和 [time]、[date] 认的写法同源，那边多认一个说法这里自动跟上。
     * 缺省值不合法时和 [defaultOf] 一样抛。
     */
    fun defaultDependsOnNow(col: ColumnDecl, zone: ZoneId): Boolean =
        col.default != null && defaultOf(col, 0L, zone) != defaultOf(col, TWO_DAYS_MS, zone)

    /** [defaultDependsOnNow] 比的第二个时刻：隔开两天，"today" 在任何时区都落到另一天。 */
    private const val TWO_DAYS_MS = 2 * 86_400_000L

    private fun expected(col: ColumnDecl): String = when (col.type) {
        ColType.text -> "expected a string"
        ColType.number, ColType.money -> "expected a number"
        ColType.bool -> "expected true, false, 0 or 1"
        ColType.time -> "expected milliseconds, \"now\", a local time like 2026-11-30T12:00, a date like 2026-11-30 or \"today\""
        ColType.date -> "expected a date like 2026-11-30 or \"today\""
        ColType.enum -> "expected one of ${col.values.joinToString(", ")}"
        ColType.ref -> "expected an integer row id"
        ColType.file -> "expected a relative path under data/files/"
        ColType.json -> "expected JSON"
    }

    /** 数字或数字字符串；NaN、Infinity 这类 BigDecimal 不认，正好拒掉。 */
    private fun decimal(s: String): BigDecimal? = s.toBigDecimalOrNull()

    /**
     * 四舍五入成 Long，放不下时为 null。先按数量级挡掉：1e100000000 这种短字符串直接 setScale
     * 会造出上亿位的整数（卡几十秒再内存溢出），1e-100000000 则要除以 10 的上亿次方。
     */
    private fun roundToLong(d: BigDecimal): Long? {
        val intDigits = d.precision() - d.scale()
        return when {
            intDigits > 19 -> null
            // 绝对值小于 0.1，四舍五入必是 0
            intDigits < 0 -> 0L
            else -> runCatching { d.setScale(0, RoundingMode.HALF_UP).longValueExact() }.getOrNull()
        }
    }

    /**
     * 只有日期（2026-12-01、"today"）的值：给时间列时它说的是那一整天。调用方据此把上界放到那天结束（[ActionEngine] 的过滤）；
     * 不是字符串或带了时刻时为 null。
     */
    fun dayOnly(v: JsonElement, nowMs: Long, zone: ZoneId): LocalDate? {
        val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return runCatching { LocalDate.parse(s) }.getOrNull()
    }

    /**
     * 时刻：毫秒、"now"、ISO 本地时间（按 [zone]）或带时区的时间；日期和时刻中间写空格也收，只给日期（或 "today"）时是那天 0 点。
     * 时间参数、日期参数都经这里，模型和界面常见的几种写法一处收齐。
     */
    private fun time(s: String, nowMs: Long, zone: ZoneId): Long? {
        if (s == "now") return nowMs
        // 日期列认 "today"，时间列也认：和只给日期一样，是今天 0 点
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        decimal(s)?.let { return roundToLong(it) }
        instant(s, zone)?.let { return it }
        return runCatching { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    /** ISO 写法的时刻（本地按 [zone]，或带时区）；「2026-11-30 12:00」这样中间是空格的、「9:00」这样一位数的小时也认。不是时刻为 null。 */
    private fun instant(s: String, zone: ZoneId): Long? {
        val iso = DATE_TIME.matchEntire(s)?.let { "${it.groupValues[1]}T${it.groupValues[2].padStart(2, '0')}${it.groupValues[3]}" } ?: s
        return try {
            LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            // 带时区的写法（2026-11-30T04:00:00Z、+08:00）也收
            runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        }
    }

    /** 日期：yyyy-MM-dd、"today"，或一个时刻（取它在 [zone] 里是哪天）。 */
    private fun date(s: String, nowMs: Long, zone: ZoneId): String? {
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()
        runCatching { LocalDate.parse(s).toString() }.getOrNull()?.let { return it }
        return instant(s, zone)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
    }

    /** 日期、分隔（T 或空格）、小时、其余；一位数的小时补成两位，LocalDateTime 只认两位。 */
    private val DATE_TIME = Regex("""(\d{4}-\d{2}-\d{2})(?:T| +)(\d{1,2})(:\d{2}.*)""")

    /** 只收 data/files/ 下的相对路径：不能以 / 开头，不能有 .. 段或空段。 */
    private fun isRelativePath(s: String): Boolean =
        s.isNotEmpty() && !s.startsWith("/") && '\\' !in s && s.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
