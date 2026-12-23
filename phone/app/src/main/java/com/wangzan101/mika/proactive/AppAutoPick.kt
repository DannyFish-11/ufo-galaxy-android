package com.wangzan101.mika.proactive

import android.app.Notification
import com.wangzan101.mika.core.proactive.NoticeFilter

/**
 * 「读取这些 App」的自动选择:用户还没改过名单时,打开主动能力先选上默认短信 App,之后收到消息类通知的 App 也自动加上,
 * 直到用户自己改名单。按安卓的通知类别和会话样式认,所有安卓手机通用,不写品牌、包名。
 */
internal object AppAutoPick {
    /** 打开主动能力时:用户从没改过、名单是空的才进入自动选,返回先选上的 App(默认短信 App;没有就空);不进入为 null。 */
    fun onEnable(edited: Boolean, current: Set<String>, defaultSms: String?): Set<String>? =
        if (edited || current.isNotEmpty()) null else setOfNotNull(defaultSms?.takeUnless(NoticeFilter::isSelf))

    /** 这条通知是不是消息:安卓的消息类别(CATEGORY_MESSAGE),或用了会话样式(MessagingStyle)。 */
    fun isMessage(category: String?, template: String?): Boolean =
        category == Notification.CATEGORY_MESSAGE || template == MESSAGING_TEMPLATE

    /** 自动选着时,这条通知的 App 要不要加进名单。 */
    fun adds(auto: Boolean, pkg: String, allowed: Set<String>, message: Boolean): Boolean =
        auto && message && pkg !in allowed && !NoticeFilter.isSelf(pkg)

    /** Notification.EXTRA_TEMPLATE 里会话样式的类名。 */
    private const val MESSAGING_TEMPLATE = "android.app.Notification\$MessagingStyle"
}
