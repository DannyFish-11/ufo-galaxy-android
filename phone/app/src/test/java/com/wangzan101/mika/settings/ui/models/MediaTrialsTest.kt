package com.wangzan101.mika.settings.ui.models

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaTrialsTest {
    @Test fun lateResultStaysWithTheOriginalService() = runBlocking {
        val trials = MediaTrials<Pair<String, String>>(this)
        val first = "provider-a" to "model"
        val second = "provider-b" to "model"
        val pending = CompletableDeferred<MediaTest>()
        trials.start(first) { pending.await() }
        trials.start(second) { MediaTest.Ok }
        yield()
        assertEquals(MediaTest.Running, trials.states.value[first])
        assertEquals(MediaTest.Ok, trials.states.value[second])

        val error = MediaTest.Failed("first failed")
        pending.complete(error)
        yield()
        assertEquals(error, trials.states.value[first])
        assertEquals(MediaTest.Ok, trials.states.value[second])
    }

    @Test fun cancelledTrialCanBeRetried() = runBlocking {
        val trials = MediaTrials<String>(this)
        trials.start("model") { throw CancellationException() }
        yield()
        trials.start("model") { MediaTest.Ok }
        yield()
        assertEquals(MediaTest.Ok, trials.states.value["model"])
    }

    @Test fun repeatedClickIsIgnoredUntilTheSameModelFinishes() = runBlocking {
        val trials = MediaTrials<String>(this)
        var calls = 0
        repeat(2) { trials.start("model") { calls++; MediaTest.Ok } }
        yield()
        assertEquals(1, calls)
        trials.start("model") { calls++; MediaTest.Ok }
        yield()
        assertEquals(2, calls)
    }
}
