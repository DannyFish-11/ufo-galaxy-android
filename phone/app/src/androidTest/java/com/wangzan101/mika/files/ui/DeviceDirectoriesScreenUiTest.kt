package com.wangzan101.mika.files.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.core.cap.sandbox.FolderFiles
import com.wangzan101.mika.settings.DeviceDirectoryStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceDirectoriesScreenUiTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    @Test
    fun downloadSwitchAndDescriptionSaveClearPersistAcrossStoreInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("device-directories-ui-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val store = DeviceDirectoryStore(prefs)
            compose.setContent { DeviceDirectoriesScreen(store, PhoneServices.of(context).hub, onBack = {}) }
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("添加文件夹") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            val downloadLabel = "读取下载目录里的文件"
            assertFalse(DeviceDirectoryStore(prefs).download().enabled)
            compose.onNodeWithContentDescription(downloadLabel).performClick()
            compose.waitUntil(10_000) { DeviceDirectoryStore(prefs).download().enabled && compose.onAllNodesWithText("文件夹简介").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithText("文件夹简介").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction()).performTextReplacement("保存的文档")
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(10_000) { DeviceDirectoryStore(prefs).description(FolderFiles.DOWNLOAD) == "保存的文档" }
            compose.waitForIdle()

            compose.onNodeWithText("文件夹简介").performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction()).performTextReplacement("")
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(10_000) { DeviceDirectoryStore(prefs).description(FolderFiles.DOWNLOAD).isEmpty() }
            compose.waitForIdle()

            compose.onNodeWithContentDescription(downloadLabel).performClick()
            compose.waitUntil(10_000) { !DeviceDirectoryStore(prefs).download().enabled }
            assertTrue(DeviceDirectoryStore(prefs).download().revision > 0)
            assertFalse(DeviceDirectoryStore(prefs).download().enabled)
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
