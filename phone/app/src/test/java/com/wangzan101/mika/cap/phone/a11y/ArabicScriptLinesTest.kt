package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Test

class ArabicScriptLinesTest {
    private fun raw(text: String, confidence: Float = 90f) = ArabicScriptLines.Raw(text, 10, 10, 200, 40, confidence)

    @Test
    fun keepsUyghurLinesAndStripsStraySymbols() {
        val kept = ArabicScriptLines.keep(listOf(
            raw("¥$ نەق مەيدان ئۆيىگە كىرىپ"),
            raw("يېزىڭ ياكى بېسىپ تۇرۇپ سۆزلەڭ"),
        ))
        assertEquals(listOf("نەق مەيدان ئۆيىگە كىرىپ", "يېزىڭ ياكى بېسىپ تۇرۇپ سۆزلەڭ"), kept.map { it.text })
    }

    @Test
    fun dropsNoiseLowConfidenceAndNonArabicLines() {
        assertEquals(emptyList<ArabicScriptLines.Raw>(), ArabicScriptLines.keep(listOf(
            raw("5690"), raw("¥ ® ا"), raw("تا"), raw("Galaxy settings"), raw("سىزگە ياردەم", confidence = 20f),
        )))
    }

    @Test
    fun arabicLineReplacesGarbageFromOtherRecognizersButKeepsChinese() {
        val uyghur = VisibleTextLine("ئىنكاس يېزىپ", listOf(100, 100, 900, 140), 0.9f)
        val garbage = VisibleTextLine("lyl iS", listOf(120, 102, 600, 138))
        val chinese = VisibleTextLine("抖音", listOf(800, 100, 900, 140))
        val elsewhere = VisibleTextLine("Galaxy", listOf(400, 20, 600, 60))
        assertEquals(
            listOf(chinese, elsewhere, uyghur),
            ArabicScriptLines.merge(listOf(garbage, chinese, elsewhere), listOf(uyghur)),
        )
        assertEquals(listOf(garbage), ArabicScriptLines.merge(listOf(garbage), emptyList()))
    }
}
