package com.wangzan101.mika.cap.phone.shell

import com.wangzan101.mika.diag.MikaLog
import android.annotation.SuppressLint
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.INJECT_MODE_WAIT_FOR_FINISH
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.STROKE_MAX_MS
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.STROKE_MAX_POINTS
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TAG
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TAP_MS
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.VIRTUAL_KEYBOARD
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.injectMode
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.sendPair
import com.wangzan101.mika.core.device.shell.KeyInjection
import com.wangzan101.mika.core.screen.uistate.PressKeys

// 助手服务:向指定屏幕注入按键与触摸
internal inline fun ShellService.injectPair(down: InputEvent, up: InputEvent, displayId: Int, fallback: () -> Boolean): Boolean =
    sendPair({ inject(down, displayId) }, { inject(up, displayId) }, fallback)

/** 同 [injectPair],但定向投给 [targetUid] 拥有的焦点窗口,不经过全局输入焦点。 */
internal inline fun ShellService.injectPairTo(down: InputEvent, up: InputEvent, displayId: Int, targetUid: Int, fallback: () -> Boolean): Boolean =
    sendPair({ injectTo(down, displayId, targetUid) }, { injectTo(up, displayId, targetUid) }, fallback)

@SuppressLint("PrivateApi")
internal fun ShellService.inject(event: InputEvent, displayId: Int, waitForFinish: Boolean = false): Boolean = try {
    awake.beforeUse(displayId)
    event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
    val manager = inputManager()
    (manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java)
        .invoke(manager, event, injectMode(event is KeyEvent, waitForFinish)) as Boolean)
        .also { if (it) keyInjected(event) }
} catch (t: Throwable) {
    MikaLog.w(TAG, "injectInputEvent failed", t)
    keyRefused(event, t)
    false
}

/** 按键投递成功:记下,Mika 问起按键为什么失败时据此回答([KeyInjection])。 */
internal fun ShellService.keyInjected(event: InputEvent) {
    if (event is KeyEvent) keyInjectResult = KeyInjection.OK
}

/** 按键被系统以缺权限拒绝(没有 INJECT_EVENTS,#1107):记下。别的失败(焦点不对、事件无效)不改记录。 */
internal fun ShellService.keyRefused(event: InputEvent, t: Throwable) {
    if (event is KeyEvent && ShellService.deniedByPermission(t)) keyInjectResult = KeyInjection.DENIED
}

/**
 * 只投给 [targetUid] 拥有的焦点窗口,等处理完再返回;焦点不在它那里时系统拒绝,事件不会落到别的窗口。
 * 用安卓 13 起的隐藏重载 `injectInputEvent(event, mode, targetUid)`,没有这个重载时不注入。
 * 失败只记异常类型:被拒的原因里不含按键,但这条路径输入的是锁屏凭据,不留多余信息。
 */
@SuppressLint("PrivateApi")
internal fun ShellService.injectTo(event: InputEvent, displayId: Int, targetUid: Int): Boolean = try {
    awake.beforeUse(displayId)
    event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
    val manager = inputManager()
    (manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java, Int::class.java)
        .invoke(manager, event, INJECT_MODE_WAIT_FOR_FINISH, targetUid) as Boolean)
        .also { if (it) keyInjected(event) }
} catch (t: Throwable) {
    MikaLog.w(TAG, "targeted injectInputEvent failed: ${(t.cause ?: t).javaClass.simpleName}")
    keyRefused(event, t)
    false
}

/** API 34 起注入入口在 InputManagerGlobal,更早在 InputManager。 */
@SuppressLint("PrivateApi")
internal fun ShellService.inputManager(): Any = runCatching {
    Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
}.getOrNull() ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!!

internal fun ShellService.sendKey(displayId: Int, keyCode: Int): Boolean {
    // 与 press_key 同一张白名单:即便调用方出错,也不从这里发出音量、电源、Home 之类的整机按键
    if (!PressKeys.isAllowed(keyCode)) {
        MikaLog.w(TAG, "refused key $keyCode")
        return false
    }
    val now = SystemClock.uptimeMillis()
    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0, VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
    val up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP)
    // 按键由系统按输入焦点路由,不认 event 上的 displayId:不定向的话会投到主屏焦点,虚拟屏上的 App 收不到返回键。
    // 解析到虚拟屏顶部任务的 uid 时定向投给它;定向没投出去再退回非定向注入(和旧路径一致),最后才走 shell 命令。
    // 逐级实际走的通道记进日志,方便在真机上定位 back 注入失效(#622)。
    val uid = topTaskUid(displayId)
    var channel = if (uid != null) "targeted" else "nontargeted"
    val ok = if (uid != null) {
        injectPairTo(down, up, displayId, uid) {
            channel = "nontargeted"
            injectPair(down, up, displayId) {
                channel = "shell"
                inputKeyevent(displayId, keyCode)
            }
        }
    } else {
        injectPair(down, up, displayId) {
            channel = "shell"
            inputKeyevent(displayId, keyCode)
        }
    }
    if (keyCode == KeyEvent.KEYCODE_BACK) {
        Log.i(TAG, "injectKey BACK display=$displayId uid=$uid channel=$channel ok=$ok state=$keyInjectResult")
    }
    return ok
}

/** 最后一级:`input keyevent` 子进程。它同样要 INJECT_EVENTS,被拒时输出里带 SecurityException。 */
internal fun ShellService.inputKeyevent(displayId: Int, keyCode: Int): Boolean {
    val (code, output) = sh("input", "-d", "$displayId", "keyevent", "$keyCode")
    // 有的版本被拒时退出码仍是 0,先看输出
    if (output.contains("SecurityException") || output.contains("INJECT_EVENTS")) {
        keyInjectResult = KeyInjection.DENIED
        return false
    }
    if (code == 0) keyInjectResult = KeyInjection.OK
    return code == 0
}

internal fun ShellService.sendCtrlKey(displayId: Int, keyCode: Int): Int {
    if (!ownDisplay(displayId)) return AsciiTextKeys.NOT_SENT
    if (keyCode != KeyEvent.KEYCODE_A && keyCode != KeyEvent.KEYCODE_V) {
        MikaLog.w(TAG, "refused ctrl key $keyCode")
        return AsciiTextKeys.NOT_SENT
    }
    val now = SystemClock.uptimeMillis()
    val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    fun event(code: Int, action: Int, modifiers: Int) = KeyEvent(
        now, SystemClock.uptimeMillis(), action, code, 0, modifiers,
        VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
    )
    var modifierDown = false
    try {
        if (!inject(event(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.ACTION_DOWN, 0), displayId)) return AsciiTextKeys.NOT_SENT
        modifierDown = true
        if (!inject(event(keyCode, KeyEvent.ACTION_DOWN, meta), displayId)) return AsciiTextKeys.NOT_SENT
        val up = event(keyCode, KeyEvent.ACTION_UP, meta)
        return if (inject(up, displayId) || inject(up, displayId)) AsciiTextKeys.DISPATCHED else AsciiTextKeys.UNCONFIRMED
    } finally {
        if (modifierDown) {
            val up = event(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.ACTION_UP, 0)
            if (ownDisplay(displayId) && !inject(up, displayId) && !inject(up, displayId)) {
                MikaLog.w(TAG, "could not release Ctrl on display $displayId")
            }
        }
    }
}

@SuppressLint("DiscouragedPrivateApi")
internal fun ShellService.sendAsciiText(displayId: Int, taskId: Int, packageName: String, text: String): Int {
    if (displayId <= Display.DEFAULT_DISPLAY || !ownDisplay(displayId) || taskId < 0 || !AsciiTextKeys.supports(text)) {
        return AsciiTextKeys.NOT_SENT
    }
    val (events, targetUid) = runCatching {
        val task = tasksOn(displayId).firstOrNull() ?: return AsciiTextKeys.NOT_SENT
        val top = TASK_INFO.getField("topActivity").get(task) as? ComponentName
        if (TASK_INFO.getField("taskId").getInt(task) != taskId || top?.packageName != packageName) {
            return AsciiTextKeys.NOT_SENT
        }
        val uid = if (Build.VERSION.SDK_INT >= 33) {
            val user = TASK_INFO.getField("userId").getInt(task)
            val pm = context.packageManager
            (pm.javaClass.getMethod("getPackageUidAsUser", String::class.java, Int::class.java, Int::class.java)
                .invoke(pm, packageName, 0, user) as Int).takeIf { it >= 0 } ?: return AsciiTextKeys.NOT_SENT
        } else null
        val keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
            ?.takeIf { it.isNotEmpty() } ?: return AsciiTextKeys.NOT_SENT
        keys to uid
    }.getOrElse { return AsciiTextKeys.NOT_SENT }

    for (event in events) {
        if (!ownDisplay(displayId) || (targetUid == null && topTaskId(displayId) != taskId)) {
            return AsciiTextKeys.UNCONFIRMED
        }
        event.source = InputDevice.SOURCE_KEYBOARD
        val sent = if (targetUid != null) injectTo(event, displayId, targetUid)
            else inject(event, displayId, waitForFinish = true)
        // A failed dispatch can leave a prefix. Never replay it through another input route.
        if (!sent) return AsciiTextKeys.UNCONFIRMED
    }
    return AsciiTextKeys.DISPATCHED
}

internal fun ShellService.sendTap(displayId: Int, x: Int, y: Int): Boolean {
    val now = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0)
    val up = MotionEvent.obtain(now, now + TAP_MS, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0)
    return try {
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        up.source = InputDevice.SOURCE_TOUCHSCREEN
        if (!inject(down, displayId)) return exec("input", "-d", "$displayId", "tap", "$x", "$y") == 0
        // Boolean 接口只有按下前的拒收能报 false。按下后丢了抬起,交给调用方按结果未知处理。
        check(inject(up, displayId) || inject(up, displayId)) { "Tap release unconfirmed" }
        true
    } finally {
        down.recycle()
        up.recycle()
    }
}

internal fun ShellService.sendStroke(displayId: Int, xs: IntArray, ys: IntArray, times: LongArray): Boolean {
    if (!ownDisplay(displayId)) return false
    val n = times.size
    if (n < 2 || n > STROKE_MAX_POINTS || xs.size != n || ys.size != n || times[0] != 0L ||
        times.last() > STROKE_MAX_MS || (1 until n).any { times[it] < times[it - 1] }
    ) return false
    val down = SystemClock.uptimeMillis()
    fun event(i: Int, action: Int): MotionEvent {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val coords = MotionEvent.PointerCoords().apply { x = xs[i].toFloat(); y = ys[i].toFloat(); pressure = 1f; size = 1f }
        return MotionEvent.obtain(down, down + times[i], action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    }
    fun send(i: Int, action: Int): Boolean {
        val wait = down + times[i] - SystemClock.uptimeMillis()
        if (wait > 0) SystemClock.sleep(wait)
        val e = event(i, action)
        return try { inject(e, displayId) } finally { e.recycle() }
    }
    if (!send(0, MotionEvent.ACTION_DOWN)) return false
    for (i in 1 until n) send(i, MotionEvent.ACTION_MOVE)
    check(send(n - 1, MotionEvent.ACTION_UP) || send(n - 1, MotionEvent.ACTION_UP)) { "Stroke release unconfirmed" }
    return true
}

private const val TOUCH_MAX_POINTERS = 10
private val ALLOWED_TOUCH_ACTIONS = setOf(
    MotionEvent.ACTION_DOWN,
    MotionEvent.ACTION_UP,
    MotionEvent.ACTION_MOVE,
    MotionEvent.ACTION_CANCEL,
    MotionEvent.ACTION_POINTER_DOWN,
    MotionEvent.ACTION_POINTER_UP,
)

internal fun ShellService.sendTouchEvent(
    displayId: Int,
    action: Int,
    downTime: Long,
    eventTime: Long,
    pointerIds: IntArray?,
    xs: FloatArray?,
    ys: FloatArray?,
): Boolean {
    if (!ownDisplay(displayId)) return false
    val ids = pointerIds ?: return false
    val px = xs ?: return false
    val py = ys ?: return false
    val n = ids.size
    if (n !in 1..TOUCH_MAX_POINTERS || px.size != n || py.size != n) return false
    if (ids.any { it !in 0..31 } || ids.toSet().size != n || px.any { !it.isFinite() } || py.any { !it.isFinite() }) return false
    val masked = action and MotionEvent.ACTION_MASK
    if (masked !in ALLOWED_TOUCH_ACTIONS ||
        action and (MotionEvent.ACTION_MASK or MotionEvent.ACTION_POINTER_INDEX_MASK).inv() != 0) return false
    val actionIndex = (action and MotionEvent.ACTION_POINTER_INDEX_MASK) ushr MotionEvent.ACTION_POINTER_INDEX_SHIFT
    val validPointers = when (masked) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> n == 1 && actionIndex == 0
        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> n >= 2 && actionIndex < n
        else -> actionIndex == 0
    }
    if (!validPointers) return false
    val now = SystemClock.uptimeMillis()
    val safeEventTime = if (eventTime > 0L) eventTime.coerceAtMost(now) else now
    val safeDownTime = if (downTime > 0L) downTime.coerceAtMost(safeEventTime) else safeEventTime
    val props = Array(n) { i ->
        MotionEvent.PointerProperties().apply {
            id = ids[i]
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }
    val coords = Array(n) { i ->
        val released = masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL ||
            (masked == MotionEvent.ACTION_POINTER_UP && i == actionIndex)
        MotionEvent.PointerCoords().apply {
            x = px[i]
            y = py[i]
            pressure = if (released) 0f else 1f
            size = 1f
        }
    }
    val ev = MotionEvent.obtain(
        safeDownTime,
        safeEventTime,
        action,
        n,
        props,
        coords,
        0,
        0,
        1f,
        1f,
        0,
        0,
        InputDevice.SOURCE_TOUCHSCREEN,
        0,
    ) ?: return false
    return try {
        // 抬手和取消在交还前处理完，移动事件继续异步投递。
        inject(ev, displayId, waitForFinish = masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL)
    } finally {
        ev.recycle()
    }
}
