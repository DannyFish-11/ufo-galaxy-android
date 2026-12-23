package com.wangzan101.mika.calls

/**
 * 双方声音是否正常,不再要用户先自己实测再勾选:第一通 AI 接打的电话结束后问一次(每次安装只问一次,
 * 问过记在 [CallSettings.claimAudioCheck]),回答「不正常」就关掉自动接听,准备清单里多一步「手机通话音频」。
 */
internal fun CallRuntime.askAudioCheckOnce(callId: String) {
    if (settings.claimAudioCheck()) notifications.audioCheck(callId)
}

/** 通知里的回答:「不正常」关掉自动接听(后台待命随设置一起停),「正常」只收起通知。 */
fun CallRuntime.answerAudioCheck(ok: Boolean) {
    if (!ok) runCatching { synchronized(settings) { settings.save(settings.state.value.copy(autoAnswer = false, audioCheckFailed = true)) } }
    notifications.audioCheckAnswered(turnedOff = !ok)
}
