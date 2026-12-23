package com.wangzan101.mika.pocket

/** Runs one monitor while the feature is enabled and at least one task is active. */
class GuardLifecycle(private val port: Port) {
    interface Port {
        fun start(): Boolean
        fun stop()
    }

    private var running = false
    private var closed = false

    @Synchronized
    fun update(enabled: Boolean, taskActive: Boolean) {
        if (closed) return
        val wanted = enabled && taskActive
        if (wanted == running) return
        if (wanted) running = port.start()
        else { running = false; port.stop() }
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        if (running) { running = false; port.stop() }
    }
}
