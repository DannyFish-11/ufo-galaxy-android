package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAccessScreenLogicTest {
    @Test
    fun sectionsPutBlockedFirstAndSearchMatchesNameAndPackage() {
        val apps = listOf(
            "com.example.chat" to "Chat",
            "com.example.bank" to "My Bank",
            "com.example.notes" to "QuickNotes",
        )
        val all = appAccessSections(apps, setOf("com.example.bank"), "   ")
        assertEquals(listOf("com.example.bank"), all.blocked.map { it.first })
        assertEquals(listOf("com.example.chat", "com.example.notes"), all.allowed.map { it.first })
        assertTrue(appAccessSections(apps, emptySet(), "").blocked.isEmpty())
        assertEquals(listOf("com.example.bank"), appAccessSections(apps, setOf("com.example.bank"), "  .BANK ").blocked.map { it.first })
        assertEquals(listOf("com.example.notes"), appAccessSections(apps, emptySet(), "quicknotes").allowed.map { it.first })
        assertTrue(appAccessSections(apps, emptySet(), "nonexistent").isEmpty)
    }

    @Test
    fun resolveAppAccessListModeHandlesLoadingEmptyAndContentStates() {
        assertEquals(
            AppAccessListMode.Loading,
            resolveAppAccessListMode(loaded = false, hasApps = false, hasVisible = false, query = "", hasFailure = false),
        )
        assertEquals(
            AppAccessListMode.Content,
            resolveAppAccessListMode(loaded = true, hasApps = true, hasVisible = true, query = "", hasFailure = false),
        )
        assertEquals(
            AppAccessListMode.EmptySearch,
            resolveAppAccessListMode(loaded = true, hasApps = true, hasVisible = false, query = "bank", hasFailure = false),
        )
        assertEquals(
            AppAccessListMode.EmptyApps,
            resolveAppAccessListMode(loaded = true, hasApps = false, hasVisible = false, query = "   ", hasFailure = false),
        )
        assertNull(
            resolveAppAccessListMode(loaded = true, hasApps = false, hasVisible = false, query = "", hasFailure = true),
        )
    }

    @Test
    fun formatFailureMessageIncludesDetailOnlyWhenNonBlank() {
        assertEquals("Couldn’t save", formatFailureMessage("Couldn’t save", null))
        assertEquals("Couldn’t save", formatFailureMessage("Couldn’t save", ""))
        assertEquals("Couldn’t save", formatFailureMessage("Couldn’t save", "   "))
        assertEquals("Couldn’t save — disk full", formatFailureMessage("Couldn’t save", "disk full"))
    }
}
