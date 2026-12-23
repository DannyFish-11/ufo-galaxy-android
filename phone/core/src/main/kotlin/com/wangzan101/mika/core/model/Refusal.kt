package com.wangzan101.mika.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 「内容被拒」的统一认法:各家说法不同,流式、非流式、整份回复、错误帧都按这里认,一律交成 [ModelError.ContentRefused]。
 * 被拒的回复即使带了一截文字或调用也不收:那是被掐断的半截,当回答交出去或执行都不对;空回复也不能当成「没说话」去再问一遍。
 *
 * - Gemini:`promptFeedback.blockReason`,或候选的 `finishReason` 是 [GEMINI_FINISHES] 之一(对话、生图、朗读同一组)。
 * - Chat Completions:`finish_reason = content_filter`,或消息 / 增量里有 `refusal`;HTTP 报错或错误帧的代码是 [ERROR_CODES] 之一。
 * - Anthropic:`stop_reason = refusal`。
 * - Responses:输出里有 `refusal` 块,或 `incomplete_details.reason = content_filter`。
 */
object Refusal {
    val GEMINI_FINISHES = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY")
    const val CHAT_FINISH = "content_filter"
    const val ANTHROPIC_STOP = "refusal"
    /** OpenAI 兼容接口(含 Azure)用 HTTP 400 或错误帧报内容被拒时的错误代码。 */
    val ERROR_CODES = setOf("content_filter", "content_policy_violation")

    /** Gemini 回复(整份或一帧)里提示词被拦:`promptFeedback.blockReason`。 */
    fun geminiBlocked(root: JsonObject): Boolean =
        ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull != null

    /** [refused] 为真就抛 [ModelError.ContentRefused]。 */
    fun check(refused: Boolean) {
        if (refused) throw ModelError.ContentRefused()
    }
}
