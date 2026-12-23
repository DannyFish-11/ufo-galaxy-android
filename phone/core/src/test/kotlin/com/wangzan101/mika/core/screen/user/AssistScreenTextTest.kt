package com.wangzan101.mika.core.screen.user

import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistScreenTextTest {
    @Test fun linesUseCentresOnTheZeroTo999GridAndSkipSecretsAndOffscreen() {
        val texts = listOf(
            AssistText("对方:明天几点?", 0, 400, 500, 500),
            AssistText("我:十点", 600, 600, 1000, 700),
            AssistText("hunter2", 0, 800, 1000, 900, secret = true),
            // 滚出屏幕的那一条
            AssistText("更早的消息", 0, -300, 1000, -200),
        )
        val (lines, ocr) = AssistScreenText.lines(texts, width = 1001, height = 2001)
        assertEquals(listOf(ScreenLine("对方:明天几点?", 250, 225), ScreenLine("我:十点", 799, 325)), lines)
        assertEquals(false, ocr)
    }

    @Test fun emptyStructureTakesRecognisedText() {
        val ocr = listOf(VisibleTextLine("Pay now", listOf(100, 500, 300, 520)))
        val (lines, fromOcr) = AssistScreenText.lines(emptyList(), 1080, 2400, ocr)
        assertEquals(listOf(ScreenLine("Pay now", 200, 510)), lines)
        assertTrue(fromOcr)
    }
}
