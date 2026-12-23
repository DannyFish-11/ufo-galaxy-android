package com.wangzan101.mika.calls

import com.wangzan101.mika.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import com.wangzan101.mika.calls.CallRuntime.Tracked
import com.wangzan101.mika.calls.CallRuntime.Work
import com.wangzan101.mika.calls.CallRuntime.Companion.CALL_CHANGED

// 电话运行时:拨号、接听、按键、挂断与接管
/** [ownerConversationId]:发起这通电话的任务所在的对话;这时就认定这件任务,电话里的前台读它的状态。 */
suspend fun CallRuntime.dial(
    number: String,
    simId: String? = null,
    task: CallTaskBrief? = null,
    ownerConversationId: String? = null,
): CallActionResult = onMain {
    val taskSnapshot = try {
        task?.validatedSnapshot()
    } catch (e: IllegalArgumentException) {
        return@onMain report(e.callText() ?: CallMsg.TASK_INVALID())
    }
    prerequisite()?.let { return@onMain report(it) }
    if (lockedDial != null) return@onMain report(CallMsg.CANCEL_LOCKED_DIAL_FIRST())
    val normalized = CallPolicy.outgoingNumber(number) ?: return@onMain report(CallMsg.NUMBER_NOT_ALLOWED())
    if (isEmergency(normalized) != false) return@onMain report(CallMsg.NUMBER_UNSAFE())
    if (liveCalls().isNotEmpty() || work != null || managedCallPresent() != false) {
        return@onMain report(CallMsg.BUSY_NOT_DIALED())
    }
    readSims()
    prerequisite()?.let { return@onMain report(it) }
    if (lockedDial != null) return@onMain report(CallMsg.CANCEL_LOCKED_DIAL_FIRST())
    if (liveCalls().isNotEmpty() || work != null || managedCallPresent() != false) {
        return@onMain report(CallMsg.BUSY_NOT_DIALED())
    }
    val config = settings.state.value
    val picked = CallPolicy.chooseOutgoingSim(sims.map { it.info }, simId, config.defaultOutgoingSimId)
        ?: return@onMain report(when {
            simId == null && config.defaultOutgoingSimId != null -> CallMsg.DEFAULT_SIM_GONE()
            sims.isEmpty() -> CallMsg.NO_CARRIER_SIM()
            else -> CallMsg.PICK_SIM()
        })
    val sim = sims.single { it.info.id == picked.id }
    val ownerTask = ownerConversationId?.let { app.taskState.run(it)?.state }
    // 前台派出的任务跑在藏起来的子会话里,前台会话还在时挂回前台,删掉后留在子会话本身
    val ownerConversation = ownerConversationId?.let { app.conversations.availableDeskParent(it) ?: it }
    val attempt = Work(CallDirection.OUTGOING, config, requestedNumber = normalized, sim = sim, task = taskSnapshot,
        ownerTask = ownerTask, ownerConversationId = ownerConversation)
    startWork(attempt)
    awaitResult(attempt)
}

suspend fun CallRuntime.answer(expectedCallId: String? = null): CallActionResult = onMain {
    prerequisite()?.let { return@onMain report(it) }
    val call = liveCalls().singleOrNull()
    if (expectedCallId != null && call?.id != expectedCallId) return@onMain report(CALL_CHANGED)
    if (call == null || call.direction != CallDirection.INCOMING || call.phase != CallPhase.RINGING ||
        call.suppressed || !carrierCall(call.call)) {
        return@onMain report(CallMsg.NO_ANSWERABLE_CALL())
    }
    work?.let {
        if (it.track === call && it.direction == CallDirection.INCOMING && it.stopReason.value == null) {
            // An explicit answer for this exact call takes priority over a scheduled answer.
            if (!it.answerSent) {
                it.manualAnswerRequested = true
                it.autoDelayEndsAt = null
                it.skipAutoDelay.complete(Unit)
                detail = CallText.raw(app.getString(R.string.calls_notification_answer_preparing))
                publish()
            }
            return@onMain awaitResult(it)
        }
        return@onMain report(CallMsg.AI_CALL_IN_PROGRESS())
    }
    val attempt = Work(CallDirection.INCOMING, settings.state.value, track = call, expectedCallId = expectedCallId)
    startWork(attempt)
    awaitResult(attempt)
}

/** Explicitly bound to the displayed carrier call; remains usable after AI handoff. */
suspend fun CallRuntime.sendDtmf(expectedCallId: String, digits: String): CallActionResult = onMain {
    val target = liveCalls().singleOrNull()?.takeIf { it.id == expectedCallId }
        ?: return@onMain fail(CALL_CHANGED)
    val result = sendCallDtmf(target, digits)
    CallActionResult(result.status == "submitted", dtmfMessage(result))
}

internal suspend fun CallRuntime.sendCallDtmf(target: Tracked, digits: String, owner: Work? = null): CallDtmfResult {
    fun owned(): Boolean = settings.state.value.enabled && tracked[target.call] === target &&
        target.phase == CallPhase.ACTIVE && liveCalls().singleOrNull() === target &&
        target.service.tracks(target.call) && carrierCall(target.call) &&
        (owner == null || (work === owner && owner.track === target && owner.bridging &&
            owner.stopReason.value == null && !target.suppressed && sameActiveMuteTarget(owner, target)))
    val result = try {
        dtmf.send(digits, stillOwned = ::owned,
            play = { digit -> target.call.playDtmfTone(digit) },
            stop = { target.call.stopDtmfTone() },
            budget = if (owner != null) target.dtmfBudget else null)
    } catch (cancelled: CancellationException) {
        recordDtmfStatus(target, owner, CallMsg.DTMF_STOPPED())
        throw cancelled
    }
    recordDtmfStatus(target, owner, dtmfMessage(result))
    return result
}

internal fun CallRuntime.recordDtmfStatus(target: Tracked, owner: Work?, message: CallText) {
    // Deliberately keep the keys out of transcript, history, notifications and logs.
    owner?.let { appendTranscript(it.transcript, "system", message.model) }
    if (tracked[target.call] === target && liveCalls().singleOrNull() === target) {
        if (liveTranscriptCallId == target.id) appendTranscript(liveTranscript, "system", message.model)
        if (target.phase == CallPhase.ACTIVE) detail = message
        publish()
    }
}

internal fun CallRuntime.dtmfMessage(result: CallDtmfResult): CallText = when (result.status) {
    "submitted" -> CallMsg.DTMF_SUBMITTED(result.sentDigits)
    "partial" -> CallMsg.DTMF_PARTIAL(result.sentDigits, result.requestedDigits)
    "invalid_digits" -> CallMsg.DTMF_INVALID()
    "busy" -> CallMsg.DTMF_BUSY()
    "budget_exceeded" -> CallMsg.DTMF_BUDGET()
    "unavailable" -> CallMsg.DTMF_UNAVAILABLE()
    else -> CallMsg.DTMF_FAILED()
}

suspend fun CallRuntime.hangup(expectedCallId: String? = null): CallActionResult = onMain {
    if (!settings.state.value.enabled || !armed) return@onMain report(CallMsg.NOT_READY())
    val call = liveCalls().singleOrNull()
    if (expectedCallId != null && call?.id != expectedCallId) return@onMain report(CALL_CHANGED)
    if (call == null || call.phase == CallPhase.DISCONNECTING || !carrierCall(call.call)) {
        return@onMain report(CallMsg.NO_HANGUP_CALL())
    }
    // Shared by local and validated remote hangup; stop keys before waiting for AI cleanup.
    dtmf.cancelPending()
    call.suppressed = true
    val active = cancelWork(CallMsg.USER_HANGUP())
    val cleaned = awaitCleanup(active)
    val endedMessage = if (cleaned) CallMsg.ANDROID_CONFIRMED() else CallMsg.AUDIO_RESTORE_UNCONFIRMED(CallMsg.ANDROID_CONFIRMED())
    if (confirmedEnded(call)) return@onMain ok(endedMessage)
    if (!isCurrentCall(call, expectedCallId) || call.phase == CallPhase.DISCONNECTING) return@onMain report(CALL_CHANGED)
    if (runCatching {
            if (call.phase == CallPhase.RINGING) call.call.reject(false, null) else call.call.disconnect()
        }.isFailure) return@onMain report(CallMsg.HANGUP_NOT_SENT())
    val ended = waitFor(CallPolicy.CONTROL_TIMEOUT_MS) { confirmedEnded(call) } || confirmedEnded(call)
    if (ended) ok(endedMessage) else report(CallMsg.HANGUP_UNCONFIRMED())
}

suspend fun CallRuntime.cancelAutoAnswer(expectedCallId: String? = null): CallActionResult = onMain {
    val current = work
    val target = current?.track
    if (current == null || target == null || !isPendingAutoAnswer(current, target) ||
        !isCurrentCall(target, expectedCallId)) {
        return@onMain fail(CallMsg.NO_AUTO_ANSWER_TO_CANCEL())
    }
    val active = cancelWork(CallMsg.ANSWER_CANCELED())
    if (!awaitCleanup(active)) return@onMain fail(CallMsg.ANSWER_CANCELED_CLEANUP_PENDING())
    if (isCurrentCall(target, expectedCallId) && target.phase == CallPhase.RINGING) ok(CallMsg.ANSWER_CANCELED_STILL_RINGING())
    else ok(CallMsg.ANSWER_CANCELED())
}

suspend fun CallRuntime.takeover(): CallActionResult = takeover(null)

internal suspend fun CallRuntime.takeover(callId: String?): CallActionResult = onMain {
    val current = work
    if (current == null || (callId != null && callId != current.id)) return@onMain fail(CallMsg.AI_CALL_ENDED())
    dtmf.cancelPending()
    current.track?.suppressed = true
    val active = cancelWork(if (current.pendingRing) CallMsg.ANSWER_CANCELED() else CallMsg.HANDED_OFF_TO_DIALER())
    if (awaitCleanup(active)) ok(detail ?: CallMsg.AI_STOPPED())
    else report(CallMsg.AI_STOPPED_AUDIO_UNCONFIRMED())
}
