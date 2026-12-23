package com.wangzan101.mika.setup

import com.wangzan101.mika.cap.phone.setup.BootRestoreHandler
import com.wangzan101.mika.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

/**
 * 开机广播的入口:清单里登记的是这个全名;实现在手机能力里。
 * App 更新后([Intent.ACTION_MY_PACKAGE_REPLACED])和开机一样恢复附属服务,见 [BootRestoreHandler.isRestart]。
 */
class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val restart = isRestart(intent.action)
        if (restart || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        // 换了时区:跟随设备时区的当地时间计划立刻按新时区重算(内部会重新布置闹钟),显式钉了其他时区的不动
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
        // 开机或更新后局域网那种电脑连接开着就重新监听(USB 那种不跨重启:换了开机编号,这里已按关着算,上次的连接信息也清掉)
        // 连着崩时不自动拉起(用户打开 Mika 时界面会补上)
        if (restart && !com.wangzan101.mika.diag.CrashGuard.crashLoop) (context.applicationContext as com.wangzan101.mika.MikaApp).mcp.ensureRunning()
        // AI 电话之前设置过:把通话运行时拉起来,内置助手恢复连接后它会自动重做开机后丢掉的那一步。
        // 更新不换开机编号:本次开机已设置好的也要拉起来
        if (restart) {
            val access = com.wangzan101.mika.calls.CallTelecomAccess(context.applicationContext)
            if (access.preparedOnEarlierBoot() || access.ready()) (context.applicationContext as com.wangzan101.mika.MikaApp).calls
        }
    }
}
