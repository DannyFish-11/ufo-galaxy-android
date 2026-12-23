package com.wangzan101.mika.capsule

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.capsule.ui.CapsuleEntriesScreen
import com.wangzan101.mika.settings.FeatureFlags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 设置 › 悬浮胶囊 › 点开胶囊后的入口:四格按存下的顺序列出,点一行换一个、读屏「下移」改顺序、长按说话开关,改了当场存下。
 * 读写的是手机上真的开关:测前记下,测完放回。
 */
@RunWith(AndroidJUnit4::class)
class CapsuleEntriesScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val flags = FeatureFlags.get(InstrumentationRegistry.getInstrumentation().targetContext)
    private lateinit var slotsBefore: List<LaunchSlot>
    private var holdBefore = true

    private val mine = listOf(LaunchEntry.Type, LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Favorites).map { LaunchSlot(it) }

    @Before fun remember() {
        slotsBefore = flags.capsuleSlots()
        holdBefore = flags.capsuleHoldToTalk()
        flags.setCapsuleSlots(mine)
        flags.setCapsuleHoldToTalk(true)
    }

    @After fun restore() {
        flags.setCapsuleSlots(slotsBefore)
        flags.setCapsuleHoldToTalk(holdBefore)
    }

    private fun show() {
        compose.setContent { CapsuleEntriesScreen(onBack = {}) }
        compose.waitForIdle()
    }

    private fun rowText(index: Int): String =
        compose.onNodeWithTag("capsule-entry-$index").fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    @Test fun showsFixedFourInSavedOrder() {
        show()
        assertEquals(listOf("打字", "问这一屏", "说话", "常用任务"), (0..3).map(::rowText))
    }

    @Test fun deletedSavedTaskSaysWhatTheArcShowsInstead() {
        // 第三格换进来的常用任务已经删了:扇形里用第一个还不在四格里的默认入口(问这一屏)代替,这一行照实写
        flags.setCapsuleSlots(listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "gone-for-test"), LaunchSlot(LaunchEntry.Favorites)))
        show()
        assertEquals("已删除的常用任务", rowText(2))
        compose.onNodeWithText("扇形里暂时用「问这一屏」代替，点这里换一个").assertExists()
    }

    @Test fun swappingASlotSavesIt() {
        show()
        compose.onNodeWithTag("capsule-entry-0").performClick()
        // 已在四格里的不列:候选里没有「问这一屏」「说话」
        compose.onNodeWithText("新对话").assertExists()
        assertTrue(compose.onAllNodesWithText("问这一屏").fetchSemanticsNodes().size == 1)
        compose.onNodeWithText("新对话").performClick()
        compose.waitUntil(5_000) { flags.capsuleSlots()[0] == LaunchSlot(LaunchEntry.NewChat) }
        assertEquals(LaunchSlot(LaunchEntry.NewChat), flags.capsuleSlots()[0])
        assertEquals(mine.drop(1), flags.capsuleSlots().drop(1))
    }

    @Test fun moveDownActionReorders() {
        show()
        val hasActions = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        val first = compose.onNode(hasActions and hasAnyDescendant(hasText("打字"))).fetchSemanticsNode()
        val actions = first.config[SemanticsActions.CustomActions]
        // 第一行只能下移,没有上移
        assertEquals(listOf("下移"), actions.map { it.label })
        compose.runOnUiThread { actions.single().action() }
        compose.waitUntil(5_000) { flags.capsuleSlots()[0] == LaunchSlot(LaunchEntry.AskScreen) }
        assertEquals(listOf(mine[1], mine[0], mine[2], mine[3]), flags.capsuleSlots())
        // 最后一行只能上移
        compose.waitForIdle()
        val last = compose.onNode(hasActions and hasAnyDescendant(hasText("常用任务"))).fetchSemanticsNode()
        assertEquals(listOf("上移"), last.config[SemanticsActions.CustomActions].map { it.label })
    }

    @Test fun holdToTalkSwitchSaves() {
        show()
        compose.onNodeWithTag("capsule-hold-to-talk").performClick()
        compose.waitUntil(5_000) { !flags.capsuleHoldToTalk() }
        assertFalse(flags.capsuleHoldToTalk())
    }
}
