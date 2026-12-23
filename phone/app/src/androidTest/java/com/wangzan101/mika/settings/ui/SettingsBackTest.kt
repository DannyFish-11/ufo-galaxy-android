package com.wangzan101.mika.settings.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.SystemStatus
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** 设置子页的返回:回到进入时的那一层,而不是直接跳回设置首页。 */
@RunWith(AndroidJUnit4::class)
class SettingsBackTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val tmp = TemporaryFolder()

    private val status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    /** [openPage] 是从别处直接打开的子页,比如侧栏的「常用任务」打开 [SettingsPage.Recommendations]。 */
    private fun settings(openPage: SettingsPage? = null) {
        val store = ProviderStore(tmp.root, TrivialCipher())
        compose.setContent {
            SettingsScreen(store, status, androidRelease = "14", onFix = {}, onBack = {}, onOpenModels = {}, openPage = openPage)
        }
    }

    /** 点一行:同名的组标题没有点击动作,跳过它。 */
    private fun open(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun pluginBackReturnsToAdvanced() {
        settings()
        open("高级")
        open("插件")
        compose.onNodeWithText("安装插件").assertIsDisplayed()

        Espresso.pressBack()
        compose.onNodeWithText("安装插件").assertDoesNotExist()
        compose.onNodeWithText("高级").assertIsDisplayed()
    }

    @Test
    fun screenOffSettingsLiveInPhoneOpsOnly() {
        // 熄屏和锁屏时(自动解锁、电池、精确闹钟)在手机操作里
        settings(openPage = SettingsPage.PhoneOps)
        compose.onNodeWithText("熄屏和锁屏时").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("亮屏和解锁").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("电池用量").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("精确闹钟").performScrollTo().assertIsDisplayed()
    }


    private class TrivialCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }
}
