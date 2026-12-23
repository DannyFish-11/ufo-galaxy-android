package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.calls.CallRealtimeProvider
import com.wangzan101.mika.calls.CallRealtimeSession
import com.wangzan101.mika.calls.CallVoiceProfile
import com.wangzan101.mika.calls.VolcRealtimeCredentials
import com.wangzan101.mika.calls.VolcRealtimeEvent
import com.wangzan101.mika.calls.VolcRealtimeException
import com.wangzan101.mika.calls.VolcRealtimeProtocol
import com.wangzan101.mika.calls.VolcRealtimeProtocol.string
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.voice.model.RealtimeProtocol
import com.wangzan101.mika.voice.model.ResolvedVoiceModel
import com.wangzan101.mika.voice.model.adapters.ConfiguredRealtimeProvider
import com.wangzan101.mika.voice.model.adapters.RealtimeAdapter
import com.wangzan101.mika.voice.model.adapters.realtimeBinding
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Google Gemini Live (BidiGenerateContent): one WebSocket per call. Every frame — both directions —
 * is a JSON message; the server additionally frames its JSON replies as binary WebSocket frames,
 * so the receiver decodes both. The mic goes up as base64 s16le mono 16 kHz chunks inside
 * `realtimeInput.audio` (the API rejects raw binary client frames); the reply comes back as base64
 * 24 kHz PCM inside `serverContent.modelTurn`. The API key rides in the `key` query parameter, so
 * a blank key fails with [VolcRealtimeException.Kind.AUTH] before the socket opens.
 */
internal object GeminiLiveProtocol {
    const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val DEFAULT_VOICE = "Kore"

    /** The Live API speaks 24 kHz PCM out, like the Volc and OpenAI realtime protocols. */
    const val OUTPUT_RATE = 24_000
    const val MAX_FRAME_CHARS = 1024 * 1024
    // Live parts observed around 5.7 KB; the cap only rejects absurd frames, it is not a chunk size.
    const val MAX_AUDIO_BYTES = OUTPUT_RATE * 2 * 4 // Four seconds of audio in one part at most.

    /**
     * Sent right after the socket opens; only fields the Live API documents go in here.
     * [toolSpecs] are the desk tools in Volc/OpenAI shape ({type,function,name,description,parameters});
     * the Live API wants them as `setup.tools[].functionDeclarations` without the `type` wrapper.
     */
    fun setup(model: String, systemPrompt: String, voice: String, toolSpecs: List<JsonObject> = emptyList()): String = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/$model")
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
                if (voice.isNotBlank()) putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") {
                        putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                    }
                }
            }
            if (toolSpecs.isNotEmpty()) putJsonArray("tools") {
                add(buildJsonObject {
                    putJsonArray("functionDeclarations") {
                        toolSpecs.forEach { spec -> add(declaration(spec)) }
                    }
                })
            }
            // Without these, serverContent.inputTranscription/outputTranscription never arrive and
            // the call UI has no captions. Empty objects = defaults (auto language detection).
            putJsonObject("inputAudioTranscription") { }
            putJsonObject("outputAudioTranscription") { }
            if (systemPrompt.isNotBlank()) putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", systemPrompt) }) }
            }
        }
    }.toString()

    fun tools(phoneCall: Boolean, languageTag: String?): List<JsonObject> =
        if (phoneCall) VolcRealtimeProtocol.phoneCallTools(languageTag).map { it as JsonObject } else DeskTools.specs(DeskToolSet.User)

    /**
     * Volc-shaped spec ({type,function,name,description,parameters}) to a Live API
     * FunctionDeclaration. The `type` wrapper goes away and the strict parameters Schema only keeps
     * keys it knows — the server 1007-closes the socket on unknown ones (additionalProperties).
     */
    private fun declaration(spec: JsonObject): JsonObject = buildJsonObject {
        spec.forEach { (key, value) ->
            when {
                key == "type" -> Unit
                key == "parameters" -> (value as? JsonObject)?.let { params ->
                    putJsonObject("parameters") {
                        params.forEach { (pkey, pvalue) ->
                            if (pkey in PARAMETER_KEYS) put(pkey, pvalue)
                        }
                    }
                }
                else -> put(key, value)
            }
        }
    }

    private val PARAMETER_KEYS = setOf(
        "type", "properties", "required", "description", "items", "enum", "format",
    )

    /** Typed words into the live session; the model answers them like it would spoken words. */
    fun userText(text: String): String = buildJsonObject {
        putJsonObject("realtimeInput") { put("text", text) }
    }.toString()

    /** Mic audio as a base64 blob; the live API rejects raw binary WS frames from the client. */
    fun userAudio(pcm: ByteArray, byteCount: Int): String = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("mimeType", "audio/pcm;rate=16000")
                put("data", Base64.getEncoder().encodeToString(pcm.copyOf(byteCount)))
            }
        }
    }.toString()

    fun parse(text: String): JsonObject? {
        if (text.length > MAX_FRAME_CHARS) return null
        return try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** One `functionCall` part ({id?, name, args}); null when the part carries no usable call. */
    fun functionCall(part: JsonObject?): JsonObject? =
        (part?.get("functionCall") as? JsonObject)?.takeIf { it.string("name") != null }

    /** Reads the ids from a server `toolCallCancellation` frame. */
    fun toolCallCancellation(frame: JsonObject): List<String>? {
        val cancellation = frame["toolCallCancellation"] as? JsonObject ?: return null
        val ids = cancellation["ids"] as? JsonArray ?: return emptyList()
        return ids.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }
    }

    /** The client's half of a tool call: {toolResponse:{functionResponses:[{id?,name,response}]}}. */
    fun toolResponse(callId: String, name: String, result: JsonObject): String = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                add(buildJsonObject {
                    put("id", callId)
                    put("name", name)
                    put("response", result)
                })
            }
        }
    }.toString()

    /** One `inlineData` part: decoded PCM when it is audio, null for anything else. */
    fun audio(inline: JsonObject): ByteArray? {
        if (!inline.string("mimeType").orEmpty().startsWith("audio/pcm")) return null
        val data = inline.string("data") ?: return null
        if (data.length > (MAX_AUDIO_BYTES + 2) / 3 * 4) return null
        return try {
            Base64.getDecoder().decode(data).takeIf { it.size in 1..MAX_AUDIO_BYTES && it.size % 2 == 0 }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** Opens one BidiGenerateContent session and never retries it automatically. */
class GeminiLiveRealtimeClient internal constructor(
    http: OkHttpClient,
    private val connectTimeoutMs: Long = 10_000,
) : CallRealtimeProvider {
    constructor() : this(defaultHttp)

    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()

    // The tools ride the setup frame as function declarations: a carrier phone call gets the keypad and
    // phone desk tools, an in-app call the user's desk tools, the same split as the Volc/OpenAI paths.
    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: VolcRealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
    ): CallRealtimeSession {
        val apiKey = credentials.apiKey
        if (apiKey.isBlank()) throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH)
        val rawEndpoint = profile.endpoint.trim().ifBlank { GeminiLiveProtocol.ENDPOINT }
        // OkHttp's HttpUrl parses http/https only; its WebSocket client upgrades an https URL to
        // wss internally (verified: HttpUrl.parse("wss://…") is null, https gives a 101 switch).
        val endpoint = when {
            rawEndpoint.startsWith("wss://") -> "https://" + rawEndpoint.removePrefix("wss://")
            rawEndpoint.startsWith("ws://") -> "http://" + rawEndpoint.removePrefix("ws://")
            else -> rawEndpoint
        }
        val url = (endpoint.toHttpUrlOrNull() ?: throw VolcRealtimeException(VolcRealtimeException.Kind.PROVIDER))
            .newBuilder().addQueryParameter("key", apiKey).build()
        val session = GeminiLiveSession(profile.model, profile.speaker, systemPrompt,
            GeminiLiveProtocol.tools(enablePhoneDtmf, languageTag))
        try {
            session.attach(client.newWebSocket(Request.Builder().url(url).build(), session.listener))
            if (withTimeoutOrNull(connectTimeoutMs) { session.awaitReady() } == null) {
                session.abort(VolcRealtimeException(VolcRealtimeException.Kind.TIMEOUT))
                throw VolcRealtimeException(VolcRealtimeException.Kind.TIMEOUT)
            }
            return session
        } catch (error: CancellationException) {
            session.abort(VolcRealtimeException(VolcRealtimeException.Kind.NETWORK))
            throw error
        } catch (error: Exception) {
            val safe = error as? VolcRealtimeException ?: VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
            session.abort(safe)
            throw safe
        }
    }

    companion object {
        private val defaultHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * One live session. Mic PCM goes up as base64 `realtimeInput.audio` frames; everything the server
 * says arrives as JSON (often framed as binary WebSocket messages): `setupComplete` readies the
 * session, `serverContent` carries the model turn (audio, transcripts, interruption and turn
 * completion), and an `error` frame or a bad close fails the session.
 */
internal class GeminiLiveSession(
    private val model: String,
    private val speaker: String,
    private val systemPrompt: String,
    private val tools: List<JsonObject>,
) : CallRealtimeSession {
    private enum class Phase { CONNECTING, ACTIVE, ENDED }
    private var phase = Phase.CONNECTING
    private var socket: WebSocket? = null
    @Volatile private var muted = false
    private val ready = CompletableDeferred<Unit>()
    private val output = Channel<VolcRealtimeEvent>(32)
    private var terminal: VolcRealtimeEvent = VolcRealtimeEvent.Closed
    private val userTurn = GeminiLiveUserTurn(::publish)
    private var audioActive = false
    /** Outstanding tool calls: call id to tool name, so [sendToolResult] can name the response. */
    private val pendingToolCalls = mutableMapOf<String, String>()
    private val cancelledToolCalls = mutableSetOf<String>()
    private var toolCallCounter = 0
    /** 合成的 callId 的前缀,每次连接一个新值:通话重试会新建会话,而安全闸按 callId 认重放、跨重试不重置(同 CascadeVoiceSession 的 sessionTag)。 */
    private val callIdTag = java.util.UUID.randomUUID().toString().take(8)

    /** Single consumer; the terminal event arrives after the channel closes. */
    override val events: Flow<VolcRealtimeEvent> = flow {
        for (event in output) emit(event)
        emit(terminal)
    }

    internal val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = opened(webSocket)
        override fun onMessage(webSocket: WebSocket, text: String) = received(text)
        // Verified against the live API: the server frames every JSON message as a BINARY frame.
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = received(bytes.utf8())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = closing(webSocket, code)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = socketClosed(code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code
            response?.close()
            val kind = when (code) {
                401, 403 -> VolcRealtimeException.Kind.AUTH
                429 -> VolcRealtimeException.Kind.RATE_LIMITED
                null -> VolcRealtimeException.Kind.NETWORK
                else -> VolcRealtimeException.Kind.PROVIDER
            }
            abort(VolcRealtimeException(kind, code?.toLong()))
        }
    }

    internal suspend fun awaitReady() = ready.await()

    @Synchronized internal fun attach(webSocket: WebSocket) {
        if (phase == Phase.ENDED) webSocket.cancel() else socket = webSocket
    }

    @Synchronized private fun opened(webSocket: WebSocket) {
        if (phase != Phase.CONNECTING) { webSocket.cancel(); return }
        socket = webSocket
        send(GeminiLiveProtocol.setup(model, systemPrompt, speaker, tools))
    }

    /**
     * Accepts raw 16 kHz mono PCM16 LE. Verified against the live API: raw binary WS frames are
     * rejected ("Invalid JSON payload"), so each chunk rides as a base64 `realtimeInput.audio`
     * blob inside a JSON frame.
     */
    @Synchronized override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (phase != Phase.ACTIVE || byteCount !in 2..VolcRealtimeProtocol.MAX_INPUT_BYTES ||
            byteCount > bytes.size || byteCount % 2 != 0) return false
        if (muted) return true // Drop frames while muted; keep the caller's cadence.
        return send(GeminiLiveProtocol.userAudio(bytes, byteCount))
    }

    /**
     * The Live API has no read-aloud channel: the greeting, the farewell and typed words all go in
     * as live text and the model answers them in its own voice.
     */
    @Synchronized override fun sendGreeting(text: String): Boolean = sendText(text)

    @Synchronized override fun sendUserText(text: String): Boolean = sendText(text)

    private fun sendText(text: String): Boolean {
        if (phase != Phase.ACTIVE || text.isBlank() || text.length > MAX_TEXT_CHARS) return false
        userTurn.onTyped()
        return send(GeminiLiveProtocol.userText(text))
    }

    @Synchronized override fun setMuted(muted: Boolean): Boolean {
        if (phase != Phase.ACTIVE) return false
        this.muted = muted
        return true
    }

    /** The protocol has no goodbye frame: cancel the socket and settle the session. */
    @Synchronized override fun close() {
        end(null, cancelSocket = true)
    }

    @Synchronized internal fun abort(error: VolcRealtimeException) {
        end(error, cancelSocket = true)
    }

    @Synchronized private fun received(text: String) {
        if (phase == Phase.ENDED) return
        val frame = GeminiLiveProtocol.parse(text) ?: return // Unparsable text is ignored, not fatal.
        if (phase == Phase.CONNECTING) {
            when {
                frame.containsKey("setupComplete") -> {
                    phase = Phase.ACTIVE
                    ready.complete(Unit)
                }
                frame["error"] != null -> abort(errorOf(frame))
            }
            return
        }
        val error = frame["error"] as? JsonObject
        if (error != null) {
            abort(errorOf(frame))
            return
        }
        GeminiLiveProtocol.toolCallCancellation(frame)?.let { handleToolCallCancellation(it); return }
        // Function calls can arrive as their own top-level frame too, not only inside modelTurn.
        (frame["toolCall"] as? JsonObject)?.let { handleToolCallFrame(it); return }
        val content = frame["serverContent"] as? JsonObject ?: return
        handleServerContent(content)
    }

    /** {functionCalls:[{id?,name,args},…]} — one event per call. */
    private fun handleToolCallFrame(toolCall: JsonObject) {
        ((toolCall["functionCalls"] as? JsonArray).orEmpty()).forEach { element ->
            emitFunctionCall(element as? JsonObject)
        }
    }

    /** Drops cancelled calls before their execution side can send a stale response. */
    private fun handleToolCallCancellation(callIds: List<String>) {
        val cancelled = callIds.toCollection(LinkedHashSet())
        cancelledToolCalls += cancelled
        cancelled.forEach { pendingToolCalls.remove(it) }
        if (cancelled.isNotEmpty()) publish(VolcRealtimeEvent.ToolCallCancellation(cancelled))
    }

    /** Registers one model tool call and publishes it; the id rides back with the response. */
    private fun emitFunctionCall(call: JsonObject?) {
        val name = call?.string("name") ?: return
        userTurn.onToolCall()
        val id = call.string("id") ?: "gemini-$callIdTag-%d".format(++toolCallCounter)
        pendingToolCalls[id] = name
        publish(VolcRealtimeEvent.FunctionCall(id, name, (call["args"] as? JsonObject) ?: JsonObject(emptyMap())))
    }

    /** One tool result per call id, in the Live API's toolResponse shape. */
    @Synchronized override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (callId in cancelledToolCalls) return false
        val name = pendingToolCalls[callId] ?: return false
        if (result.toString().length > VolcRealtimeProtocol.MAX_TOOL_RESULT_CHARS) return false
        pendingToolCalls.remove(callId)
        return send(GeminiLiveProtocol.toolResponse(callId, name, result))
    }

    @Synchronized override fun isToolCallCancelled(callId: String): Boolean = callId in cancelledToolCalls

    private fun handleServerContent(content: JsonObject) {
        // Transcripts ride inside objects: interimInputTranscription updates while the user talks,
        // inputTranscription finalizes each spoken chunk, outputTranscription mirrors the model.
        // They go first: a frame may carry the user's words together with the reply to them.
        transcriptOf(content, "interimInputTranscription")?.let(userTurn::onInterim)
        transcriptOf(content, "inputTranscription")?.let(userTurn::onChunk)
        // modelTurn audio: base64 PCM16 at 24 kHz; the first chunk of a turn opens the audio lane.
        val parts = ((content["modelTurn"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        for (element in parts) {
            val part = element as? JsonObject ?: continue
            (part["inlineData"] as? JsonObject)?.let { inline ->
                val pcm = GeminiLiveProtocol.audio(inline) ?: return@let
                userTurn.onModelOutput()
                if (!audioActive) {
                    audioActive = true
                    publish(VolcRealtimeEvent.AssistantAudioStarted)
                }
                publish(VolcRealtimeEvent.Audio(pcm))
            }
            GeminiLiveProtocol.functionCall(part)?.let { emitFunctionCall(it) }
        }
        transcriptOf(content, "outputTranscription")?.takeIf { it.isNotEmpty() }?.let {
            userTurn.onModelOutput()
            publish(VolcRealtimeEvent.AssistantTranscript(it))
        }
        if ((content["interrupted"] as? JsonPrimitive)?.booleanOrNull == true) {
            audioActive = false
            publish(VolcRealtimeEvent.AssistantInterrupted)
            userTurn.onInterrupted()
        }
        if ((content["turnComplete"] as? JsonPrimitive)?.booleanOrNull == true) {
            userTurn.onTurnComplete()
            publish(VolcRealtimeEvent.AssistantTextEnded)
            if (audioActive) {
                audioActive = false
                publish(VolcRealtimeEvent.AssistantAudioEnded)
            }
        }
    }

    /** Reads `{text: ...}` off a nested transcription object; null when absent or not text. */
    private fun transcriptOf(content: JsonObject, key: String): String? =
        (content[key] as? JsonObject)?.string("text")

    private fun errorOf(frame: JsonObject): VolcRealtimeException {
        val code = VolcRealtimeProtocol.errorCode(frame)
        val kind = when (code) {
            401L, 403L -> VolcRealtimeException.Kind.AUTH
            429L -> VolcRealtimeException.Kind.RATE_LIMITED
            else -> VolcRealtimeException.Kind.PROVIDER
        }
        return VolcRealtimeException(kind, code)
    }

    @Synchronized private fun closing(webSocket: WebSocket, code: Int) {
        if (phase == Phase.ENDED) return
        if (code != 1000) {
            abort(VolcRealtimeException(VolcRealtimeException.Kind.NETWORK, code.toLong()))
            return
        }
        webSocket.close(1000, null)
    }

    @Synchronized private fun socketClosed(code: Int) {
        end(if (code == 1000) null else VolcRealtimeException(VolcRealtimeException.Kind.NETWORK, code.toLong()))
    }

    private fun publish(event: VolcRealtimeEvent) {
        if (phase == Phase.ACTIVE && output.trySend(event).isFailure) {
            end(VolcRealtimeException(VolcRealtimeException.Kind.BACKPRESSURE), cancelSocket = true)
        }
    }

    private fun send(frame: String): Boolean {
        val connection = socket
        if (connection != null && connection.queueSize() + frame.length <= MAX_SEND_QUEUE_BYTES &&
            connection.send(frame)) return true
        return sendFailed(connection, frame.length)
    }

    private fun sendFailed(connection: WebSocket?, size: Int): Boolean {
        val kind = if (connection != null && connection.queueSize() + size > MAX_SEND_QUEUE_BYTES) {
            VolcRealtimeException.Kind.BACKPRESSURE
        } else {
            VolcRealtimeException.Kind.NETWORK
        }
        abort(VolcRealtimeException(kind))
        return false
    }

    @Synchronized private fun end(error: VolcRealtimeException?, cancelSocket: Boolean = false) {
        if (phase == Phase.ENDED) return
        phase = Phase.ENDED
        val connection = socket
        socket = null
        if (cancelSocket) connection?.cancel()
        terminal = error?.let(VolcRealtimeEvent::Failed) ?: VolcRealtimeEvent.Closed
        output.close()
        ready.completeExceptionally(error ?: VolcRealtimeException(VolcRealtimeException.Kind.NETWORK))
    }

    private companion object {
        const val MAX_SEND_QUEUE_BYTES = 32 * 1024 // Well below OkHttp's 16 MiB default WebSocket queue.
        const val MAX_TEXT_CHARS = 1024
    }
}

/**
 * The user's side of one Live turn. The API has no "user started / finished speaking" events and sends the
 * transcript in chunks with no ordering guarantee against the reply, so both are derived here: the first chunk
 * opens the turn, and the first model output or tool call closes it with everything heard so far, because a tool
 * call is only allowed against the current turn's final transcript.
 */
internal class GeminiLiveUserTurn(private val publish: (VolcRealtimeEvent) -> Unit) {
    private val heard = StringBuilder()
    private var open = false
    private var closed = false
    private var awaitingWords = false
    private var replying = false
    /** Typed words drive this turn; nothing spoken needs to back its tool calls. */
    private var typed = false
    /** Typed while the model was still replying: they drive the next turn. */
    private var typedNext = false
    private var interrupted = false

    fun onTyped() { if (replying) typedNext = true else typed = true }

    /** Words still being recognized: shown, never kept. */
    fun onInterim(text: String) {
        if (text.isBlank() || closed) return
        begin()
        publish(VolcRealtimeEvent.UserTranscript((heard.toString() + text).take(MAX_CHARS), isFinal = false))
    }

    /** One recognized piece of the sentence; the pieces add up to the whole. */
    fun onChunk(text: String) {
        if (text.isEmpty()) return
        heard.append(text.take(MAX_CHARS - heard.length))
        if (closed || heard.isBlank()) return
        begin()
        if (awaitingWords) close()
        else publish(VolcRealtimeEvent.UserTranscript(heard.toString(), isFinal = false))
    }

    fun onModelOutput() {
        replying = true
        if (closed) return
        if (heard.isNotBlank()) { close(); return }
        // A reply to typed words has no spoken ones to wait for; whatever is heard now cuts in on it.
        if (typed) { closed = true; return }
        // The words are late: take them when they come, without announcing a speaker over the reply.
        open = true
        awaitingWords = true
    }

    /** The call may outrun the words behind it: open the turn so the call waits for them. */
    fun onToolCall() {
        if (closed || typed) return
        if (heard.isNotBlank()) { close(); return }
        begin()
        awaitingWords = true
    }

    /** The user cut in. Pieces that arrived after the last turn closed already belong to the new one. */
    fun onInterrupted() {
        interrupted = true
        val carried = if (closed) heard.toString() else ""
        reset()
        if (typed) return
        begin()
        if (carried.isNotBlank()) onChunk(carried)
    }

    fun onTurnComplete() {
        // This ends the reply that was cut off; the user's new turn is still running.
        if (interrupted) { interrupted = false; return }
        // Late or unanswered words are history: the turn they belong to is over.
        if (heard.isNotBlank()) publish(VolcRealtimeEvent.UserTranscript(heard.toString(), isFinal = true, isCurrentTurn = false))
        reset()
    }

    private fun begin() {
        if (open) return
        open = true
        publish(VolcRealtimeEvent.UserSpeaking)
    }

    private fun close() {
        if (closed) return
        closed = true
        awaitingWords = false
        val text = heard.toString()
        heard.setLength(0)
        publish(VolcRealtimeEvent.UserSpeechEnded)
        publish(VolcRealtimeEvent.UserTranscript(text, isFinal = true))
    }

    private fun reset() {
        heard.setLength(0)
        open = false
        closed = false
        awaitingWords = false
        replying = false
        typed = typedNext
        typedNext = false
    }

    private companion object {
        const val MAX_CHARS = 16_384
    }
}

/** Routes a Gemini Live catalog model to [GeminiLiveRealtimeClient]; the account key rides in the URL. */
class GeminiLiveRealtimeAdapter(
    private val delegate: CallRealtimeProvider = GeminiLiveRealtimeClient(),
) : RealtimeAdapter {
    override val protocol = RealtimeProtocol.GeminiLive
    override fun create(model: ResolvedVoiceModel): CallRealtimeProvider =
        ConfiguredRealtimeProvider(model, model.realtimeBinding(protocol), delegate)
}
