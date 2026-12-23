package com.wangzan101.mika.cap.phone

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.wangzan101.mika.core.screen.uistate.ActionResult

/**
 * 音量、媒体键(见 [com.wangzan101.mika.core.screen.uistate.PressKeys.DEVICE]):交给系统音频服务处理,整机生效,
 * 不需要打开哪个 App,也不需要内置助手的注入权限。安卓通用接口:音量按系统当前该调的声音(正在放的、来电铃声……)调,
 * 并显示系统的音量条;媒体键发给正在放的那个播放器。
 */
class DeviceKeys(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun press(keyCode: Int): ActionResult {
        val am = audio ?: return ActionResult.Failed("unsupported")
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volume(am, AudioManager.ADJUST_RAISE)
            KeyEvent.KEYCODE_VOLUME_DOWN -> volume(am, AudioManager.ADJUST_LOWER)
            KeyEvent.KEYCODE_VOLUME_MUTE -> volume(am, AudioManager.ADJUST_TOGGLE_MUTE)
            else -> {
                val now = SystemClock.uptimeMillis()
                val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
                am.dispatchMediaKeyEvent(down)
                am.dispatchMediaKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
            }
        }
        return ActionResult.Ok(changed = true)
    }

    private fun volume(am: AudioManager, direction: Int) =
        am.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
}
