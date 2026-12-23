package com.wangzan101.mika.chat

import com.wangzan101.mika.settings.ModelChoice

/**
 * 一个对话自己的运行设置，存在对话目录的 `<id>.settings.json` 里。
 * [main] 和 [effort] 在下一次任务生效，[autoRead] 在回答完成时生效。各项为 null 时跟随全局设置。
 */
data class ConversationSettings(
    val main: ModelChoice? = null,
    val effort: String? = null,
    val autoRead: Boolean? = null,
) {
    fun shouldAutoRead(voiceReady: Boolean, global: Boolean): Boolean = voiceReady && (autoRead ?: global)
}
