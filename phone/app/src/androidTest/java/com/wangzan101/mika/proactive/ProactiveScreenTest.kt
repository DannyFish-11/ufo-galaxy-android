package com.wangzan101.mika.proactive

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 读取通知页只留开关和状态、读哪些 App、页尾一句;归纳出的东西、详细说明、用法、敏感类推断、上限、诊断都不在这页。 */
@RunWith(AndroidJUnit4::class)
class ProactiveScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    @Test fun pageKeepsOnlyDecisions() {
        compose.setContent { MikaTheme { ProactiveScreen(onBack = {}) } }
        compose.onNodeWithTag("proactive-switch").assertIsDisplayed()
        compose.onNodeWithTag("proactive-apps").assertIsDisplayed()
        compose.onNodeWithText("通知文字会发给你选的模型", substring = true).assertExists()
        compose.onAllNodesWithTag("proactive-details").assertCountEquals(0)
        for (gone in listOf("Galaxy 知道了什么", "详细说明", "用法", "任务里可以问通知", "自动把今天的消息带进任务", "敏感类推断", "主动能力每日 Token 上限", "诊断", "由 Galaxy 助手授权")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
    }
}
