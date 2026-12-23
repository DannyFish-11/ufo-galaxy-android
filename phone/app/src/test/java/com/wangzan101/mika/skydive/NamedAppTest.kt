package com.wangzan101.mika.skydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NamedAppTest {
    private val apps = listOf("com.tencent.mm" to "微信", "com.tencent.mm" to "WeChat", "com.tencent.weread" to "微信读书", "com.android.settings" to "设置", "x" to "X", "com.android.vending" to "Play 商店")

    /** 提到的都列出来,按话里的先后;长名字里的短名字不另算;一个字的名字不算。 */
    @Test fun listsMentionedApps() {
        assertEquals(listOf("微信"), mentionedApps("打开微信给张三发个消息", apps))
        assertEquals(listOf("WeChat"), mentionedApps("Open wechat and check messages", apps))
        assertEquals(listOf("微信读书"), mentionedApps("在微信读书里找三体", apps))
        assertEquals(listOf("微信读书", "微信"), mentionedApps("把微信读书里这段发到微信", apps))
        assertEquals(listOf("Play 商店"), mentionedApps("open play 商店 and search", apps))
        assertTrue(mentionedApps("帮我点个外卖", apps).isEmpty())
        assertTrue(mentionedApps("x marks the spot", apps).isEmpty())
    }

    /** 只附名字,原话一字不动;没提到就不加。 */
    @Test fun hintKeepsTheUsersWords() {
        assertEquals("往下滑", withAppHint("往下滑", emptyList()))
        val said = withAppHint("别打开微信", listOf("微信"))
        assertTrue(said.startsWith("别打开微信\n") && "If the request needs" in said)
    }
}
