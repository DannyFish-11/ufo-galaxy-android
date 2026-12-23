package com.wangzan101.mika.proactive

import com.wangzan101.mika.diag.MikaLog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 通知监听组件 [NoticeListenerService] 的启用。主动能力和小应用的通知数据来源共用这一个监听（同一个通知使用权），
 * 两边都只经这里启用、谁都不停用：清单里它默认是停用的（没用过这两样的人，系统「通知使用权」列表里没有 Mika），
 * 第一次要用时启用；之后不再停用——真机上（Android 16）组件一停用，系统就把通知使用权收回，
 * 一边关掉就会把另一边的使用权一起带走，再打开还得让用户重新授权。
 */
object ListenerComponent {
    private const val TAG = "MikaProactive"

    fun of(context: Context): ComponentName = ComponentName(context.applicationContext, NoticeListenerService::class.java)

    /** 还没启用就启用；失败只记日志。 */
    fun enable(context: Context) {
        val component = of(context)
        val pm = context.applicationContext.packageManager
        runCatching {
            if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { MikaLog.w(TAG, "cannot enable the notification listener", it) }
    }
}
