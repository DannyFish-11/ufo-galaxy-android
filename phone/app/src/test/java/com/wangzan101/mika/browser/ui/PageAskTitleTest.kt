package com.wangzan101.mika.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** 「问这一页」继续聊时顶上那句里的对话名([pageAskTitle])。 */
class PageAskTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("这一页讲了什么", pageAskTitle("这一页讲了什么"))
        assertEquals("", pageAskTitle(null))
        assertEquals("字".repeat(16), pageAskTitle("字".repeat(16)))
    }

    @Test fun aLongTitleIsCutToSixteenUnits() {
        assertEquals("字".repeat(16), pageAskTitle("字".repeat(20)))
    }

    // emoji 占两个单元:切点落在它中间时不留半个(界面上是半个字符),退一格
    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("字".repeat(15), pageAskTitle("字".repeat(15) + "🎉后面还有"))
        // emoji 完整落在上限里时照常留着
        assertEquals("字".repeat(14) + "🎉", pageAskTitle("字".repeat(14) + "🎉后面还有"))
    }
}
