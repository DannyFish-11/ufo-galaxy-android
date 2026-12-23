package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.takeWhole

/**
 * 用户的话里引用了前面的一条消息时怎么写:话的最前面一行标明引的是谁的话(固定的英文,模型一看就懂;对话页认这一行),
 * 接着每行以「> 」开头的是引的内容,空一行后是用户这次说的话。例如
 * ```
 * > [Quoting your earlier reply]
 * > 明天上午有小雨……
 *
 * 那要带伞吗
 * ```
 * 这句话原样存进对话、交给任务(新任务、插话都一样),模型看到的就是这样;对话页据此把引的内容画成气泡上方一小块淡色。
 * 引的那一段:语言提示和回答的语言检查不算;记忆、技能的引文只在引的是用户自己说过的话时算(见 [UserWords])。旧对话里的话没有这一行,照原样显示。
 */
object QuoteMessage {
    /** 引的是谁的话:Mika 的回答,还是用户自己说过的话。 */
    enum class From(val header: String) {
        Mika("> [Quoting your earlier reply]"),
        You("> [Quoting my earlier message]"),
    }

    /** 引的内容最多交给模型这么多字,多的截掉、末尾加「…」。 */
    const val MAX_CHARS = 1000

    /** 多段编号格式里「> 1. 原文」的序号行;批注行的前缀。 */
    private val ITEM = Regex("> (\\d+)\\. (.+)")
    private const val NOTE_MARK = "批注："
    private const val USER_NOTE = ">$NOTE_MARK"
    private const val LEGACY_NOTE = ">    $NOTE_MARK"
    private const val ESCAPED_CONTINUATION = ">| "

    data class Quote(val from: From, val text: String)

    /** 拆开的一句话:[quote] 是引的那条(没引为 null),[words] 是用户这次说的话(没引时是原话)。 */
    data class Parsed(val quote: Quote?, val words: String)

    /** 同一条回复里选中的一段引文:[text] 是引的原文,[note] 是用户给这段写的批注(没有就是空串)。 */
    data class AnnotatedQuote(val text: String, val note: String = "", val legacyNote: Boolean = false) {
        /** 旧格式的缩进行也可能是引文的一部分，只有用户改过才按新批注写回。 */
        fun withNote(value: String) = if (value == note) this else copy(note = value, legacyNote = false)
    }

    /** 同一条回复里选中的多段引文(也可能只有一段)。 */
    data class Quotes(val from: From, val items: List<AnnotatedQuote>)

    /** 拆开的一句话:[quotes] 是多段引文(没引为 null),[words] 是用户这次说的话。 */
    data class ParsedQuotes(val quotes: Quotes?, val words: String)

    private fun parsedItem(text: String, note: String, legacyNote: Boolean): AnnotatedQuote =
        AnnotatedQuote(text, note.removePrefix(if (legacyNote) LEGACY_NOTE else USER_NOTE), legacyNote)

    /** 引的内容:去掉首尾空白,超过 [max] 截断加「…」。 */
    fun clip(text: String, max: Int = MAX_CHARS): String {
        val t = text.trim()
        return if (t.length <= max) t else t.takeWhole(max).trimEnd() + "…"
    }

    /**
     * 引用在前,话在后;没有引用或引的内容是空的时就是原话。引的内容按 [max] 截(用户在输入框引一条是 [MAX_CHARS];
     * 前台把一件任务的完整结果交给另一件时不截)。
     */
    fun compose(quote: Quote?, words: String, max: Int = MAX_CHARS): String {
        val body = quote?.let { clip(it.text, max) }?.takeIf { it.isNotEmpty() } ?: return words
        val block = (listOf(quote.from.header) + body.lines().map { if (it.isBlank()) ">" else "> $it" }).joinToString("\n")
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    /**
     * 多段引用在前,话在后:只有一段且没有批注时走旧的单条格式(与 [compose] 的旧版逐字节一致);
     * 否则写成编号块——每段一行「> 序号. 原文」,多行引文的续行缩进 4 格,批注行以「>批注：」开头。
     * 引文按 [max] 累计截断:前一段用剩的额度才给后一段。
     */
    fun compose(quotes: Quotes, words: String, max: Int = MAX_CHARS): String {
        val single = quotes.items.singleOrNull()
        if (single != null && single.note.isBlank()) {
            return compose(Quote(quotes.from, single.text), words, max)
        }
        var remaining = max
        val kept = mutableListOf<AnnotatedQuote>()
        for (item in quotes.items) {
            val t = item.text.trim()
            if (t.isEmpty()) continue
            if (remaining <= 0) break
            kept += item.copy(text = clip(item.text, remaining), note = item.note.trim().lines().joinToString(" "))
            remaining -= t.length
        }
        if (kept.isEmpty()) return words
        val block = buildString {
            append(quotes.from.header)
            var i = 0
            for (item in kept) {
                i++
                val lines = item.text.lines()
                append('\n').append("> ").append(i).append(". ").append(lines.first())
                for (l in lines.drop(1)) {
                    val line = if (l.isBlank()) ">" else ">    $l"
                    append('\n').append(if (line.startsWith(LEGACY_NOTE)) ESCAPED_CONTINUATION + l else line)
                }
                if (item.note.isNotBlank()) {
                    val prefix = if (item.legacyNote) LEGACY_NOTE else USER_NOTE
                    append('\n').append(prefix).append(item.note)
                }
            }
        }
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    fun parse(text: String): Parsed {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() } ?: return Parsed(null, text)
        var i = 1
        val quoted = mutableListOf<String>()
        while (i < lines.size && lines[i].startsWith(">")) {
            quoted += lines[i].removePrefix(">").removePrefix(" ")
            i++
        }
        return Parsed(Quote(from, quoted.joinToString("\n").trim()), lines.drop(i).joinToString("\n").trim())
    }

    /** 拆开的一句话:兼容旧的单条格式和多段编号格式。 */
    fun parseQuotes(text: String): ParsedQuotes {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() }
            ?: return ParsedQuotes(null, text)
        // 只在开头连续的引用行内识别编号。任何歧义都按整段单条引用处理，不能把剩余行交给正文。
        fun single(): ParsedQuotes {
            val parsed = parse(text)
            val item = AnnotatedQuote(parsed.quote?.text.orEmpty())
            return ParsedQuotes(Quotes(from, listOf(item)), parsed.words)
        }
        val items = mutableListOf<AnnotatedQuote>()
        var i = 1
        while (i < lines.size && lines[i].startsWith(">")) {
            val item = ITEM.matchEntire(lines[i]) ?: return single()
            if (item.groupValues[1] != (items.size + 1).toString()) return single()
            val passage = StringBuilder(item.groupValues[2])
            i++
            while (i < lines.size) {
                val line = lines[i]
                when {
                    line == ">" -> passage.append('\n')
                    line.startsWith(LEGACY_NOTE) -> break
                    line.startsWith(">    ") -> passage.append('\n').append(line.removePrefix(">    "))
                    line.startsWith(ESCAPED_CONTINUATION) -> passage.append('\n').append(line.removePrefix(ESCAPED_CONTINUATION))
                    else -> break
                }
                i++
            }
            // 每段最多一条批注，且必须在段尾。再次遇到批注或续行时，下一轮会退回单条引用。
            val next = lines.getOrNull(i).orEmpty()
            val legacy = next.startsWith(LEGACY_NOTE)
            val note = if (legacy || next.startsWith(USER_NOTE)) lines[i++] else ""
            items += parsedItem(passage.toString(), note, legacy)
        }
        if (items.isEmpty() || items.singleOrNull()?.note?.isBlank() == true) return single()
        return ParsedQuotes(Quotes(from, items), lines.drop(i).joinToString("\n").trim())
    }

    /** 去掉引用后的话;没引用的原样返回。 */
    fun words(text: String): String = parse(text).words
}
