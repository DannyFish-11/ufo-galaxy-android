package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.util.Log
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.proactive.ListenerComponent
import com.wangzan101.mika.proactive.NoticeListenerService
import com.wangzan101.mika.settings.FeatureFlags

/**
 * 通知数据来源要不要通知监听连着（设计稿 §9.2「不看主动能力开没开；通知使用权是同一个」）。
 *
 * 要：有一条开着的通知类数据来源。这时启用监听组件（[ListenerComponent]，
 * 不经主动能力的运行时）、请系统绑上；主动能力那边问 [keepBound]，为真时不请系统解绑（它关着、锁屏时本来会解绑），
 * 它自己照旧不读（关着不收、锁屏时略过）。
 * 不要了：主动能力关着时请系统解绑（Android 14 起有按组件名解绑的接口，更早的系统等下次连上时由主动能力解绑）；
 * 主动能力开着时由它照自己的规矩管。组件不停用（见 [ListenerComponent]）。
 *
 * 「有没有开着的通知类数据来源」要读登记和清单，记在内存里；开关数据来源、删小应用、换版本之后经 [sync] 重算。
 */
object NoticeFeedListener {
    private const val TAG = "MiniAppNotice"

    /** 有没有开着的通知类数据来源；还没算过为 null。 */
    @Volatile private var feedsOn: Boolean? = null
    /** 上一次 [sync] 时要不要连着。 */
    @Volatile private var wanted = false

    /** 此刻要不要通知监听连着（主动能力解绑前问）。第一次问时读一次登记。 */
    fun keepBound(context: Context): Boolean {
        val app = context.applicationContext
        return feedsOn ?: recompute(app)
    }

    /**
     * 重算并对齐监听：要了就启用组件、请系统绑上（已经绑着时这个请求什么都不做）；
     * 从要变成不要、主动能力又关着时请系统解绑。读盘，后台调；什么错都不往外抛。
     * 开关数据来源、启动时可能同时调，一次只办一个（[wanted] 的先读后写不能交错）。
     */
    @Synchronized
    fun sync(context: Context) {
        val app = context.applicationContext
        runCatching {
            recompute(app)
            val want = keepBound(app)
            val before = wanted
            wanted = want
            if (want) {
                ListenerComponent.enable(app)
                runCatching { NotificationListenerService.requestRebind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
            } else if (before && !FeatureFlags.get(app).proactive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { NotificationListenerService.requestUnbind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "unbind refused: ${it.javaClass.simpleName}") }
            }
        }.onFailure { MikaLog.w(TAG, "could not sync the notification listener", it) }
    }

    /**
     * 导入备份后关闭 Mika 时调（[com.wangzan101.mika.MikaRestart]）：主动能力关着、监听又为数据来源连着时请系统解绑——
     * 主动能力开着时由它自己解绑。不读盘；什么错都不往外抛。下次启动时 [sync] 照常重新绑上。
     */
    @Synchronized
    fun release(context: Context) {
        val app = context.applicationContext
        runCatching {
            if (FeatureFlags.get(app).proactive()) return
            if (NoticeListenerService.current?.unbindQuietly() == true) return
            if (wanted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { NotificationListenerService.requestUnbind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "unbind refused: ${it.javaClass.simpleName}") }
            }
        }.onFailure { MikaLog.w(TAG, "could not release the notification listener", it) }
    }

    private fun recompute(app: Context): Boolean =
        runCatching { anyNoticeFeedOn(MiniApps.get(app).store) }.getOrDefault(false).also { feedsOn = it }

    /** 有没有哪个小应用开着一条通知类数据来源（按当前版本的清单看种类）；一个小应用的清单读不出来不算它。 */
    internal fun anyNoticeFeedOn(store: MiniAppStore): Boolean = store.list().any { e ->
        val on = e.feeds.filterValues { it.enabled }.keys
        on.isNotEmpty() && runCatching { store.manifest(e.id).feeds.any { it.id in on && it.on.notification != null } }.getOrDefault(false)
    }
}
