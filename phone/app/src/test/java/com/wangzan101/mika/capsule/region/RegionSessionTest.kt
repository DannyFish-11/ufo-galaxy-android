package com.wangzan101.mika.capsule.region

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 胶囊收起或拆掉(锁屏、熄屏、全屏 App、Mika 到前台、关胶囊都走 hide)时,正在进行的框选要一起结束:
 * 冻结帧关掉,框选自己的收尾照常跑(恢复藏起的浮层、截屏标记复位),不再往下挂选区。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RegionSessionTest {
    private class Capture {
        var capturing = false
        var frameOpen = false
        var restored = false
        var attached = false
    }

    /** 和 runRegionCapture 同一形状:先截屏(可能等着),再开冻结帧等用户,finally 里收尾。 */
    private suspend fun run(session: RegionSession, c: Capture, openFrame: Boolean) {
        val job = kotlin.coroutines.coroutineContext.job
        session.begin(job)
        c.capturing = true
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                if (openFrame) {
                    c.frameOpen = true
                    session.attach { c.frameOpen = false }
                    cont.invokeOnCancellation { c.frameOpen = false }
                }
            }
            c.attached = true
        } finally {
            session.finished(job)
            c.restored = true
            c.capturing = false
        }
    }

    @Test fun endClosesTheFrozenFrameAndRunsTheCleanup() = runTest {
        val session = RegionSession()
        val c = Capture()
        launch { run(session, c, openFrame = true) }
        runCurrent()
        assertTrue(c.frameOpen)
        assertTrue(c.capturing)
        session.end()
        assertFalse(c.frameOpen)
        runCurrent()
        assertFalse(c.capturing)
        assertTrue(c.restored)
        assertFalse(c.attached)
    }

    @Test fun endBeforeTheFrameOpensStillResetsCapturing() = runTest {
        val session = RegionSession()
        val c = Capture()
        launch { run(session, c, openFrame = false) }
        runCurrent()
        session.end()
        runCurrent()
        assertFalse(c.capturing)
        assertTrue(c.restored)
    }
}
