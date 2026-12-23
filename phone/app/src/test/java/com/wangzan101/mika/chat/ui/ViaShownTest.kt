package com.wangzan101.mika.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** 气泡里的「经 …」每一句带来源的话都写,汇报那轮(没有用户的话)不写。 */
class ViaShownTest {
    private fun desk(goal: String, via: String? = null) =
        Exchange(goal, emptyList(), ExchangeStatus.Done("好", null), live = false, deskReply = "好", via = via)

    @Test
    fun writtenOnEveryTurnThatCarriesASource() {
        val list = listOf(
            desk("帮我订高铁", "Claude"),
            desk("要二等座", "Claude"),
            desk("", null), // 汇报那一轮没有用户的话,不写来源
            desk("再加一张", "Claude"),
            desk("要靠窗的"),
            desk("付好了", "Claude"),
            desk("顺便看下天气", "Today"),
        )
        assertEquals(listOf("Claude", "Claude", null, "Claude", null, "Claude", "Today"), list.indices.map { viaShown(list, it) })
    }
}
