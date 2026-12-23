package com.wangzan101.mika.wechat.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.cap.wechat.WechatAccount
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.wechat.WechatRuntime
import com.wangzan101.mika.wechat.WechatStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import com.wangzan101.mika.ui.clickInDialog

class WechatSettingsTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "wechat-settings-ui-${UUID.randomUUID()}")
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(data: ByteArray): ByteArray = data
    }
    private val store = WechatStore(dir, cipher)
    private val account = WechatAccount("test-token", "https://example.test", "bot", "owner")
    private var runtime: WechatRuntime? = null

    @After fun cleanup() {
        runtime?.stop()
        dir.deleteRecursively()
    }

    private fun page() {
        val value = WechatRuntime(context, store).also { runtime = it }
        compose.setContent { MikaTheme(dark = false, reduceMotion = true) {
            WechatSettingsScreen(value, {})
        } }
    }

    @Test fun pageHasNoPerChannelUnlockSwitch() {
        store.saveAccount(account)
        page()
        // 锁屏解锁只在「手机操作」统一管，微信页不再单独开关
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("wechat-allow-unlock").assertDoesNotExist()
    }

    @Test fun capabilitiesAndPrivacyNoteStayBehindDetails() {
        store.saveAccount(account)
        page()
        val footer = com.wangzan101.mika.i18n.tr(com.wangzan101.mika.R.string.wechat_footer)
        compose.onNodeWithText(footer, substring = true).assertDoesNotExist()
        compose.onNodeWithText("详情").performScrollTo().performClick()
        compose.onNodeWithText(footer, substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun unbindingRemovesTheConnectionControls() {
        store.saveAccount(account)
        page()
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("解除绑定").performScrollTo().performClick()
        compose.clickInDialog("解除绑定")
        compose.waitUntil(5_000) { store.account() == null }
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).assertDoesNotExist()
        assertNull(WechatStore(dir, cipher).account())
    }

    @Test fun failedSaveShowsAnErrorAndKeepsTheSavedState() {
        store.saveAccount(account)
        val before = store.enabled()
        page()
        // 模拟状态文件写入失败，核对页面没有显示尚未保存的开关状态。
        assertTrue(File(dir, "state.json.tmp").mkdir())
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("设置未能保存，请重试。").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("设置未能保存，请重试。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().assertIsEnabled()
        assertEquals(before, store.enabled())
        assertEquals(before, WechatStore(dir, cipher).enabled())
    }
}
