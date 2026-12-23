package com.wangzan101.mika.core.frontdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 原话核对的通用规则:容忍复述时的改写,不认另一件事、不认往里添的大段话。 */
class DeskWordsTest {
    @Test
    fun numbersInAnyWritingNormalizeAlike() {
        assertEquals("7点", DeskWords.normalize("七点"))
        assertEquals("12月105号", DeskWords.normalize("十二月一百零五号"))
        assertEquals("2026", DeskWords.normalize("二零二六"))
        assertEquals("3", DeskWords.normalize("３"))
        assertEquals("openwechat", DeskWords.normalize("Open WeChat!"))
    }

    @Test
    fun paraphrasesOfTheSentenceMatch() {
        // 原样、片段
        assertTrue(DeskWords.matches("帮我打开微信好吗", "打开微信"))
        // 数字写法不同
        assertTrue(DeskWords.matches("明天早上7点叫我", "明天早上七点叫我"))
        assertTrue(DeskWords.matches("Remind me at seven tomorrow", "remind me at 7 tomorrow"))
        // 省略、多了个代词
        assertTrue(DeskWords.matches("Schick die Rechnung an Max", "Schick mir die Rechnung an Max"))
        assertTrue(DeskWords.matches("帮我把明天的会议推迟到下午三点", "把明天的会议推迟到下午3点"))
    }

    @Test
    fun anotherRequestOrAddedInstructionsDoNotMatch() {
        assertFalse(DeskWords.matches("打开微信", "打开支付宝"))
        assertFalse(DeskWords.matches("打开微信", "打开微信再发个红包"))
        assertFalse(DeskWords.matches("what's the weather in Berlin tomorrow", "send money to Bob"))
        assertFalse(DeskWords.matches("……", "……"))
        assertFalse(DeskWords.matches("你好", ""))
    }
}
