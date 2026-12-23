package com.wangzan101.mika.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.wangzan101.mika.assistant.AssistantSession

/** 系统每叫出一次默认数字助理就来要一个会话;界面和逻辑都在 [AssistantSession]。清单里的全名不能改。 */
class MikaVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}
