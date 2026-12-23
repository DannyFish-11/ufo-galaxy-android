package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.cap.phone.SplashAd
import com.wangzan101.mika.core.cap.phone.SplashAdSkipper
import com.wangzan101.mika.core.screen.uistate.SkipNode
import com.wangzan101.mika.core.screen.uistate.SkipScan
import com.wangzan101.mika.core.screen.uistate.SplashMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainSplashSkipTest {
    private val corner = listOf(820, 40, 960, 80)
    private fun node(text: String, id: String? = null) = SkipNode(7, text, id, corner, 960, 144)
    private fun scan(vararg nodes: SkipNode) = SkipScan("com.shop", nodes.toList(), 1080, 2400)

    private class Memory : SplashMemory {
        val saved = mutableMapOf<String, List<String>>()
        override fun ids(pkg: String) = saved[pkg].orEmpty()
        override fun remember(pkg: String, id: String) { saved[pkg] = (listOf(id) + ids(pkg)).distinct() }
    }

    private fun port(
        frames: ArrayDeque<SkipScan>,
        deliveries: ArrayDeque<GestureDelivery>,
        memory: SplashMemory = SplashMemory.None,
        onScan: () -> Unit = {},
        onSettle: () -> Unit = {},
    ) = object : SplashAdSkipper.Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan? {
            val next = frames.removeFirstOrNull() ?: return null
            onScan()
            return next
        }
        override val memory = memory
        override suspend fun clickSkip(key: Int) = false
        override suspend fun tap(x: Int, y: Int) = mainSplashTap(deliveries.removeFirst())
        override suspend fun settle(ms: Long) = onSettle()
        override fun changes() = emptyFlow<Unit>()
    }

    @Test fun blockedTapDoesNotStopWatchingOrCountAsTapped() = runTest {
        val memory = Memory()
        val id = "com.shop:id/tt_splash_skip_btn"
        var scans = 0
        var settles = 0
        var rememberedBeforeCompleted: List<String>? = null
        val seen = mutableListOf<SplashAd.Target>()
        val frames = ArrayDeque(listOf(
            scan(node("跳过 1", id)),
            scan(),
            scan(node("跳过 2", id)),
            scan(),
            scan(node("跳过 3")),
        ))
        val deliveries = ArrayDeque(listOf(
            GestureDelivery.BLOCKED,
            GestureDelivery.COMPLETED,
            GestureDelivery.COMPLETED,
        ))
        val p = port(
            frames = frames,
            deliveries = deliveries,
            memory = memory,
            onScan = {
                scans++
                if (scans == 3) rememberedBeforeCompleted = memory.ids("com.shop")
            },
            onSettle = { settles++ },
        )

        val job = SplashAdSkipper.watch(this, p, "com.shop", 1_000L) { seen += it }
        job.join()

        assertFalse(job.isCancelled)
        assertEquals(emptyList<String>(), rememberedBeforeCompleted)
        assertEquals(listOf("跳过 2", "跳过 3"), seen.map { it.label })
        assertEquals(2, settles)
        assertEquals(listOf(id), memory.ids("com.shop"))
        assertTrue(deliveries.isEmpty())
    }

    @Test fun unconfirmedTapStopsWatchingToPreventDoubleTap() = runTest {
        val memory = Memory()
        val id = "com.shop:id/tt_splash_skip_btn"
        var scans = 0
        var settles = 0
        val seen = mutableListOf<SplashAd.Target>()
        val frames = ArrayDeque(listOf(
            scan(node("跳过 1", id)),
            scan(node("跳过 2", id)),
        ))
        val deliveries = ArrayDeque(listOf(
            GestureDelivery.UNCONFIRMED,
            GestureDelivery.COMPLETED,
        ))
        val p = port(
            frames = frames,
            deliveries = deliveries,
            memory = memory,
            onScan = { scans++ },
            onSettle = { settles++ },
        )

        val job = SplashAdSkipper.watch(this, p, "com.shop", 1_000L) { seen += it }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(1, scans)
        assertTrue(seen.isEmpty())
        assertEquals(0, settles)
        assertTrue(memory.saved.isEmpty())
        assertEquals(listOf(GestureDelivery.COMPLETED), deliveries.toList())
    }

    @Test fun deliveryMappingDistinguishesBlockedNotSentCompletedAndUnconfirmed() {
        assertTrue(mainSplashTap(GestureDelivery.COMPLETED))
        assertFalse(mainSplashTap(GestureDelivery.BLOCKED))
        assertFalse(mainSplashTap(GestureDelivery.NOT_SENT))
        val cancelled = runCatching { mainSplashTap(GestureDelivery.UNCONFIRMED) }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
    }
}
