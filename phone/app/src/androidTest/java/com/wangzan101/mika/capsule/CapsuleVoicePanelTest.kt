package com.wangzan101.mika.capsule

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.HoldToTalk
import com.wangzan101.mika.voice.SpeechEngineSpec
import com.wangzan101.mika.voice.SpeechEvent
import com.wangzan101.mika.voice.SpeechSession
import com.wangzan101.mika.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 说话面板([CapsuleVoicePanel]):扇形「说话」没有手指按着,面板上有一个点得到的「取消」,点了这一段丢掉、不发;
 * 长按说话时「取消」「改一改」只是拖过去的落点,点不了。用假的语音来源,不用麦克风、不去授权。
 */
@RunWith(AndroidJUnit4::class)
class CapsuleVoicePanelTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakeSession : SpeechSession {
        val out = Channel<SpeechEvent>(Channel.UNLIMITED)
        override val events: Flow<SpeechEvent> = out.receiveAsFlow()
        override val live = true
        @Volatile var released = 0
        @Volatile var cancelled = 0
        override fun release() { released++ }
        override fun cancel() { cancelled++; out.close() }
    }

    private val sessions = mutableListOf<FakeSession>()
    private val voice = object : VoiceSource {
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
        override fun start(language: String?): SpeechSession = FakeSession().also { sessions += it }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val results = mutableListOf<Pair<CapsuleVoice.Drop, HoldToTalk.State>>()
    private lateinit var talk: CapsuleTalk

    @After fun tearDown() {
        compose.runOnUiThread { talk.abort() }
        scope.cancel()
    }

    /** 开始一段说话([byTouch] 为 false 是扇形「说话」),画出面板;[onCancel] 是面板上点「取消」时调的。 */
    private fun show(byTouch: Boolean, onCancel: (() -> Unit)?) {
        compose.runOnUiThread {
            talk = CapsuleTalk(compose.activity, { voice }, scope, onResult = { d, s -> results += d to s }, micGranted = { true })
            assertEquals(CapsuleTalk.Begin.Started, talk.begin("在听", byTouch))
        }
        compose.setContent {
            MikaTheme(dark = false, reduceMotion = true) {
                CapsuleVoicePanel(talk, 900, 1000, 0, 0, tapSends = onCancel != null, onCancel = onCancel)
            }
        }
        compose.waitForIdle()
    }

    @Test fun arcTalkHasATappableCancelThatDropsTheTake() {
        var cancels = 0
        show(byTouch = false) {
            cancels++
            talk.finish(CapsuleVoice.Drop.Cancel)
        }
        compose.onNodeWithTag("capsule-voice-cancel", useUnmergedTree = true).assertIsDisplayed()
        // 没有手指可拖,「改一改」不出现
        compose.onNodeWithText("改一改").assertDoesNotExist()
        compose.onNodeWithText("取消").assertHasClickAction().performClick()
        compose.waitForIdle()
        assertEquals(1, cancels)
        assertFalse("取消后面板收起", talk.active)
        assertTrue("取消不发出: $results", results.isEmpty())
        assertEquals(1, sessions.single().cancelled)
        assertEquals(0, sessions.single().released)
        compose.onNodeWithTag("capsule-voice").assertDoesNotExist()
    }

    @Test fun holdToTalkTargetsAreDropSpotsNotButtons() {
        show(byTouch = true, onCancel = null)
        compose.onNodeWithText("改一改").assertExists()
        compose.onNodeWithText("取消").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }
}
