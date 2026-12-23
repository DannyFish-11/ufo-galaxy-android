package com.wangzan101.mika.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class IdeaLibraryTest {
    @Test fun chineseUiUsesTheDomesticSetInItsScript() {
        assertEquals("zh" to "zh-Hans", IdeaLibrary.setFor(Locale.forLanguageTag("zh-Hans")))
        assertEquals("zh" to "zh-Hans", IdeaLibrary.setFor(Locale.forLanguageTag("zh-CN")))
        assertEquals("zh" to "zh-Hant", IdeaLibrary.setFor(Locale.forLanguageTag("zh-Hant")))
        assertEquals("zh" to "zh-Hant", IdeaLibrary.setFor(Locale.forLanguageTag("zh-TW")))
    }

    @Test fun uyghurUiUsesTheDomesticSetInItsScript() {
        assertEquals("zh" to "ug", IdeaLibrary.setFor(Locale.forLanguageTag("ug")))
        assertEquals("zh" to "ug", IdeaLibrary.setFor(Locale.forLanguageTag("ug-CN")))
        assertEquals("zh" to "ug-Latn", IdeaLibrary.setFor(Locale.forLanguageTag("ug-Latn")))
    }

    @Test fun otherLanguagesUseTheOverseasSetInTheirOwnLanguage() {
        assertEquals("intl" to "en", IdeaLibrary.setFor(Locale.forLanguageTag("en-US")))
        assertEquals("intl" to "ja", IdeaLibrary.setFor(Locale.JAPAN))
        assertEquals("intl" to "id", IdeaLibrary.setFor(Locale("in", "ID")))
    }
}
