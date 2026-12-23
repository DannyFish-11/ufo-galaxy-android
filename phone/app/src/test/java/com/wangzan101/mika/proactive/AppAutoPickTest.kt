package com.wangzan101.mika.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAutoPickTest {
    // 打开时:从没改过、名单空着才自动选,先选上默认短信 App;改过的、已经选了的不动
    @Test fun enablingPreselectsTheDefaultSmsAppOnlyForAnUntouchedList() {
        assertEquals(setOf("com.sms"), AppAutoPick.onEnable(edited = false, current = emptySet(), defaultSms = "com.sms"))
        assertEquals(emptySet<String>(), AppAutoPick.onEnable(edited = false, current = emptySet(), defaultSms = null))
        assertNull(AppAutoPick.onEnable(edited = true, current = emptySet(), defaultSms = "com.sms"))
        assertNull(AppAutoPick.onEnable(edited = false, current = setOf("com.a"), defaultSms = "com.sms"))
    }

    // 消息按安卓的通知类别或会话样式认,任何 App 都一样
    @Test fun messagesAreRecognisedByCategoryOrMessagingStyle() {
        assertTrue(AppAutoPick.isMessage("msg", null))
        assertTrue(AppAutoPick.isMessage(null, "android.app.Notification\$MessagingStyle"))
        assertFalse(AppAutoPick.isMessage("email", "android.app.Notification\$BigTextStyle"))
        assertFalse(AppAutoPick.isMessage(null, null))
    }

    // 自动选着时只加发消息的、还没选的 App;Mika 自己不加;用户改过(不再自动)就不加
    @Test fun onlyMessagingAppsAreAddedWhileAuto() {
        assertTrue(AppAutoPick.adds(auto = true, pkg = "com.chat", allowed = emptySet(), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.shop", allowed = emptySet(), message = false))
        assertFalse(AppAutoPick.adds(auto = false, pkg = "com.chat", allowed = emptySet(), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.chat", allowed = setOf("com.chat"), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.ufo.galaxy.phone", allowed = emptySet(), message = true))
    }
}
