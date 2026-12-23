package com.wangzan101.mika.cap.phone.a11y

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 系统拒收、或回报手势被取消(App 收到的是取消,不会当成点击)时可以换通道。窗口过期、排队超时等也没发出,但不能再用旧坐标。 */
internal enum class GestureDelivery {
    BLOCKED, NOT_SENT, UNCONFIRMED, COMPLETED;

    val sent get() = this == COMPLETED || this == UNCONFIRMED
}

internal fun Boolean.delivery() = if (this) GestureDelivery.COMPLETED else GestureDelivery.NOT_SENT

/** 助手的同步调用可能在按下后才断开。明确拒收才允许换通道。 */
internal inline fun shellGesture(send: () -> Boolean): GestureDelivery = try {
    send().delivery()
} catch (e: CancellationException) {
    throw e
} catch (_: InterruptedException) {
    Thread.currentThread().interrupt()
    GestureDelivery.UNCONFIRMED
} catch (_: Exception) {
    GestureDelivery.UNCONFIRMED
}

/**
 * 主线程检查窗口后直接调用系统。撤销排队和开始调用争同一个空位,抢到后才碰 Binder。
 * 调用可能还没返回时就已产生效果,只有明确返回 false 才能把结果改为未发出。
 */
internal class GestureAdmission {
    private enum class Phase { QUEUED, DISPATCHING, BLOCKED, REJECTED, UNCONFIRMED, COMPLETED }
    private val state = AtomicReference(Phase.QUEUED)

    fun stop(): GestureDelivery {
        state.compareAndSet(Phase.QUEUED, Phase.BLOCKED)
        state.compareAndSet(Phase.DISPATCHING, Phase.UNCONFIRMED)
        return when (state.get()) {
            Phase.BLOCKED -> GestureDelivery.BLOCKED
            Phase.REJECTED -> GestureDelivery.NOT_SENT
            Phase.COMPLETED -> GestureDelivery.COMPLETED
            else -> GestureDelivery.UNCONFIRMED
        }
    }

    suspend fun send(waitMs: Long, valid: () -> Boolean, dispatch: ((Boolean) -> Unit) -> Boolean): GestureDelivery {
        val callback = CompletableDeferred<Boolean>()
        if (!valid() || !state.compareAndSet(Phase.QUEUED, Phase.DISPATCHING)) return stop()
        val accepted = try {
            dispatch { callback.complete(it) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return stop()
        } catch (_: RuntimeException) {
            return stop()
        }
        if (!accepted) state.compareAndSet(Phase.DISPATCHING, Phase.REJECTED)
        else when (withTimeoutOrNull(waitMs) { callback.await() }) {
            true -> state.compareAndSet(Phase.DISPATCHING, Phase.COMPLETED)
            false -> state.compareAndSet(Phase.DISPATCHING, Phase.REJECTED)
            null -> Unit
        }
        return stop()
    }
}

/** 调用方可以停止等待。已经开始的手势独立等到回调或时限,再恢复浮层。 */
internal suspend fun awaitGesture(
    waitMs: Long,
    valid: () -> Boolean,
    isolate: suspend (suspend () -> GestureDelivery) -> GestureDelivery,
    dispatch: ((Boolean) -> Unit) -> Boolean,
): GestureDelivery {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    if (Thread.currentThread().isInterrupted) return GestureDelivery.BLOCKED
    val queued = TimeSource.Monotonic.markNow()
    val admission = GestureAdmission()
    val attempt = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).async {
        fun ready() = caller.isActive && !Thread.currentThread().isInterrupted &&
            queued.elapsedNow().inWholeMilliseconds < waitMs && valid()

        if (!ready()) return@async admission.stop()
        isolate {
            withContext(NonCancellable) { admission.send(waitMs, ::ready, dispatch) }
        }
    }
    try {
        return withTimeoutOrNull(waitMs) { attempt.await() } ?: admission.stop()
    } finally {
        admission.stop()
        attempt.cancel()
    }
}

/** 落点底下的窗口前后一样吗;一开始就读不到的点不拦。 */
internal fun sameTarget(before: List<Int?>, now: List<Int?>): Boolean =
    before.withIndex().all { (i, id) -> id == null || id == now.getOrNull(i) }

/** 只为有待发手势的屏保留标记。窗口变化只动本屏的标记,屏号未知时一并动。 */
internal class GestureWindows {
    private val tokens = ConcurrentHashMap<Int, Any>()

    fun snapshot(displayId: Int): () -> Boolean {
        val token = tokens.computeIfAbsent(displayId) { Any() }
        return { tokens[displayId] === token }
    }

    fun changed(displayId: Int) {
        if (displayId < 0) tokens.clear() else tokens.remove(displayId)
    }
}
