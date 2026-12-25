package com.wangzan101.mika.crossdevice

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelNetworkWatch
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.enterForeground
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TaskService

/** 跨设备开着时让连接留在前台;连接和开关都在 [CrossDevice]。通知上能直接关,也收人对电脑提问的回答。 */
class CrossDeviceService : Service() {
    private val center get() = (application as MikaApp).crossDevice
    private val network by lazy { ChannelNetworkWatch(this) { center.reconnect() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val foreground = enterForeground(NOTIFICATION_ID, onFailure = { MikaLog.w(TAG, "could not enter the foreground", it) }) { notification() }
        when (intent?.action) {
            ACTION_TURN_OFF -> (application as MikaApp).turnOffCrossDevice()
            ACTION_ANSWER -> (application as MikaApp).centerHost.questions.answer(
                intent.getStringExtra(EXTRA_DECISION).orEmpty(),
                intent.getStringExtra(EXTRA_OPTION),
                RemoteInput.getResultsFromIntent(intent)?.getCharSequence(EXTRA_TEXT)?.toString(),
                intent.getLongExtra(EXTRA_DEADLINE, 0L),
            )
        }
        if (!foreground || !center.start()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        network.start()
        return START_STICKY
    }

    override fun onDestroy() {
        network.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val off = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction(ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskService.CHANNEL_COMPUTER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.cross_device_title))
            .setContentText(tr(R.string.cross_device_notification))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(TaskService.openApp(this))
            .addAction(Notification.Action.Builder(null, tr(R.string.cross_device_turn_off), off).build())
            .build()
    }

    companion object {
        private const val TAG = "MikaCrossDevice"
        /** 和其它可能同时开着的前台服务错开(30_001 到 30_006 都有了)。 */
        internal const val NOTIFICATION_ID = 30_007
        const val ACTION_TURN_OFF = "com.wangzan101.mika.crossdevice.TURN_OFF"
        const val ACTION_ANSWER = "com.wangzan101.mika.crossdevice.ANSWER"
        const val EXTRA_DECISION = "decision"
        const val EXTRA_OPTION = "option"
        const val EXTRA_DEADLINE = "deadline"
        const val EXTRA_TEXT = "text"

        /** 开关开着就把连接拉起来;系统不让从后台起前台服务时先在进程里连着,回到前台再补上服务。 */
        fun ensureRunning(app: MikaApp) {
            if (!app.crossDevice.start()) return
            val intent = Intent(app, CrossDeviceService::class.java)
            try {
                // App 在前台时用普通启动:startForegroundService 限几秒内亮出通知,冷启动卡一下就会崩
                app.startService(intent)
            } catch (inBackground: IllegalStateException) {
                try {
                    app.startForegroundService(intent)
                } catch (e: IllegalStateException) {
                    MikaLog.w(TAG, "the service will start when the app is in front", e)
                }
            }
        }

        fun stop(context: Context) { context.stopService(Intent(context, CrossDeviceService::class.java)) }
    }
}
