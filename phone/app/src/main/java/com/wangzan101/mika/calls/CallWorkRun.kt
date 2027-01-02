package com.wangzan101.mika.calls

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.util.Log
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.R
import com.wangzan101.mika.voice.cascade.CallUse
import com.wangzan101.mika.voice.cascade.CascadeCallProvider
import com.wangzan101.mika.calls.persona.PersonaCalls
import com.wangzan101.mika.calls.persona.PersonaPrompt
import com.wangzan101.mika.voice.model.VoiceErrorCategory
import com.wangzan101.mika.voice.model.VoiceModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.mika.calls.CallRuntime.CallProblem
import com.wangzan101.mika.calls.CallRuntime.MediaStage
import com.wangzan101.mika.calls.CallRuntime.Work
import com.wangzan101.mika.calls.CallRuntime.Companion.MAX_MEDIA_DIAGNOSTICS
import com.wangzan101.mika.calls.CallRuntime.Companion.FAREWELL_ENDING
import com.wangzan101.mika.calls.CallRuntime.Companion.TOKEN

// 电话运行时:一次 AI 通话的执行、唤醒锁与取消
internal fun CallRuntime.startWork(attempt: Work) {
    check(work == null)
    work = attempt
    detail = CallText.raw(app.getString(
        if (attempt.automatic) R.string.calls_answer_pending else R.string.calls_notification_preparing,
    ))
    if (attempt.automatic) {
        attempt.autoDelayEndsAt = SystemClock.elapsedRealtime() + attempt.config.autoAnswerDelaySeconds * 1_000L
    }
    attempt.job = scope.launch(start = CoroutineStart.LAZY) { runWork(attempt) }
    publish()
    attempt.job?.start()
}

internal suspend fun CallRuntime.waitAutoAnswerDelay(w: Work) {
    while (w.automatic) {
        val remaining = (w.autoDelayEndsAt ?: break) - SystemClock.elapsedRealtime()
        if (remaining <= 0L) break
        withTimeoutOrNull(minOf(1_000L, remaining)) { w.skipAutoDelay.await() }
        publish()
    }
    w.autoDelayEndsAt = null
    detail = CallText.raw(app.getString(R.string.calls_notification_answer_preparing))
    publish()
}

/** A user-confirmed outgoing attempt owns a temporary lease, independent of auto-answer. */
internal suspend fun CallRuntime.ensureOutgoingForegroundService(w: Work) {
    if (standbyService == null) {
        if (!requestCallForegroundService(incoming = false)) {
            throw CallProblem(standbyStartError ?: CallMsg.OUTGOING_SERVICE_NOT_STARTED())
        }
        if (!awaitCallForegroundReady(
                isStarting = { standbyStarting },
                isReady = { work === w && standbyService?.leaseAvailable == true },
            )) {
            throw CallProblem(standbyStartError ?: CallMsg.OUTGOING_SERVICE_UNCONFIRMED())
        }
    }
    requireOutgoingForegroundService(w)
}

internal fun CallRuntime.requireOutgoingForegroundService(w: Work) {
    val leaseReady = standbyService?.leaseAvailable == true && CallStandbyService.notificationsAvailable(app)
    if (work !== w || !leaseReady || !hasOutgoingForegroundWork()) {
        throw CallProblem(standbyStartError ?: CallMsg.OUTGOING_SERVICE_UNAVAILABLE())
    }
}

internal suspend fun CallRuntime.runWork(w: Work) {
    try {
        if (!notifications.show(w.id, detail?.display().orEmpty(), ringing = w.direction == CallDirection.INCOMING)) {
            throw CallProblem(CallMsg.NEED_CALL_NOTIFICATIONS())
        }
        if (!interactiveForeground()) acquireCallWakeLock(w, 20_000L)
        if (w.direction == CallDirection.OUTGOING) ensureOutgoingForegroundService(w)
        if (w.automatic) waitAutoAnswerDelay(w)
        prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
        validateTarget(w)
        val helper = shell ?: throw CallProblem(CallMsg.HELPER_NOT_CONNECTED())
        val migrated = realtimeController.migrated
        val standard = standardCalls
        // 标准通话:所属任务的状态每轮作为尾随附注给电话前台,系统提示保持字节不变
        val languageTag = callLanguageTag()
        val ownerBackground = w.ownerTask?.let { PhoneDesk.background(it, languageTag = languageTag) }
        // 通话人设(AI 电话 › 通话人设):只用于中文电话,读不出或选了「不用人设」时不用。外拨带任务的标准通话预备台词、选句,只接对 Mika 说的话
        val persona = if (CallPolicy.isChineseLanguage(languageTag)) withContext(Dispatchers.IO) { personas.snapshot() }?.takeIf { it.enabled } else null
        val planner = if (standard && persona != null && w.direction == CallDirection.OUTGOING) {
            w.task?.let { withContext(Dispatchers.IO) { PersonaCalls.planner(app, persona, it) } }
        } else null
        w.planner = planner
        planner?.start()
        val provider = if (standard) CascadeCallProvider(cascade, CallUse.Phone, background = ownerBackground,
            meter = w.ownerConversationId?.let(app.conversations::meter), planner = planner,
            ignoreMarks = if (persona != null) PersonaPrompt.IGNORE_MARKS else emptyList()) else if (migrated) {
            try {
                realtimeController.callProvider()
            } catch (e: VoiceModelError) {
                throw CallProblem(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL())
            }
        } else ProfileRealtimeProvider()
        val profile = if (migrated) {
            activeVoiceProfile()
        } else {
            voiceProfiles.get(w.config.activeVoiceProfileId)
                ?: throw CallProblem(CallMsg.VOICE_CONFIG_UNAVAILABLE_RESELECT())
        }
        val credentials = if (standard) VolcRealtimeCredentials() else if (migrated) {
            try {
                realtimeController.callCredentials()
            } catch (e: VoiceModelError) {
                throw CallProblem(CallMsg.VOICE_CREDENTIALS_UNAVAILABLE())
            }
        } else {
            withContext(Dispatchers.IO) { voiceProfiles.credentials(profile.id) }
                ?: throw CallProblem(CallMsg.VOICE_CREDENTIALS_UNAVAILABLE())
        }
        if (!probeAudio()) throw CallProblem(audioDetail ?: CallMsg.TWO_WAY_AUDIO_UNAVAILABLE())
        if (shell !== helper || w.config.audioMode != settings.state.value.audioMode) {
            throw CallProblem(CallMsg.AUDIO_SETUP_CHANGED_RETRY())
        }
        validateTarget(w)
        val ownerRules = withContext(Dispatchers.IO) {
            runCatching { instructions.promptSnapshot() }
                .getOrElse { throw CallProblem(CallMsg.INSTRUCTIONS_UNREADABLE()) }
        }
        validateTarget(w)
        // 现有电话提示在前,电话前台说明在后;实时通话把开场时所属任务的状态写进提示,之后变了再推
        val basePrompt = PhoneDesk.systemPrompt(
            CallPolicy.prompt(w.config.systemPrompt, w.direction, ownerRules, task = w.task, languageTag = languageTag) + CallRuntime.phoneDtmfPrompt(languageTag),
            task = w.task.takeIf { w.direction == CallDirection.OUTGOING },
            openingOwnerTask = if (standard) null else PhoneDesk.renderOwnerTask(w.ownerTask?.value, languageTag = languageTag),
            canCue = PhoneDesk.canCue(standard, profile.protocol),
            languageTag = languageTag,
        )
        // 人设接在电话提示后面;实时语音的提示有长度限制,放不下就照常不带人设
        val personaPrompt = persona?.let { basePrompt + PersonaPrompt.systemBlock(it, standard, outgoing = w.direction == CallDirection.OUTGOING) }
        val systemPrompt = when {
            personaPrompt == null || standard -> personaPrompt ?: basePrompt
            runCatching { provider.validate(profile, personaPrompt, enablePhoneDtmf = true) }.isSuccess -> personaPrompt
            else -> basePrompt
        }
        try {
            provider.validate(profile, systemPrompt, enablePhoneDtmf = true)
        } catch (_: IllegalArgumentException) {
            throw CallProblem(CallMsg.CONFIG_OR_TASK_INVALID())
        } catch (_: VoiceModelError) {
            throw CallProblem(CallMsg.VOICE_CONFIG_UNAVAILABLE_NO_AI())
        }
        val session = startCallSession(
            direction = w.direction,
            connect = {
                validateSessionTarget(w, helper)
                w.mediaStage = MediaStage.VOLC_CONNECT
                val connected = withTimeoutOrNull(5_000L) {
                    provider.connect(profile, credentials, systemPrompt, enablePhoneDtmf = true, languageTag = languageTag)
                        .also { w.session = it } // Adopt before the timeout/cancellation boundary.
                } ?: throw CallProblem(CallMsg.VOICE_CONNECT_TIMEOUT())
                if (!connected.setMuted(true)) throw CallProblem(CallMsg.VOICE_NOT_READY())
                validateSessionTarget(w, helper)
                connected
            },
            awaitCarrier = {
                if (!withContext(Dispatchers.IO) { access.ready() }) {
                    armed = false
                    throw CallProblem(CallMsg.TELECOM_UNAVAILABLE_NO_AI())
                }
                prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
                val ringingCall = w.track
                if (w.automatic && ringingCall != null && (ringingCall.initialRingPolicy?.incomingScope == IncomingScope.STRANGERS ||
                        settings.state.value.incomingScope == IncomingScope.STRANGERS)) {
                    val number = ringingCall.number
                    if (number == null || !isUnsavedNumber(number) || ringingCall.number != number) {
                        throw CallProblem(CallText.raw(app.getString(R.string.calls_strangers_note)))
                    }
                }
                validateTarget(w)
                w.mediaStage = MediaStage.TELECOM_CONNECT
                if (w.direction == CallDirection.INCOMING) {
                    val target = w.track ?: throw CallProblem(CallMsg.INCOMING_ENDED())
                    w.answerSent = true
                    w.telecomActionIssued = true
                    detail = CallMsg.WAITING_ANSWER_CONFIRM()
                    if (runCatching { target.call.answer(VideoProfile.STATE_AUDIO_ONLY) }.isFailure) {
                        throw CallProblem(CallMsg.ANSWER_NOT_SENT())
                    }
                    publish()
                } else {
                    if (liveCalls().isNotEmpty() || managedCallPresent() != false) throw CallProblem(CallMsg.BUSY_NOT_DIALED())
                    val sim = w.sim ?: throw CallProblem(CallMsg.NO_SIM())
                    val number = w.requestedNumber ?: throw CallProblem(CallMsg.NO_NUMBER())
                    // Recheck the chosen account before placing the call; Telecom must not fall
                    // back to another SIM if the selection disappeared during preparation.
                    readSims()
                    if (w.lockedDialTicket != null && !withContext(Dispatchers.IO) { access.ready() }) {
                        armed = false
                        throw CallProblem(CallMsg.TELECOM_UNAVAILABLE_LOCKED())
                    }
                    if (sims.none { it.handle == sim.handle }) throw CallProblem(CallMsg.SELECTED_SIM_GONE())
                    prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
                    if (liveCalls().isNotEmpty() || managedCallPresent() != false) throw CallProblem(CallMsg.BUSY_NOT_DIALED())
                    if (isEmergency(number) != false) throw CallProblem(CallMsg.NUMBER_UNCONFIRMED_SAFE())
                    val extras = Bundle().apply {
                        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim.handle)
                        putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, Bundle().apply { putString(TOKEN, w.id) })
                    }
                    validateLockedDial(w)
                    requireOutgoingForegroundService(w)
                    w.placed = true
                    w.telecomActionIssued = true
                    val issued = try {
                        checkNotNull(telecom).placeCall(Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null), extras)
                        true
                    } catch (_: SecurityException) {
                        false
                    } catch (_: RuntimeException) {
                        false
                    }
                    lockedDial?.takeIf { it.ticket === w.lockedDialTicket }?.let {
                        finishLockedDial(it, if (issued) CallMsg.WAITING_LOCKED_DIAL_CONFIRM() else CallMsg.LOCKED_DIAL_REJECTED())
                    }
                    if (!issued) {
                        throw CallProblem(CallMsg.DIAL_REJECTED())
                    }
                    if (!waitFor(CallPolicy.DIAL_TIMEOUT_MS) { w.track != null }) {
                        throw CallProblem(CallMsg.NO_DIAL_CALLBACK())
                    }
                }
                val limit = if (w.direction == CallDirection.INCOMING) CallPolicy.CONTROL_TIMEOUT_MS else 55_000L
                if (!waitFor(limit) { w.track?.phase == CallPhase.ACTIVE }) {
                    throw CallProblem(CallMsg.CONNECT_UNCONFIRMED())
                }
                val target = w.track ?: throw CallProblem(CallMsg.ENDED())
                if (!carrierCall(target.call) || liveCalls().singleOrNull() !== target) {
                    throw CallProblem(CallMsg.UNSAFE_TAKEOVER())
                }
                w.activeAt = System.currentTimeMillis()
                w.activeElapsed = SystemClock.elapsedRealtime()
                acquireCallWakeLock(w)
                w.bridging = true
                detail = CallMsg.CONNECTED_BRIDGING()
                publish()
            },
        )
        runAudio(w, helper, session, pushOwnerTask = !standard, canCue = PhoneDesk.canCue(standard, profile.protocol))
    } catch (e: CancellationException) {
        // Coroutine cancellation may carry a secondary descriptor-close exception.
        if (BuildConfig.DEBUG) e.suppressed.take(MAX_MEDIA_DIAGNOSTICS).forEach { debugMediaException(w, it) }
        throw e
    } catch (e: CallProblem) {
        debugMediaException(w, e)
        w.stopReason.record(e.text)
    } catch (e: CallMediaFailure) {
        debugMediaException(w, e)
        w.audioFailed = true
        if (w.stopReason.value == null) {
            w.stopReason.record(shellAudioFailure(w) ?: e.text)
        }
    } catch (e: VolcRealtimeException) {
        debugMediaException(w, e)
        w.stopReason.record(when (e.kind) {
            VolcRealtimeException.Kind.AUTH -> CallMsg.VOICE_AUTH_REJECTED()
            VolcRealtimeException.Kind.RATE_LIMITED -> CallMsg.VOICE_QUOTA_REACHED()
            VolcRealtimeException.Kind.TIMEOUT, VolcRealtimeException.Kind.NETWORK -> CallMsg.VOICE_CONNECTION_UNAVAILABLE()
            VolcRealtimeException.Kind.BACKPRESSURE -> CallMsg.VOICE_BACKPRESSURE()
            else -> CallMsg.VOICE_SERVICE_STOPPED()
        })
    } catch (e: VoiceModelError) {
        debugMediaException(w, e)
        w.stopReason.record(when (e.category) {
            VoiceErrorCategory.AUTH_FAILED -> CallMsg.VOICE_AUTH_REJECTED()
            VoiceErrorCategory.RATE_LIMITED -> CallMsg.VOICE_QUOTA_REACHED()
            VoiceErrorCategory.TIMEOUT, VoiceErrorCategory.NETWORK -> CallMsg.VOICE_CONNECTION_UNAVAILABLE()
            else -> CallMsg.VOICE_SERVICE_STOPPED()
        })
    } catch (e: Exception) {
        debugMediaException(w, e)
        if (w.mediaStage == MediaStage.SHELL_OPEN || w.mediaStage == MediaStage.PCM_BRIDGE) w.audioFailed = true
        w.stopReason.record(CallMsg.AUDIO_CONNECT_FAILED())
    } finally {
        withContext(NonCancellable) {
            w.mediaStage = MediaStage.RELEASE
            runCatching { w.session?.close() }.onFailure { debugMediaException(w, it) }
            w.planner?.close()
            val restored = try { restoreAudio(w) } finally { releaseCallWakeLock(w) }
            if (w.stopReason.value == FAREWELL_ENDING) {
                val target = w.track
                val ended = target != null && (confirmedEnded(target) ||
                    waitFor(CallPolicy.CONTROL_TIMEOUT_MS) { confirmedEnded(target) } || confirmedEnded(target))
                w.stopReason.refine(FAREWELL_ENDING, if (ended) CallMsg.FAREWELL_ENDED()
                    else CallMsg.FAREWELL_UNCONFIRMED())
            }
            val reason = w.stopReason.value ?: CallMsg.AI_EXITED()
            if (BuildConfig.DEBUG) w.mediaCounters.playbackDiagnostic()?.let { Log.d("MikaCallMedia", "playback $it") }
            w.track?.let {
                if (w.telecomActionIssued) {
                    val answeredByAi = w.aiActive && w.direction == CallDirection.INCOMING
                    val summaryRequested = settings.state.value.summaryEnabled && w.transcript.isNotEmpty()
                    val record = CallRecord(w.id, it.number, w.direction, w.activeAt ?: it.createdAt,
                        System.currentTimeMillis(), reason.model, w.transcript.toList(), task = w.task, resultText = reason,
                        audioReport = w.mediaCounters.recordReport(), audioFailed = w.audioFailed,
                        summaryStatus = if (summaryRequested) SummaryStatus.PENDING else SummaryStatus.NOT_REQUESTED)
                    scope.launch {
                        records.append(record)
                        if (answeredByAi) notifications.completed(w.id, record.number, w.direction,
                            summaryPending = summaryRequested)
                        if (w.aiActive) askAudioCheckOnce(w.id)
                        if (summaryRequested) summarizeCall(w.id, record.transcript)
                    }
                }
            }
            if (work === w) {
                lockedDial?.takeIf { it.ticket === w.lockedDialTicket }?.let {
                    finishLockedDial(it, reason, cancelUnplacedWork = false)
                }
                work = null
                detail = if (restored) reason else CallMsg.AUDIO_RESTORE_UNCONFIRMED(reason)
                if (w.lockedDialTicket != null) lockedDialDetail = detail
                stopBackgroundStandbyIfUnneeded()
                if (w.telecomActionIssued && w.track?.phase == CallPhase.ACTIVE) notifications.handoff()
                else notifications.clear()
                publish()
            }
            w.result.complete(fail(detail ?: reason))
            w.cleaned.complete(restored)
        }
    }
}

/** Only a pending AI attempt or active call can hold a timed partial wake lock. */
internal fun CallRuntime.acquireCallWakeLock(w: Work, timeoutMs: Long = CallStandbyPolicy.activeWakeBudgetMs(w.config.maxCallSeconds)) {
    releaseCallWakeLock(w)
    runCatching { w.wakeLock = app.timedPartialWakeLock("Galaxy:ActiveCall", timeoutMs) }
        .onFailure { debugMediaException(w, it) }
}

/** 不计数、到点自己放开的 CPU 锁(不点亮屏幕);拿不到电源服务时为 null,acquire 出错照常抛出。 */
internal fun Context.timedPartialWakeLock(tag: String, timeoutMs: Long): PowerManager.WakeLock? {
    val power = getSystemService(PowerManager::class.java) ?: return null
    return power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply {
        setReferenceCounted(false)
        acquire(timeoutMs)
    }
}

internal fun CallRuntime.releaseCallWakeLock(w: Work) {
    val lock = w.wakeLock ?: return
    w.wakeLock = null
    runCatching { if (lock.isHeld) lock.release() }.onFailure { debugMediaException(w, it) }
}

internal fun CallRuntime.cancelWork(reason: CallText): Work? {
    val active = work ?: return null
    active.stopReason.record(reason)
    active.track?.suppressed = true
    active.job?.cancel()
    publish()
    return active
}

internal suspend fun CallRuntime.awaitCleanup(w: Work?): Boolean =
    w == null || withTimeoutOrNull(CallPolicy.CONTROL_TIMEOUT_MS) { w.cleaned.await() } == true

internal suspend fun CallRuntime.awaitResult(w: Work): CallActionResult = try {
    w.result.await()
} catch (e: CancellationException) {
    if (!w.telecomActionIssued && !w.automatic && work === w) cancelWork(CallMsg.OPERATION_CANCELED())
    throw e
}

internal suspend fun CallRuntime.waitFor(timeout: Long, test: () -> Boolean): Boolean =
    withTimeoutOrNull(timeout) { changes.first { test() }; true } == true
