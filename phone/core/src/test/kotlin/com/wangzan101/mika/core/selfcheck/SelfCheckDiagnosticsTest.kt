package com.wangzan101.mika.core.selfcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfCheckDiagnosticsTest {
    @Test fun outputTailIsRedactedOneLineAndKeepsTheEnd() {
        val out = "line one\n" + "x".repeat(500) + "\nerror: Authorization: Bearer abcdefghijklmnop key sk-0123456789abcdefghij\n"
        val tail = SelfCheckDiagnostics.tail(out, max = 120)!!
        assertTrue(tail, tail.startsWith("…"))
        assertTrue(tail, tail.endsWith("key ***"))
        assertTrue(tail, "Bearer ***" in tail)
        assertFalse(tail, "abcdefghijklmnop" in tail || "sk-0123" in tail || '\n' in tail)
        assertTrue(tail.length <= 121)
    }

    @Test fun shortOrEmptyOutput() {
        assertEquals("linker: libpython not found", SelfCheckDiagnostics.tail("  linker:\tlibpython not found\n"))
        assertNull(SelfCheckDiagnostics.tail(" \n "))
        assertNull(SelfCheckDiagnostics.tail(null))
    }

    @Test fun tailNeverStartsWithHalfACharacter() {
        assertEquals("…bc", SelfCheckDiagnostics.tail("a😀bc", max = 3))
    }
}
