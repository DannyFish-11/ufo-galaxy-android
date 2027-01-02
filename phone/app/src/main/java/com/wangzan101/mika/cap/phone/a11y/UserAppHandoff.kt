package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.device.SystemPackages
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.Display
import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 用户屏幕上正开着的 App:默认把它的任务整个挪进 Mika 的屏接着做(停在用户那一页,不重新打开);
 * 挪不动时退回照常在 Mika 的屏上打开同一个 App(和以前一样)。做完由 [present] 挪回用户的屏、放在最上面。
 */
internal class UserAppHandoff(private val screen: AndroidScreen) {
    /** 从用户屏上接过来的任务;[present] 只挪它。 */
    @Volatile private var adopted: Int = -1

    /** 只认当前默认桌面:设置等 App 也挂着 HOME(开机兜底页),全列出来会把它们当成桌面。 */
    private fun launchers(): Set<String> = setOfNotNull(
        screen.a11y.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName,
        "android",
    )

    suspend fun adopt(): ActionResult = withContext(Dispatchers.IO) {
        val shell = screen.shell
        val task = runCatching { shell.topTaskId(Display.DEFAULT_DISPLAY) }.getOrDefault(-1)
        val pkg = if (task >= 0) runCatching { shell.packageOfTask(task) }.getOrNull() else null
        if (pkg == null || pkg == screen.a11y.packageName || pkg in launchers() || pkg == SystemPackages.SYSTEM_UI) {
            return@withContext ActionResult.Failed(NO_USER_APP,
                "The user's screen shows no app right now (home screen, Galaxy itself, or nothing readable). Ask which app they mean, then open it with phone_launch_app.")
        }
        if (screen.checkOtherTasks && !screen.reserve(pkg)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        screen.ensureDisplay()
        val id = screen.display.get().displayId
        screen.markEventClock()
        val moved = runCatching { shell.moveTask(task, id) }.getOrDefault(false)
        if (!moved) {
            // 挪不动(系统不让、任务刚没了):退回今天的做法,在 Mika 的屏上打开同一个 App
            return@withContext when (val r = screen.openApp(pkg, false)) {
                is ActionResult.Ok -> r.copy(hint = "Could not take over the user's own window, so $pkg was opened fresh on Galaxy's screen; it may not be on the page the user was on.")
                else -> r
            }
        }
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        while (runCatching { shell.topTaskId(id) }.getOrDefault(-1) != task && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.settleOpened()
        adopted = task
        screen.targetPackage = pkg
        screen._target.value = AndroidScreen.TargetApp(pkg, task, screen.userOf(task))
        ActionResult.Ok(changed = true, hint = "Took over ${screen.appLabel(pkg) ?: pkg} ($pkg) from the user's screen, on the page they had open. " +
            "When done, ask the user whether to put it back on their screen; if yes, call phone_present_to_user.")
    }

    suspend fun present(): ActionResult = withContext(Dispatchers.IO) {
        val target = screen._target.value
        val task = target?.taskId?.takeIf { it >= 0 } ?: adopted.takeIf { it >= 0 }
            ?: return@withContext ActionResult.Failed(NOTHING_TO_PRESENT, "No app is open on Galaxy's screen to hand over.")
        // 先放下目标,免得「目标被挪走」的看守把它又拉回来
        screen._target.value = null
        screen.targetPackage = null
        if (!runCatching { screen.shell.moveTask(task, Display.DEFAULT_DISPLAY) }.getOrDefault(false)) {
            screen._target.value = target
            screen.targetPackage = target?.packageName
            return@withContext ActionResult.Failed(PRESENT_FAILED, "Android did not move the app to the user's screen. It stays on Galaxy's screen; tell the user to open it from recent apps.")
        }
        adopted = -1
        ActionResult.Ok(changed = true, hint = "${target?.packageName ?: "The app"} is now in front on the user's screen. Further screen actions need phone_launch_app or phone_take_user_app again.")
    }

    companion object {
        const val NO_USER_APP = "no_user_app"
        const val NOTHING_TO_PRESENT = "nothing_to_present"
        const val PRESENT_FAILED = "present_failed"
    }
}
