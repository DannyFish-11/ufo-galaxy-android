package com.wangzan101.mika.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

/** 卡片标题栏里当标题用的那几个字([cardTitle])。 */
class CardTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("帮我给张三发个祝福", cardTitle("帮我给张三发个祝福"))
        assertEquals("", cardTitle(null))
        assertEquals("字".repeat(12), cardTitle("字".repeat(12)))
    }

    @Test fun aLongTitleIsCutToTwelveUnits() {
        assertEquals("字".repeat(11) + "再…", cardTitle("字".repeat(11) + "再长一点"))
        assertEquals("字".repeat(12) + "…", cardTitle("字".repeat(13)))
    }

    // emoji 占两个单元:切点落在它中间时不留半个(界面上是半个字符),退一格
    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("字".repeat(11) + "…", cardTitle("字".repeat(11) + "🎉生日快乐"))
        // emoji 完整落在上限里时照常留着
        assertEquals("字".repeat(10) + "🎉", cardTitle("字".repeat(10) + "🎉"))
    }
}
