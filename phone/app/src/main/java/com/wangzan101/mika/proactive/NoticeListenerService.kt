package com.wangzan101.mika.proactive

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.miniapp.NoticeFeedDispatcher
import com.wangzan101.mika.miniapp.NoticeFeedListener
import com.wangzan101.mika.settings.FeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 主动能力和小应用通知数据来源共用的通知监听。组件默认是停用的,主动能力打开、或开了通知类数据来源时才启用
 * (见 [ListenerComponent];系统「通知使用权」列表里才有 Mika)。
 * 这里只把系统回调转给 [ProactiveRuntime];新到的通知先交一份给小应用的数据来源分发(不看主动能力开没开)。
 * 主动能力关着、它的运行时又还没建过时不为这些回调把它建起来(见 [runtimeOrNull])。
 */
class NoticeListenerService : NotificationListenerService() {
    private val app get() = application as MikaApp

    /** 主动能力开着,或运行时已经建过(开过又关了)时给它;否则 null——这时它本来也什么都不读。 */
    private fun runtimeOrNull(): ProactiveRuntime? =
        if (app.proactiveCreated || FeatureFlags.get(app).proactive()) app.proactive else null

    override fun onListenerConnected() {
        current = this
        val runtime = runtimeOrNull()
        if (runtime != null) {
            runtime.onConnected(this)
            return
        }
        // 没有运行时:原来是它看到没在看守就请系统解绑;现在只剩通知数据来源要不要连着这一条(要读登记,放到后台)
        app.appScope.launch(Dispatchers.IO) {
            if (current === this@NoticeListenerService && !NoticeFeedListener.keepBound(app)) unbindQuietly()
        }
    }

    override fun onListenerDisconnected() {
        if (current === this) current = null
        // 断开之后不能再调这个监听的任何方法;之后只能由 [ProactiveRuntime] 经静态的 requestRebind 请系统重绑
        runtimeOrNull()?.onDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        // 小应用的数据来源:只入队、在后台办,出什么错都吞掉,不耽误、不挡下面主动能力那一份
        if (sbn != null) runCatching { NoticeFeedDispatcher.post(this, sbn) }
        if (sbn != null) runtimeOrNull()?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        // 用户点开、划掉、清空:已经看过了,从收件箱里去掉;App 自己撤回、超时等不算
        if (sbn != null && reason in SEEN_REASONS) runtimeOrNull()?.onSeen(sbn.key, reason)
    }

    /** 请系统解绑;只在连着时有效,不在连着时调用会抛异常,这里吞掉。返回请求有没有发出去。 */
    fun unbindQuietly(): Boolean = runCatching { requestUnbind() }.isSuccess

    /**
     * 通知栏里现有的通知;读不出来为 null——系统可能给 null,也可能抛异常(还没连上、刚断开)。
     * 读不出来和「通知栏是空的」要分开:前者这次补收等于没做,还得再试。
     */
    fun activeOrNull(): Array<StatusBarNotification>? = runCatching { activeNotifications }.getOrNull()

    /** 系统给这条通知排的重要程度(NotificationManager.IMPORTANCE_*);读不出来(还没连上、系统没给)为 null。 */
    fun importanceOf(key: String): Int? = runCatching {
        val ranking = Ranking()
        if (currentRanking.getRanking(key, ranking)) ranking.importance else null
    }.getOrNull()

    companion object {
        val SEEN_REASONS = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL)

        /**
         * 此刻连着的那一个(连上时记、断开时清)。主动能力的运行时晚于连上才建时从这里接过来;
         * 关闭 Mika 时没有运行时也能经它请系统解绑。
         */
        @Volatile var current: NoticeListenerService? = null
            private set
    }
}
