package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.calls.OpenAiCallProtocol
import com.wangzan101.mika.calls.VolcRealtimeException
import com.wangzan101.mika.calls.VolcRealtimeProtocol
import com.wangzan101.mika.calls.VolcRealtimeProtocol.string
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.StreamingTtsModel
import com.wangzan101.mika.core.model.TtsAudioPart
import com.wangzan101.mika.core.model.TtsCapabilities
import com.wangzan101.mika.core.model.TtsError
import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.core.model.TtsResponse
import com.wangzan101.mika.core.model.Pcm16
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream

/**
 * OpenAI 朗读走 Realtime(文字进、声音出):开一条 Realtime 连接,[OpenAiCallProtocol.speechSession] 设好声音和语速,
 * 每段文字发一次 [OpenAiCallProtocol.readAloud],把 `response.output_audio.delta` 的 24 kHz PCM 边收边交给播放。
 * 帧格式和通话共用 [OpenAiCallProtocol];[url] 是 [OpenAiCallProtocol.url] 拼好的连接地址。
 */
internal class OpenAiRealtimeSpeechModel(
    override val name: String,
    override val capabilities: TtsCapabilities,
    private val url: String,
    private val headers: Map<String, String>,
    private val defaultVoice: String,
    private val http: OkHttpClient = VendorHttp.client,
    private val apiKey: String? = null,
) : StreamingTtsModel {
    override fun streamAudio(request: TtsRequest): Flow<TtsAudioPart> = flow {
        val text = request.text.trim()
        if (text.isEmpty()) throw TtsError.Unsupported("text is empty")
        val voice = OpenAiCallProtocol.speechVoice(request.voice?.takeIf { it.isNotBlank() } ?: defaultVoice)
        val socket = VendorHttp.openSocket(url, http, headers = headers, apiKey = apiKey)
        try {
            socket.ws.send(OpenAiCallProtocol.speechSession(voice, request.speed ?: 1f))
            for (piece in VendorTts.pieces(text, PIECE_CHARS)) {
                socket.ws.send(OpenAiCallProtocol.readAloud(piece))
                while (true) {
                    val frame = VendorHttp.within(IDLE_MS, "synthesis") {
                        val next = socket.frames.receiveCatching()
                        next.getOrNull() ?: throw (next.exceptionOrNull() ?: ModelError.StreamCut())
                    }
                    when (val event = OpenAiRealtimeSpeech.event(frame)) {
                        is OpenAiRealtimeSpeech.Event.Audio ->
                            emit(TtsAudioPart.Pcm(event.pcm, OpenAiCallProtocol.SPEECH_RATE, 1))
                        OpenAiRealtimeSpeech.Event.Done -> break
                        null -> Unit
                    }
                }
            }
        } finally {
            socket.ws.close(1000, null)
        }
    }

    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        val out = ByteArrayOutputStream()
        streamAudio(request).collect { (it as? TtsAudioPart.Pcm)?.let { pcm -> out.write(pcm.bytes) } }
        if (out.size() == 0) throw TtsError.BadAudio("no audio returned")
        return TtsResponse(Pcm16.wav(out.toByteArray(), OpenAiCallProtocol.SPEECH_RATE), "audio/wav", OpenAiCallProtocol.SPEECH_RATE)
    }

    private companion object {
        /** 一次回复念的字数;太长的回复会被输出上限截断,按句切开分几次念。 */
        const val PIECE_CHARS = 1000
        /** 两帧之间最多等多久。 */
        const val IDLE_MS = 30_000L
    }
}

/** Realtime 朗读收到的服务端事件:只认音频片段、回复结束和报错,其它(会话、文字稿)跳过。 */
internal object OpenAiRealtimeSpeech {
    sealed interface Event {
        class Audio(val pcm: ByteArray) : Event
        data object Done : Event
    }

    fun event(text: String): Event? {
        val frame = VolcRealtimeProtocol.parse(text, VolcRealtimeProtocol.OPENAI_MAX_FRAME_CHARS)
            ?: throw ModelError.BadResponse("not a realtime event")
        return when (frame.string("type")) {
            "response.output_audio.delta" -> Event.Audio(
                VolcRealtimeProtocol.pcm(frame, VolcRealtimeProtocol.OPENAI_MAX_OUTPUT_BYTES)
                    ?: throw TtsError.BadAudio("audio delta is not valid PCM"),
            )
            "response.done" -> {
                val response = frame["response"] as? JsonObject
                // incomplete:念到输出上限停了,已收到的照播
                if (response?.string("status") in setOf("completed", "incomplete")) Event.Done
                else throw error((response?.get("status_details") as? JsonObject)?.get("error") as? JsonObject)
            }
            "error" -> throw error(frame["error"] as? JsonObject)
            else -> null
        }
    }

    private fun error(error: JsonObject?): ModelError = when (OpenAiCallProtocol.errorKind(error)) {
        VolcRealtimeException.Kind.AUTH -> ModelError.Auth()
        VolcRealtimeException.Kind.RATE_LIMITED ->
            if (error?.string("code") == "insufficient_quota") ModelError.QuotaExceeded() else ModelError.RateLimited(null)
        else -> if (error?.string("code") == "model_not_found") ModelError.ModelNotFound(detail = error.string("message").orEmpty())
        else ModelError.Server(0, error?.string("message") ?: error?.string("code"))
    }
}
