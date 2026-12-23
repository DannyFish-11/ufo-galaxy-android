package com.wangzan101.mika.cap.phone.a11y

import android.os.SystemClock
import android.view.Display
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo

/** 主屏确认按钮也会从系统通知或无障碍节点触发,不一定经过浮层的触摸分发。 */
internal class SelfInputWindow(private val now: () -> Long) {
    private var active = 0
    private var since = 0L
    private var until = 0L

    @Synchronized fun blocksConfirmation(): Boolean = active > 0 || now() < until

    /** 按整串触摸的按下时间判断,抬起延迟到保护期之后也不能交给按钮。 */
    @Synchronized fun blocksTouch(deviceId: Int, downTime: Long): Boolean =
        deviceId <= 0 && downTime >= since && (active > 0 || downTime < until)

    @Synchronized internal fun enter() {
        val start = now()
        if (active == 0 && start >= until) since = start
        active++
    }

    @Synchronized internal fun leave() {
        active--
        until = now() + TAIL_MS
    }

    internal inline fun <T> during(displayId: Int, action: () -> T): T {
        // 虚拟屏上的操作不能占用用户主屏的确认按钮。
        if (displayId != Display.DEFAULT_DISPLAY) return action()
        enter()
        return try {
            action()
        } finally {
            leave()
        }
    }

    companion object {
        const val TAIL_MS = 250L
        val main = SelfInputWindow(SystemClock::uptimeMillis)
    }
}

internal fun MotionEvent.isSelfInput() = SelfInputWindow.main.blocksTouch(deviceId, downTime)

internal fun AccessibilityNodeInfo.injectClick(displayId: Int, action: Int = AccessibilityNodeInfo.ACTION_CLICK): Boolean =
    SelfInputWindow.main.during(displayId) { performAction(action) }
