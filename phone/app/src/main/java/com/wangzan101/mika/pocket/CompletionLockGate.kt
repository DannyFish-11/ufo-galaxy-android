package com.wangzan101.mika.pocket

/** A completion check must stay eligible and covered for the whole [HOLD_MS]. */
class CompletionLockGate {
    private var started = -1L

    fun begin(enabled: Boolean, eligible: Boolean, idle: Boolean, covered: Boolean, now: Long): Boolean {
        started = if (enabled && eligible && idle && covered) now else -1
        return started >= 0
    }

    fun observe(enabled: Boolean, idle: Boolean, covered: Boolean, now: Long): Boolean {
        if (started < 0) return false
        if (!enabled || !idle || !covered || now < started) { cancel(); return false }
        if (now - started < HOLD_MS) return false
        cancel()
        return true
    }

    fun cancel() { started = -1 }

    companion object {
        /** 任务完成后要一直被遮挡这么久才锁屏。 */
        const val HOLD_MS = 500L
    }
}
