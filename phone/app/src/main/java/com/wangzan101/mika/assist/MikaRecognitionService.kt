package com.wangzan101.mika.assist

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * 占位的识别服务:安卓要求默认数字助理同时登记一个识别服务,才把它列进可选的助理。Mika 不替别的 App 做识别,
 * 来了请求马上报错;Mika 自己的语音输入不用它(见 `voice/SystemSpeech.kt`:挑识别服务时跳过 Mika 自己)。
 * 清单里的全名不能改。
 */
class MikaRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}
