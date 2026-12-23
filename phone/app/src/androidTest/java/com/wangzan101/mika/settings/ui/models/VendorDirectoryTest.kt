package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VendorDirectoryTest {
    @get:Rule val compose = createComposeRule()

    private fun show(filter: VendorFilter, picked: MutableList<String>) {
        compose.setContent {
            MikaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    VendorDirectoryContent(
                        AddedVendors(emptyList(), null, null), filter,
                        VendorDirectoryActions(pick = { picked += it.id }, signIn = { picked += "signin" },
                            local = { picked += "local" }, custom = { picked += "custom" }),
                    )
                }
            }
        }
    }

    /** 按「出图」筛:只列表里写了能出图的服务商,只能聊天的不出现。 */
    @Test fun imageFilterListsOnlyVendorsThatMakeImages() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Image, picked)
        Vendors.all.forEach { v ->
            val node = compose.onNodeWithTag("vendor-${v.id}")
            if (v.can(Ability.Image)) node.performScrollTo() else node.assertDoesNotExist()
        }
        compose.onNodeWithTag("vendor-openai").performScrollTo().performClick()
        assertEquals(listOf("openai"), picked)
    }

    @Test fun otherWaysSitAboveTheVendors() {
        val picked = mutableListOf<String>()
        show(VendorFilter.All, picked)
        compose.onNodeWithTag("vendor-signin").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-local").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-custom").performScrollTo().performClick()
        assertEquals(listOf("signin", "local", "custom"), picked)
    }

    /** 「其他接法」在服务商列表上面，一进来不用滑就能点到。 */
    @Test fun otherWaysAreAboveTheFirstVendor() {
        show(VendorFilter.All, mutableListOf())
        val way = compose.onNodeWithTag("vendor-custom").fetchSemanticsNode().boundsInRoot.top
        val first = compose.onNodeWithTag("vendor-deepseek").fetchSemanticsNode().boundsInRoot.top
        assertTrue(way < first)
    }

    /** 筛「出图」只留自定义接口（OpenAI 兼容的中转也能出图）。 */
    @Test fun imageFilterKeepsOnlyCustom() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Image, picked)
        compose.onNodeWithTag("vendor-signin").assertDoesNotExist()
        compose.onNodeWithTag("vendor-local").assertDoesNotExist()
        compose.onNodeWithTag("vendor-custom").performClick()
        assertEquals(listOf("custom"), picked)
    }

    /** 按「搜索」筛:只列搜索服务,账号登录这些「其他接法」不出现。 */
    @Test fun searchFilterHidesOtherWays() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Search, picked)
        compose.onNodeWithTag("vendor-signin").assertDoesNotExist()
        compose.onNodeWithTag("vendor-kimi").assertDoesNotExist()
        compose.onNodeWithTag("vendor-exa").performScrollTo().performClick()
        assertEquals(listOf("exa"), picked)
    }
}
