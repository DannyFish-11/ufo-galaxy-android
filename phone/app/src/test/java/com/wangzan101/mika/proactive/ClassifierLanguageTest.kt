package com.wangzan101.mika.proactive

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ClassifierLanguageTest {
    @Test
    fun mapsChineseScriptsAndOtherLocales() {
        assertEquals("Simplified Chinese", classifierLanguage(Locale.SIMPLIFIED_CHINESE))
        assertEquals("Traditional Chinese", classifierLanguage(Locale.TRADITIONAL_CHINESE))
        assertEquals("English", classifierLanguage(Locale.ENGLISH))
    }

    @Test
    fun usesRegionOnlyForChineseWithoutScript() {
        assertEquals("English", classifierLanguage(Locale.forLanguageTag("en-HK")))
        assertEquals("Simplified Chinese", classifierLanguage(Locale.forLanguageTag("zh-Hans-HK")))
    }
}
