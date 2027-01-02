package com.wangzan101.mika.memory.ui

import com.wangzan101.mika.ChineseUi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.learn.memory.MemoryItem
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemoryPersistence
import com.wangzan101.mika.core.learn.memory.MemorySource
import com.wangzan101.mika.core.learn.memory.MemoryStatus
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.skills.PersonalSkillFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.mika.settings.ui.models.use

@RunWith(AndroidJUnit4::class)
class MemoryScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val store = MemoryStore(object : MemoryPersistence {
        override fun load() = emptyList<MemoryItem>()
        override fun save(items: List<MemoryItem>) {}
    }, System::currentTimeMillis, { java.util.UUID.randomUUID().toString() })

    private fun vm(skills: PersonalSkillFiles? = null): MemoryViewModel {
        return MemoryViewModel(store, skills, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    /** 记忆页。 */
    private fun show() {
        val vm = vm()
        compose.setContent {
            MemoryScreen(vm, onBack = {})
        }
    }

    /** 技能页。 */
    private fun showSkills(skills: PersonalSkillFiles? = null, onTeach: (() -> Unit)? = null) {
        val vm = vm(skills)
        compose.setContent {
            SkillsScreen(vm, onBack = {}, onTeach = onTeach)
        }
    }

    @Test fun addEditDeleteRoundTrip() {
        show()
        compose.onNodeWithText("手写一条").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("用户住在张江")
        compose.onNodeWithTag("memory-save").performClick()
        // 点一行升起操作面板,选「改一改」
        compose.onNodeWithText("用户住在张江").performClick()
        compose.onNodeWithText("改一改").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("用户住在张江高科")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        assertEquals("用户住在张江高科", store.items.value.single().content)
        compose.onNodeWithText("用户住在张江高科").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.waitForIdle()
        assertTrue(store.items.value.isEmpty())
    }

    /** 存不进去时框还开着、打的字还在、原因写在框里;改对了才存进去并关掉。 */
    @Test fun invalidSaveKeepsDialogOpenWithText() {
        show()
        compose.onNodeWithText("手写一条").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("字".repeat(205))
        // 还没点保存,超长就已经在输入框下面报字数
        compose.onNodeWithTag("memory-length").assertTextContains("205 / 200", substring = true)
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        // 页面上不另弹提示:原因只在框里出现一次
        compose.onNodeWithTag("memory-problem").assertExists()
        compose.onNodeWithTag("memory-content").assertTextContains("字".repeat(205))
        assertTrue(store.items.value.isEmpty())
        // 删到 200 字以内再存:存进去、框关掉
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("用户住在张江")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("用户住在张江", store.items.value.single().content)
    }

    /** 空白存不进去:框还开着、字不丢、原内容不动;用户自己手写的照存,不按敏感词拦。 */
    @Test fun blankSaveKeepsDialogOpenAndOwnTextSavesAsWritten() {
        store.add(MemoryKind.fact, "用户住在张江", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("用户住在张江").performClick()
        compose.onNodeWithText("改一改").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("   ")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-problem").assertTextContains("一条记忆要写 1 到 200 个字")
        compose.onNodeWithTag("memory-content").assertTextContains("   ")
        assertEquals("用户住在张江", store.items.value.single().content)
        // 用户自己写的就是他要记的:带密码字样也照存,框关掉
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("我的支付密码是123456")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("我的支付密码是123456", store.items.value.single().content)
    }

    /** 做法是用户亲口要求的:直接记下,列在记忆页「做法」里,不等批准。 */
    @Test fun procedureListedOnMemoryPageWithoutApproval() {
        store.add(MemoryKind.procedure, "点外卖先比价", emptyList(), MemorySource("user_said", "以后点外卖先比价", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("做法").performScrollTo().assertExists()
        compose.onNodeWithText("点外卖先比价").assertExists()
        compose.onAllNodesWithText("好").assertCountEquals(0)
    }

    /** 技能页只有我的技能和导入;做法、App 知识、操作路线、等你确认都不在这里。 */
    @Test fun skillsPageOnlyListsSkillsAndImport() {
        store.add(MemoryKind.procedure, "点外卖先比价", emptyList(), MemorySource("user_said", "以后点外卖先比价", atMs = 1)).getOrThrow()
        showSkills()
        compose.onNodeWithText("我的技能").assertExists()
        compose.onNodeWithTag("skills-import").assertExists()
        listOf("点外卖先比价", "做法", "App 知识", "记住的操作路线", "技能市场", "开关").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    /** 「教 Mika」和「导入技能」都在我的技能卡里,点了打开教学页。 */
    @Test fun skillsPageOffersTeach() {
        var taught = 0
        showSkills(onTeach = { taught++ })
        compose.onNodeWithTag("skills-teach").performScrollTo().performClick()
        compose.onNodeWithTag("skills-import").assertExists()
        org.junit.Assert.assertEquals(1, taught)
    }

    /** 记忆页只有三类记忆和手写一条:没有开关、全部清除、办过的任务、通知入口、网站登录;手写一条不填检索词。 */
    @Test fun memoryPageHasOnlyMemoriesAndAdd() {
        show()
        listOf("使用记忆", "自动记住我说过的事", "让 Galaxy 自己归纳着记", "记住办过的任务", "清除记忆", "办过的任务", "从通知里认识的", "网站登录").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
        compose.onNodeWithText("手写一条").performClick()
        compose.onNodeWithTag("memory-content").assertExists()
        compose.onNodeWithTag("memory-keywords").assertDoesNotExist()
    }
}
