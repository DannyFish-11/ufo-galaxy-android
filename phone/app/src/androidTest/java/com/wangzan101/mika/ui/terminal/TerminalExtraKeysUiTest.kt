package com.wangzan101.mika.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalExtraKeysUiTest {
    @get:Rule val compose = createComposeRule()

    private fun keys(
        modifiers: TerminalModifiers = TerminalModifiers(),
        moreExpanded: Boolean = false,
        onKey: (TerminalKey) -> Unit = {},
        onChar: (Char) -> Unit = {},
        onCombo: (TerminalCombo) -> Unit = {},
        onTapCtrl: () -> Unit = {},
        onLongPressCtrl: () -> Unit = {},
        onTapAlt: () -> Unit = {},
        onLongPressAlt: () -> Unit = {},
        onToggleMore: () -> Unit = {},
    ): @androidx.compose.runtime.Composable () -> Unit = {
        MikaTheme {
            ExtraKeys(
                modifiers = modifiers,
                moreExpanded = moreExpanded,
                onKey = onKey,
                onChar = onChar,
                onCombo = onCombo,
                onTapCtrl = onTapCtrl,
                onLongPressCtrl = onLongPressCtrl,
                onTapAlt = onTapAlt,
                onLongPressAlt = onLongPressAlt,
                onToggleMore = onToggleMore,
            )
        }
    }

    @Test fun modifierKeyExposesTapAndLongPressSemantics() {
        var taps = 0
        var holds = 0
        var modifiers by mutableStateOf(TerminalModifiers())
        compose.setContent {
            keys(
                modifiers = modifiers,
                onTapCtrl = { taps++; modifiers = modifiers.tapCtrl() },
                onLongPressCtrl = { holds++; modifiers = modifiers.longPressCtrl() },
            )()
        }

        val ctrl = compose.onNodeWithTag("terminal-key-ctrl")
        ctrl.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        ctrl.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        ctrl.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, taps)
        ctrl.performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(1, holds)
        ctrl.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        ctrl.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
    }

    @Test fun repeatableKeyExposesClickAndLongPressActions() {
        var triggers = 0
        compose.setContent {
            keys(onKey = { if (it == TerminalKey.Up) triggers++ })()
        }

        val up = compose.onNodeWithTag("terminal-key-up")
        up.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
        up.performSemanticsAction(SemanticsActions.OnClick)
        up.performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(2, triggers)
    }

    @Test fun slidingOffRepeatableKeyStopsAutoRepeatWithoutTriggering() {
        var triggers = 0
        compose.setContent { keys(onKey = { if (it == TerminalKey.Up) triggers++ })() }

        compose.onNodeWithTag("terminal-key-up").performTouchInput {
            down(center)
            moveTo(Offset(-20f, -20f))
            up()
        }
        Thread.sleep(600)
        compose.waitForIdle()
        assertEquals(0, triggers)
    }

    @Test fun morePanelShowsSymbolsAndShortcutsAndSendsEvents() {
        val chars = mutableListOf<Char>()
        val combos = mutableListOf<TerminalCombo>()
        val keys = mutableListOf<TerminalKey>()
        var toggles = 0
        compose.setContent {
            keys(
                moreExpanded = true,
                onKey = { keys += it },
                onChar = { chars += it },
                onCombo = { combos += it },
                onToggleMore = { toggles++ },
            )()
        }

        compose.onNodeWithTag("terminal-more-panel").assertIsDisplayed()
        compose.onNodeWithTag("terminal-sym-tilde").performClick()
        compose.onNodeWithTag("terminal-combo-ctrl-c").performScrollTo().performClick()
        compose.onNodeWithTag("terminal-key-enter").performScrollTo().performClick()
        compose.onNodeWithTag("terminal-key-more").performClick()
        assertEquals(listOf('~'), chars)
        assertEquals(listOf(TerminalCombo.CtrlC), combos)
        assertEquals(listOf(TerminalKey.Enter), keys)
        assertEquals(1, toggles)
    }

    @Test fun narrowWidthLargeFontAndRtlKeepKeysClickable() {
        var last: TerminalKey? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                Box(Modifier.width(280.dp)) {
                    keys(moreExpanded = true, onKey = { last = it })()
                }
            }
        }

        compose.onNodeWithTag("terminal-key-left").assertIsDisplayed().performClick()
        assertEquals(TerminalKey.Left, last)
        compose.onNodeWithTag("terminal-key-right").assertIsDisplayed().performClick()
        assertEquals(TerminalKey.Right, last)
        compose.onNodeWithTag("terminal-key-more").assertIsDisplayed()
        compose.onNodeWithTag("terminal-sym-tilde").assertIsDisplayed()
        compose.onNodeWithTag("terminal-combo-ctrl-c").performScrollTo().assertIsDisplayed()
    }
}
