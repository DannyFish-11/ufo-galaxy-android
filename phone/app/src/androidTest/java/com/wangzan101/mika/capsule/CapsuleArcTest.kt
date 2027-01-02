package com.wangzan101.mika.capsule

import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.ceil

/**
 * 扇形的样子:读屏下按从上到下读出每个入口,点空白处只收起,状态入口读出全文。只画 [ArcContent],不碰控制器。
 * 点了「常用任务」后卡片里的小列表([SavedCard]):每行写明点了会怎样,没有时给去 Mika 里添加的入口。
 */
@RunWith(AndroidJUnit4::class)
class CapsuleArcTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val picked = mutableListOf<ArcItem>()
    private var closed = 0
    private lateinit var frame: ArcFrame
    private var arcView: android.view.View? = null
    private var accent = Color.Unspecified

    /** 胶囊停在右边、屏幕中间,按 [ArcLayout.spots] 摆好扇形再画;[rtl] 时整个界面是从右往左的语言,[backdrop] 是扇形底下的颜色。 */
    private fun show(items: List<ArcItem>, rtl: Boolean = false, backdrop: Color = Color.Transparent) {
        compose.setContent {
            val density = LocalDensity.current.density
            val width = (LocalConfiguration.current.screenWidthDp * density).toInt()
            val px = { dp: Int -> (dp * density).toInt() }
            val cx = width - px(12 + 28)
            val cy = px(360)
            val spots = ArcLayout.spots(items.size, DockSide.Right, cx, cy, top = px(40), bottom = px(700), density = density)
            val ball = px(CapsuleController.BALL_DP) / 2
            val keep = IntRect(cx - ball, cy - ball, cx + ball, cy + ball)
            frame = ArcFrame.of(spots, DockSide.Right, cx, cy, width, inner = px(12), half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt(), pad = px(8), keep = keep)!!
            arcView = LocalView.current
            MikaTheme(dark = false, reduceMotion = true) {
                accent = MikaTheme.colors.accent
                // MikaTheme 按系统语言定方向,换成从右往左要在它里面换
                val direction = if (rtl) LayoutDirection.Rtl else LocalLayoutDirection.current
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(Modifier.background(backdrop)) {
                        ArcContent(items, frame, onItem = { picked += it }, onClose = { closed++ })
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun idleItems() = CapsuleLauncher.items(CapsuleView.Shown(CapsuleKind.Idle, ""), null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)

    @Test fun idleShowsFiveButtonsInOrder() {
        show(idleItems())
        val buttons = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        assertEquals(
            listOf("问这一屏", "说话", "打字", "常用任务", "隐藏"),
            buttons.map { it.config[SemanticsProperties.ContentDescription].single() },
        )
        compose.onNodeWithContentDescription("打字").performClick()
        assertEquals(LaunchEntry.Type, (picked.single() as ArcItem.Slot).slot.entry)
        assertEquals(0, closed)
    }

    /**
     * 从右往左的语言(阿拉伯语、波斯语)下扇形不跟着镜像:每个按钮仍在算好的那个位置、标签仍在按钮靠屏幕里那一侧。
     * 按钮是圆的、比标签高:在按钮中心上下各偏 3/4 个半径处取色,是按钮的底色(「问这一屏」是主题色)而不是底下的颜色;
     * 标签那一行比按钮矮,镜像了的话这里只剩底色。按钮靠里那一侧隔开字距再往里,是标签的底。
     */
    @Test fun rtlKeepsEachButtonOnItsSpotWithTheLabelInside() {
        val backdrop = Color(0xFFFF00FF)
        val items = idleItems()
        show(items, rtl = true, backdrop = backdrop)
        val shot = compose.onNodeWithTag("capsule-arc").captureToImage().asAndroidBitmap()
        val density = compose.density.density
        val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
        fun at(x: Int, y: Int) = Color(shot.getPixel(x, y))
        fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.12f && abs(a.green - b.green) < 0.12f && abs(a.blue - b.blue) < 0.12f
        items.forEachIndexed { i, item ->
            val spot = frame.spots[i]
            // 胶囊停在右边:扇形那块里的横坐标从屏幕右边往回数(见 ArcContent 摆放)
            val cx = shot.width - spot.x
            for (dy in listOf(-1, 1)) {
                val c = at(cx, spot.y + dy * (half * 3 / 4))
                assertTrue("第 $i 个按钮不在它的位置上(取到底色): $item", !near(c, backdrop))
                if (item is ArcItem.Slot && item.slot.entry == LaunchEntry.AskScreen) assertTrue("「问这一屏」按钮该是主题色: $c", near(c, accent))
            }
            val label = at(cx - half - (8 + 6) * density.toInt(), spot.y)
            assertTrue("第 $i 个入口的标签不在按钮靠里那一侧: $item", !near(label, backdrop))
        }
        // 读屏顺序也不变:从上到下
        val buttons = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        assertEquals(listOf("问这一屏", "说话", "打字", "常用任务", "隐藏"), buttons.map { it.config[SemanticsProperties.ContentDescription].single() })
    }

    /** 读屏开着时扇形展开后焦点要放到的那个入口:读屏顺序第一个,就是最上面的「问这一屏」。(真开读屏挪焦点这一步测不了,见 focusFirstArcEntry) */
    @Test fun firstEntryForScreenReaderFocusIsTheTopOne() {
        show(idleItems())
        val first = compose.runOnIdle { firstArcEntry(arcView!!) }
        assertEquals(listOf("问这一屏"), first?.config?.get(SemanticsProperties.ContentDescription))
    }

    @Test fun firstEntryForScreenReaderFocusIsTheStatusEntryWhenThereIsOne() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "正在做", count = 1, runKey = "r1")
        show(CapsuleLauncher.items(view, "订周六的票", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true))
        assertEquals(listOf("看进度 · 订周六的票"), compose.runOnIdle { firstArcEntry(arcView!!) }?.config?.get(SemanticsProperties.ContentDescription))
    }

    @Test fun tappingBlankSpaceCloses() {
        show(idleItems())
        // 最上和最下两个按钮中间、靠胶囊那一侧:弧里面空着的地方
        val first = frame.spots.first()
        val last = frame.spots.last()
        compose.onNodeWithTag("capsule-arc").performTouchInput {
            click(Offset(width - (first.x + last.x) / 2f, (first.y + last.y) / 2f))
        }
        compose.waitForIdle()
        assertEquals(1, closed)
        assertTrue("没有按钮被点到: $picked", picked.isEmpty())
    }

    @Test fun tappingWhereTheCapsuleWasCloses() {
        show(idleItems())
        // 胶囊让开后它那块的外侧一半(靠屏幕边):扇形窗口得盖到这里,接住这一下收起
        val half = (CapsuleController.BALL_DP * compose.density.density / 2).toInt()
        compose.onNodeWithTag("capsule-arc").performTouchInput {
            click(Offset(width - frame.from.x + half * 0.6f, frame.from.y.toFloat()))
        }
        compose.waitForIdle()
        assertEquals(1, closed)
        assertTrue("没有按钮被点到: $picked", picked.isEmpty())
    }

    @Test fun closingIgnoresButtonsAndReportsWhenDone() {
        var closing by mutableStateOf(false)
        var done = 0
        compose.setContent {
            val density = LocalDensity.current.density
            val width = (LocalConfiguration.current.screenWidthDp * density).toInt()
            val px = { dp: Int -> (dp * density).toInt() }
            val cx = width - px(12 + 28)
            val cy = px(360)
            val items = idleItems()
            val spots = ArcLayout.spots(items.size, DockSide.Right, cx, cy, top = px(40), bottom = px(700), density = density)
            val ball = px(CapsuleController.BALL_DP) / 2
            val f = ArcFrame.of(spots, DockSide.Right, cx, cy, width, inner = px(12), half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt(), pad = px(8),
                keep = IntRect(cx - ball, cy - ball, cx + ball, cy + ball))!!
            // 动效开着(收起要放一段)
            MikaTheme(dark = false, reduceMotion = false) {
                ArcContent(items, f, onItem = { picked += it }, onClose = { closed++ }, closing = closing, onClosed = { done++ })
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        closing = true
        compose.mainClock.advanceTimeByFrame()
        // 正在收起:点按钮不算
        compose.onNodeWithContentDescription("打字").performClick()
        assertTrue("收起时点的不算: $picked", picked.isEmpty())
        assertEquals(0, done)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun statusLabelIsReadInFull() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "正在做", count = 1, runKey = "r1")
        show(CapsuleLauncher.items(view, "订周六的票", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true))
        compose.onAllNodesWithContentDescription("看进度 · 订周六的票").assertCountEquals(1)
        compose.onNodeWithContentDescription("看进度 · 订周六的票").performClick()
        assertEquals(ArcItem.Status(CapsuleKind.Running, "订周六的票"), picked.single())
    }

    @Test fun savedListSaysWhatEachRowDoes() {
        val tasks = listOf(RecommendedTask("a", "记一下这一屏", "记一下这一屏"), RecommendedTask("b", "查快递", "查快递 {{单号}}", fillIn = true))
        val chosen = mutableListOf<RecommendedTask>()
        compose.setContent {
            MikaTheme(dark = false, reduceMotion = true) { SavedCard(tasks, onPick = { chosen += it }, onManage = {}, onClose = { closed++ }) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("直接发").assertExists()
        // 一行的字合成一个按钮:点右边那句也是点这一行
        compose.onNodeWithText("先填再发").performClick()
        assertEquals("b", chosen.single().id)
        compose.onNodeWithContentDescription("收起").performClick()
        assertEquals(1, closed)
    }

    @Test fun fillCardSendsOnlyOnceEveryBlankIsFilled() {
        var fill by mutableStateOf(SavedFill(RecommendedTask("b", "寄东西", "把 {{物品}} 寄到 {{地址}}", fillIn = true)))
        val sent = mutableListOf<String>()
        compose.setContent {
            MikaTheme(dark = false, reduceMotion = true) {
                FillCard(
                    fill, focusable = false, onValue = { i, text -> fill = fill.with(i, text) }, onFocus = {},
                    onSend = { fill.text?.let { sent += it } }, onClose = { closed++ },
                )
            }
        }
        compose.waitForIdle()
        // 每个待填项一个带名字的框;没填完时发送键点不了
        compose.onNodeWithText("物品").assertExists()
        compose.onNodeWithText("地址").assertExists()
        compose.onNodeWithTag("capsule-fill-send").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertIsNotEnabled()
        compose.onNodeWithTag("capsule-fill-0").performTextInput("书")
        compose.onNodeWithTag("capsule-fill-send").assertIsNotEnabled()
        compose.onNodeWithTag("capsule-fill-1").performTextInput("北京")
        compose.onNodeWithTag("capsule-fill-send").assertIsEnabled().performClick()
        assertEquals(listOf("把 书 寄到 北京"), sent)
        compose.onNodeWithContentDescription("收起").performClick()
        assertEquals(1, closed)
    }

    @Test fun emptySavedListLinksToMika() {
        var managed = 0
        compose.setContent {
            MikaTheme(dark = false, reduceMotion = true) { SavedCard(emptyList(), onPick = {}, onManage = { managed++ }, onClose = {}) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("还没有常用任务").assertExists()
        compose.onNodeWithText("去 Galaxy 里添加").performClick()
        assertEquals(1, managed)
    }
}
