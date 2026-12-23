package com.wangzan101.mika.voice.ui

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.VoiceSettings
import com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.model.TtsSelectionController
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 朗读回答页:「不用」在最上面,「这台手机」里是系统语音合成,选中的那一行右边「听一下」、下面挂音色和语速;
 * 选「不用」就关掉朗读、收起「什么时候读」,再点系统语音合成就开回来;「添加服务商」打开按语音筛好的目录。
 */
@RunWith(AndroidJUnit4::class)
class ReadAloudPageTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val voiceModels = VoiceModelEnvironment.get(context)
    private val settings = VoiceSettings.get(context)
    private var wasEnabled = true
    private var wasSelected = voiceModels.tts.current()

    @Before fun pickSystemVoice() {
        wasEnabled = settings.state.value.enabled
        wasSelected = voiceModels.tts.current()
        settings.setEnabled(true)
        voiceModels.tts.select(TtsSelectionController.SYSTEM_TTS_REF)
    }

    @After fun restore() {
        settings.setEnabled(wasEnabled)
        voiceModels.tts.select(wasSelected)
    }

    @Test fun offTurnsReadingOffAndPickingTheSystemVoiceTurnsItBackOn() {
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent {
            MikaTheme { ReadAloudPage(voiceModels, settings, ProviderStore.get(context), onBack = {}, onAsk = { asked += it }) }
        }
        val system = "voice-choice-${TtsSelectionController.SYSTEM_TTS_REF.serviceId}-${TtsSelectionController.SYSTEM_TTS_REF.modelId}"
        compose.onNodeWithText("这台手机").assertExists()
        compose.onNodeWithTag(system).assertIsSelected()
        compose.onNodeWithTag("read-aloud-try").assertExists()
        compose.onNodeWithTag("tts-voice").assertExists()
        compose.onNodeWithText("什么时候读").assertExists()

        compose.onNodeWithTag("read-aloud-off").performClick()
        compose.waitForIdle()
        assertFalse(settings.state.value.enabled)
        compose.onNodeWithTag("read-aloud-off").assertIsSelected()
        compose.onNodeWithText("什么时候读").assertDoesNotExist()
        compose.onNodeWithTag("read-aloud-try").assertDoesNotExist()

        compose.onNodeWithTag(system).performClick()
        compose.waitForIdle()
        assertTrue(settings.state.value.enabled)
        compose.onNodeWithTag(system).assertIsSelected()

        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Speak)), asked)
    }
}
