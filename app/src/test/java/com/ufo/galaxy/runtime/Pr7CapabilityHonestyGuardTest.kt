package com.ufo.galaxy.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Pr7CapabilityHonestyGuardTest {

    private val G = CapabilityHonestyGuard

    // ── BASE_CAPABILITIES — constants ─────────────────────────────────────────

    @Test
    fun `BASE_CAPABILITY_COUNT is 4`() {
        assertEquals(4, G.BASE_CAPABILITY_COUNT)
    }

    @Test
    fun `BASE_CAPABILITIES has exactly BASE_CAPABILITY_COUNT entries`() {
        assertEquals(G.BASE_CAPABILITY_COUNT, G.BASE_CAPABILITIES.size)
    }

    @Test
    fun `BASE_CAPABILITIES contains autonomous_goal_execution`() {
        assertTrue(G.BASE_CAPABILITIES.contains("autonomous_goal_execution"))
    }

    @Test
    fun `BASE_CAPABILITIES contains local_task_planning`() {
        assertTrue(G.BASE_CAPABILITIES.contains("local_task_planning"))
    }

    @Test
    fun `BASE_CAPABILITIES contains local_ui_reasoning`() {
        assertTrue(G.BASE_CAPABILITIES.contains("local_ui_reasoning"))
    }

    @Test
    fun `BASE_CAPABILITIES contains cross_device_coordination`() {
        assertTrue(G.BASE_CAPABILITIES.contains("cross_device_coordination"))
    }

    @Test
    fun `CAPABILITY_LOCAL_MODEL_INFERENCE is local_model_inference`() {
        assertEquals("local_model_inference", G.CAPABILITY_LOCAL_MODEL_INFERENCE)
    }

    // ── Invariant constants ───────────────────────────────────────────────────

    @Test
    fun `INTRODUCED_PR is 7`() {
        assertEquals(7, G.INTRODUCED_PR)
    }

    @Test
    fun `INTRODUCED_PR_TITLE is non-blank`() {
        assertTrue(G.INTRODUCED_PR_TITLE.isNotBlank())
    }
}
