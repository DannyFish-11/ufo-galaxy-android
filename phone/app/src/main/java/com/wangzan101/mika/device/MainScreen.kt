package com.wangzan101.mika.device

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display

/**
 * 主屏(DEFAULT_DISPLAY,用户手里看着的那块屏)是否亮着。
 *
 * [PowerManager.isInteractive] 是「任意一个显示组醒着」:Mika 自己保活的虚拟屏(自成一组,见
 * [com.wangzan101.mika.cap.phone.shell.DisplayAwake])、带副屏机型的副屏、外接显示醒着时它也是 true,
 * 主屏其实是黑的;这时也不会有 SCREEN_OFF 广播。所以「主屏亮没亮」按主屏自己的 [Display.getState] 判断,
 * 读不到(拿不到主屏、状态未知)时退回 [PowerManager.isInteractive]。
 * 折叠屏内外屏切换时 DEFAULT_DISPLAY 跟着换到正在用的那块,判断照样成立。
 */
class MainScreen(context: Context) {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private fun state(): Int? = runCatching { displays?.getDisplay(Display.DEFAULT_DISPLAY)?.state }.getOrNull()

    val on: Boolean get() = isOn(state()) { power?.isInteractive == true }

    /**
     * 主屏状态一变就调 [onChange](主线程);返回注销的办法。补广播的缺:别的显示组醒着时主屏灭了没有 SCREEN_OFF。
     * 只在 state 真变了才调,刷新率之类的变化不算。
     */
    fun watch(onChange: () -> Unit): () -> Unit {
        val dm = displays ?: return {}
        var last = state()
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val now = state()
                if (now != last) { last = now; onChange() }
            }
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
        }
        runCatching { dm.registerDisplayListener(listener, Handler(Looper.getMainLooper())) }.onFailure { return {} }
        return { runCatching { dm.unregisterDisplayListener(listener) } }
    }

    companion object {
        /** 按 AOSP Display.isOnState:ON / VR / ON_SUSPEND 算亮;OFF / DOZE(息屏显示)/ DOZE_SUSPEND 算灭;其余(UNKNOWN、读不到)退回 [interactive]。 */
        internal fun isOn(state: Int?, interactive: () -> Boolean): Boolean = when (state) {
            Display.STATE_ON, Display.STATE_VR, Display.STATE_ON_SUSPEND -> true
            Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> false
            else -> interactive()
        }
    }
}
