package com.wangzan101.mika.backup.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.backup.BackupEntryInfo
import com.wangzan101.mika.backup.BackupManifest
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 备份恢复完成后的弹窗:只有「关闭 Mika」一个出口。
 * 返回键不该把它关掉——进程里还是导入前的服务商、对话和项目,放用户回到界面,
 * 之后写的东西就落在刚恢复回来的文件上。
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoredDialogTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val manifest = BackupManifest(
        appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0,
        entries = List(3) { BackupEntryInfo("files/f$it.json", encrypted = false) },
    )

    private fun dialog(onCloseApp: () -> Unit = {}) {
        compose.setContent { MikaTheme { BackupRestoredDialog(manifest, onCloseApp) } }
        compose.onNodeWithText("备份已恢复").assertIsDisplayed()
        compose.onNodeWithText("已恢复 3 个文件。").assertIsDisplayed()
    }

    @Test
    fun backPressLeavesTheDialogInPlace() {
        dialog()
        Espresso.pressBack()
        compose.onNodeWithText("备份已恢复").assertIsDisplayed()
    }

    @Test
    fun thereIsNoCancelButton() {
        dialog()
        compose.onNodeWithText("取消").assertDoesNotExist()
    }

    @Test
    fun closeMikaIsTheActionAndStillWorksAfterABackPress() {
        var closed = 0
        dialog(onCloseApp = { closed++ })
        Espresso.pressBack()
        compose.onNodeWithText("关闭 Galaxy").performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }
}
