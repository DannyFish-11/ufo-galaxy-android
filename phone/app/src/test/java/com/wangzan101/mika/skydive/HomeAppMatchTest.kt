package com.wangzan101.mika.skydive

import com.wangzan101.mika.skydive.ui.HomeSearchRequest
import com.wangzan101.mika.skydive.ui.homeAppMatches
import com.wangzan101.mika.skydive.ui.nextHomeSearchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAppMatchTest {
    private fun wechat(q: String) = homeAppMatches("微信", "WeChat", "com.tencent.mm", q)
    private fun play(q: String) = homeAppMatches("Play 商店", "Play Store", "com.android.vending", q)

    /** 中文名、英文名、包名都认;搜索词里夹着名字也认(Skydive 先打英文名又补了中文)。 */
    @Test fun matchesNamesInEitherLanguage() {
        assertTrue(wechat("微"))
        assertTrue(wechat("wechat"))
        assertTrue(wechat("WeChat微"))
        assertTrue(wechat("tencent.mm"))
        assertTrue(play("play store"))
        assertTrue(play("Play Store app"))
        assertFalse(wechat("Gmail"))
        assertFalse(play("微信"))
    }

    /** 仅进搜索意图推进请求序号并带上对应编号;普通回桌面不误触发清空/重聚焦。 */
    @Test fun searchRequestAdvancesOnlyForSearchIntents() {
        val initial = HomeSearchRequest()
        assertEquals(initial, nextHomeSearchRequest(initial, search = false, token = 9))

        val first = nextHomeSearchRequest(initial, search = true, token = 1)
        assertEquals(HomeSearchRequest(seq = 1, token = 1), first)

        assertEquals(first, nextHomeSearchRequest(first, search = false, token = 0))

        val second = nextHomeSearchRequest(first, search = true, token = 2)
        assertEquals(HomeSearchRequest(seq = 2, token = 2), second)
    }
}
