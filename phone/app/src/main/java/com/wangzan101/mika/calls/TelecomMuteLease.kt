package com.wangzan101.mika.calls

import com.wangzan101.mika.device.DeviceProfiles
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread policy only. Runtime binds the lease to a single Call and its InCallService. */
internal class TelecomMuteLease private constructor(
    private val originalMuted: Boolean,
    /** 本机静音会连注入上行一起静掉(见 [com.wangzan101.mika.core.device.VendorFamily.callMuteSilencesInjectedUplink]):不去静音手机麦克风,也不要求 Telecom 确认静音。 */
    private val keepMicOpen: Boolean = false,
) {
    enum class Release {
        PRESERVE, VERIFY_OVERRIDE, REQUEST_UNMUTE, VERIFY_UNMUTED;

        fun confirmed(sameCall: Boolean, telecomMuted: Boolean?, hardwareMuted: Boolean?): Boolean = when (this) {
            PRESERVE, VERIFY_OVERRIDE -> !sameCall || telecomMuted != null && telecomMuted == hardwareMuted
            REQUEST_UNMUTE, VERIFY_UNMUTED -> hardwareMuted == false && (!sameCall || telecomMuted == false)
        }
    }

    val needsMuteRequest: Boolean get() = !keepMicOpen && !originalMuted
    private var muteRequested = false
    private var telecomAcknowledged = originalMuted
    private var relinquished = false
    private var releasing = false

    fun markMuteRequested() {
        check(needsMuteRequest && !muteRequested && !releasing)
        muteRequested = true
    }

    /** False after an acknowledged mute means Telecom or the user took back control. */
    fun observeTelecomMute(muted: Boolean): Boolean {
        if (releasing || relinquished) return false
        if (muted) {
            telecomAcknowledged = true
        } else if (telecomAcknowledged) {
            relinquished = true
            return true
        }
        return false
    }

    fun isConfirmed(telecomMuted: Boolean?, hardwareMuted: Boolean?): Boolean =
        !releasing && !relinquished && (keepMicOpen || telecomAcknowledged && telecomMuted == true && hardwareMuted == true)

    fun beginRelease(sameCall: Boolean): Release {
        val alreadyReleasing = releasing
        releasing = true
        return when {
            relinquished -> Release.VERIFY_OVERRIDE
            !muteRequested -> Release.PRESERVE
            sameCall && !alreadyReleasing -> Release.REQUEST_UNMUTE
            else -> Release.VERIFY_UNMUTED
        }
    }

    companion object {
        fun fromBaseline(
            telecomMuted: Boolean?,
            hardwareMuted: Boolean?,
            keepMicOpen: Boolean = DeviceProfiles.family.callMuteSilencesInjectedUplink,
        ): TelecomMuteLease? =
            if (keepMicOpen) TelecomMuteLease(originalMuted = false, keepMicOpen = true)
            else telecomMuted?.takeIf { it == hardwareMuted }?.let { TelecomMuteLease(it) }
    }
}

/** Android 14+ sends the legacy audio state on bind, then has a dedicated mute callback. */
internal class TelecomMuteState(private val dedicatedMuteCallback: Boolean) {
    enum class Source { LEGACY_AUDIO, MUTE_CALLBACK }
    enum class Update { CHANGED, DUPLICATE, IGNORED_LEGACY }

    var value: Boolean? = null
        private set

    fun update(source: Source, muted: Boolean): Update {
        // A later route/audio snapshot is not authoritative for mute on Android 14+.
        if (dedicatedMuteCallback && source == Source.LEGACY_AUDIO && value != null) return Update.IGNORED_LEGACY
        if (value == muted) return Update.DUPLICATE
        value = muted
        return Update.CHANGED
    }

    fun reset() {
        value = null
    }
}

/** An allowlist maps known shell outcomes to fixed diagnostics; no raw shell string leaves here. */
internal fun shellAudioStopDiagnostic(reason: String?): CallText? = when (val code = reason?.trim()) {
    "Handset microphone was unmuted." -> CallMsg.HANDSET_UNMUTED()
    "Cellular audio mode ended.", "Cellular audio ended." -> CallMsg.CELLULAR_AUDIO_ENDED()
    "Downlink consumer stopped draining audio." -> CallMsg.DOWNLINK_BLOCKED()
    "Android silenced the cellular audio capture." -> CallMsg.CAPTURE_SILENCED()
    "Uplink playback stopped accepting audio." -> CallMsg.UPLINK_STALLED()
    "Helper released.", "Call audio owner died." -> CallMsg.HELPER_RELEASED_AUDIO()
    else -> when {
        code == null -> null
        code.startsWith("Downlink read failed (") -> CallMsg.DOWNLINK_READ_FAILED()
        code.startsWith("Uplink write failed (") -> CallMsg.UPLINK_WRITE_FAILED()
        code.startsWith("Uplink flush failed:") -> CallMsg.UPLINK_FLUSH_FAILED()
        code.startsWith("Uplink did not route to the telephony device (") ||
            code.startsWith("Uplink unexpectedly routed to device type ") -> CallMsg.UPLINK_NOT_ROUTED()
        code.startsWith("Downlink unexpectedly routed to device type ") -> CallMsg.DOWNLINK_NOT_ROUTED()
        else -> null
    }
}

/** 电话音频路由的数值摘要:后端、收音(rx)/发音(tx)设备类型码(AudioDeviceInfo.TYPE_*,-1 未知)、系统采集格式。 */
internal fun shellAudioRoute(mode: Int, rxDevice: Int, txDevice: Int, deviceRate: Int, deviceChannels: Int): String {
    val backend = when (mode) { 1 -> "direct"; 2 -> "redirect"; else -> "mode $mode" }
    val capture = if (deviceRate > 0) ", capture ${deviceRate}Hz/${deviceChannels}ch" else ""
    return "($backend, rx type $rxDevice, tx type $txDevice$capture)"
}

internal data class TelecomMuteBaseline(
    val cellularModeReady: Boolean,
    val telecomMuted: Boolean?,
    val hardwareMuted: Boolean?,
    val observationRevision: Long,
)

/**
 * Before owning mute, wait for a settled cellular route and an authoritative baseline.
 * Equal false callbacks still indicate initialization activity and restart the stable interval.
 * This never suppresses an unmute after a lease has acknowledged mute, and never retries setMuted.
 */
internal suspend fun awaitTelecomMuteBaseline(
    isCurrent: () -> Boolean,
    nowMs: () -> Long,
    sample: () -> TelecomMuteBaseline,
): TelecomMuteLease {
    var stableSince: Long? = null
    var previous: TelecomMuteBaseline? = null
    var observedMutedBaseline = false
    return withTimeoutOrNull(1_500L) {
        while (true) {
            if (!isCurrent()) throw CallMediaFailure(CallMsg.IDENTITY_CHANGED_NO_AUDIO())
            val state = sample()
            // An already-muted handset remains the owner's decision. If it is unmuted
            // while we are still waiting, do not claim the new false baseline and remute it.
            if (observedMutedBaseline && (state.telecomMuted == false || state.hardwareMuted == false)) {
                throw CallMediaFailure(CallMsg.UNMUTED_BEFORE_TAKEOVER())
            }
            if (state.telecomMuted == true && state.hardwareMuted == true) observedMutedBaseline = true
            val baseline = TelecomMuteLease.fromBaseline(state.telecomMuted, state.hardwareMuted)
            if (!state.cellularModeReady || baseline == null) {
                stableSince = null
                previous = null
            } else {
                val now = nowMs()
                if (previous != state || stableSince == null) stableSince = now
                previous = state
                if (now - (stableSince ?: now) >= 250L) return@withTimeoutOrNull baseline
            }
            delay(25L)
        }
        @Suppress("UNREACHABLE_CODE") null
    } ?: throw CallMediaFailure(CallMsg.MUTE_NOT_STABLE())
}
