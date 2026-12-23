package com.wangzan101.mika.calls

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Credentials are encrypted together; never put decrypted fields in a state flow or an error. */
class CallSettings(
    private val prefs: SharedPreferences,
    private val cipher: KeyCipher = KeystoreKeyCipher("mika-volc-realtime-calls"),
) {
    private val mutable = MutableStateFlow(read())
    val state = mutable.asStateFlow()
    internal val credentialsRevision = MutableStateFlow(0L)

    @Synchronized
    fun save(config: CallConfig): CallConfig {
        val defaults = CallConfig()
        val previous = mutable.value
        requireCall(config.defaultOutgoingSimId == null || CallPolicy.isRememberedSimId(config.defaultOutgoingSimId)) {
            CallMsg.SIM_INVALID()
        }
        requireCall(config.allowedIncomingNumbers.size <= CallPolicy.MAX_ALLOWED_NUMBERS) { CallMsg.ALLOWED_NUMBERS_MAX() }
        val numbers = config.allowedIncomingNumbers.map {
            (CallPolicy.incomingNumber(it) ?: throw CallInvalid(CallMsg.ALLOWED_NUMBER_INVALID()))
        }.distinctBy(CallPolicy::incomingMatchKey).toSet()
        requireCall(config.bypassIncomingNumbers.size <= CallPolicy.MAX_ALLOWED_NUMBERS) { CallMsg.BYPASS_NUMBERS_MAX() }
        val bypass = config.bypassIncomingNumbers.map {
            (CallPolicy.incomingNumber(it) ?: throw CallInvalid(CallMsg.BYPASS_NUMBER_INVALID()))
        }.distinctBy(CallPolicy::incomingMatchKey).toSet()
        requireCall(config.greeting.length <= CallPolicy.MAX_GREETING_CHARS) { CallMsg.GREETING_TOO_LONG() }
        requireCall(config.systemPrompt.length <= CallPolicy.MAX_PROMPT_CHARS) { CallMsg.PROMPT_TOO_LONG() }
        requireCall(Regex("[A-Za-z0-9_-]{1,100}").matches(config.activeVoiceProfileId)) { CallMsg.VOICE_PROFILE_INVALID() }
        val speaker = config.speaker.trim().ifBlank { defaults.speaker }
        requireCall(speaker.length <= CallPolicy.MAX_SPEAKER_CHARS && speaker.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_-" }) {
            CallMsg.SPEAKER_ID_INVALID()
        }
        val next = config.copy(
            allowedIncomingNumbers = numbers,
            bypassIncomingNumbers = bypass,
            autoAnswerPausedUntilMs = config.autoAnswerPausedUntilMs?.takeIf { it > System.currentTimeMillis() },
            autoAnswer = config.enabled && config.autoAnswer,
            backgroundStandbyAuthorized = previous.backgroundStandbyAuthorized && config.enabled && config.autoAnswer,
            autoAnswerDelaySeconds = config.autoAnswerDelaySeconds.coerceIn(
                CallConfig.MIN_AUTO_ANSWER_DELAY_SECONDS, CallConfig.MAX_AUTO_ANSWER_DELAY_SECONDS,
            ),
            maxCallSeconds = CallPolicy.clampCallSeconds(config.maxCallSeconds),
            greeting = config.greeting.trim(), // An explicitly empty greeting is different from a missing preference.
            systemPrompt = config.systemPrompt.trim(),
            speaker = speaker,
            credentialsConfigured = config.credentialsConfigured,
        )
        val committed = prefs.edit()
            .putBoolean("enabled", next.enabled)
            .putBoolean("summary_enabled", next.summaryEnabled)
            .putBoolean("record_audio", next.recordAudio)
            .putBoolean("audio_check_failed", next.audioCheckFailed)
            .putBoolean("auto_answer", next.autoAnswer)
            .putBoolean(BACKGROUND_AUTHORIZED, next.backgroundStandbyAuthorized)
            .putInt("auto_answer_delay_seconds", next.autoAnswerDelaySeconds)
            .putString("default_outgoing_sim_id", next.defaultOutgoingSimId)
            .putBoolean("allow_all", next.incomingScope == IncomingScope.ALL)
            .putString("incoming_scope", next.incomingScope.name)
            .putBoolean(SCOPE_CHOSEN, true)
            .putStringSet("incoming_types", next.allowedCallTypes.map { it.name }.toSet())
            .putStringSet("allowlist", numbers)
            .putStringSet("bypass_incoming", bypass)
            .putLong("auto_answer_paused_until_ms", next.autoAnswerPausedUntilMs ?: 0L)
            .putInt("max_seconds", next.maxCallSeconds)
            .putString("audio_mode", next.audioMode.name)
            .putString("greeting", next.greeting)
            .putString("prompt", next.systemPrompt)
            .putString("speaker", next.speaker)
            .putString("active_voice_profile_id", next.activeVoiceProfileId)
            .commit()
        // A failed write may not leave auto-answer running with a policy the user tried to change.
        mutable.value = if (committed) next else previous.copy(enabled = next.enabled && previous.enabled, autoAnswer = false, backgroundStandbyAuthorized = false)
        checkCall(committed) { CallMsg.SETTINGS_SAVE_FAILED() }
        return next
    }

    /** After migration the catalog owns whether the call voice has credentials; mirrored here for every gate. */
    @Synchronized
    internal fun mirrorRealtimeState(credentialsConfigured: Boolean) {
        val previous = mutable.value
        if (previous.credentialsConfigured == credentialsConfigured) return
        save(previous.copy(credentialsConfigured = credentialsConfigured))
    }

    /**
     * 第一通 AI 接打的电话结束后问一次「双方声音正常吗？」:每次安装只问一次。
     * 返回 true 表示这次该问(并已记下问过)。
     */
    @Synchronized
    internal fun claimAudioCheck(): Boolean =
        !prefs.getBoolean(AUDIO_CHECK_ASKED, false) && prefs.edit().putBoolean(AUDIO_CHECK_ASKED, true).commit()

    /** Called only by the foreground standby action. A live service is checked separately. */
    @Synchronized
    internal fun authorizeBackgroundStandby(): Boolean {
        val config = mutable.value
        if (!config.enabled || !config.autoAnswer || !config.credentialsConfigured) return false
        if (config.backgroundStandbyAuthorized) return true
        if (!prefs.edit().putBoolean(BACKGROUND_AUTHORIZED, true).commit()) return false
        mutable.value = config.copy(backgroundStandbyAuthorized = true)
        return true
    }

    @Synchronized
    internal fun readLegacyCredentials(): VolcRealtimeCredentials? {
        val stored = prefs.getString(CREDENTIALS, null) ?: return null
        val bytes = cipher.decrypt(Base64.decode(stored, Base64.NO_WRAP))
        return try {
            val fields = bytes.toString(Charsets.UTF_8).split('\n')
            if (fields.size != 3) return null
            VolcRealtimeCredentials(apiKey = fields[0], appId = fields[1], accessKey = fields[2]).takeIf { it.valid }
        } finally {
            bytes.fill(0)
        }
    }

    private fun read(): CallConfig = runCatching {
        val defaults = CallConfig()
        val enabled = prefs.getBoolean("enabled", false)
        CallConfig(
            enabled = enabled,
            autoAnswer = enabled && prefs.getBoolean("auto_answer", false),
            backgroundStandbyAuthorized = enabled && prefs.getBoolean("auto_answer", false) &&
                prefs.getBoolean(BACKGROUND_AUTHORIZED, false),
            autoAnswerDelaySeconds = prefs.getInt("auto_answer_delay_seconds", defaults.autoAnswerDelaySeconds)
                .coerceIn(CallConfig.MIN_AUTO_ANSWER_DELAY_SECONDS, CallConfig.MAX_AUTO_ANSWER_DELAY_SECONDS),
            defaultOutgoingSimId = prefs.getString("default_outgoing_sim_id", null),
            incomingScope = (prefs.getString("incoming_scope", null)?.let { name ->
                IncomingScope.entries.find { it.name == name } ?: IncomingScope.LIST
            } ?: when {
                // 早期版本只存了 allow_all:存过设置的沿用名单,从没存过的用新默认(陌生号码)
                prefs.getBoolean("allow_all", false) -> IncomingScope.ALL
                prefs.contains("allow_all") -> IncomingScope.LIST
                else -> defaults.incomingScope
            }).let { scope ->
                // 旧版默认「只接名单」又从没填过号码:那是旧默认值,不是用户的选择,按新默认(陌生号码)。这版起存过一次就照存的来
                val emptyOldDefault = scope == IncomingScope.LIST && !prefs.contains(SCOPE_CHOSEN) &&
                    prefs.getStringSet("allowlist", emptySet()).isNullOrEmpty()
                if (emptyOldDefault) defaults.incomingScope else scope
            },
            allowedCallTypes = prefs.getStringSet("incoming_types", emptySet()).orEmpty().mapNotNull { name ->
                IncomingCallType.entries.find { it.name == name }
            }.toSet(),
            allowedIncomingNumbers = prefs.getStringSet("allowlist", emptySet()).orEmpty()
                .mapNotNull(CallPolicy::incomingNumber).distinctBy(CallPolicy::incomingMatchKey)
                .take(CallPolicy.MAX_ALLOWED_NUMBERS).toSet(),
            bypassIncomingNumbers = prefs.getStringSet("bypass_incoming", emptySet()).orEmpty()
                .mapNotNull(CallPolicy::incomingNumber).distinctBy(CallPolicy::incomingMatchKey)
                .take(CallPolicy.MAX_ALLOWED_NUMBERS).toSet(),
            autoAnswerPausedUntilMs = prefs.getLong("auto_answer_paused_until_ms", 0L)
                .takeIf { it > System.currentTimeMillis() },
            // AI 最长通话时长由 Mika 定(不放出来);以前设过别的值的也按默认
            maxCallSeconds = CallPolicy.DEFAULT_SECONDS,
            audioMode = prefs.getString("audio_mode", null)?.let(CallAudioMode::valueOf) ?: defaults.audioMode,
            credentialsConfigured = runCatching { readLegacyCredentials() }.getOrNull() != null,
            summaryEnabled = prefs.getBoolean("summary_enabled", true),
            recordAudio = prefs.getBoolean("record_audio", false),
            audioCheckFailed = prefs.getBoolean("audio_check_failed", false),
            greeting = CallPolicy.migrateDefaultGreeting(prefs.getString("greeting", defaults.greeting).orEmpty())
                .take(CallPolicy.MAX_GREETING_CHARS),
            systemPrompt = prefs.getString("prompt", "").orEmpty().take(CallPolicy.MAX_PROMPT_CHARS),
            speaker = prefs.getString("speaker", defaults.speaker).orEmpty().take(CallPolicy.MAX_SPEAKER_CHARS),
            activeVoiceProfileId = prefs.getString("active_voice_profile_id", defaults.activeVoiceProfileId)
                .takeIf { it?.matches(Regex("[A-Za-z0-9_-]{1,100}")) == true } ?: defaults.activeVoiceProfileId,
        )
    }.getOrDefault(CallConfig())

    companion object {
        private const val CREDENTIALS = "volc_credentials_v1"
        internal const val BACKGROUND_AUTHORIZED = "background_standby_authorized"
        private const val SCOPE_CHOSEN = "incoming_scope_chosen"
        private const val AUDIO_CHECK_ASKED = "audio_check_asked"

        private const val PREFS = "mika_call_settings"

        /** Whether the owner ever started background standby, read without building the call runtime. */
        internal fun hasStoredStandbyAuthorization(context: Context): Boolean =
            hasStoredStandbyAuthorization(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

        internal fun hasStoredStandbyAuthorization(prefs: SharedPreferences): Boolean =
            prefs.getBoolean(BACKGROUND_AUTHORIZED, false)

        fun create(context: Context): CallSettings =
            CallSettings(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
