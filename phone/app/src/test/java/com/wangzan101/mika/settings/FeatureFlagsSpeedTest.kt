package com.wangzan101.mika.settings

import com.wangzan101.mika.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsSpeedTest {
    private val promoted = SpeedFlags(inlineScreen = true, batchSteps = true, replay = true, lightSteps = true, adaptiveVision = true, tablesAtBirth = true)

    @Test fun freshInstallTurnsOnPromotedSpeedups() {
        assertEquals(promoted, FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs()).speedFlags())
    }

    @Test fun promotedSpeedupsTurnBackOnOnceAndDeepLinksStayAsTheyWere() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        // 以前各版升级都做过,在调试版里关掉了连续操作和回放、开着直接打开页面:转正时六项都打开,直接打开页面照旧
        prefs.edit().putString("speed_flags", "deepLinks,inlineScreen")
            .putBoolean("speed_defaults_applied_v2", true).putBoolean("speed_defaults_applied_v3", true)
            .putBoolean("speed_defaults_applied_v4", true).putBoolean("speed_defaults_applied_v5", true).commit()
        val flags = FeatureFlags(prefs)
        assertEquals(promoted.copy(deepLinks = true), flags.speedFlags())
        // 之后评测临时关掉一项,读回来就是关的,不会再被打开
        flags.setSpeed(flags.speedFlags().copy(replay = false))
        assertFalse(FeatureFlags(prefs).speedFlags().replay)
        assertTrue(FeatureFlags(prefs).speedFlags().batchSteps)
    }
}
