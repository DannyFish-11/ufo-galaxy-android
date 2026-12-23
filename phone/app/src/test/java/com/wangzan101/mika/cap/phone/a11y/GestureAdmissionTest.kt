package com.wangzan101.mika.cap.phone.a11y

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class GestureAdmissionTest {
    @Test fun onlyTheChangedDisplayLosesAdmissionUnlessItsIdIsUnknown() {
        val windows = GestureWindows()
        val main = windows.snapshot(0)
        val virtual = windows.snapshot(9)
        windows.changed(0)
        assertFalse(main())
        assertTrue(virtual())
        val next = windows.snapshot(0)
        assertFalse(main())
        assertTrue(next())
        windows.changed(-1)
        assertFalse(virtual())
        assertFalse(next())
    }

    @Test fun onlyAnotherWindowUnderTheFingerBlocksTheTouch() {
        assertTrue(sameTarget(listOf(5), listOf(5)))
        assertFalse(sameTarget(listOf(5), listOf(8)))
        assertFalse(sameTarget(listOf(5, 6), listOf(5, null)))
        // 一开始就读不到窗口:照常点
        assertTrue(sameTarget(listOf(null), listOf(8)))
    }

    @Test fun queuedWindowChangeAndCancellationBothPreventDispatch() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val windows = GestureWindows()
            var sent = 0
            suspend fun tap() = awaitGesture(5_000, windows.snapshot(9), { it() }) { sent++; false }
            val stale = async(start = CoroutineStart.UNDISPATCHED) { tap() }
            windows.changed(9)
            assertEquals(GestureDelivery.BLOCKED, stale.await())
            val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { tap() }
            cancelled.cancelAndJoin()
            runCurrent()
            assertEquals(0, sent)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun timeoutDuringIsolationDoesNotAllowALateDispatch() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val release = CompletableDeferred<Unit>()
            var sent = 0
            val result = awaitGesture(5_000, { true }, { send ->
                withContext(NonCancellable) {
                    release.await()
                    send()
                }
            }) {
                sent++
                false
            }
            assertEquals(GestureDelivery.BLOCKED, result)
            release.complete(Unit)
            runCurrent()
            assertEquals(0, sent)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun stopBeforeAdmissionPermanentlyInvalidatesQueuedWork() = runTest {
        val request = GestureAdmission()
        assertEquals(GestureDelivery.BLOCKED, request.stop())
        assertEquals(GestureDelivery.BLOCKED, request.send(100, { true }) { error("late dispatch") })
    }

    @Test fun interruptionDuringTheSystemCallCannotWaitForOrReplayIt() = runTest {
        val request = GestureAdmission()
        val result = request.send(100, { true }) { done ->
            assertEquals(GestureDelivery.UNCONFIRMED, request.stop())
            done(true)
            true
        }
        assertEquals(GestureDelivery.UNCONFIRMED, result)
        assertEquals(result, request.send(100, { true }) { error("second dispatch") })
    }

    @Test fun interruptedBinderCallPreservesTheInterruptAndForbidsReplay() = runTest {
        try {
            val request = GestureAdmission()
            val outcome = request.send(100, { true }) { throw InterruptedException() }
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals(GestureDelivery.UNCONFIRMED, outcome)
            assertEquals(outcome, request.stop())
        } finally { Thread.interrupted() }
    }

    @Test fun onlyARejectedShellGestureAllowsAnotherChannel() {
        assertEquals(GestureDelivery.NOT_SENT, shellGesture { false })
        assertEquals(GestureDelivery.COMPLETED, shellGesture { true })
        assertEquals(GestureDelivery.UNCONFIRMED, shellGesture { error("lost release") })
    }

    @Test fun rejectionCancellationAndDuplicateCallbacksAreDistinct() = runTest {
        suspend fun send(dispatch: ((Boolean) -> Unit) -> Boolean) = GestureAdmission().send(100, { true }, dispatch)
        assertEquals(GestureDelivery.NOT_SENT, send { false })
        // 系统回报取消:App 收到的是取消,可以换通道再点
        assertEquals(GestureDelivery.NOT_SENT, send { done -> done(false); done(true); true })
        assertEquals(GestureDelivery.COMPLETED, send { done -> done(true); done(false); true })
        assertEquals(GestureDelivery.UNCONFIRMED, send { error("disconnected during dispatch") })
    }

    @Test fun timeoutAfterAcceptanceIgnoresLateCompletion() = runTest {
        val request = GestureAdmission()
        lateinit var late: (Boolean) -> Unit
        assertEquals(GestureDelivery.UNCONFIRMED, request.send(100, { true }) { late = it; true })
        assertEquals(100L, testScheduler.currentTime)
        late(true)
        assertEquals(GestureDelivery.UNCONFIRMED, request.stop())
    }

    @Test fun callerCancellationAfterDispatchKeepsIsolationThroughTheCallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val callback = CompletableDeferred<(Boolean) -> Unit>()
            val gestures = InjectedGestures {}
            val caller = launch {
                awaitGesture(5_000, { true }, { gestures.passThrough(it) }) { done ->
                    callback.complete(done)
                    true
                }
            }
            val finish = callback.await()
            caller.cancelAndJoin()
            assertTrue(gestures.isolated)
            finish(true)
            runCurrent()
            assertFalse(gestures.isolated)
        } finally { Dispatchers.resetMain() }
    }
}
