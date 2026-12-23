package com.wangzan101.mika.core.agent.ondevice

import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.takeWhole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * 本机模型当前台:听完一句话,决定回一句,还是把它派成任务。一次调用同时得到「聊天还是动手」和要说的话,
 * 分两次问要多等一轮。任务在等用户回答时,用户的下一句就是回答,不问模型。
 */
internal class OnDeviceDesk(private val server: OnDeviceServer) {
    suspend fun reply(messages: List<Message>): List<Part> {
        // 派单、转达之后的那一轮:该说的那句已经和调用一起说了
        if (messages.lastOrNull { !it.uncached }?.role == Role.Tool) return listOf(Part.Text(""))
        val board = messages.filter { it.uncached }.joinToString("\n") { it.plain() }
        val talk = messages.filter { !it.uncached }
        val last = talk.lastOrNull { it.role == Role.User } ?: return listOf(Part.Text(""))
        val said = last.takeIf { it.author == Author.User }?.plain()?.trim()
        if (said != null) waiting(board)?.let { id -> return listOf(call(DeskTools.ANSWER) { put("task_id", id); put("words", said) }) }

        // 进展通知(不是用户说的话)只能转述,不能由它派出新的活
        val schema = if (said == null) REPLY_ONLY else REPLY_OR_ACT
        val answer = server.ask(ask(talk, last, board), schema, MAX_TOKENS, TEMPERATURE)
        val o = jsonObjectIn(answer)
        val text = (o?.text("text") ?: answer.takeUnless { it.trimStart().startsWith("{") }).orEmpty().trim()
        if (text.isEmpty()) throw ModelError.BadResponse("on-device desk said nothing", inStream = true)
        val goal = o?.text("goal")?.trim().orEmpty()
        if (said == null || o?.text("kind") != "act") return listOf(Part.Text(text))
        return listOf(Part.Text(text), call(DeskTools.DISPATCH) {
            put("words", said)
            put("title", said.replace('\n', ' ').takeWhole(TITLE_CHARS))
            // 任务拿到的是用户原话;「它」「刚才那个」指什么,由这句按上下文补全了的目标带过去
            if (goal.isNotEmpty() && goal != said) put("note", goal)
        })
    }

    private fun ask(talk: List<Message>, last: Message, board: String): List<OnDeviceServer.Ask> {
        val said = last.plain()
        val tasks = board.lineSequence().filter { it.startsWith(TASK_LINE) }.joinToString("\n") { it.takeWhole(MAX_TURN_CHARS) }
        val system = if (tasks.isEmpty()) PROMPT else "$PROMPT\nTasks on this phone right now:\n$tasks"
        var left = server.contextTokens - MAX_TOKENS - MARGIN - OnDeviceModel.tokens(system) - OnDeviceModel.tokens(said)
        val kept = ArrayDeque<OnDeviceServer.Ask>()
        for (m in talk.subList(0, talk.lastIndexOf(last)).asReversed()) {
            val text = m.plain().trim().takeWhole(MAX_TURN_CHARS)
            if (text.isEmpty() || m.role !in setOf(Role.User, Role.Assistant)) continue
            left -= OnDeviceModel.tokens(text) + TURN_OVERHEAD
            if (left < 0 || kept.size >= MAX_HISTORY) break
            kept.addFirst(OnDeviceServer.Ask(if (m.role == Role.User) "user" else "assistant", text))
        }
        return listOf(OnDeviceServer.Ask("system", system)) + kept + OnDeviceServer.Ask("user", said)
    }

    /** 唯一一件正等用户回话的任务的编号;没有、或不止一件(分不清回的是哪件)时为 null。 */
    private fun waiting(board: String): String? = board.lineSequence()
        .filter { it.startsWith(TASK_LINE) && " · needs_you" in it && "waiting on the user for:" in it }
        .map { it.removePrefix(TASK_LINE).substringBefore(" · ").trim() }.toList().singleOrNull()

    private fun Message.plain() = parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }

    private companion object {
        const val TASK_LINE = "- task_id "
        const val MAX_TOKENS = 400
        const val MARGIN = 128
        const val TURN_OVERHEAD = 8
        const val TEMPERATURE = 0.3
        const val MAX_HISTORY = 12
        const val MAX_TURN_CHARS = 400
        const val TITLE_CHARS = 24

        const val PROMPT =
            "You are the assistant living on this Android phone, talking with its owner. " +
                "You can chat, and you can operate this phone's apps yourself (open apps, tap, type, scroll). " +
                "Reply with ONLY one JSON object: {\"kind\":\"reply\"|\"act\",\"text\":\"...\",\"goal\":\"...\"}. " +
                "kind=act when the owner wants something done on the phone or read from an app: goal is what to do, " +
                "complete on its own, with words like 'it' or 'that one' replaced using the conversation; " +
                "text is one short sentence saying you are starting. " +
                "Otherwise kind=reply: text is your answer, goal is empty. Always write in the owner's language, short. " +
                "Right now there is no internet connection to a larger model or to the owner's computer: if they ask for " +
                "something that needs one, say so in a reply. Never claim to have done something you have not done. " +
                "A message starting with ${LlmBrain.UPDATE_PREFIX}is a status note about a task, not the owner's words: " +
                "tell the owner what it says in one or two sentences."

        fun schema(json: String) = Json.parseToJsonElement(json) as JsonObject
        val REPLY_OR_ACT = schema(
            """{"type":"object","properties":{"kind":{"type":"string","enum":["reply","act"]},
              "text":{"type":"string","minLength":1,"maxLength":1200},"goal":{"type":"string","maxLength":400}},
              "required":["kind","text","goal"],"additionalProperties":false}""",
        )
        val REPLY_ONLY = schema(
            """{"type":"object","properties":{"kind":{"type":"string","enum":["reply"]},
              "text":{"type":"string","minLength":1,"maxLength":1200}},"required":["kind","text"],"additionalProperties":false}""",
        )
    }
}

internal fun call(name: String, args: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): Part.ToolCall =
    Part.ToolCall("ondevice_" + UUID.randomUUID().toString().take(12), name, buildJsonObject(args).toString())
