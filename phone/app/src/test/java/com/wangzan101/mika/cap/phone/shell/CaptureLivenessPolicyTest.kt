package com.wangzan101.mika.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureLivenessPolicyTest {
    private fun noise(p: ShellCallAudio.CaptureLivenessPolicy, from: Long, to: Long, peak: Int = 2) {
        var t = from
        while (t < to) { p.observe(peak, t); t += 20 }
    }

    @Test fun lineNoiseOnlyTriggersRebuildAfterDeadWindow() {
        val p = ShellCallAudio.CaptureLivenessPolicy(loudPeak = 24, deadMs = 6_000, maxRebuilds = 3, firstDeadMs = 6_000)
        noise(p, 0, 5_980)
        assertFalse(p.shouldRebuild(5_980))
        noise(p, 5_980, 6_020)
        assertTrue(p.shouldRebuild(6_020))
        assertEquals(1, p.rebuilds)
        // Window restarts after a rebuild.
        assertFalse(p.shouldRebuild(6_100))
    }

    @Test fun quietCalleeKeepsCaptureAlive() {
        val p = ShellCallAudio.CaptureLivenessPolicy(loudPeak = 24, deadMs = 6_000, maxRebuilds = 3, firstDeadMs = 6_000)
        noise(p, 0, 4_000)
        p.observe(180, 4_000) // a quiet "有什么事吗" peaks in the hundreds
        noise(p, 4_020, 9_000)
        assertFalse(p.shouldRebuild(9_000))
        assertTrue(p.shouldRebuild(10_100))
    }

    @Test fun reportsFirstLoudFrameAfterRebuildOnce() {
        val p = ShellCallAudio.CaptureLivenessPolicy(loudPeak = 24, deadMs = 1_000, maxRebuilds = 3, firstDeadMs = 1_000)
        noise(p, 0, 1_100)
        assertTrue(p.shouldRebuild(1_100))
        assertTrue(p.observe(500, 1_200))
        assertFalse(p.observe(500, 1_220))
    }

    @Test fun rebuildBudgetIsCapped() {
        val p = ShellCallAudio.CaptureLivenessPolicy(loudPeak = 24, deadMs = 1_000, maxRebuilds = 2, firstDeadMs = 1_000)
        p.observe(1, 0)
        assertTrue(p.shouldRebuild(1_000))
        assertTrue(p.shouldRebuild(2_000))
        assertFalse(p.shouldRebuild(3_000))
        assertEquals(2, p.rebuilds)
    }

    @Test fun nothingReadYetNeverRebuilds() {
        val p = ShellCallAudio.CaptureLivenessPolicy()
        assertFalse(p.shouldRebuild(60_000))
        assertEquals(0L, p.quietMs(60_000))
    }

    @Test fun tracksNoisePeak() {
        val p = ShellCallAudio.CaptureLivenessPolicy(loudPeak = 24)
        p.observe(3, 0); p.observe(7, 20); p.observe(5, 40)
        assertEquals(7, p.quietPeak)
        p.observe(300, 60)
        assertEquals(0, p.quietPeak)
    }

    @Test fun firstRebuildComesSoonerThanLaterOnes() {
        val p = ShellCallAudio.CaptureLivenessPolicy(loudPeak = 24, deadMs = 5_000, maxRebuilds = 4, firstDeadMs = 2_000)
        noise(p, 0, 1_980)
        assertFalse(p.shouldRebuild(1_980))
        noise(p, 1_980, 2_020)
        assertTrue(p.shouldRebuild(2_020))
        noise(p, 2_020, 6_000)
        assertFalse(p.shouldRebuild(6_000))
        noise(p, 6_000, 7_040)
        assertTrue(p.shouldRebuild(7_040))
        assertEquals(2, p.rebuilds)
    }

    @Test fun defaultsRebuildAtTwoSecondsThenFive() {
        val p = ShellCallAudio.CaptureLivenessPolicy()
        noise(p, 0, 2_020)
        assertTrue(p.shouldRebuild(2_020))
        noise(p, 2_020, 7_000)
        assertFalse(p.shouldRebuild(7_000))
        noise(p, 7_000, 7_040)
        assertTrue(p.shouldRebuild(7_040))
    }
}
