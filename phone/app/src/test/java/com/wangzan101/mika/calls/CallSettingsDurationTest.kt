package com.wangzan101.mika.calls

import com.wangzan101.mika.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

/** AI 最长通话时长由 Mika 定,不放出来:不管以前存过什么,读出来都是默认的 600 秒。 */
class CallSettingsDurationTest {
    @Test fun durationIsAlwaysTheDefault() {
        for (stored in listOf(0, 5, 120, 9_999)) {
            val prefs = MemoryPrefs()
            prefs.edit().putInt("max_seconds", stored).commit()
            assertEquals(CallPolicy.DEFAULT_SECONDS, CallSettings(prefs).state.value.maxCallSeconds)
        }
    }

    /** 声音检查说不正常记下来,换过接法清掉;重新读出来也一样。 */
    @Test fun audioCheckFailureSurvivesReloadUntilCleared() {
        val prefs = MemoryPrefs()
        val settings = CallSettings(prefs)
        settings.save(settings.state.value.copy(audioCheckFailed = true))
        assertEquals(true, CallSettings(prefs).state.value.audioCheckFailed)
        settings.save(settings.state.value.copy(audioMode = CallAudioMode.REDIRECT, audioCheckFailed = false))
        assertEquals(false, CallSettings(prefs).state.value.audioCheckFailed)
    }
}
