package com.wangzan101.mika.calls

import android.app.KeyguardManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.mika.calls.CallRuntime.CallProblem
import com.wangzan101.mika.calls.CallRuntime.PendingLockedDial
import com.wangzan101.mika.calls.CallRuntime.Work

// 电话运行时:锁屏时排队拨出
/** Takes effect only after the owner confirms this specific task while the app is visible. */
suspend fun CallRuntime.queueLockedDial(number: String, simId: String? = null, task: CallTaskBrief): CallActionResult = onMain {
    if (!interactiveForeground() || !userUnlocked()) return@onMain fail(CallMsg.LOCKED_UNLOCK_TO_CONFIRM())
    if (!secureDeviceLock()) return@onMain fail(CallMsg.LOCKED_NEED_SECURE_LOCK())
    if (lockedDial != null) return@onMain fail(CallMsg.LOCKED_ALREADY_PENDING())
    val snapshot = try { task.validatedSnapshot() } catch (e: IllegalArgumentException) {
        return@onMain fail(e.callText() ?: CallMsg.TASK_INVALID())
    }
    prerequisite()?.let { return@onMain fail(it) }
    val normalized = CallPolicy.outgoingNumber(number) ?: return@onMain fail(CallMsg.NUMBER_NOT_ALLOWED())
    if (isEmergency(normalized) != false) return@onMain fail(CallMsg.NUMBER_UNSAFE())
    if (!lockedDialIdle()) return@onMain fail(CallMsg.LOCKED_BUSY())
    readSims()
    if (!withContext(Dispatchers.IO) { access.ready() }) return@onMain fail(CallMsg.TELECOM_PERMISSION_UNAVAILABLE())
    if (!interactiveForeground() || !userUnlocked() || !secureDeviceLock()) {
        return@onMain fail(CallMsg.LOCKED_CONFIRM_WHILE_UNLOCKED())
    }
    prerequisite()?.let { return@onMain fail(it) }
    if (lockedDial != null || !lockedDialIdle()) return@onMain fail(CallMsg.LOCKED_ALREADY_ARRANGED())
    val config = settings.state.value
    val picked = CallPolicy.chooseOutgoingSim(sims.map { it.info }, simId, config.defaultOutgoingSimId)
        ?: return@onMain fail(if (simId == null && config.defaultOutgoingSimId != null) CallMsg.DEFAULT_SIM_GONE()
            else CallMsg.LOCKED_PICK_SIM())
    val sim = sims.single { it.info.id == picked.id }
    if (!CallStandbyService.notificationsAvailable(app, create = true)) return@onMain fail(CallMsg.LOCKED_ALLOW_NOTIFICATIONS())
    val ticket = lockedDialGate.arm(normalized, picked.id, snapshot) ?: return@onMain fail(CallMsg.LOCKED_ARM_FAILED())
    val pending = PendingLockedDial(ticket, config, sim, settings.credentialsRevision.value)
    lockedDial = pending
    lockedDialDetail = CallMsg.LOCKED_ARMED_LOCK_NOW()
    // A short one-shot lock keeps the confirmation window ticking as the screen turns off.
    // There is no indefinite standby wake lock and no attempt to wake or unlock the display.
    pending.wakeLock = runCatching {
        app.timedPartialWakeLock("Galaxy:LockedDial", (ticket.expiresAtMs - SystemClock.elapsedRealtime() + 1_000L).coerceIn(1L, 46_000L))
    }.getOrNull()
    if (pending.wakeLock == null) {
        finishLockedDial(pending, CallMsg.LOCKED_WINDOW_FAILED())
        return@onMain fail(lockedDialDetail ?: CallMsg.LOCKED_NOT_ARRANGED())
    }
    if (standbyService == null && !requestCallForegroundService(incoming = false)) {
        return@onMain fail(lockedDialDetail ?: CallMsg.BACKGROUND_SERVICE_NOT_STARTED())
    }
    pending.job = scope.launch(start = CoroutineStart.LAZY) { observeLockedDial(pending) }
    pending.job?.start()
    publish()
    if (lockedDial === pending) ok(CallMsg.LOCKED_ARMED())
    else fail(lockedDialDetail ?: CallMsg.LOCKED_NOT_ARRANGED())
}

suspend fun CallRuntime.cancelLockedDial(requestId: String): CallActionResult = onMain {
    val pending = lockedDial?.takeIf { it.ticket.id == requestId }
        ?: return@onMain fail(CallMsg.LOCKED_ALREADY_DONE())
    finishLockedDial(pending, CallMsg.LOCKED_CANCELED())
    ok(CallMsg.LOCKED_CANCELED())
}

internal fun CallRuntime.secureDeviceLock(): Boolean =
    runCatching { app.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true }.getOrDefault(false)

internal fun CallRuntime.lockedDialIdle(pending: PendingLockedDial? = null): Boolean =
    (work == null || pending != null && work?.lockedDialTicket === pending.ticket) &&
        liveCalls().isEmpty() && managedCallPresent() == false

internal fun CallRuntime.lockedDialEligible(pending: PendingLockedDial): Boolean = userUnlocked() && secureDeviceLock() &&
    (standbyService != null || standbyStarting) && settings.state.value.audioMode == pending.config.audioMode &&
    settings.credentialsRevision.value == pending.credentialsRevision &&
    prerequisite(ignoreWork = true) == null && CallStandbyService.notificationsAvailable(app) && lockedDialIdle(pending)

internal suspend fun CallRuntime.observeLockedDial(pending: PendingLockedDial) {
    while (lockedDial === pending) {
        val remaining = pending.ticket.expiresAtMs - SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            finishLockedDial(pending, CallMsg.LOCKED_EXPIRED())
            return
        }
        val deviceLocked = keyguardLocked()
        val eligible = lockedDialEligible(pending)
        if (pending.claimed) {
            if (!deviceLocked || !eligible || standbyService == null) {
                finishLockedDial(pending, CallMsg.LOCKED_UNLOCKED_OR_CHANGED())
                return
            }
        } else when (val decision = lockedDialGate.poll(pending.ticket, deviceLocked && standbyService != null, eligible)) {
            LockedDialGate.Decision.WaitingForLock -> Unit
            is LockedDialGate.Decision.Rejected -> {
                finishLockedDial(pending, if (decision.reason == LockedDialGate.Rejection.EXPIRED) CallMsg.LOCKED_EXPIRED()
                    else CallMsg.LOCKED_CONDITIONS_CHANGED())
                return
            }
            is LockedDialGate.Decision.Claimed -> {
                pending.claimed = true
                lockedDialDetail = CallMsg.LOCKED_PREPARING()
                val request = decision.request
                startWork(Work(CallDirection.OUTGOING, pending.config, requestedNumber = request.number,
                    sim = pending.sim, task = request.task, lockedDialTicket = pending.ticket))
            }
        }
        if (mutable.value.lockedDialRemainingSeconds != remainingSeconds(pending)) publish()
        delay(minOf(250L, remaining))
    }
}

internal fun CallRuntime.remainingSeconds(pending: PendingLockedDial): Int =
    ((pending.ticket.expiresAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 999L).div(1_000L).toInt()

internal fun CallRuntime.finishLockedDial(pending: PendingLockedDial, reason: CallText, cancelUnplacedWork: Boolean = true) {
    if (lockedDial !== pending) return
    lockedDial = null
    lockedDialGate.cancel(pending.ticket)
    pending.job?.cancel()
    runCatching { pending.wakeLock?.takeIf { it.isHeld }?.release() }
    pending.wakeLock = null
    lockedDialDetail = reason
    if (cancelUnplacedWork && work?.let { it.lockedDialTicket === pending.ticket && !it.placed } == true) cancelWork(reason)
    stopBackgroundStandbyIfUnneeded()
    publish()
}

internal fun CallRuntime.validateLockedDial(w: Work) {
    val ticket = w.lockedDialTicket ?: return
    val pending = lockedDial?.takeIf { it.ticket === ticket && it.claimed }
        ?: throw CallProblem(CallMsg.LOCKED_CANCELED_NOT_DIALED())
    when (lockedDialGate.submissionRejection(ticket) {
        standbyService != null && lockedDialEligible(pending) && keyguardLocked()
    }) {
        LockedDialGate.Rejection.EXPIRED -> throw CallProblem(CallMsg.LOCKED_EXPIRED())
        null -> Unit
        else -> throw CallProblem(CallMsg.LOCKED_UNLOCKED_OR_CHANGED())
    }
}
