package com.wangzan101.mika.core.run

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/**
 * 消息渠道绑定机主时用的配对码和配对指令,各渠道共用一份:
 * - 码:从 [ALPHABET](去掉了易混的 I、O、0、1)里均匀取 [length] 个字符;Discord、Slack 6 位,Telegram 9 位(进 /start 深链)。
 * - Discord、Slack:设置页教用户私信 [command](`!pair 码`);收的时候 `!pair`、`/pair`、`pair` 带码或只发码都认([matches])。
 *   配对之后再收到这类指令([isPairingCommand])不当成任务。
 * - Telegram:用 `t.me/<bot>?start=码` 深链,机器人收到的是 `/start 码`([startPayload]);配对后再收到 `/start` 也不当成任务([isStartCommand])。
 */
object ChannelPairing {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** 设置页教用户发的指令前缀。 */
    const val COMMAND = "!pair"
    /** 配对码长度:Discord、Slack 让用户手打,6 位;Telegram 放在深链里,9 位。 */
    const val CODE_LENGTH = 6
    const val TELEGRAM_CODE_LENGTH = 9
    const val START = "/start"

    /** 配对后仍按配对指令处理(不当任务)的前缀:设置页教的那个,和斜杠写法。 */
    private val COMMAND_PREFIXES = listOf("$COMMAND ", "/pair ")
    /** 收配对码时还认的不带符号的写法。 */
    private const val BARE_PREFIX = "pair "

    fun generate(length: Int = CODE_LENGTH, random: Random = SecureRandom().asKotlinRandom()): String =
        buildString(length) { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    /** 设置页显示、复制给用户的那句指令。 */
    fun command(code: String): String = "$COMMAND $code"

    fun isPairingCommand(text: String): Boolean {
        val t = text.trim()
        return COMMAND_PREFIXES.any { t.startsWith(it, ignoreCase = true) }
    }

    /** 一条消息里的配对码:去掉指令前缀(`!pair`、`/pair`、`pair`),没有前缀就是整条;空消息为 null。 */
    fun parse(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val prefix = (COMMAND_PREFIXES + BARE_PREFIX).firstOrNull { t.startsWith(it, ignoreCase = true) }
        return if (prefix == null) t else t.substring(prefix.length).trim()
    }

    /** 这条消息带的是不是 [expected] 这个码(不分大小写)。 */
    fun matches(text: String, expected: String): Boolean {
        if (expected.isBlank()) return false
        return parse(text)?.equals(expected.trim(), ignoreCase = true) == true
    }

    /** Telegram `/start 码`(或 `/start@机器人 码`)里的码;不是 /start 或没带码为 null。 */
    fun startPayload(text: String): String? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(START)) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0]
        if (cmd != START && !cmd.startsWith("$START@")) return null
        return parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** 配对后收到的 Telegram `/start`(带不带码)是配对的回声,不当任务。 */
    fun isStartCommand(text: String): Boolean = startPayload(text) != null || text == START
}
