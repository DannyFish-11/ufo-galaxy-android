package com.wangzan101.mika.frontdesk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DeskWriteFailuresTest {
    @Test fun sendConsumesOnlyItsOwnFailure() = runBlocking {
        val writes = DeskWriteFailures()
        val write = writes.launch(this, "client", "c", "a") { throw IOException() }
        write.job.join()
        assertTrue(write.failed)
        assertFalse(writes.take("client", "c", "b"))
        assertTrue(writes.take("client", "c", "a"))
        assertFalse(writes.take("client", "c"))
    }

    @Test fun nonIoFailuresAreRecordedToo() = runBlocking {
        val writes = DeskWriteFailures()
        val write = writes.launch(this, "client", "c", "a") { throw IllegalStateException("unexpected") }
        write.job.join()
        assertTrue(write.failed)
        assertTrue(writes.take("client", "c", "a"))
    }

    @Test fun lateFailureWakesTheCorrectReaderAndIsDeliveredOnce() = runBlocking {
        val writes = DeskWriteFailures()
        val resume = CompletableDeferred<Unit>()
        val pending = writes.launch(this, "client", "c", "a") {
            resume.await()
            throw IOException()
        }
        assertFalse(writes.take("client", "c"))
        resume.complete(Unit)
        writes.changes("client", "c").first()
        pending.job.join()
        assertTrue(pending.failed)
        assertFalse(writes.take("another", "c"))
        assertFalse(writes.take("client", "other"))
        assertTrue(writes.take("client", "c"))
        assertFalse(writes.take("client", "c"))
    }
}
