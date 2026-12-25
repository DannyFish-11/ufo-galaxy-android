package com.wangzan101.mika

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.wangzan101.mika.calls.CallStandbyRecoveryJob
import com.wangzan101.mika.cap.sandbox.RuntimePreparer
import com.wangzan101.mika.mcp.McpService
import com.wangzan101.mika.miniapp.NoticeFeedListener
import com.wangzan101.mika.sandbox.SandboxService
import com.wangzan101.mika.crossdevice.CrossDeviceService
import com.wangzan101.mika.settings.ChatGptSignInService
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService

/**
 * 导入备份后「关闭 Mika」:恢复的数据要等进程重开才生效。这里收起胶囊,停掉任务、电脑连接、渠道和几个前台服务,
 * 关掉 Mika 的每一格任务、收掉通知,最后结束进程。不留任何标记,用户下次打开就是正常启动。
 */
object MikaRestart {
    private val handler = Handler(Looper.getMainLooper())

    /** 界面在前台时传 Activity(顺带关掉这一屏)。过 [EXIT_DELAY_MS] 再清一遍通知并结束进程,留一点时间让服务停下来的善后做完。 */
    fun closeForRestore(context: Context) {
        val app = context.applicationContext as MikaApp
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        // 小应用各占一格任务:留在最近任务里的话,进程结束后它顶到最前,系统会为它把 Mika 又拉起来
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        handler.postDelayed({
            // 服务停下来时可能又发了一条「任务已中断」;收干净再走
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            Process.killProcess(Process.myPid())
        }, EXIT_DELAY_MS)
    }

    private fun stopAll(app: MikaApp) {
        // 浮层挂在无障碍服务上,进程结束前也可能还活着:先当场拆掉,别等进程
        runCatching { app.capsule.stopNow() }
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        runCatching { app.channels.stopAll { app.stopService(Intent(app, it)) } }
        runCatching { app.crossDevice.stop(); CrossDeviceService.stop(app) }
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        runCatching { NoticeFeedListener.release(app) }
        runCatching { app.mcp.stopServer() }
        runCatching { app.chatGptSignIn.cancel() }
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        runCatching { app.stopService(Intent(app, SandboxService::class.java)) }
        runCatching { app.stopService(Intent(app, ChatGptSignInService::class.java)) }
    }

    /** 给停服务、写对话留一点时间;用户看上去是点了就关,不会有明显停顿。 */
    private const val EXIT_DELAY_MS = 800L
}

/** 把 Mika 的每一格任务([tasks])都用 [close] 收掉;某一格收不掉(已经没了)也接着收后面的。 */
internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
