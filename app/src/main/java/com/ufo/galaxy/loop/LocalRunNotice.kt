package com.ufo.galaxy.loop

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.ufo.galaxy.R
import com.ufo.galaxy.UFOGalaxyApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 手机正在自己操作屏幕时,通知栏里一直有一条「正在做第几步」,带一个停止按钮。
 *
 * 做事时前台是别的应用,看不到 Galaxy 的界面,所以停止得放在哪儿都够得着的地方。中心整件交过来的目标
 * 走的是同一个循环,也用这个按钮停。
 */
object LocalRunNotice {

    private const val TAG = "LocalRunNotice"
    private const val NOTIFICATION_ID = 7341

    fun install(context: Context, scope: CoroutineScope, status: StateFlow<LoopStatus>) {
        val app = context.applicationContext
        scope.launch {
            var showing = false
            status.collect { s ->
                val line = lineFor(s)
                runCatching {
                    val nm = app.getSystemService(NotificationManager::class.java)
                    if (line != null) nm.notify(NOTIFICATION_ID, build(app, line)) else if (showing) nm.cancel(NOTIFICATION_ID)
                }.onFailure { Log.w(TAG, "停止通知没弹出来: ${it.message}") }
                showing = line != null
            }
        }
    }

    /** 通知上写什么;null = 没在做事,不该有这条通知。 */
    internal fun lineFor(s: LoopStatus): String? = (s as? LoopStatus.Running)?.let {
        if (it.stepIndex <= 0) "正在看屏幕" else "正在做第 ${it.stepIndex} 步"
    }

    private fun build(app: Context, line: String) =
        NotificationCompat.Builder(app, UFOGalaxyApplication.CHANNEL_SERVICE)
            .setContentTitle("Galaxy 正在操作这台手机")
            .setContentText(line)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                0,
                "停止",
                PendingIntent.getBroadcast(
                    app, NOTIFICATION_ID, Intent(app, StopLocalRunReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
}

/** 通知上的「停止」。只收本应用自己发的。 */
class StopLocalRunReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { UFOGalaxyApplication.loopController.stopByUser() }
    }
}
