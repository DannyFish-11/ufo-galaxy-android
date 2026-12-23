package com.wangzan101.mika.calls.ui

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallInstructionsLogicTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-07T06:30:00Z").toEpochMilli()
    private val midnight = Instant.parse("2026-12-07T16:00:00Z").toEpochMilli()

    @Test
    fun presetsResolveToTheirTimestamps() {
        assertNull(ExpiryPreset.Forever.expiresAt(now, zone))
        assertEquals(midnight, ExpiryPreset.Tonight.expiresAt(now, zone))
        assertEquals(now + 2 * 60 * 60 * 1_000L, ExpiryPreset.TwoHours.expiresAt(now, zone))
    }

    @Test
    fun customExpiryMatchesNoPresetSoItIsKept() {
        assertEquals(ExpiryPreset.Forever, expiryPresetOf(null, now, zone))
        assertEquals(ExpiryPreset.Tonight, expiryPresetOf(midnight, now, zone))
        assertNull(expiryPresetOf(midnight - 60_000L, now, zone))
    }
}
