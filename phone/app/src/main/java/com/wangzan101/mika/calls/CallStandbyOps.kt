package com.wangzan101.mika.calls

import android.app.KeyguardManager
import android.os.UserManager
import androidx.annotation.MainThread
import com.wangzan101.mika.device.MainScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import com.wangzan101.mika.calls.CallRuntime.Companion.STANDBY_START_MS

// 电话运行时:后台待命前台服务与自动接听暂停
/** Initial authorization comes only from this explicit action in the unlocked phone UI. */
suspend fun CallRuntime.startBackgroundStandby(): CallActionResult = onMain {
    val config = settings.state.value
    if (!interactiveForeground() || !userUnlocked()) return@onMain fail(CallMsg.STANDBY_UNLOCK_TO_START())
    if (!CallStandbyPolicy.optedIn(config, userUnlocked())) return@onMain fail(CallMsg.STANDBY_ENABLE_AUTO_FIRST())
    autoAnswerBlocker(config)?.let { return@onMain fail(it) }
    if (!CallStandbyService.notificationsAvailable(app, create = true)) return@onMain fail(CallMsg.STANDBY_ALLOW_NOTIFICATIONS())
    if (isIncomingStandbyRunning()) return@onMain ok(CallMsg.STANDBY_STARTED())
    if (standbyStarting) return@onMain fail(CallMsg.STANDBY_STARTING_ANDROID())
    if (!settings.authorizeBackgroundStandby()) return@onMain fail(CallMsg.STANDBY_AUTH_SAVE_FAILED())
    if (!requestCallForegroundService(incoming = true)) return@onMain fail(standbyStartError ?: CallMsg.STANDBY_NOT_STARTED())
    state.first { !it.backgroundStandbyStarting }
    if (isIncomingStandbyRunning()) ok(CallMsg.STANDBY_STARTED()) else fail(standbyStartError ?: CallMsg.STANDBY_NOT_STARTED())
}

internal fun CallRuntime.requestCallForegroundService(incoming: Boolean): Boolean {
    if (standbyStarting) return !incoming || standbyIncomingRequested
    standbyIncomingRequested = incoming
    standbyStarting = true
    standbyStartError = null
    val startId = UUID.randomUUID().toString()
    standbyStartId = startId
    publish()
    if (runCatching {
        val intent = CallStandbyService.startIntent(app, startId)
        if (standbyService != null) app.startService(intent) else app.startForegroundService(intent)
    }.getOrNull() == null) {
        onStandbyStartFailed(CallMsg.STANDBY_ANDROID_DENIED())
        return false
    }
    // This deadline belongs to the runtime, even if the initiating screen is dismissed.
    standbyStartTimeout = scope.launch {
        delay(STANDBY_START_MS)
        if (standbyStarting) {
            standbyStartTimeout = null
            onStandbyStartFailed(CallMsg.STANDBY_ANDROID_UNCONFIRMED())
        }
    }
    return true
}

internal fun CallRuntime.isStandbyOptedIn(): Boolean = CallStandbyPolicy.optedIn(settings.state.value, userUnlocked())

internal fun CallRuntime.hasAuthorizedIncomingStandby(): Boolean = isStandbyOptedIn() &&
    settings.state.value.backgroundStandbyAuthorized

/** Schedules or cancels the periodic recovery check to match the current grant. */
@MainThread
internal fun CallRuntime.refreshStandbyRecovery() {
    CallStandbyRecoveryJob.reconcile(app, hasAuthorizedIncomingStandby())
}

/** Called by the periodic check: restores only the owner's incoming standby, never outgoing work. */
@MainThread
internal fun CallRuntime.restoreAuthorizedStandbyFromSystem() {
    refreshStandbyRecovery()
    if (mayRequestIncomingStandby(StandbyTrigger.Scheduled)) requestCallForegroundService(incoming = true)
}

/** Reads the runtime once and applies the shared start rule for [trigger]. */
internal fun CallRuntime.mayRequestIncomingStandby(trigger: StandbyTrigger): Boolean {
    val authorized = hasAuthorizedIncomingStandby()
    // Cheap answer first: without the grant nothing else needs reading.
    if (!authorized) return false
    return CallStandbyPolicy.mayRequestIncomingStandby(StandbyStartSnapshot(
        authorized = true,
        autoAnswerReady = autoAnswerBlocker(settings.state.value) == null,
        notificationsAllowed = CallStandbyService.notificationsAvailable(app, create = true),
        configuring = configuring,
        starting = standbyStarting,
        running = standbyService?.stickyAutoAnswer == true,
        callWork = work != null,
        lockedDial = lockedDial != null,
        liveCall = liveCalls().isNotEmpty(),
        unobservedManagedCall = unobservedManagedCall,
        outgoingForegroundWork = hasOutgoingForegroundWork(),
        interactiveForeground = trigger == StandbyTrigger.Visible && interactiveForeground(),
        systemAllowsScheduledStart = trigger == StandbyTrigger.Scheduled && CallStandbyRecoveryJob.systemAllowsScheduledStart(app),
    ), trigger)
}

internal fun CallRuntime.isIncomingStandbyRunning(): Boolean = standbyService?.stickyAutoAnswer == true && hasAuthorizedIncomingStandby()

internal fun CallRuntime.hasOutgoingForegroundWork(): Boolean = CallStandbyPolicy.foregroundOutgoing(
    userUnlocked(), settings.state.value.enabled, lockedDial != null, work?.direction,
)

internal fun CallRuntime.isStandbyStartRequested(requestId: String?): Boolean = standbyStarting && requestId != null && requestId == standbyStartId

internal fun CallRuntime.isIncomingStandbyStartRequested(): Boolean = standbyIncomingRequested

internal fun CallRuntime.onStandbyStarted(service: CallStandbyService) {
    standbyStartTimeout?.cancel()
    standbyStartTimeout = null
    standbyService = service
    standbyStarting = false
    standbyIncomingRequested = false
    standbyStartId = null
    standbyStartError = null
    standbyRunning.value = true
    publish()
}

internal fun CallRuntime.onStandbyStartFailed(reason: CallText) {
    standbyStartTimeout?.cancel()
    standbyStartTimeout = null
    standbyStarting = false
    standbyIncomingRequested = false
    standbyStartId = null
    standbyStartError = reason
    lockedDial?.let { finishLockedDial(it, CallMsg.LOCKED_SERVICE_NOT_STARTED()) }
    publish()
}

internal fun CallRuntime.onStandbyStopped(service: CallStandbyService) {
    if (standbyService !== service) return
    standbyService = null
    standbyRunning.value = false
    lockedDial?.let { finishLockedDial(it, CallMsg.LOCKED_SERVICE_STOPPED()) }
    if (work?.let { (it.direction == CallDirection.OUTGOING) || (it.automatic && it.answerSent && !interactiveForeground()) } == true) {
        cancelWork(CallMsg.SERVICE_STOPPED())
    }
    cancelPendingIfStandbyLost()
    publish()
}

internal fun CallRuntime.stopBackgroundStandby() {
    val running = standbyService != null
    standbyStartTimeout?.cancel()
    standbyStartTimeout = null
    standbyStarting = false
    standbyIncomingRequested = false
    standbyStartId = null
    standbyService = null
    standbyRunning.value = false
    // Android can crash the process if a startForegroundService request is stopped before
    // it is acknowledged with startForeground. An in-flight request acknowledges then stops itself.
    if (running) runCatching { app.stopService(CallStandbyService.startIntent(app)) }
    cancelPendingIfStandbyLost()
}

internal fun CallRuntime.stopBackgroundStandbyIfUnneeded() {
    if (!hasOutgoingForegroundWork() && (standbyService != null || standbyStarting) &&
        !(hasAuthorizedIncomingStandby() && (standbyService?.stickyAutoAnswer == true || standbyIncomingRequested))) {
        stopBackgroundStandby()
    }
}

internal fun CallRuntime.cancelPendingIfStandbyLost() {
    if (!canAutomaticallyAnswerHere() && work?.let { it.automatic && !it.answerSent && it.stopReason.value == null } == true) {
        cancelWork(CallMsg.STANDBY_UNAVAILABLE_SYSTEM_HANDLES())
    }
}

internal fun CallRuntime.userUnlocked(): Boolean =
    runCatching { app.getSystemService(UserManager::class.java)?.isUserUnlocked == true }.getOrDefault(false)

internal fun CallRuntime.interactiveForeground(): Boolean = runCatching {
    CallStandbyPolicy.interactiveForeground(
        visible = app.foreground.visible.value,
        interactive = MainScreen(app).on,
        keyguardShowing = app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false,
    )
}.getOrDefault(false)

internal fun CallRuntime.keyguardLocked(): Boolean =
    runCatching { app.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true }.getOrDefault(false)

internal fun CallRuntime.canAutomaticallyAnswerHere(): Boolean = CallStandbyPolicy.allowsAutomaticAnswer(
    userUnlocked = userUnlocked(), interactiveForeground = interactiveForeground(), serviceRunning = isIncomingStandbyRunning(),
    notificationsAllowed = standbyService != null && CallStandbyService.notificationsAvailable(app),
)

suspend fun CallRuntime.resumeAutoAnswer(): CallActionResult = onMain { saveAutoPause(null) }

internal suspend fun CallRuntime.saveAutoPause(until: Long?): CallActionResult {
    if (autoPauseWriting) return fail(CallMsg.AUTO_ANSWER_SAVING())
    autoPauseWriting = true
    if (until != null) {
        // Existing calls handled by AI stay connected; a pending auto-answer is left alone.
        if (work?.let { it.automatic && !it.answerSent } == true) {
            cancelWork(CallMsg.AUTO_PAUSED_SYSTEM_HANDLES())
        }
        liveCalls().filter { it.phase == CallPhase.RINGING }.forEach { it.autoTried = true }
    }
    val saved = try {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching {
                synchronized(settings) {
                    settings.save(settings.state.value.copy(autoAnswerPausedUntilMs = until))
                }
            }.isSuccess
        }
    } finally {
        autoPauseWriting = false
        publish()
    }
    return if (!saved) fail(CallMsg.AUTO_PAUSE_SAVE_FAILED())
    else ok(if (until == null) CallMsg.AUTO_ANSWER_RESUMED() else CallMsg.AUTO_ANSWER_PAUSED_DONE())
}
