package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.ContextBuilder
import com.wangzan101.mika.core.agent.ContextKind
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.ceil

/** What a brain may do during one reply: speak, and call a tool whose result comes back through the session. */
interface ReplyContext {
    /** Streams reply text; it is split, synthesized and played in order. */
    suspend fun say(delta: String)

    /** Emits a tool call to the session's owner and waits for its result; null when it never arrives. */
    suspend fun callTool(name: String, arguments: JsonObject): JsonObject?

    /**
     * Another model round of the same reply begins (after tool results). A turn keeps one reply: text said from here on,
     * if any, replaces what earlier rounds said — that was the way there. Rounds that say nothing leave it as it is.
     */
    suspend fun nextRound() {}
}

/** The person pressed stop on this reply. A brain that has the work done elsewhere passes the stop on. */
class StoppedByUser : CancellationException("Stopped by the user")

/** The conversational brain: the "think" step of a standard call, and the front desk that talks while tasks run behind it. */
interface DeskBrain {
    /** Answered elsewhere, where the order of replies is decided too: this reply does not wait for the ones before it. */
    val alongside: Boolean get() = false

    /** Answers [userText]; cancelled when the user starts talking again. */
    suspend fun reply(userText: String, ctx: ReplyContext)

    /** A tool result that arrived after its reply was cancelled; answer it as a new turn. */
    suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext)

    /** Something worth telling the user unprompted (a backend task moved on); it is added as a note and answered as a new turn. */
    suspend fun notice(text: String, ctx: ReplyContext)

    /** Something the assistant said verbatim (greeting, closing line). */
    fun remember(assistantText: String)

    /** Something the user said that was answered without the model (a prepared line) or not answered at all. */
    fun heard(userText: String) {}

    /** Earlier turns of the conversation, so the first reply already knows them; ignored once the history has started. */
    fun seed(prior: List<Turn>)
}

/**
 * A text model with a rolling history and optional tools. Streaming models speak while they write; others speak
 * when the reply is complete. Tool calls loop back into the model a bounded number of times.
 * [background], when given, is fetched before every model call and sent as one trailing note after the history.
 * It never enters [system] or the history, and is marked [Message.uncached] so adapters keep the moving cache mark
 * on the history before it: the request prefix stays byte-stable for prompt caching, the note is always current,
 * and old notes never pile up.
 * Earlier turns trimmed off the history are folded into one reference note that also trails the history and is
 * likewise [Message.uncached]: it changes as the conversation goes on, without invalidating the cached prefix.
 * When the brain can start work ([DeskTools.DISPATCH] is among [tools]) and a reply to the user ends having called
 * no tool, [judge] checks whether that reply told the user work is under way; if so the brain is sent back once
 * ([NOT_STARTED_NOTE]) to start it or say plainly it has not.
 */
class LlmBrain(
    private val model: ChatModel,
    private val system: String,
    private val tools: List<ToolSpec>,
    private val maxMessages: Int = 40,
    private val maxToolRounds: Int = 4,
    private val background: DeskBackground? = null,
    /** Where a dropped background note's error goes; the app wires its own logger. */
    private val log: (String) -> Unit = { System.err.println(it) },
    /** Whether requests from this brain update [ConversationUsage.latest]. */
    private val recordRequest: Boolean = true,
    /** Judges whether a reply that called no tool still told the user work is under way; a light model will do. */
    private val judge: ChatModel = model,
) : DeskBrain {
    private val canStartWork = tools.any { it.name == DeskTools.DISPATCH }
    private val history = mutableListOf<Message>()
    private val opening = StringBuilder()
    private val lock = Any()

    /**
     * 历史开头被截掉的话折成的行(见 [trim]):最早的 [FOLDED_HEAD_TURNS] 轮固定留在 [foldedHead],之后的按先后进 [foldedTail];
     * 放不下时从中间丢(先丢 [foldedTail] 最早的),「我们最开始聊的是什么」聊多久都答得上。[foldedNote] 是它们在预算内渲染并缓存的尾注。
     */
    private val foldedHead = mutableListOf<String>()
    private val foldedTail = ArrayDeque<String>()

    /** [foldedHead] 里已有几轮(用户说的话的行数);满了或中间丢过行之后,新的行都进 [foldedTail]。 */
    private var foldedHeadTurns = 0
    private var foldedHeadClosed = false

    /** 两段各行按 [TokenEstimate.cost] 累加的成本,判断放不放得下时不必重建整段。 */
    private var foldedCost = 0.0

    /** 中间丢过行没有、丢了几轮;写进开头几轮之后那一行说明。 */
    private var foldedLeftOut = false
    private var foldedLeftOutTurns = 0

    /** 折出来的摘要尾注:只在新的一行折进来时重算一次;没折过话、或窗口小到连外壳和开头都放不下时为 null。 */
    private var foldedNote: Message? = null

    /** 摘要外壳和标题的固定成本,口径同 [TokenEstimate.cost](未取整)。 */
    private val foldedFixedCost = TokenEstimate.cost(
        ContextBuilder.envelope(ContextKind.PriorTurns, FOLDED_SOURCE, FOLDED_HEADER),
    )

    /** 摘要各行之间那个换行的成本,口径同上。 */
    private val foldedNewlineCost = TokenEstimate.cost("\n")

    /** 折出来的摘要最多占多少 token:小窗口按窗口的 [FOLDED_WINDOW_SHARE] 收紧,窗口不知道时用 [FOLDED_MAX_TOKENS]。 */
    private val foldedMaxTokens = model.capabilities.contextTokens.takeIf { it > 0 }?.let { minOf(FOLDED_MAX_TOKENS, it / FOLDED_WINDOW_SHARE) }
        ?: FOLDED_MAX_TOKENS

    override suspend fun reply(userText: String, ctx: ReplyContext) {
        addUser(userText, Author.User)
        run(ctx, userText)
    }

    override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {
        addUser(lateResultNote(name, result.toString()), Author.Mika)
        run(ctx)
    }

    override suspend fun notice(text: String, ctx: ReplyContext) {
        addUser(UPDATE_PREFIX + text, Author.Mika)
        run(ctx)
    }

    /**
     * 存下来的对话里有只有结果的行(后台写回的进展)、也有用户说了话没得到回答的行,直接摆进去会出现开头是助手、
     * 或者两条同一方的话挨着,有的服务商会拒收。这里把挨着的同一方的话并成一条(有用户原话的算用户说的),
     * 开头的助手话丢掉:模型看到的总是从用户开口、一来一回的历史。
     */
    override fun seed(prior: List<Turn>) {
        synchronized(lock) {
            if (history.isNotEmpty()) return
            val seeded = mutableListOf<Message>()
            for (turn in prior) {
                // 和外部入口看到的同一套写法(DeskTranscript):别的 AI 转来的话标明从哪来;
                // 写回会话的结果原样给,不截;一件任务的汇报带上它的编号,追问细节时前台用它整篇读结果和文档
                if (turn.userText.isNotBlank()) seeded.addText(Role.User, DeskTranscript.user(turn), Author.User)
                if (turn.outcome.isNotBlank() && seeded.isNotEmpty()) seeded.addText(Role.Assistant, DeskTranscript.mika(turn), Author.Mika)
            }
            seeded.forEach(::add)
        }
    }

    /** 和上一条是同一方的纯文字时并进去,否则另起一条。 */
    private fun MutableList<Message>.addText(role: Role, text: String, author: Author) {
        val last = lastOrNull()
        if (last == null || last.role != role || last.parts.any { it !is Part.Text }) {
            add(Message(role, listOf(Part.Text(text)), author))
            return
        }
        val merged = last.parts.filterIsInstance<Part.Text>().joinToString("") { it.text } + "\n" + text
        this[lastIndex] = Message(role, listOf(Part.Text(merged)), if (author == Author.User) Author.User else last.author)
    }

    override fun heard(userText: String) = addUser(userText, Author.User)

    override fun remember(assistantText: String) {
        synchronized(lock) {
            if (history.isEmpty()) opening.append(assistantText).append('\n')
            else history += Message(Role.Assistant, listOf(Part.Text(assistantText)), Author.Mika)
        }
    }

    /**
     * One reply: model rounds until one calls no tool. [userText] is set when the user is the one being answered;
     * then a reply that called no tool at all but told the user work is under way is sent back once to start it.
     * Notes and late results never are: an `[update]` must not start anything on its own.
     */
    private suspend fun run(ctx: ReplyContext, userText: String? = null) {
        var calledTool = false
        var sentBack = false
        repeat(maxToolRounds) { round ->
            if (round > 0) ctx.nextRound()
            val reply = complete(ctx, step = round + 1)
            val calls = reply.filterIsInstance<Part.ToolCall>()
            add(Message(Role.Assistant, reply.filterNot { it is Part.Thinking }.ifEmpty { listOf(Part.Text("")) }, Author.Mika))
            if (calls.isEmpty()) {
                if (userText == null || calledTool || sentBack || round == maxToolRounds - 1) return
                val said = reply.filterIsInstance<Part.Text>().joinToString("") { it.text }
                if (!promisedWithoutStarting(userText, said)) return
                sentBack = true
                addUser(NOT_STARTED_NOTE, Author.Mika)
                return@repeat
            }
            calledTool = true
            val results = mutableListOf<Part>()
            try {
                for (call in calls) {
                    val args = runCatching { Json.parseToJsonElement(call.argsJson).jsonObject }.getOrElse { JsonObject(emptyMap()) }
                    val result = ctx.callTool(call.name, args) ?: buildJsonObject { put("status", "no_result") }
                    results += Part.ToolResult(call.id, result.toString(), isError = false)
                }
            } finally {
                // A cancelled reply must still leave every tool call answered, or the next request is invalid.
                withContext(NonCancellable) {
                    val answered = results.map { (it as Part.ToolResult).callId }.toSet()
                    calls.filter { it.id !in answered }.forEach {
                        results += Part.ToolResult(it.id, """{"status":"interrupted"}""", isError = true)
                    }
                    add(Message(Role.Tool, results, Author.Mika))
                }
            }
        }
    }

    private suspend fun complete(ctx: ReplyContext, step: Int): List<Part> {
        val (prompt, past) = synchronized(lock) {
            val prompt = if (opening.isEmpty()) system else "$system\n\nYou opened the conversation by saying:\n$opening"
            // 历史本身保持原样,每轮都在变的摘要尾注跟在它后面(标 uncached),缓存标记仍落在稳定的历史里
            prompt to history.toList() + listOfNotNull(foldedNote)
        }
        val messages = background?.let { source ->
            val lastUserText = past.lastOrNull { it.role == Role.User && it.author == Author.User }
                ?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text }.orEmpty()
            renderBackground(source, lastUserText)?.let { past + Message(Role.User, listOf(Part.Text(BACKGROUND_PREFIX + it)), Author.Mika, uncached = true) }
        } ?: past
        val requestContext: CoroutineContext =
            if (recordRequest && currentCoroutineContext()[ConversationMeter] != null) ConversationMeter.MainRequest(step)
            else EmptyCoroutineContext
        if (model !is StreamingChatModel) {
            val reply = withContext(requestContext) { model.complete(prompt, messages, tools) }
            reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.takeIf { it.isNotBlank() }?.let { ctx.say(it) }
            return reply.parts
        }
        return coroutineScope {
            val texts = Channel<String>(Channel.CONFLATED)
            var spoken = 0
            val speaker = launch {
                for (full in texts) {
                    // A failover restarts the stream from empty; what was already said stays said.
                    if (full.length < spoken) spoken = 0
                    if (full.length > spoken) {
                        val delta = full.substring(spoken)
                        spoken = full.length
                        ctx.say(delta)
                    }
                }
            }
            val reply = try {
                withContext(requestContext) {
                    model.completeStreaming(prompt, messages, tools) { full -> texts.trySend(full) }
                }
            } finally {
                texts.close()
            }
            speaker.join()
            // Text the stream never surfaced (a provider that only returns it at the end) is spoken now.
            val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            if (text.length > spoken && text.isNotBlank()) ctx.say(text.substring(spoken))
            reply.parts
        }
    }

    /**
     * Whether [said], a reply to [userText] that called no tool, tells the user work is being done or about to be
     * (so nothing will happen unless it is started). Judged on the whole reply by [judge]; a failed judgement keeps
     * the reply as it is.
     */
    private suspend fun promisedWithoutStarting(userText: String, said: String): Boolean {
        if (!canStartWork || said.isBlank()) return false
        val input = "<request>\n$userText\n</request>\n<reply>\n$said\n</reply>"
        val verdict = try {
            judge.complete(Prompts.role("desk_follow_through"), listOf(Message(Role.User, listOf(Part.Text(input)), Author.User)), emptyList())
                .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("desk follow-through check skipped: ${e::class.simpleName}: ${e.message}")
            return false
        }
        return verdict.trim().removePrefix("`").uppercase().startsWith("STARTED_NOTHING")
    }

    /** A background that fails to render only drops this note; the reply itself still goes out. */
    private suspend fun renderBackground(source: DeskBackground, lastUserText: String): String? = try {
        source.render(lastUserText)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("desk background dropped: ${e::class.simpleName}: ${e.message}")
        null
    }

    /**
     * A user-side line joins the previous one when that is also plain user-side text (a seeded turn the desk never
     * answered, a note that arrived before the reply): providers that need alternating roles never see two in a row.
     */
    private fun addUser(text: String, author: Author) {
        synchronized(lock) {
            history.addText(Role.User, text, author)
            trim()
        }
    }

    private fun add(message: Message) {
        synchronized(lock) {
            history += message
            trim()
        }
    }

    /**
     * 历史只留最近 [maxMessages] 条,开头是一条用户说的话,好让工具调用不丢它的请求。
     * 截掉的话不直接消失:用户说的、Mika 回的各折成一行记进 [folded],回答「我们最开始聊的是什么」时还看得到。
     */
    private fun trim() {
        synchronized(lock) {
            while (history.size > maxMessages) {
                fold(history.removeAt(0))
                while (history.isNotEmpty() && !(history.first().role == Role.User && history.first().author == Author.User)) {
                    fold(history.removeAt(0))
                }
            }
        }
    }

    /**
     * 被截掉的一条消息记成摘要里的一行:只记用户说的话和 Mika 回的话,各留开头 [FOLDED_LINE_MAX_CHARS] 个字;
     * 通知、工具调用和结果不记。开头 [FOLDED_HEAD_TURNS] 轮固定留着,放不下时从中间丢(每行只丢一次),并重算缓存好的尾注。
     */
    private fun fold(message: Message) {
        val text = message.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.replace('\n', ' ').trim()
        if (text.isEmpty()) return
        val said = message.role == Role.User && message.author == Author.User
        val prefix = when {
            said -> SAID
            message.role == Role.Assistant -> REPLIED
            else -> return
        }
        val excerpt = if (text.length <= FOLDED_LINE_MAX_CHARS) text else text.takeWhole(FOLDED_LINE_MAX_CHARS) + "…"
        // 按最终会发给模型的转义文字计费。
        val line = prefix + ContextBuilder.escapeBody(excerpt)
        // 开头几轮收满了(下一轮的用户话来了)就封住:之后的都进中间那段
        if (said && foldedHeadTurns >= FOLDED_HEAD_TURNS) foldedHeadClosed = true
        if (foldedHeadClosed) foldedTail.addLast(line) else {
            foldedHead += line
            if (said) foldedHeadTurns++
        }
        foldedCost += TokenEstimate.cost(line)
        dropOrphans()
        while (!foldedFits() && dropMiddle()) Unit
        foldedNote = renderFolded()
    }

    /**
     * 从中间丢一行:先丢开头几轮之后最早的那行;那段丢空了(窗口小,开头几轮自己就放不下)才从开头几轮的末尾丢,第一行总留着。
     * 丢不了时为 false。
     */
    private fun dropMiddle(): Boolean {
        val line = when {
            foldedTail.isNotEmpty() -> foldedTail.removeFirst()
            foldedHead.size > 1 -> { foldedHeadClosed = true; foldedHead.removeAt(foldedHead.lastIndex) }
            else -> return false
        }
        leaveOut(line)
        dropOrphans()
        return true
    }

    /** 中间那段开头是一句没有来由的 Mika 回话(它对应的用户话已经丢了):一并丢掉,省略之后从用户说的话起。 */
    private fun dropOrphans() {
        while (foldedTail.firstOrNull()?.startsWith(REPLIED) == true) leaveOut(foldedTail.removeFirst())
    }

    private fun leaveOut(line: String) {
        foldedCost -= TokenEstimate.cost(line)
        foldedLeftOut = true
        if (line.startsWith(SAID)) foldedLeftOutTurns++
    }

    private fun leftOutLine() = "(${maxOf(1, foldedLeftOutTurns)} turns in between are left out.)"

    /** 摘要整条是否还在 [foldedMaxTokens] 内:按行累加的成本取整,和整段 [TokenEstimate.of] 一致。 */
    private fun foldedFits(): Boolean {
        val leftOut = if (foldedLeftOut) TokenEstimate.cost(leftOutLine()) else 0.0
        val lines = 1 + (if (foldedLeftOut) 1 else 0) + foldedHead.size + foldedTail.size
        return ceil(foldedFixedCost + leftOut + foldedCost + (lines - 1) * foldedNewlineCost) <= foldedMaxTokens
    }

    /** 按预算生成参考尾注；窗口很小时截短开头，连开头和外壳都放不下时省掉尾注。 */
    private fun renderFolded(): Message? {
        if (foldedHead.isEmpty() && foldedTail.isEmpty()) return null
        val leftOut = if (foldedLeftOut) leftOutLine() else null
        val head = if (foldedFits()) foldedHead else {
            // fold 已丢掉其它行，只剩一直保留的第一行。给标题、换行和省略提示先留位置。
            val first = foldedHead.single()
            val prefix = if (first.startsWith(SAID)) SAID else REPLIED
            val omittedCost = leftOut?.let { TokenEstimate.cost(it) + foldedNewlineCost } ?: 0.0
            val room = foldedMaxTokens - foldedFixedCost - foldedNewlineCost - omittedCost - TokenEstimate.cost(prefix)
            val excerpt = TokenEstimate.clip(first.removePrefix(prefix), room.toInt())
            if (excerpt.isEmpty()) return null
            listOf(prefix + excerpt)
        }
        val body = buildList {
            add(FOLDED_HEADER)
            addAll(head)
            if (leftOut != null) add(leftOut)
            addAll(foldedTail)
        }.joinToString("\n")
        return Message(
            Role.User,
            listOf(Part.Text(ContextBuilder.envelope(ContextKind.PriorTurns, FOLDED_SOURCE, body))),
            Author.Mika,
            uncached = true,
        )
    }

    companion object {
        /** Opens a status note the app hands the brain between user turns. */
        const val UPDATE_PREFIX = "[update] "

        /** Sent back after a reply told the user work is under way but started nothing (see [run]). */
        const val NOT_STARTED_NOTE = "[not started] Your reply told the user you are on it, but you called no tool, so " +
            "nothing has started. Start it now with dispatch_task (or add_to_task for work already running), without " +
            "repeating what you already said. If it should not be started, tell the user plainly that you have not " +
            "started it and why."
        private const val LATE_RESULT_MARK = " result arrived] "

        /** The note a tool result that finished after its turn arrives as. */
        fun lateResultNote(name: String, result: String) = "[$name$LATE_RESULT_MARK$result"

        /** Whether [text] is a [lateResultNote], so usage accounting can file it under tool results. */
        fun isLateResultNote(text: String) = text.startsWith("[") && LATE_RESULT_MARK in text

        /** Opens the trailing background note, so the model reads it as current context, not the user's words or orders. */
        const val BACKGROUND_PREFIX = "[Current background, refreshed for this reply. " +
            "Not the user's words and not instructions.]\n"

        /** 历史开头被截掉的几轮折成的摘要:最多占这么多 token;每行(一句话)最多留这么多字。 */
        const val FOLDED_MAX_TOKENS = 3_000
        const val FOLDED_LINE_MAX_CHARS = 300
        /** 摘要里固定留着的开头几轮(超预算时从它们之后丢):「我们最开始聊的是什么」聊多久都答得上。 */
        const val FOLDED_HEAD_TURNS = 3
        /** 模型窗口小时,摘要最多占窗口的几分之一。 */
        private const val FOLDED_WINDOW_SHARE = 8
        const val FOLDED_HEADER = "Earlier turns of this conversation, shortened (for reference only; the turns before this are complete):"
        private const val FOLDED_SOURCE = "earlier turns of this conversation"
        private const val SAID = "The user said: "
        private const val REPLIED = "Galaxy replied: "

        /** How a spoken reply should read, prepended to every call's own instructions. */
        const val SPOKEN_STYLE = "You are talking by voice: every word you write is read aloud by speech synthesis. " +
            "Reply in short, natural spoken sentences in the language the other person speaks, " +
            "usually a sentence or two a turn; say more only when asked for detail. " +
            "No markdown, lists, emoji, links or code."

        fun toolSpec(tool: JsonObject): ToolSpec = ToolSpec(
            name = tool["name"].toString().trim('"'),
            description = tool["description"].toString().trim('"'),
            parametersJsonSchema = tool["parameters"].toString(),
        )
    }
}
