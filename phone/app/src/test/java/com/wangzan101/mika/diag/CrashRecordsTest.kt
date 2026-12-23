package com.wangzan101.mika.diag

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashRecordsTest {
    private val dir = Files.createTempDirectory("crash").toFile()
    private var now = 1_790_000_000_000L
    private val records = CrashRecords(dir) { now }

    @Test fun uncaughtCrashIsWrittenWithHeadlineAndStack() {
        records.recordUncaught(Thread.currentThread(), IllegalStateException("boom", RuntimeException("root cause")), "com.example")
        val entry = records.list().single()
        assertEquals(CrashRecords.Kind.Crash, entry.kind)
        assertEquals("com.example", entry.process)
        assertTrue(entry.headline, entry.headline.startsWith("java.lang.IllegalStateException: boom (caused by java.lang.RuntimeException: root cause)"))
        assertTrue(entry.file.readText().contains("CrashRecordsTest"))
    }

    /** 系统记下的退出只补记一次:第二次启动读到同一批(加一条新的),只多记新的那条。 */
    @Test fun systemExitsAreImportedOnce() {
        val anr = CrashRecords.Exit(now - 5_000, CrashRecords.Kind.Anr, "p", "input dispatching timed out", "importance: 100") { "\"main\" tid=1" }
        assertEquals(1, records.importExits(listOf(anr)))
        val native = CrashRecords.Exit(now - 1_000, CrashRecords.Kind.Native, "p", "", "")
        assertEquals(1, records.importExits(listOf(anr, native)))
        assertEquals(listOf(CrashRecords.Kind.Native, CrashRecords.Kind.Anr), records.list().map { it.kind })
        assertTrue(records.list().last().file.readText().contains("tid=1"))
    }

    /** 10 分钟里出错的崩溃到 3 次才算连着崩;低内存被杀和更早的不算。 */
    @Test fun crashLoopCountsRecentFaultsOnly() {
        records.record(CrashRecords.Kind.Crash, now - 20 * 60_000, "p", "old", "")
        records.record(CrashRecords.Kind.LowMemory, now - 60_000, "p", "lmk", "")
        records.record(CrashRecords.Kind.Crash, now - 120_000, "p", "a", "")
        records.record(CrashRecords.Kind.Anr, now - 60_000, "p", "b", "")
        assertFalse(records.inCrashLoop())
        records.record(CrashRecords.Kind.Native, now - 1_000, "p", "c", "")
        assertTrue(records.inCrashLoop())
    }

    @Test fun keepsOnlyTheNewestFiles() {
        repeat(CrashRecords.MAX_FILES + 5) { i -> records.record(CrashRecords.Kind.Crash, now - i * 1_000L, "p", "#$i", "") }
        val left = records.list()
        assertEquals(CrashRecords.MAX_FILES, left.size)
        assertEquals("#0", left.first().headline)
    }
}
