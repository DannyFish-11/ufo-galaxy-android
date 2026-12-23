package com.wangzan101.mika.calls

import com.wangzan101.mika.calls.VolcRealtimeProtocol.string
import com.wangzan101.mika.core.assembly.DeskToolIndex
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.voice.model.RetiredVoiceModels
import com.wangzan101.mika.voice.model.VoiceCapability
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** OpenAI GA Realtime WebSocket messages. The phone audio bridge supplies 16 kHz PCM. */
internal object OpenAiCallProtocol {
    const val ENDPOINT = "wss://api.openai.com/v1/realtime"
    const val MODEL = "gpt-realtime-2.1"
    /** 把对方说的话转成文字用的模型(会话里的输入转写)。 */
    const val TRANSCRIBE_MODEL = "gpt-transcribe"
    const val VOICE = "marin"

    /**
     * 朗读(文字进、声音出)用的模型。OpenAI 的 `/v1/audio/speech` 模型(gpt-4o-mini-tts、tts-1 一族)2027-01-06 下线,
     * 官方替代 gpt-realtime-2.1-mini 只走 Realtime:https://developers.openai.com/api/docs/guides/text-to-speech
     */
    const val SPEECH_MODEL = "gpt-realtime-2.1-mini"
    const val SPEECH_RATE = 24000

    /** Realtime 的内置声音;`/audio/speech` 才有的 fable、nova、onyx 不在里面。 */
    val SPEECH_VOICES = listOf("marin", "cedar", "alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse")

    /** `/audio/speech` 才有、Realtime 没有的声音换成默认声音;别的(自定义声音、兼容服务自己的)原样。 */
    fun speechVoice(voice: String): String = voice.trim().let { if (it.isEmpty() || it in SPEECH_ONLY_VOICES) VOICE else it }

    private val SPEECH_ONLY_VOICES = setOf("fable", "nova", "onyx")

    private const val READ_ALOUD = "You are a text-to-speech voice. Read the given text aloud exactly as written, word for word, " +
        "in the language it is written in. Do not answer it, comment on it, translate it or add anything."

    /** 朗读会话:只出声音,24 kHz PCM;语速只能在会话上设(0.25–1.5)。 */
    fun speechSession(voice: String, speed: Float) = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", READ_ALOUD)
            put("output_modalities", JsonArray(listOf(JsonPrimitive("audio"))))
            putJsonObject("audio") {
                putJsonObject("output") {
                    putJsonObject("format") { put("type", "audio/pcm"); put("rate", SPEECH_RATE) }
                    put("voice", voice)
                    put("speed", speed.coerceIn(0.25f, 1.5f))
                }
            }
        }
    }.toString()

    /** 照念 [text] 的一次回复;不进对话(`conversation: none`),同一会话里念下一段不受前一段影响。 */
    fun readAloud(text: String) = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") {
            put("conversation", "none")
            put("input", JsonArray(emptyList()))
            put("output_modalities", JsonArray(listOf(JsonPrimitive("audio"))))
            put("instructions", "$READ_ALOUD\n\nSay exactly the following text:\n\n$text")
        }
    }.toString()

    /** Compatible servers (e.g. LocalAI) would try to load OpenAI's STT name; let them keep their own. */
    fun transcriptionModel(url: okhttp3.HttpUrl): String? = TRANSCRIBE_MODEL.takeIf { url.host == "api.openai.com" }

    /**
     * 连接地址:用配置里填的 wss 地址(兼容 OpenAI Realtime 事件协议的服务也能接,如阿里云百炼),
     * 地址里没带 `model` 参数时补上配置的模型;服务商已下线的模型换成替代(见 [RetiredVoiceModels])。
     */
    fun url(endpoint: String, model: String): okhttp3.HttpUrl {
        val base = endpoint.trim().ifEmpty { ENDPOINT }
        requireCall(base.startsWith("wss://")) { CallMsg.ENDPOINT_INVALID() }
        val parsed = (("https://" + base.removePrefix("wss://")).toHttpUrlOrNull() ?: throw CallInvalid(CallMsg.ENDPOINT_INVALID()))
        return if (parsed.queryParameter("model") != null) parsed
        else parsed.newBuilder()
            .addQueryParameter("model", RetiredVoiceModels.current(parsed.host, VoiceCapability.REALTIME, model)).build()
    }

    fun configure(config: VolcRealtimeConfig, transcriptionModel: String? = TRANSCRIBE_MODEL) = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", instructions(config))
            val format = buildJsonObject { put("type", "audio/pcm"); put("rate", 24000) }
            putJsonObject("audio") {
                putJsonObject("input") {
                    put("format", format)
                    putJsonObject("transcription") { transcriptionModel?.let { put("model", it) } }
                    putJsonObject("turn_detection") { put("type", "server_vad") }
                }
                putJsonObject("output") { put("format", format); put("voice", config.speaker) }
            }
            val tools = buildList<JsonElement> {
                if (config.enablePhoneDtmf) addAll(VolcRealtimeProtocol.phoneCallTools(config.languageTag))
                if (config.agentTools) addAll(DeskTools.specs(DeskToolSet.User))
            }
            if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        }
    }.toString()

    /** In-app call makes the model the front desk, so the spoken desk prompt leads the instructions. */
    private fun instructions(config: VolcRealtimeConfig): String = if (config.agentTools) {
        listOf(DeskPrompt.user(spoken = true, persona = config.deskPersona, toolIndex = DeskToolIndex.text), config.systemPrompt)
            .filter { it.isNotBlank() }.joinToString("\n\n")
    } else config.systemPrompt

    fun errorKind(error: JsonObject?): VolcRealtimeException.Kind = when (error?.string("code")) {
        "invalid_api_key", "insufficient_permissions" -> VolcRealtimeException.Kind.AUTH
        "rate_limit_exceeded", "insufficient_quota" -> VolcRealtimeException.Kind.RATE_LIMITED
        else -> VolcRealtimeException.Kind.PROVIDER
    }

    fun truncate(itemId: String, index: Int, playedMs: Int) = buildJsonObject {
        put("type", "conversation.item.truncate")
        put("item_id", itemId)
        put("content_index", index)
        put("audio_end_ms", playedMs)
    }.toString()

    fun greeting(text: String, noticeId: String? = null) = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") {
            put("instructions", "Speak this greeting verbatim: " + text)
            put("tool_choice", "none")
            noticeId?.let { putJsonObject("metadata") { put("mika_notice_id", it) } }
        }
    }.toString()

    /** 给模型的一条提示:作为 system 文字项进对话(不是对方说的话);要模型接着说就再发 [respond]。 */
    fun systemNote(text: String) = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "message")
            put("role", "system")
            put("content", JsonArray(listOf(buildJsonObject {
                put("type", "input_text")
                put("text", text)
            })))
        }
    }.toString()

    /** 请模型按现有上下文回一段话(不带 instructions,不是照念)。 */
    fun respond(noticeId: String? = null) = buildJsonObject {
        put("type", "response.create")
        noticeId?.let { id -> putJsonObject("response") { putJsonObject("metadata") { put("mika_notice_id", id) } } }
    }.toString()

    fun toolResult(id: String, result: JsonObject) = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "function_call_output")
            put("call_id", id)
            put("output", result.toString())
        }
    }.toString()
}
