package com.wangzan101.mika.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.settings.EnvVarStore
import com.wangzan101.mika.settings.ui.ENV_VAR_MASK
import com.wangzan101.mika.settings.ui.EnvVarSettingsScreen
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EnvVarSettingsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun emptyStateShowsGuidanceAndAddsMaskedVariable() {
        val store = EnvVarStore(temp.root)
        compose.setContent { MikaTheme { EnvVarSettingsScreen(store, onBack = {}) } }

        compose.onNodeWithTag("env-vars-empty").assertIsDisplayed()
        compose.onNodeWithText("还没有环境变量").assertIsDisplayed()

        compose.onNodeWithTag("env-vars-add").performClick()
        compose.onNodeWithTag("env-var-dialog-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("env-var-dialog-name").performTextInput("API_KEY")
        compose.onNodeWithTag("env-var-dialog-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("env-var-dialog-value").performTextInput("sk-secret-123")
        compose.onNodeWithTag("env-var-dialog-confirm").assertIsEnabled().performClick()

        compose.onNodeWithTag("env-vars-empty").assertDoesNotExist()
        compose.onNodeWithTag("env-var-row-API_KEY").assertIsDisplayed()
        compose.onNodeWithTag("env-var-value-API_KEY", useUnmergedTree = true).assertTextEquals(ENV_VAR_MASK)
        compose.onNodeWithText("sk-secret-123").assertDoesNotExist()
        assertEquals("sk-secret-123", store.all()["API_KEY"])
    }

    @Test
    fun revealButtonTogglesValueVisibility() {
        val store = EnvVarStore(temp.root)
        store.set("API_KEY", "sk-secret-123")
        compose.setContent { MikaTheme { EnvVarSettingsScreen(store, onBack = {}) } }

        compose.onNodeWithTag("env-var-value-API_KEY", useUnmergedTree = true).assertTextEquals(ENV_VAR_MASK)
        compose.onNodeWithText("sk-secret-123").assertDoesNotExist()

        compose.onNodeWithTag("env-var-reveal-API_KEY").performClick()
        compose.onNodeWithTag("env-var-value-API_KEY", useUnmergedTree = true).assertTextEquals("sk-secret-123")

        compose.onNodeWithTag("env-var-reveal-API_KEY").performClick()
        compose.onNodeWithTag("env-var-value-API_KEY", useUnmergedTree = true).assertTextEquals(ENV_VAR_MASK)
        compose.onNodeWithText("sk-secret-123").assertDoesNotExist()
    }

    @Test
    fun editFlowUpdatesAndRenamesVariable() {
        val store = EnvVarStore(temp.root)
        store.set("OLD_KEY", "secret-1")
        compose.setContent { MikaTheme { EnvVarSettingsScreen(store, onBack = {}) } }

        compose.onNodeWithTag("env-var-edit-OLD_KEY").performClick()
        compose.onNodeWithTag("env-var-dialog-name").assert(hasText("OLD_KEY"))
        compose.onNodeWithTag("env-var-dialog-value").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))

        compose.onNode(
            hasContentDescription("显示") and hasAnyAncestor(hasTestTag("env-var-dialog-value")),
            useUnmergedTree = true,
        ).performClick()
        compose.onNodeWithTag("env-var-dialog-value").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Password))
        compose.onNodeWithTag("env-var-dialog-value").assert(hasText("secret-1"))

        compose.onNodeWithTag("env-var-dialog-name").performTextReplacement("NEW_KEY")
        compose.onNodeWithTag("env-var-dialog-value").performTextReplacement("secret-2")
        compose.onNodeWithTag("env-var-dialog-confirm").performClick()

        assertEquals(mapOf("NEW_KEY" to "secret-2"), store.all())
        compose.onNodeWithTag("env-var-row-OLD_KEY").assertDoesNotExist()
        compose.onNodeWithTag("env-var-row-NEW_KEY").assertIsDisplayed()
        compose.onNodeWithTag("env-var-value-NEW_KEY", useUnmergedTree = true).assertTextEquals(ENV_VAR_MASK)
        compose.onNodeWithText("secret-2").assertDoesNotExist()
    }

    @Test
    fun deleteRequiresConfirmationAndCancelPreservesVariable() {
        val store = EnvVarStore(temp.root)
        store.set("API_KEY", "sk-secret-123")
        compose.setContent { MikaTheme { EnvVarSettingsScreen(store, onBack = {}) } }

        compose.onNodeWithTag("env-var-delete-API_KEY").performClick()
        compose.onNodeWithText("删除这个变量？").assertIsDisplayed()
        compose.onNodeWithTag("env-var-delete-cancel").performClick()
        assertEquals(mapOf("API_KEY" to "sk-secret-123"), store.all())
        compose.onNodeWithTag("env-var-row-API_KEY").assertIsDisplayed()

        compose.onNodeWithTag("env-var-delete-API_KEY").performClick()
        compose.onNodeWithTag("env-var-delete-confirm").performClick()
        assertTrue(store.all().isEmpty())
        compose.onNodeWithTag("env-vars-empty").assertIsDisplayed()
    }
}
