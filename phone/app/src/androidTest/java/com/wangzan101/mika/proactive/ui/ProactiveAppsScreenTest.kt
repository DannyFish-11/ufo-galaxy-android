package com.wangzan101.mika.proactive.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 读哪些 App:两组、点了原地切换、其他 App 没有全选、全部取消先问。 */
@RunWith(AndroidJUnit4::class)
class ProactiveAppsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val apps = listOf("a.wechat" to "微信", "a.sms" to "信息", "a.mail" to "邮箱", "a.qqmail" to "QQ邮箱", "a.map" to "地图")
    private val allowed = mutableStateOf(setOf("a.sms", "a.mail"))
    private val changes = mutableListOf<Pair<String, Boolean>>()

    private fun show() {
        compose.setContent {
            ProactiveAppsScreen(
                apps, allowed.value, auto = false, unreadable = false, unsaved = false,
                onReading = { pkg, on -> changes += pkg to on; allowed.value = if (on) allowed.value + pkg else allowed.value - pkg },
                onBack = {},
            )
        }
    }

    @Test fun togglingKeepsTheRowInItsGroup() {
        show()
        compose.onNodeWithText("在读 · 2").assertExists()
        compose.onNodeWithText("其他 App · 3").assertExists()
        compose.onNodeWithTag("proactive-app-a.sms").assertIsSelected().performClick()
        compose.onNodeWithTag("proactive-app-a.sms").assertIsNotSelected()
        // 取消了还在「在读」里,组的条数不变,点回来就好
        compose.onNodeWithText("在读 · 2").assertExists()
        compose.onNodeWithTag("proactive-app-a.sms").performClick().assertIsSelected()
        assertEquals(listOf("a.sms" to false, "a.sms" to true), changes)
    }

    @Test fun othersHaveNoSelectAll() {
        show()
        compose.onNodeWithText("其他 App · 3").assertExists()
        compose.onNodeWithTag("proactive-apps-others-action").assertDoesNotExist()
        compose.onNodeWithText("全选").assertDoesNotExist()
    }

    @Test fun deselectAllAsksFirst() {
        show()
        compose.onNodeWithTag("proactive-apps-reading-action").performClick()
        compose.onNodeWithText("不再读这 2 个 App？").assertExists()
        assertEquals(emptyList<Pair<String, Boolean>>(), changes)
        compose.onNodeWithTag("proactive-apps-none-confirm").performClick()
        assertEquals(setOf("a.sms" to false, "a.mail" to false), changes.toSet())
    }
}
