package com.wangzan101.mika.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

/**
 * 让 Mika 能被选成安卓的默认数字助理(系统设置 › 默认应用 › 数字助理)。选上以后系统一直绑着它;用户长按电源键 / 主屏幕键、
 * 从底角上滑时,系统按 `res/xml/voice_interaction.xml` 开一次会话([MikaVoiceSessionService])。
 * 系统改走 `ACTION_ASSIST` 启动界面时([MikaAssistActivity]),借这里还绑着的实例照样开会话。
 * 清单里登记的全名不能改(系统设置里存着它)。
 */
class MikaVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    companion object {
        @Volatile private var active: MikaVoiceInteractionService? = null

        /** 系统正绑着 Mika 当语音交互服务时开一次助手会话,和长按电源键同一个面板;没绑着返回 false。 */
        fun showSession(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
            }.isSuccess
        }
    }
}
