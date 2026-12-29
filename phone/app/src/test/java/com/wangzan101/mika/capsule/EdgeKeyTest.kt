package com.wangzan101.mika.capsule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 侧键的手势:往里是拉开,沿着边是挪;卡片只能往停靠的那一边推。 */
class EdgeKeyTest {
    @Test fun inwardPullsAndAlongTheEdgeSlides() {
        assertEquals(EdgeGrip.Pull, EdgeKey.decide(-20f, 5f, DockSide.Right))
        assertEquals(EdgeGrip.Pull, EdgeKey.decide(20f, 5f, DockSide.Left))
        assertEquals(EdgeGrip.Slide, EdgeKey.decide(-5f, 20f, DockSide.Right))
        // 往屏幕外拖不会拉开
        assertEquals(EdgeGrip.Slide, EdgeKey.decide(20f, 0f, DockSide.Right))
        assertEquals(EdgeGrip.Slide, EdgeKey.decide(-20f, 0f, DockSide.Left))
    }

    @Test fun theKeyGrowsWithTheFingerButNeverLeavesTheEdge() {
        assertEquals(0, EdgeKey.stretch(-30f, 100))
        val grown = listOf(10f, 40f, 120f, 5_000f).map { EdgeKey.stretch(it, 100) }
        assertEquals(grown.sorted(), grown)
        assertTrue(grown.all { it in 1..100 })
    }

    @Test fun theCardIsPushedOnlyTowardsItsEdge() {
        assertEquals(40f, EdgeKey.push(40f, DockSide.Right), 0f)
        assertEquals(0f, EdgeKey.push(-40f, DockSide.Right), 0f)
        assertEquals(-40f, EdgeKey.push(-40f, DockSide.Left), 0f)
        assertEquals(0f, EdgeKey.push(40f, DockSide.Left), 0f)
    }
}
