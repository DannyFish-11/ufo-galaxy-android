package com.wangzan101.mika.calls.ui

import com.wangzan101.mika.calls.CallConfig
import com.wangzan101.mika.calls.CallMsg
import com.wangzan101.mika.calls.CallRuntimeState
import com.wangzan101.mika.i18n.ResFileTexts
import com.wangzan101.mika.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CallSetupChecklistTest {
    private fun <T> withTexts(folder: String, tag: String, block: () -> T): T {
        val previous = UiText.source
        UiText.source = ResFileTexts(folder, Locale.forLanguageTag(tag))
        try { return block() } finally { UiText.source = previous }
    }

    /** 后台待命受阻原因必须走 CallText.display() 按当前界面语言显示,不能靠 toString() 拼进中文原文。 */
    @Test fun standbyBlockedReasonUsesCurrentUiLanguage() {
        val lockNote = "Lock screen note."
        val state = CallRuntimeState(backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS())

        withTexts("values", "en") {
            assertEquals(
                "Allow background standby notifications\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
        withTexts("values-ja", "ja") {
            assertEquals(
                "バックグラウンド待機の通知を許可してください\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
        withTexts("values-zh", "zh") {
            assertEquals(
                "请允许后台待命通知\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
    }

    @Test fun standbyBlockedReasonIsHiddenWhileStartingOrAbsent() {
        val lockNote = "Lock screen note."
        val starting = CallRuntimeState(
            backgroundStandbyStarting = true,
            backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS(),
        )
        withTexts("values", "en") {
            assertEquals(lockNote, callBackgroundStandbyNote(starting, lockNote))
            assertEquals(lockNote, callBackgroundStandbyNote(CallRuntimeState(), lockNote))
        }
    }

    /** 手机通话音频平时不算一步;第一通电话后说声音不正常,才多出这一步。 */
    @Test fun audioStepOnlyAfterAFailedSoundCheck() {
        val device = CallDeviceReadiness(emptyList(), CallNotificationBlock.None, CallBatteryPolicy.values().first())
        val state = CallRuntimeState(prepared = true, shellConnected = true)
        val ok = CallConfig(enabled = true)
        assertEquals(emptyList<CallSetupStep>(), callSetupMissing(ok, state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
        assertEquals(listOf(CallSetupStep.Audio),
            callSetupMissing(ok.copy(audioCheckFailed = true), state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
    }
}
