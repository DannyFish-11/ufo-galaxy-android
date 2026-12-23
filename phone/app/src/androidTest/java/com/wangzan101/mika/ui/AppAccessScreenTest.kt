package com.wangzan101.mika.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.settings.AppAccessStore
import com.wangzan101.mika.settings.ui.AppAccessScreen
import com.wangzan101.mika.ui.theme.MikaTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppAccessScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun tempStore(corrupt: Boolean = false): AppAccessStore {
        val file = File(temp.root, "access.json")
        if (corrupt) file.writeText("{bad")
        return AppAccessStore(file)
    }

    /** 只有说明、搜索和列表:刷新、推荐禁用、全部允许都没有了。 */
    @Test fun pageHasOnlySearchAndList() {
        compose.setContent { MikaTheme { AppAccessScreen(onBack = {}, store = tempStore()) } }
        compose.onNodeWithText("应用访问").assertIsDisplayed()
        compose.onNodeWithTag("appaccess-search").assertIsDisplayed()
        for (gone in listOf("刷新应用列表", "推荐禁用", "全部允许")) compose.onAllNodesWithText(gone).assertCountEquals(0)
    }

    @Test fun searchZeroMatchesShowsEmptyStateAndClears() {
        val store = tempStore()
        compose.setContent { MikaTheme { AppAccessScreen(onBack = {}, store = store) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("appaccess-loading").fetchSemanticsNodes().isEmpty() }

        compose.onNodeWithTag("appaccess-search").performScrollTo().performTextInput("__no_match_xyz__")
        compose.onNodeWithTag("appaccess-empty-search").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("没有匹配的应用").assertIsDisplayed()

        compose.onNodeWithTag("appaccess-empty-clear-search").performScrollTo().performClick()
        compose.onNodeWithTag("appaccess-empty-search").assertDoesNotExist()
    }

    @Test fun unavailableStoreResetsImmediately() {
        val store = tempStore(corrupt = true)
        assertFalse(store.current().available)
        compose.setContent { MikaTheme { AppAccessScreen(onBack = {}, store = store) } }

        compose.onNodeWithTag("appaccess-unavailable").assertIsDisplayed()
        compose.onNodeWithTag("appaccess-reset").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(store.current().available)
    }

    /** 禁用的 App 排到最上面「已禁用」一组;点整行切换,开回来后那一组消失。 */
    @Test fun blockedAppsSitOnTopAndRowTogglesBack() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MikaApp
        val (pkg, _) = launchableApps(app.packageManager, app.packageName).firstOrNull() ?: return
        val store = tempStore()
        store.setBlocked(pkg, true)
        compose.setContent { MikaTheme { AppAccessScreen(onBack = {}, store = store) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("appaccess-loading").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("已禁用 · 1").assertIsDisplayed()
        compose.onNodeWithTag("appaccess-row-$pkg").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(pkg in store.current().blocked)
        compose.onAllNodesWithText("已禁用 · 1").assertCountEquals(0)
    }
}
