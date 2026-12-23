package com.wangzan101.mika.core.cap.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabChangesTest {
    private fun t(id: String, current: Boolean = false, url: String = "https://a.example.com/$id") = TabInfo(id, url, id, current)

    @Test fun nothingChangedSaysNothing() {
        assertNull(TabChanges.describe(listOf(t("t1", true)), listOf(t("t1", true)), "t1") { null })
    }

    @Test fun popupOpenedAndBecameCurrentNamesItAndTheTabLeftBehind() {
        val hint = TabChanges.describe(listOf(t("t1", true)), listOf(t("t1"), t("t2", true, "https://pay.example.org/x")), "t1") { null }!!
        assertTrue(hint, hint.contains("new tab t2 (https://pay.example.org/x) and it is now the current tab"))
        assertTrue(hint, hint.contains("stays open as tab t1"))
    }

    @Test fun closedTabsCarryTheirReason() {
        val before = listOf(t("t1"), t("t2"), t("t3", true))
        val after = listOf(t("t2", true), t("t4"))
        val reasons = mapOf("t1" to "limit", "t3" to "page_closed")
        val hint = TabChanges.describe(before, after, "t3") { reasons[it] }!!
        assertTrue(hint, hint.contains("Tab t1 was closed to stay within the tab limit."))
        assertTrue(hint, hint.contains("Tab t3 (the page you acted on) was closed by the page itself."))
        assertTrue(hint, hint.contains("The current tab is now t2."))
        assertTrue(hint, hint.contains("new tab t4 ("))
    }

    @Test fun blankAddressIsLeftOut() {
        val hint = TabChanges.describe(listOf(t("t1", true)), listOf(t("t1"), t("t2", true, "about:blank")), "t1") { null }!!
        assertEquals("This opened a new tab t2 and it is now the current tab: the web_ tools act on it. " +
            "The page you acted on stays open as tab t1; switch back with web_tabs when you need it.", hint)
    }
}
