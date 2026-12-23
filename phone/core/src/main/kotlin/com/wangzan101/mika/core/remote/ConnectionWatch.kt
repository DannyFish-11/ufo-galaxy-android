package com.wangzan101.mika.core.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一次请求的连接还在不在:对方(或替它转发的 Tailscale、adb)放弃这次调用、关掉连接时 [awaitGone] 返回。
 * 只有要久等的调用才看([awaitGone] 头一次被调时才开始盯),普通请求不多花一个线程。经网关转来的请求没有连接可盯,为 null。
 */
class ConnectionWatch(private val begin: (ConnectionWatch) -> Unit) {
    private val gone = CompletableDeferred<Unit>()
    private val started = AtomicBoolean(false)

    val isGone: Boolean get() = gone.isCompleted

    suspend fun awaitGone() {
        if (started.compareAndSet(false, true)) begin(this)
        gone.await()
    }

    fun markGone() {
        gone.complete(Unit)
    }
}
