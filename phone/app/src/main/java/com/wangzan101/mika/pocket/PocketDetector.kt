package com.wangzan101.mika.pocket

/** Debounces covered and dark readings, with manual-dismiss suppression. */
class PocketDetector {
    private var since = -1L
    private var fired = false
    private var suppressed = false

    fun update(candidate: Boolean, ready: Boolean, away: Boolean, now: Long): Boolean {
        if (!ready) { since = -1; return false }
        if (suppressed) {
            if (away) { since = -1; fired = false; suppressed = false }
            return false
        }
        if (!candidate) { since = -1; fired = false; return false }
        if (fired) return false
        if (since < 0) { since = now; return false }
        if (now - since < SETTLE_MS) return false
        fired = true
        return true
    }

    fun dismiss() { suppressed = true }

    fun failed() { fired = false; since = -1 }

    companion object {
        /** 遮挡且暗要连着这么久才算放进口袋。 */
        const val SETTLE_MS = 2000L
    }
}
