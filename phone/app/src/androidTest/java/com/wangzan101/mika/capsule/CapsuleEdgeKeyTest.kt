package com.wangzan101.mika.capsule

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapsuleEdgeKeyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun leftKeyIsNarrowTapsAndOpensForScreenReaders() = check(DockSide.Left)
    @Test fun rightKeyIsNarrowTapsAndOpensForScreenReaders() = check(DockSide.Right)

    private fun check(side: DockSide) {
        var pressed = 0
        var opened = 0
        compose.setContent { MikaTheme { CapsuleEdgeKey(side, 0.4f, lit = true, onPull = { opened++ }) { pressed++ } } }
        val key = compose.onNodeWithTag("capsule-edge")
        val node = key.fetchSemanticsNode()
        assertTrue("the key must be narrower than it is tall: " + node.size, node.size.width < node.size.height)
        key.performClick()
        assertEquals(1 to 0, pressed to opened)
        // 读屏用不了「往里拉」,从操作菜单里打开对话
        compose.runOnIdle { node.config[SemanticsActions.CustomActions].single().action() }
        assertEquals(1 to 1, pressed to opened)
    }
}
