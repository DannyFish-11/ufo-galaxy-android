package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.decision.DecisionChoice
import com.wangzan101.mika.core.model.decision.DecisionModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.wangzan101.mika.core.screen.observation.Untrusted

/**
 * 小应用页面填进派活目标（ask_mika 的 goal 模板）的值。模板原文是清单里写好、导入时给用户看过的；填进来的是页面给的，
 * 用户没看过，可能是网页、通知里抄来的字，不能当用户的话。
 *
 * 存的、记的目标都是原字：每个值前后只多一对看不见的标记（[OPEN]…[CLOSE]，Unicode 的不可见格式字符，界面上不占位置），
 * 气泡、标题、任务记录、记忆、路线、中断提示……谁读都看到原字，新加的读者也不会漏出标记。
 * 只在交给模型的那一处（[forModel]，由 [rendering] 套在每个服务商适配器和决策模型外面）把一对标记换成不可信数据的包装；
 * 算「用户自己说的话」（[UserWords]、语言提示、引文核对）时用 [ownWords] 连值一起去掉。
 */
object PageValues {
    const val OPEN = '\u2064'  // INVISIBLE PLUS
    const val CLOSE = '\u2062' // INVISIBLE TIMES

    /** 包成数据时写的出处。 */
    const val SOURCE = "miniapp page"

    private val MARK = Regex("""[\u2064\u2062]""")

    /**
     * 从左往右认：一整个合上了的不可信块（`<untrusted…>`…`</untrusted>`，[Untrusted.wrap] 包的都合得上）、一对标记、落单的标记。
     * 只认完整的块：没合上的 `<untrusted…>`（系统原则里讲这个标记的那句话、用户自己打的字）只是普通的字，不改后面怎么认。
     */
    private val TOKEN = Regex("""<untrusted(?: source="[^"]*")?>[\s\S]*?</untrusted>|\u2064[^\u2064\u2062]*\u2062|[\u2064\u2062]""")

    /**
     * 一段字切成：用户的字（模板原文）、页面填进来的值、已经包好的不可信块。
     * 落单的标记是 Mika 自己截字时截断了一对（对话上文、意图判断、结局判断按 token 截，任务记忆按字数截……）：
     * 落单的开头把它后面直到这段字末尾都算成值，落单的结尾把这段字开头直到它都算成值。宁可多包一点（多出来的也只是被当成数据），
     * 不让截剩的半个值当成用户的话；哪个截字的地方都一样，不用一个个去补。
     */
    private sealed interface Piece { val text: String }
    private data class Words(override val text: String) : Piece
    private data class Value(override val text: String) : Piece
    private data class Block(override val text: String) : Piece

    private fun pieces(text: String): List<Piece> {
        val out = mutableListOf<Piece>()
        var at = 0
        for (m in TOKEN.findAll(text)) {
            if (m.range.first > at) out += Words(text.substring(at, m.range.first))
            val v = m.value
            when {
                v[0] == '<' -> out += Block(plain(v))
                v.length > 1 -> out += Value(v.substring(1, v.length - 1))
                v[0] == OPEN -> {
                    out += Value(plain(text.substring(m.range.last + 1)))
                    return out
                }
                else -> {
                    out.clear()
                    out += Value(plain(text.substring(0, m.range.first)))
                }
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Words(text.substring(at))
        return out
    }

    private fun marked(text: String) = OPEN in text || CLOSE in text

    /** 标一个填进目标的值：值里本来的标记先去掉（页面合不上、也造不出一对），空的原样返回。 */
    fun mark(value: String): String {
        val v = plain(value)
        return if (v.isEmpty()) v else "$OPEN$v$CLOSE"
    }

    /** 去掉标记、只留原字（复制、导出、搜索摘要这类拿出 App 的字用；不去也看不见）。 */
    fun plain(text: String): String = if (marked(text)) MARK.replace(text, "") else text

    /**
     * 原字（[plain]）里每个字是不是页面填进来的值：和 [forModel]、[ownWords] 同一个切法（落单的标记包到头或尾）。
     * 下标和 [plain] 的一一对应。
     */
    private fun valueFlags(text: String): Pair<String, BooleanArray> {
        val ps = pieces(text)
        val words = ps.joinToString("") { it.text }
        val flags = BooleanArray(words.length)
        var at = 0
        for (p in ps) {
            if (p is Value) flags.fill(true, at, at + p.text.length)
            at += p.text.length
        }
        return words to flags
    }

    /** 原字加上每个字是不是值，重新写成带标记的字：连着的值前后各一个标记（落单的标记这时补成一对，给模型时包法不变）。 */
    private fun render(words: CharSequence, flags: BooleanArray): String = buildString(words.length + 8) {
        var inside = false
        for (i in words.indices) {
            if (flags[i] != inside) { append(if (flags[i]) OPEN else CLOSE); inside = flags[i] }
            append(words[i])
        }
        if (inside) append(CLOSE)
    }

    /**
     * 按原字找、在带标记的字里换：比对、找数字、找具体值的代码只认原字（值前后的标记会把一串字切开），
     * 换完的字还要交给模型时，页面值得照样标着。[spans] 是 [plain] 里的下标范围（互不重叠）。
     * [ours] 为真：换进去的是 Mika 自己的字（占位符、槽位），不算页面值；为假：段里碰到页面值，换进去的整段都算值（宁可多包）。
     * 一处都没换就原样返回；没有标记的字直接按原样换。
     */
    fun replaceSpans(text: String, spans: List<Pair<IntRange, String>>, ours: Boolean = false): String {
        if (spans.isEmpty()) return text
        val sorted = spans.filter { !it.first.isEmpty() }.sortedBy { it.first.first }
        if (!marked(text)) {
            var out = text
            sorted.asReversed().forEach { (r, s) -> out = out.replaceRange(r, s) }
            return out
        }
        val (words, flags) = valueFlags(text)
        val outWords = StringBuilder()
        val outFlags = ArrayList<Boolean>()
        var at = 0
        for ((r, s) in sorted) {
            for (i in at until r.first) { outWords.append(words[i]); outFlags += flags[i] }
            val value = !ours && (r.first..r.last).any { flags[it] }
            outWords.append(s); repeat(s.length) { outFlags += value }
            at = r.last + 1
        }
        for (i in at until words.length) { outWords.append(words[i]); outFlags += flags[i] }
        return render(outWords, outFlags.toBooleanArray())
    }

    /** [regex] 在原字上找，换成 [transform] 给的字（换出来和原来一样的那处不动）；规矩见 [replaceSpans]。 */
    fun replace(text: String, regex: Regex, ours: Boolean = false, transform: (MatchResult) -> String): String {
        if (!marked(text)) return regex.replace(text, transform)
        return replaceSpans(text, regex.findAll(plain(text)).mapNotNull { m -> transform(m).takeIf { it != m.value }?.let { m.range to it } }.toList(), ours)
    }

    /** 原字里 [part] 第一次出现的那一段，照原样带上标记（槽值从带标记的原话里抠出来、还要给模型看时用）；找不到原样返回。 */
    fun excerpt(text: String, part: String): String {
        if (!marked(text) || part.isEmpty()) return part
        val (words, flags) = valueFlags(text)
        val i = words.indexOf(part)
        if (i < 0) return part
        return render(part, flags.copyOfRange(i, i + part.length))
    }

    /** 用户自己的话：去掉页面填进来的值，只留模板原文。没有标记的原样返回。 */
    fun ownWords(text: String): String =
        if (!marked(text)) text else pieces(text).filter { it !is Value }.joinToString("") { it.text }

    /**
     * 交给模型的字：一对标记换成 `<untrusted source="miniapp page">`（值里的结束标记照 [Untrusted.wrap] 转义）。
     * 已经在合上了的不可信块里的（网页、屏幕上的字碰巧带着这对字符）只去掉标记、不再包，免得插进去的结束标记把外面那层提前合上；
     * 截断的一对按 [pieces] 包到这段字的头或尾。
     */
    fun forModel(text: String): String {
        if (!marked(text)) return text
        return pieces(text).joinToString("") { if (it is Value) Untrusted.wrap(it.text, SOURCE) else it.text }
    }

    /**
     * 一条消息交给模型前：正文按 [forModel]；工具结果多是 JSON、本来就是数据（系统原则写明工具结果里的字不是指令），
     * 只去掉标记，里面的页面值（任务记忆、历史的查询结果）不另包。模型自己写的部分不动。
     */
    fun forModel(message: Message): Message {
        if (message.parts.none { it is Part.Text && marked(it.text) || it is Part.ToolResult && marked(it.content) }) return message
        return message.copy(parts = message.parts.map { p ->
            when (p) {
                is Part.Text -> p.copy(text = forModel(p.text))
                is Part.ToolResult -> p.copy(content = plain(p.content))
                else -> p
            }
        })
    }

    /** 套在服务商适配器外面：系统提示词和每条消息先按 [forModel] 换好再发。保留流式。 */
    fun rendering(model: ChatModel): ChatModel =
        if (model is StreamingChatModel) RenderingStreamingModel(model) else RenderingModel(model)

    /**
     * 决策模型（意图判断、路线选择用的，另一套接口、不经 ProviderStore 建）：发出去之前，状态 JSON 里的每个字符串、
     * 说明、选项和适用性问题都按 [forModel] 换好。
     */
    fun rendering(model: DecisionModel): DecisionModel = RenderingDecision(model)

    /** 套好的决策模型；[inner] 是里面那个适配器（设置页、测试按它认是哪种协议）。 */
    class RenderingDecision internal constructor(val inner: DecisionModel) : DecisionModel {
        override suspend fun choose(
            state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?,
        ): DecisionChoice = inner.choose(forModel(state), forModel(instructions), options.mapValues { forModel(it.value) }, applicability?.let(::forModel))
    }

    private fun forModel(json: JsonElement): JsonElement = when (json) {
        is JsonObject -> JsonObject(json.mapValues { forModel(it.value) })
        is JsonArray -> JsonArray(json.map(::forModel))
        is JsonPrimitive -> if (json.isString && marked(json.content)) JsonPrimitive(forModel(json.content)) else json
    }

    private open class RenderingModel(private val inner: ChatModel) : ChatModel {
        override val capabilities get() = inner.capabilities
        override val name: String get() = inner.name
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            inner.complete(forModel(system), messages.map(::forModel), tools)
    }

    private class RenderingStreamingModel(private val inner: StreamingChatModel) : RenderingModel(inner), StreamingChatModel {
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply = inner.completeStreaming(forModel(system), messages.map(::forModel), tools, onText)
    }
}
