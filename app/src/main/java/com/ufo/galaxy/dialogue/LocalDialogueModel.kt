package com.ufo.galaxy.dialogue

import com.google.gson.JsonObject
import com.ufo.galaxy.inference.LocalModelClient
import com.ufo.galaxy.inference.LocalModelClient.Message

/** 手机自己的模型听完一句话,决定是回一句,还是去屏幕上做一件事。 */
interface LocalDialogueModel {
    sealed class Decision {
        data class Reply(val text: String) : Decision()

        /** [goal] 自己就说得完整(「它」「刚才那个」已经按上下文换成了具体的东西)。 */
        data class Act(val goal: String) : Decision()
    }

    /** @return null = 模型没就绪或没答上来 */
    fun decide(history: List<PhoneDialogue.Turn>, said: String): Decision?
}

/**
 * 用手机本地的 `llama-server` 做这件事,和规划、定位是同一个模型、同一个服务。
 *
 * 一次调用同时得到「是聊天还是要动手」和回答本身 / 改写好的目标 —— 分两次问要多等一轮。
 */
class LlamaDialogueModel(
    private val client: LocalModelClient,
    private val ready: () -> Boolean,
    private val contextSize: Int,
) : LocalDialogueModel {

    override fun decide(history: List<PhoneDialogue.Turn>, said: String): LocalDialogueModel.Decision? {
        if (!ready()) return null
        val messages = mutableListOf(Message("system", PROMPT))
        window(history, said).forEach { messages += Message(it.role, it.text) }
        messages += Message("user", said)
        val answer = runCatching { client.complete(messages, MAX_TOKENS, TEMPERATURE, SCHEMA) }.getOrNull() ?: return null
        val o = LocalModelClient.jsonObjectIn(answer) ?: return plain(answer)
        val text = str(o, "text")
        return when {
            text.isEmpty() -> null
            str(o, "kind") == "act" -> LocalDialogueModel.Decision.Act(text)
            else -> LocalDialogueModel.Decision.Reply(text)
        }
    }

    /** 没按格式答、但说了句人话:当回答用,比丢掉强。 */
    private fun plain(answer: String): LocalDialogueModel.Decision? =
        answer.trim().takeIf { it.isNotEmpty() && !it.startsWith("{") }?.let { LocalDialogueModel.Decision.Reply(it) }

    /** 能放进上下文窗口的最近几句(按字数粗估,一个汉字约一个 token)。 */
    private fun window(history: List<PhoneDialogue.Turn>, said: String): List<PhoneDialogue.Turn> {
        var left = contextSize - MAX_TOKENS - PROMPT.length / 3 - said.length
        val kept = ArrayDeque<PhoneDialogue.Turn>()
        for (t in history.asReversed()) {
            val turn = t.copy(text = t.text.take(MAX_TURN_CHARS))
            left -= turn.text.length + 8
            if (left < 0 || kept.size >= MAX_HISTORY) break
            kept.addFirst(turn)
        }
        return kept
    }

    private fun str(o: JsonObject, k: String) = runCatching { o.get(k)?.asString?.trim() }.getOrNull().orEmpty()

    private companion object {
        const val MAX_TOKENS = 400
        const val TEMPERATURE = 0.3
        const val MAX_HISTORY = 12
        const val MAX_TURN_CHARS = 400
        const val PROMPT =
            "You are the assistant living on this Android phone, talking with its owner. " +
                "You can chat, and you can operate this phone's screen yourself (open apps, tap, type, scroll). " +
                "Reply with ONLY one JSON object: {\"kind\":\"reply\"|\"act\",\"text\":\"...\"}. " +
                "kind=act when the owner wants something done on the phone or read off its screen: text is the goal, " +
                "complete on its own, with words like 'it' or 'that one' replaced using the conversation. " +
                "Otherwise kind=reply: text is your answer, short, in the owner's language. " +
                "Right now you are not connected to the owner's computer: if they ask for something on another device, " +
                "say so in a reply. Never claim to have done something you have not done."
        val SCHEMA = LocalModelClient.schema(
            """{"type":"object","properties":{"kind":{"type":"string","enum":["reply","act"]},
              "text":{"type":"string","minLength":1,"maxLength":1200}},
              "required":["kind","text"],"additionalProperties":false}"""
        )
    }
}
