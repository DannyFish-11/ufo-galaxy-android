package com.wangzan101.mika.settings

import com.wangzan101.mika.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureFlagsLogoTest {
    @Test fun logoVersionDefaultsToZeroAndRoundTrips() {
        val prefs = MemoryPrefs()
        assertEquals(0L, FeatureFlags(prefs).logoVersion())
        FeatureFlags(prefs).setLogoVersion(42L)
        assertEquals(42L, FeatureFlags(prefs).logoVersion())
    }

    @Test fun logoVersionChangesEmitsCurrentThenNewVersion() = runTest {
        val flags = FeatureFlags(MemoryPrefs())
        val seen = mutableListOf<Long>()
        val job = launch { flags.logoVersionChanges().take(2).toList(seen) }
        runCurrent()
        flags.setLogoVersion(7L)
        job.join()
        assertEquals(listOf(0L, 7L), seen)
    }
}
