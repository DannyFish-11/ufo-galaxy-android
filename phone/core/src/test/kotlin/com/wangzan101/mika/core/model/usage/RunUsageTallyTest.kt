package com.wangzan101.mika.core.model.usage

import com.wangzan101.mika.core.model.Usage
import org.junit.Assert.assertEquals
import org.junit.Test

class RunUsageTallyTest {
    @Test fun countsCallsAndReportedTokensWithoutCountingCachedInputTwice() {
        val tally = RunUsageTally()
        tally.add(Usage(inputTokens = 3, outputTokens = 2, cachedInputTokens = 2), httpAttempts = 1)
        tally.add(null, httpAttempts = 2)
        tally.add(null, httpAttempts = 0)
        val event = tally.event(1)
        assertEquals(3, event.calls)
        assertEquals(2, event.unreported)
        assertEquals(3L, event.inputTokens)
        assertEquals(2L, event.outputTokens)
        assertEquals(2L, event.cachedTokens)
    }
}
