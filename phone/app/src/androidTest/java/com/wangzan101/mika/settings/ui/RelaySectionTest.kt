package com.wangzan101.mika.settings.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.remote.RelayState
import com.wangzan101.mika.settings.RelayConfig
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RelaySectionTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val config = mutableStateOf(RelayConfig())
    private val state = mutableStateOf(RelayState.Off)
    private val failure = mutableStateOf<RelayFailure?>(null)
    private val changes = mutableListOf<Boolean>()
    private var paired: Pair<String, String>? = null
    private var unpaired = 0
    private var copied = 0

    private fun page() {
        compose.setContent { MikaTheme {
            PageScaffold("远程", {}) {
                RelayControls(config.value, state.value, false, failure.value,
                    { url, code -> paired = url to code }, changes::add, { unpaired++ }, { copied++ }, { copied++ })
            }
        } }
    }

    @Test fun pairingRequiresHttpsAndClearsCodeWithoutEnablingAccess() {
        page()
        compose.onNodeWithTag("relay-pair").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("relay-code").performTextInput("example-pairing-code")
        compose.onNodeWithTag("relay-pair").assertIsNotEnabled()
        compose.onNodeWithTag("relay-gateway").performTextInput("https://relay.example")
        compose.onNodeWithTag("relay-pair").performScrollTo().performClick()
        assertEquals("https://relay.example" to "example-pairing-code", paired)
        assertTrue(changes.isEmpty())
        compose.onNodeWithTag("relay-code").assertTextEquals("")
    }

    @Test fun pairedSettingsKeepTokensHiddenAndRequireExplicitEnableAndUnpair() {
        config.value = RelayConfig(gateway = "https://relay.example/")
        page()
        compose.onNodeWithText("已配对，远程访问未开启").assertIsDisplayed()
        compose.onNodeWithTag("relay-code").assertDoesNotExist()
        compose.onNodeWithTag("relay-enabled").performClick()
        assertEquals(listOf(true), changes)
        compose.onNodeWithTag("relay-device-access").assertDoesNotExist()
        compose.onNodeWithText("复制 MCP 地址").performScrollTo().performClick()
        assertEquals(1, copied)
        compose.onNodeWithText("解除网关配对").performScrollTo().performClick()
        assertEquals(0, unpaired)
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, unpaired)
    }

    @Test fun onlineAndRevokedStateAreShownAsObserved() {
        config.value = RelayConfig(true, "https://relay.example/")
        state.value = RelayState.Online
        page()
        compose.onNodeWithText("网关已连接，等待 CLI / MCP 请求").assertIsDisplayed()
        compose.runOnIdle { state.value = RelayState.Unauthorized }
        compose.onNodeWithText("配对已失效或被撤销，请重新配对网关").assertIsDisplayed()
        compose.runOnIdle { state.value = RelayState.Incompatible }
        compose.onNodeWithText("请将 Galaxy 与网关更新到匹配的版本").assertIsDisplayed()
    }

    @Test fun rejectedPairingCodeAndOtherFailuresAreToldApart() {
        page()
        compose.runOnIdle { failure.value = RelayFailure.PairingRejected }
        compose.onNodeWithText("网关拒绝了该配对码：可能填错、已过期或已被使用。请在网关重新生成配对码后再试。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("未能完成，请检查网关地址、网络和配对码。解除配对失败时，远程访问已关闭；请重试或在网关撤销这台手机。").assertDoesNotExist()
        compose.runOnIdle { failure.value = RelayFailure.Generic }
        compose.onNodeWithText("未能完成，请检查网关地址、网络和配对码。解除配对失败时，远程访问已关闭；请重试或在网关撤销这台手机。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("网关拒绝了该配对码：可能填错、已过期或已被使用。请在网关重新生成配对码后再试。").assertDoesNotExist()
    }

    /** 网关限流:只提示等一分钟,不说配对码被拒,也不让人去查地址、网络和配对码。 */
    @Test fun rateLimitedPairingAsksToWaitInstead() {
        page()
        compose.runOnIdle { failure.value = RelayFailure.PairingRateLimited }
        compose.onNodeWithText("网关收到的配对请求太多，拒绝了这一次。请等一分钟后再试。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("网关拒绝了该配对码：可能填错、已过期或已被使用。请在网关重新生成配对码后再试。").assertDoesNotExist()
        compose.onNodeWithText("未能完成，请检查网关地址、网络和配对码。解除配对失败时，远程访问已关闭；请重试或在网关撤销这台手机。").assertDoesNotExist()
    }

    /** 远程正用 Tailscale 时,自建网关页只有说明和「改用」;Tailscale 开着时不能改,说先退出。 */
    @Test fun gatewayPageAsksToSignOutOfTailscaleBeforeSwitching() {
        val on = mutableStateOf(true)
        var switched = 0
        compose.setContent { MikaTheme { PageScaffold("自建网关", {}) { UseGateway(on.value) { switched++ } } } }
        compose.onNodeWithTag("remote-use-gateway").assertIsNotEnabled()
        compose.onNodeWithText("退出 Tailscale", substring = true).assertIsDisplayed()
        compose.runOnIdle { on.value = false }
        compose.onNodeWithTag("remote-use-gateway").performClick()
        assertEquals(1, switched)
    }
}
