package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvVarSettingsLogicTest {
    @Test
    fun formatEnvVarDisplayValueMasksUnlessRevealed() {
        assertEquals("", formatEnvVarDisplayValue("", revealed = false))
        assertEquals("", formatEnvVarDisplayValue("", revealed = true))
        assertEquals(ENV_VAR_MASK, formatEnvVarDisplayValue("sk-secret", revealed = false))
        assertEquals("sk-secret", formatEnvVarDisplayValue("sk-secret", revealed = true))
    }

    @Test
    fun sortedEnvVarEntriesOrdersCaseInsensitivelyWithExactTieBreak() {
        val vars = mapOf(
            "zeta" to "1",
            "Alpha" to "2",
            "beta" to "3",
            "Beta" to "4",
        )
        assertEquals(
            listOf("Alpha", "Beta", "beta", "zeta"),
            sortedEnvVarEntries(vars).map { it.key },
        )
    }

    @Test
    fun validateEnvVarDraftEnforcesNameAndValueRulesAndDetectsOverwrite() {
        val existing = setOf("API_KEY", "OTHER_KEY")

        val blankName = validateEnvVarDraft("   ", "secret", existing)
        assertEquals("", blankName.trimmedName)
        assertFalse(blankName.invalidName)
        assertFalse(blankName.willOverwrite)
        assertFalse(blankName.canSave)

        val emptyValue = validateEnvVarDraft("  NEW_KEY ", "", existing)
        assertEquals("NEW_KEY", emptyValue.trimmedName)
        assertFalse(emptyValue.invalidName)
        assertFalse(emptyValue.willOverwrite)
        assertFalse(emptyValue.canSave)

        for (badName in listOf("BAD=NAME", "LINE\nBREAK", "CR\rKEY", "NUL\u0000KEY")) {
            val invalid = validateEnvVarDraft(badName, "secret", existing)
            assertTrue("Expected invalid for $badName", invalid.invalidName)
            assertFalse(invalid.willOverwrite)
            assertFalse(invalid.canSave)
        }

        val addOverwrite = validateEnvVarDraft(" API_KEY ", "secret", existing)
        assertEquals("API_KEY", addOverwrite.trimmedName)
        assertFalse(addOverwrite.invalidName)
        assertTrue(addOverwrite.willOverwrite)
        assertTrue(addOverwrite.canSave)

        val editSameKey = validateEnvVarDraft("API_KEY", "updated", existing, originalName = "API_KEY")
        assertFalse(editSameKey.invalidName)
        assertFalse(editSameKey.willOverwrite)
        assertTrue(editSameKey.canSave)

        val renameCollision = validateEnvVarDraft("OTHER_KEY", "updated", existing, originalName = "API_KEY")
        assertFalse(renameCollision.invalidName)
        assertTrue(renameCollision.willOverwrite)
        assertTrue(renameCollision.canSave)
    }
}
