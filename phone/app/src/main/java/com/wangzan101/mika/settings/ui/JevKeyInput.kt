package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.settings.DecisionSettings

/**
 * 决策设置页 API Key 输入框的状态:框里显示的是「从 Gemini 服务商借用的 Key」还是「用户手填的显式 Key」。
 *
 * 借用态下输入框里展示的是服务商的 Key(方便用户看见用的是哪把),但交给
 * [DecisionSettings.save] / [DecisionSettings.testModel] 的显式 Key 是空串:
 * 只有存空的显式 Key,运行时才会走「按 Gemini 服务商密钥池轮换」那条路。
 * 用户一旦手动改输入框,就转成显式 Key,借用态结束。
 */
internal data class JevKeyInput(val text: String, val borrowed: Boolean) {
    /** 交给 [DecisionSettings] 的显式 Key:借用态为空串,其余就是框里的内容。 */
    val explicit: String get() = if (borrowed) "" else text

    /** 用户手动改了输入框:从此是显式 Key。 */
    fun typed(value: String): JevKeyInput = JevKeyInput(value, borrowed = false)

    /** 改了接口地址:旧的 Key 不能带过去,清空并退出借用态。 */
    fun endpointChanged(): JevKeyInput = JevKeyInput("", borrowed = false)

    companion object {
        /** 打开页面时:存的是空显式 Key 且当前是 Google 预设,就从 Gemini 服务商那里借用;否则照存着的显式 Key 展示。 */
        fun atStart(settings: DecisionSettings): JevKeyInput =
            if (JevPreset.of(settings.state.value) == JevPreset.Google && settings.apiKey().isBlank()) {
                JevKeyInput(settings.storedGeminiApiKey(), borrowed = true)
            } else {
                JevKeyInput(settings.apiKey(), borrowed = false)
            }

        /** 切到 Google 预设:带着别的地址过来、或框里还没填 Key 时,展示服务商的 Key 并回到借用态。 */
        fun onGooglePreset(current: JevKeyInput, storedGemini: String, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged || current.text.isBlank()) JevKeyInput(storedGemini, borrowed = true) else current

        /** 切到别的预设(地址变了):清空输入框。 */
        fun onOtherPreset(current: JevKeyInput, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged) JevKeyInput("", borrowed = false) else current

        /** 保存成功后:存的是空显式 Key 的 Google 预设就继续借用,否则按存下的显式 Key 展示。 */
        fun afterSave(savedExplicit: String, savedIsGoogle: Boolean, storedGemini: String): JevKeyInput =
            if (savedExplicit.isBlank() && savedIsGoogle) JevKeyInput(storedGemini, borrowed = true)
            else JevKeyInput(savedExplicit.trim(), borrowed = false)
    }
}
