package com.wangzan101.mika.task

import org.junit.Test
import org.junit.Assert.*

class SharedWakeLockFailureTest {
    @Test fun failedAcquireDoesNotLeakLeaseCount() {
        var attempts = 0
        var releases = 0
        val shared = SharedWakeLock(object : WakeLockPort {
            override fun acquire() { if (++attempts == 1) error("unavailable") }
            override fun release() { releases++ }
        })
        val lease = shared.lease()
        assertTrue(runCatching { lease.acquire() }.isFailure)
        lease.acquire()
        lease.release()
        assertEquals(2, attempts)
        assertEquals(1, releases)
    }
}
