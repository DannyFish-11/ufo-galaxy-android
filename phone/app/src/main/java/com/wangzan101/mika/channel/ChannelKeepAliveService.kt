package com.wangzan101.mika.channel

import com.wangzan101.mika.diag.MikaLog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.enterForeground
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TaskService

/**
 * 远程渠道的保活前台服务:只把渠道的长连接留在前台,任务照旧在 [TaskService] 里跑。
 * 每个渠道只给出登记 id、通知编号、关闭动作和三句通知文字;启停规则全在这里:
 * - 进不了前台、渠道没绑定或没打开([ChannelRuntime.sync] 为 false)时停下,返回 START_NOT_STICKY;
 * - 通知用应用统一的小图标和任务进度通知频道,点通知回到应用。
 */
abstract class ChannelKeepAliveService : Service() {
    /** [RemoteChannels] 里的渠道 id。 */
    protected abstract val channelId: String
    /** 和其它可能同时开着的前台服务错开的通知编号。 */
    protected abstract val notificationId: Int
    protected abstract val turnOffAction: String
    protected abstract val titleRes: Int
    protected abstract val bodyRes: Int
    protected abstract val turnOffRes: Int

    private val runtime: ChannelRuntime
        get() = checkNotNull((application as MikaApp).channels.runtimeFor(channelId)) { "Unregistered channel $channelId" }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        if (intent?.action == turnOffAction) runtime.setEnabled(false)
        val foreground = enterForeground(
            notificationId,
            onFailure = { MikaLog.w(TAG, "$channelId service could not enter the foreground", it) },
        ) { notification() }
        if (!foreground || !runtime.sync()) {
            runtime.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val off = PendingIntent.getService(
            this,
            1,
            Intent(this, javaClass).setAction(turnOffAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, TaskService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(titleRes))
            .setContentText(tr(bodyRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(TaskService.openApp(this))
            .addAction(Notification.Action.Builder(null, tr(turnOffRes), off).build())
            .build()
    }

    private companion object {
        const val TAG = "MikaChannelService"
    }
}
