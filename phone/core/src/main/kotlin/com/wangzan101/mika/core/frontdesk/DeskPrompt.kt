package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.prompt.PersonaPrompt
import com.wangzan101.mika.core.prompt.Prompts

/**
 * 前台用的人格,和后台任务同一套:[assistant] 是助理的称呼(默认 Mika),[layer] 是拼好的人格层
 * ([PersonaPrompt.layer],没选人格或全默认时为 null)。
 */
data class DeskPersona(val assistant: String = PersonaPrompt.DEFAULT_NICKNAME, val layer: String? = null)

/**
 * 前台的系统提示词:和用户本人说话一份,在电话里替主人说话一份。
 * 口语场景(语音通话、电话)在最前面加 [LlmBrain.SPOKEN_STYLE];
 * 电话版把本次任务简报和通话规则原样填进去,里面即使带 {{…}} 也按原文保留。
 */
object DeskPrompt {
    /**
     * 和用户本人说话的前台提示词;[spoken] 为真时要求按朗读的方式写回复。分层和后台一样:
     * 角色说明(称呼进第一句)→ 改了称呼时的说明(`persona/renamed.md`)→ 人格层 → 任务工具索引。
     * 同一套人格逐字节一样;默认人格时没有中间两层。
     *
     * [toolIndex] 是任务那边能用的工具清单,由调用方从装配层现生成后传进来
     * ([com.wangzan101.mika.core.assembly.DeskToolIndex]):前台这边按规矩不认识能力,索引每次一样,
     * 提示词缓存不受影响。传空串(或不传)就不带这一段。
     *
     * [via] 是用户此刻经哪个别的 AI 在说(外部入口,如 Claude):角色说明后面多一段(`roles/front_desk_via.md`),
     * 说明用户看不到卡片和进度条、回话要说全;在 Mika 里说时为 null。
     *
     * 写成文字时([spoken] 为假)多一段 `roles/front_desk_text.md`:一轮只留最后开口那一步的话(见 ReplyContext.nextRound),
     * 前台得知道看到工具结果后再开口就要说全。朗读时说出口的都已经听到了,没有这一段。
     */
    fun user(spoken: Boolean, persona: DeskPersona = DeskPersona(), toolIndex: String = "", via: String? = null): String {
        // 称呼落在人格围栏之外,这里自己再清洗一遍,不指望调用方洗过
        val name = PersonaPrompt.nickname(persona.assistant)
        val body = listOfNotNull(
            Prompts.fill(Prompts.role("front_desk"), mapOf("assistant" to name)),
            if (spoken) null else Prompts.role("front_desk_text").trimEnd(),
            via?.let { Prompts.fill(Prompts.role("front_desk_via"), mapOf("client" to client(it))) },
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            persona.layer,
            toolIndex.ifBlank { null },
        ).joinToString("\n\n")
        return if (spoken) LlmBrain.SPOKEN_STYLE + "\n\n" + body else body
    }

    /** 别的 AI 的名字进提示词前和称呼一样清洗;洗完什么都不剩时叫它 another assistant(不能落成默认的 Mika)。 */
    private fun client(raw: String): String =
        if (raw.any(Char::isLetterOrDigit)) PersonaPrompt.nickname(raw) else "another assistant"

    /** 电话里的前台提示词:[brief] 是这通电话的任务简报,[policy] 是通话规则,都逐字填入。 */
    fun phone(brief: String, policy: String): String =
        LlmBrain.SPOKEN_STYLE + "\n\n" +
            Prompts.fill(Prompts.role("front_desk_phone"), mapOf("brief" to brief, "policy" to policy))
}
