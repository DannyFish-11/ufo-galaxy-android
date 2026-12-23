package com.wangzan101.mika.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.wangzan101.mika.ui.MainActivity

/**
 * 系统按 `ACTION_ASSIST` / `VOICE_COMMAND` 找助手界面时落到这里(电源键、助手键、蓝牙耳机按键,以及不把语音交互服务交给 Mika、
 * 只按 Activity 启动助手的系统)。Mika 正被系统绑着当语音交互服务时开和长按电源键同一个助手面板,否则打开 Mika。
 * 清单里登记的全名不能改。
 */
class MikaAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!MikaVoiceInteractionService.showSession()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
