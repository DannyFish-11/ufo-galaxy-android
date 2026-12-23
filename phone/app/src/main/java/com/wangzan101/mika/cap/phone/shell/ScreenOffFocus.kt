package com.wangzan101.mika.cap.phone.shell

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.diag.MikaLog

private const val FOCUS_DISPLAY = "mika-screen-off-focus"

/** 只在临时屏上提供一个空白窗口,不展示内容,不接收触摸。 */
class ScreenOffFocusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 36 || display?.name != FOCUS_DISPLAY) {
            finishAndRemoveTask()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/**
 * Android 16 主屏熄灭后可能没有焦点窗口。AOSP AccessibilityController 此时会跳过所有屏的窗口更新。
 * 任务屏不能抢焦点(用户亮屏后还要继续工作),因此熄屏期间用一块临时小屏提供焦点窗口。
 * 所有任务共用,主屏亮起或最后一个任务屏关闭即销毁。状态变化在助手主线程串行处理。
 */
internal class ScreenOffFocus(private val shell: ShellService) {
    private val main = Handler(Looper.getMainLooper())
    private val active = mutableSetOf<Int>()
    private var unwatch: (() -> Unit)? = null
    private var focus: AutoCloseable? = null

    fun add(id: Int) = main.post {
        if (!shell.ownDisplay(id)) return@post
        active.add(id)
        if (unwatch == null) unwatch = shell.mainScreen.watch(::update)
        update()
    }

    fun remove(id: Int) = main.post { if (active.remove(id)) update() }
    fun clear() = main.post { active.clear(); update() }

    private fun update() {
        if (active.isEmpty()) {
            unwatch?.invoke()
            unwatch = null
        }
        if (active.isEmpty() || shell.mainScreen.on) {
            val old = focus
            focus = null
            old?.close()
        } else if (focus == null) {
            // 不支持额外虚拟屏时仍然保留原任务屏,由实际读屏结果判断兼容性。
            focus = runCatching { open() }
                .onFailure { MikaLog.w(ShellService.TAG, "screen-off focus unavailable", it) }.getOrNull()
        }
    }

    private fun open(): AutoCloseable {
        val reader = ImageReader.newInstance(120, 160, PixelFormat.RGBA_8888, 2)
        try {
            val flags = ShellService.displayFlags(Build.VERSION.SDK_INT, trusted = true, focusWindow = true)
            val vd = shell.displayManager.createVirtualDisplay(FOCUS_DISPLAY, 120, 160, 160, reader.surface, flags)
            try {
                val id = vd.display.displayId
                check(id > Display.DEFAULT_DISPLAY && !shell.mainScreen.on)
                val page = Intent().setClassName(BuildConfig.APPLICATION_ID, ScreenOffFocusActivity::class.java.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                val options = ActivityOptions.makeBasic().setLaunchDisplayId(id)
                check(shell.startAsShell(page, null, options.toBundle(), shell.myUser, "screen-off focus"))
                return AutoCloseable { try { vd.release() } finally { reader.close() } }
            } catch (t: Throwable) {
                vd.release()
                throw t
            }
        } catch (t: Throwable) {
            reader.close()
            throw t
        }
    }
}
