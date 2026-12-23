package com.wangzan101.mika.calls.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.calls.instructions.CallInstruction
import com.wangzan101.mika.calls.instructions.CallInstructionBackend
import com.wangzan101.mika.calls.instructions.CallInstructionStore
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CallInstructionsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = CallInstructionStore(object : CallInstructionBackend {
        var value: String? = null
        override fun read() = value
        override fun write(value: String): Boolean { this.value = value; return true }
    }, newId = { "rule-1" })

    private fun show() = compose.setContent { MikaTheme(dark = false) { CallInstructionsScreen(store) {} } }

    private fun waitForTag(tag: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun presetOpensEditorAndTwoHoursChipSavesExpiry() {
        show()
        compose.onNodeWithTag("call-instruction-preset-delivery").performScrollTo().performClick()
        compose.onNodeWithTag("call-instruction-expiry-forever").performScrollTo().assertIsSelected()
        val before = System.currentTimeMillis()
        compose.onNodeWithTag("call-instruction-expiry-two-hours").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("call-instruction-expiry-preview").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("call-instruction-save").performClick()
        waitForTag("call-instruction-card-rule-1")
        val expiry = store.items.value.single().expiresAtMs!!
        assertTrue(expiry - before in 2 * 60 * 60 * 1_000L..2 * 60 * 60 * 1_000L + 60_000L)
    }

    @Test
    fun editingKeepsCustomExpiry() {
        val custom = System.currentTimeMillis() + 90 * 60_000L
        store.save(CallInstruction("rule-c", "Courier", "Package delivery", "Leave at reception.", expiresAtMs = custom))
        show()
        waitForTag("call-instruction-card-rule-c")
        compose.onNodeWithTag("call-instruction-edit-rule-c").performScrollTo().performClick()
        listOf("forever", "today", "two-hours").forEach {
            compose.onNodeWithTag("call-instruction-expiry-$it").performScrollTo().assertIsNotSelected()
        }
        compose.onNodeWithTag("call-instruction-response-input").performScrollTo().performTextReplacement("Call on arrival.")
        compose.onNodeWithTag("call-instruction-save").performClick()
        compose.waitUntil(5_000) { store.items.value.single().response == "Call on arrival." }
        assertEquals(custom, store.items.value.single().expiresAtMs)
    }

    @Test
    fun deleteDialogNamesRuleAndRemovesIt() {
        store.save(CallInstruction("rule-d", "Vendor", "Sales call", "Decline politely."))
        show()
        waitForTag("call-instruction-card-rule-d")
        compose.onNodeWithTag("call-instruction-delete-rule-d").performScrollTo().performClick()
        compose.onNode(hasAnyAncestor(hasTestTag("call-instruction-delete-dialog")) and hasText("Vendor")).assertIsDisplayed()
        compose.onNodeWithTag("call-instruction-delete-confirm").performClick()
        compose.waitUntil(5_000) { store.items.value.isEmpty() }
        compose.onNodeWithTag("call-instruction-presets").performScrollTo().assertIsDisplayed()
    }
}
