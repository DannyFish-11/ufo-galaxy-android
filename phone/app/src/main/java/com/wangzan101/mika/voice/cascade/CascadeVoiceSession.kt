package com.wangzan101.mika.voice.cascade

import com.wangzan101.mika.voice.SentenceSplitter
import com.wangzan101.mika.calls.CallRealtimeSession
import com.wangzan101.mika.calls.VolcRealtimeEvent
import com.wangzan101.mika.calls.VolcRealtimeException
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.voice.SpeechEvent
import com.wangzan101.mika.voice.SpeechFailure
import com.wangzan101.mika.voice.SpeechSession
import com.wangzan101.mika.voice.model.VoiceErrorCategory
import com.wangzan101.mika.voice.model.VoiceModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext

/** What one utterance turned into. */
private sealed interface Heard {
    data class Text(val text: String) : Heard
    data class Failed(val error: Throwable?) : Heard
}

/**
 * A standard (listen → think → speak) call behind the same seam as a realtime voice model, so the phone bridge and
 * the in-app voice call drive it unchanged.
 *
 * - Listen: incoming 16 kHz PCM is cut into utterances by loudness ([UtteranceDetector]); each utterance is fed to
 *   its own speech-to-text session through a [FeedRecorder] and closed after [silenceMs] of quiet.
 * - Think: finished utterances, in order, go to the [brain]. Utterances that finish while the user is already talking
 *   again are held and joined with the next one, so one thought gets one reply.
 * - Speak: reply text is cut at sentence marks and commas, each piece is synthesized and sent as 24 kHz PCM, paced
 *   so at most [aheadMs] of audio is queued ahead of real time. With [speakStream] the first piece of a reply plays
 *   while it is still being synthesized and the later pieces are synthesized in the background meanwhile;
 *   pieces prepared ahead ([prepareSpeech], e.g. the greeting) are taken when they are played.
 *
 * When the other side talks over the assistant ([bargeIn]) the reply stops; without barge-in, input is ignored while
 * the assistant is audible.
 *
 * With a [planner] (outgoing persona calls) each finished utterance first asks it whether to play a prepared line, stay
 * quiet, or let the brain answer after a short filler. With [ignoreMarks] (the persona focus rule) a brain reply that
 * starts with one of the marks is not spoken.
 */
class CascadeVoiceSession internal constructor(
    private val brain: DeskBrain,
    private val listen: (FeedRecorder) -> SpeechSession,
    private val speak: suspend (String) -> PcmAudioOut,
    silenceMs: Int,
    private val bargeIn: Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val aheadMs: Long = 5_000,
    private val chunkMs: Int = 100,
    private val maxFailures: Int = 3,
    meter: ConversationMeter? = null,
    /**
     * 线路回声晚到的量:Mika 的声音真正播完后这么久之内,听到的声音仍按「Mika 还在说」判断(不开新话、打断门槛照旧抬高)。
     * 只用于判断输入;打断、收尾等待、开场白仍按 [audibleUntil]。
     */
    private val echoTailMs: Long = 0L,
    /** 回声尾巴过后再这么久,只认更响、更长的声音(检测器的 strict 门槛),不再完全不听。 */
    private val strictTailMs: Long = 0L,
    /** Loudness needed to open / keep a turn; null keeps the detector's defaults (tuned for a handset mic). */
    listenLevels: UtteranceDetector.Levels? = null,
    /** 边合成边出声的朗读;出错且还没出声时退回 [speak]。null 为整句合成。 */
    private val speakStream: ((String) -> Flow<PcmAudioOut>)? = null,
    /** 每轮先问它要不要照准备好的说;它由建它的一方关。 */
    private val planner: TurnPlanner? = null,
    /** 模型的回复以其中一个开头时整句不说(专注规则:这句不接)。 */
    private val ignoreMarks: List<String> = emptyList(),
) : CallRealtimeSession {
    /** Synthesized speech: 16-bit mono PCM at [sampleRate]. */
    class PcmAudioOut(val pcm: ByteArray, val sampleRate: Int)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + (meter ?: EmptyCoroutineContext))
    private val out = Channel<VolcRealtimeEvent>(Channel.UNLIMITED)
    override val events: Flow<VolcRealtimeEvent> = out.receiveAsFlow()
    override val inputSampleRate: Int get() = INPUT_RATE
    override val outputSampleRate: Int get() = OUTPUT_RATE
    override val inputChunkBytes: Int get() = INPUT_RATE / 50 * 2

    private val lock = Any()
    private val detector = if (listenLevels != null)
        UtteranceDetector(silenceMs, INPUT_RATE, minStart = listenLevels.start, minKeep = listenLevels.keep,
            relativeKeep = listenLevels.relativeKeep, minFloor = listenLevels.minFloor)
    else UtteranceDetector(silenceMs, INPUT_RATE)
    /** 先合成好的句子(按 [pieces] 切过),播的时候取走;合成失败的那句下次重来。 */
    private val prepared = ConcurrentHashMap<String, Deferred<PcmAudioOut>>()
    @Volatile private var closed = false
    @Volatile private var muted = false

    // Listening state, guarded by [lock].
    private var recorder: FeedRecorder? = null
    private var speech: SpeechSession? = null
    private var turnSerial = 0
    private val turns = Channel<Pair<Int, CompletableDeferred<Heard>>>(Channel.UNLIMITED)
    private var held = ""
    /** 开了头、还没想完的用户话数:有这样的话在,说明用户在说或刚说完还没回。 */
    private var unheard = 0

    // Speaking state.
    @Volatile private var reply: Job? = null
    /**
     * 开场白(和道别)这段回复:对方一接起来常先说一句「喂」,开场白还没出声时不被它打断;
     * Mika 想好的回复也不打断它,排在它后面说:声音已经全部送出、还没播完时也一样。
     * 只有开场白已经在播、对方插话时才停。guarded by lock
     */
    private var greeting: Job? = null
    // Keep cancelled replies until they finish, even if a replacement is itself interrupted while waiting.
    private val replyJobs = mutableSetOf<Job>() // guarded by lock
    // 等着说的后台消息及各自的收尾回调:手上的回复说完、用户也没在说时才轮到;排着的用户插话也不丢。guarded by lock
    private val notices = ArrayDeque<Pair<String, (Boolean) -> Unit>>()
    @Volatile private var audibleUntil = 0L
    private val failures = AtomicInteger(0)
    private val callIds = AtomicInteger(0)
    /** Call ids stay unique across reconnects (the in-app call never accepts a replayed id). */
    private val sessionTag = java.util.UUID.randomUUID().toString().take(8)
    private val pendingTools = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val orphanedTools = ConcurrentHashMap<String, String>()

    init {
        scope.launch { thinkLoop() }
        planner?.bind { text -> if (!closed && text.isNotBlank()) pieces(text).forEach(::prepare) }
    }

    override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (closed) return false
        val samples = Pcm16.toSamples(bytes, byteCount)
        synchronized(lock) {
            if (muted) return true
            val audible = echoing()
            if (audible && !bargeIn) {
                if (detector.inSpeech) endUtterance(cancel = true)
                return true
            }
            val strict = audible || strictTailMs > 0L && audibleUntil > 0L && audibleUntil + echoTailMs + strictTailMs > clock()
            var at = 0
            while (at < samples.size) {
                val end = minOf(samples.size, at + FRAME)
                val frame = samples.copyOfRange(at, end)
                at = end
                when (detector.push(frame, strict = strict)) {
                    UtteranceDetector.Signal.Start -> startUtterance(detector.takePreroll())
                    UtteranceDetector.Signal.Speech -> recorder?.feed(frame)
                    UtteranceDetector.Signal.End -> endUtterance(cancel = false)
                    UtteranceDetector.Signal.None -> Unit
                }
            }
        }
        return true
    }

    override fun sendGreeting(text: String): Boolean {
        if (closed || text.isBlank()) return false
        synchronized(lock) {
            planner?.said(text)
            startReply {
                brain.remember(text)
                it.say(text)
            }
            greeting = reply
        }
        return true
    }

    override fun prepareSpeech(text: String) {
        if (closed || text.isBlank()) return
        pieces(text).forEach(::prepare)
    }

    /** 在后台先合成 [piece];已经有一份在合成或合成好了就不再起。返回新起的那份。 */
    private fun prepare(piece: String): Deferred<PcmAudioOut>? {
        val old = prepared[piece]
        if (old != null && !(old.isCompleted && (old.isCancelled || old.getCompletionExceptionOrNull() != null))) return null
        return scope.async { speak(piece) }.also { prepared[piece] = it }
    }

    override fun setMuted(muted: Boolean): Boolean {
        if (closed) return false
        synchronized(lock) {
            this.muted = muted
            if (muted && detector.inSpeech) endUtterance(cancel = true)
            if (muted) detector.reset()
        }
        return true
    }

    override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (closed) return false
        pendingTools.remove(callId)?.let { return it.complete(result) }
        val name = orphanedTools.remove(callId) ?: return false
        // The reply that asked has been talked over; answer the result as a turn of its own.
        startReply { brain.lateResult(name, result, it) }
        return true
    }

    override fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
        if (closed || text.isBlank()) return false
        synchronized(lock) {
            notices.addLast(text to ended)
            nextNotice()
        }
        return true
    }

    /** 标准通话的汇报本来就是记进模型历史、由模型自己回的一轮(见 [DeskBrain.notice]),不是照念:提示走同一条路。 */
    override fun sendCue(text: String, ended: (spoken: Boolean) -> Unit): Boolean = sendNotice(text, ended)

    override fun sendUserText(text: String): Boolean {
        if (closed || text.isBlank()) return false
        startReply { brain.reply(text, it) }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        val unspoken = synchronized(lock) {
            speech?.cancel()
            recorder?.cancel()
            speech = null
            recorder = null
            notices.toList().also { notices.clear() }
        }
        scope.cancel()
        // 没轮到说的消息也要有交代:算没说出去,调用方改走别的路
        unspoken.forEach { (_, ended) -> ended(false) }
        pendingTools.values.forEach { it.cancel() }
        out.trySend(VolcRealtimeEvent.Closed)
        out.close()
    }

    // ---- listen ----

    private fun startUtterance(preroll: ShortArray) {
        interrupt(byUser = true)
        emit(VolcRealtimeEvent.UserSpeaking)
        val feed = FeedRecorder()
        val heard = CompletableDeferred<Heard>()
        val session = try {
            listen(feed)
        } catch (e: Exception) {
            heard.complete(Heard.Failed(e))
            null
        }
        recorder = feed
        speech = session
        feed.feed(preroll)
        unheard++
        turns.trySend(++turnSerial to heard)
        if (session != null) scope.launch {
            try {
                session.events.collect { event ->
                    when (event) {
                        is SpeechEvent.Final -> heard.complete(Heard.Text(event.text.trim()))
                        is SpeechEvent.Failed -> heard.complete(Heard.Failed(failureOf(event.why)))
                        else -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                heard.complete(Heard.Failed(e))
            }
            heard.complete(Heard.Text(""))
        }
    }

    private fun failureOf(why: SpeechFailure): Throwable? = when (why) {
        is SpeechFailure.Provider -> why.error
        is SpeechFailure.Unavailable -> VoiceModelError.IncompleteConfig("Speech recognition cannot listen to a call")
        else -> null
    }

    private fun endUtterance(cancel: Boolean) {
        val session = speech
        speech = null
        recorder = null
        if (cancel) {
            detector.reset()
            session?.cancel()
        } else {
            session?.release()
            emit(VolcRealtimeEvent.UserSpeechEnded)
        }
    }

    // ---- think ----

    private suspend fun thinkLoop() {
        for ((serial, heard) in turns) {
            val result = heard.await()
            val current = synchronized(lock) { serial == turnSerial && !detector.inSpeech }
            val stop = try {
                think(result, current)
            } finally {
                // 这句想完了(回复已经起头,或没听清):用户这会儿不在说话的话,轮到排着的消息
                synchronized(lock) {
                    unheard--
                    nextNotice()
                }
            }
            if (stop) return
        }
    }

    /** Answers one finished utterance; true when a failure ends the call. */
    private fun think(result: Heard, current: Boolean): Boolean {
        when (result) {
            is Heard.Failed -> {
                emit(VolcRealtimeEvent.UserTranscriptionFailed)
                return fatal(result.error)
            }
            is Heard.Text -> {
                failures.set(0)
                // 只有标点的识别结果(「。」)不算一句话
                val own = result.text.takeIf { t -> t.any(Char::isLetterOrDigit) }.orEmpty()
                val text = listOf(held, own).filter { it.isNotBlank() }.joinToString(" ")
                when {
                    text.isBlank() -> emit(VolcRealtimeEvent.UserTranscriptionEmpty)
                    !current -> held = text
                    else -> {
                        held = ""
                        emit(VolcRealtimeEvent.UserTranscript(text, isFinal = true, isCompleteFinal = true, isCurrentTurn = true))
                        val p = planner
                        startReply { if (p != null) planned(p, text, it) else live(text, it) }
                    }
                }
                return false
            }
        }
    }

    /** 模型现想这一句;带 [ignoreMarks] 时回复开头是记号就整句不说。返回说出口的文字。 */
    private suspend fun live(text: String, ctx: ReplyContext): String {
        val gate = IgnoreGate(ignoreMarks, ctx)
        brain.reply(text, gate)
        gate.finish()
        return gate.spoken.toString()
    }

    /** 计划器先定这句怎么回:不出声、直接说准备好的、或先垫一句再交给模型现想。计划器出错按现想处理。 */
    private suspend fun planned(p: TurnPlanner, text: String, ctx: ReplyContext) {
        val turn = try {
            p.turn(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PlannedTurn.Live("")
        }
        when (turn) {
            PlannedTurn.Quiet -> brain.heard(text)
            is PlannedTurn.Say -> {
                brain.heard(text)
                brain.remember(turn.text)
                p.said(turn.text)
                ctx.say(turn.text)
            }
            is PlannedTurn.Live -> {
                if (turn.filler.isNotBlank()) ctx.say(turn.filler + "\n")
                val reply = live(text, ctx)
                p.said(listOf(turn.filler, reply).filter { it.isNotBlank() }.joinToString(""))
            }
        }
    }

    /**
     * 把模型的回复先压住几个字,看开头是不是「不接」的记号:是就整句不说,不是就照常放出去。
     * 记号是一整句的开头,所以只看去掉开头空白后的前几个字。
     */
    private class IgnoreGate(private val marks: List<String>, private val inner: ReplyContext) : ReplyContext {
        private val head = StringBuilder()
        private var decided = marks.isEmpty()
        private var ignored = false
        val spoken = StringBuilder()

        override suspend fun say(delta: String) {
            if (ignored) return
            if (decided) return pass(delta)
            head.append(delta)
            val t = head.trimStart().toString()
            if (marks.any { it.startsWith(t) && t.length < it.length }) return
            decided = true
            if (marks.any { t.startsWith(it) }) ignored = true else pass(head.toString())
        }

        /** 回复写完还没定(整句只有记号的前半截或空白):当作不接。 */
        fun finish() {
            decided = true
        }

        private suspend fun pass(delta: String) {
            spoken.append(delta)
            inner.say(delta)
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = inner.callTool(name, arguments)
    }

    /** Records one failure; true (and the call is failed) when it cannot recover. */
    private fun fatal(error: Throwable?): Boolean {
        val category = error?.let { VoiceModelError.from(it).category }
        val kind = when {
            category == VoiceErrorCategory.AUTH_FAILED || category == VoiceErrorCategory.MISSING_CREDENTIALS ||
                category == VoiceErrorCategory.INCOMPLETE_CONFIG ->
                VolcRealtimeException.Kind.AUTH
            category == VoiceErrorCategory.UNSUPPORTED -> VolcRealtimeException.Kind.MODEL_UNAVAILABLE
            failures.incrementAndGet() >= maxFailures -> when (category) {
                VoiceErrorCategory.RATE_LIMITED -> VolcRealtimeException.Kind.RATE_LIMITED
                VoiceErrorCategory.TIMEOUT -> VolcRealtimeException.Kind.TIMEOUT
                else -> VolcRealtimeException.Kind.NETWORK
            }
            else -> return false
        }
        emit(VolcRealtimeEvent.Failed(VolcRealtimeException(kind)))
        return true
    }

    // ---- speak ----

    private fun isAudible(): Boolean = audibleUntil > clock()

    /** 输入判断用:还在出声,或刚播完 [echoTailMs] 之内(线路把 Mika 自己的声音晚一点传回来)。 */
    private fun echoing(): Boolean = audibleUntil > 0L && audibleUntil + echoTailMs > clock()

    override val tracksPlayback: Boolean get() = true

    /**
     * 播放端回报还有 [ms] 毫秒的声音没真正播出去:[audibleUntil] 按送出的时长估,桥接排队、管道和电话播放轨都会让真实播放晚于它,
     * 按回报往后推。被打断(或还没出过声)时 [audibleUntil] 为 0,这时的回报来自清空前,不采信。
     */
    override fun playbackPending(ms: Long) {
        synchronized(lock) {
            val until = audibleUntil
            if (until > 0L && ms > 0L) audibleUntil = maxOf(until, clock() + ms)
        }
    }

    /**
     * Stops the current reply; the bridge is told so it drops audio already queued.
     * 开场白例外(见 [greeting]):[byUser] 为对方开口,开场白已经在播才停;Mika 自己的新回复不停开场白,
     * 开场白没播完之前都不停。Called under [lock].
     */
    private fun interrupt(byUser: Boolean) {
        val opening = greeting?.takeIf { it.isActive }
        if (opening != null && (!byUser || !isAudible())) {
            // 留着开场白,只撤掉排在它后面、还没出声的回复
            reply?.takeIf { it !== opening }?.cancel()
            reply = opening
            return
        }
        // 开场白这段回复已经结束,送出去的声音还没播完:新回复接在后面说,不清掉还没播的开场白
        if (!byUser && reply != null && reply === greeting && isAudible()) return
        greeting = null
        // 开场白后面排着回复时 reply 指向那条回复,开场白得一起停
        opening?.cancel()
        val job = reply ?: return
        reply = null
        job.cancel()
        if (isAudible()) emit(VolcRealtimeEvent.AssistantInterrupted)
        audibleUntil = 0
    }

    /**
     * 没在回复、用户也没在说(没有说到一半或刚说完还没回的话)时说下一条后台消息;
     * 不然就等(回复结束、用户这句想完时会再来叫)。Called under [lock].
     */
    private fun nextNotice() {
        if (closed || reply?.isActive == true || detector.inSpeech || unheard > 0) return
        val (text, ended) = notices.removeFirstOrNull() ?: return
        startReply(interruptCurrent = false, ended = ended) { brain.notice(text, it) }
    }

    /** [ended] 在这段回复收尾时回一次:完整说完为 true,被打断、出错或通话断了为 false。 */
    private fun startReply(
        interruptCurrent: Boolean = true,
        ended: ((Boolean) -> Unit)? = null,
        block: suspend (ReplyContext) -> Unit,
    ) {
        synchronized(lock) {
            // The new reply waits for the old one to unwind (it closes its tool calls in the brain's history).
            if (interruptCurrent) interrupt(byUser = false)
            val previous = replyJobs.toList()
            var spoken = false
            val next = scope.launch {
                previous.forEach { it.join() }
                try {
                    speakReply(block)
                    // 要交代说没说完的,等已经排出去的声音真的播完;这段里被插话打断照样算没说完
                    if (ended != null) while (isAudible()) delay(chunkMs.toLong())
                    spoken = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fatal(e)
                }
            }
            replyJobs += next
            next.invokeOnCompletion { cause ->
                synchronized(lock) {
                    replyJobs.remove(next)
                    nextNotice()
                }
                ended?.invoke(spoken && cause == null)
            }
            reply = next
        }
    }

    private suspend fun speakReply(block: suspend (ReplyContext) -> Unit) = coroutineScope {
        val pieces = Channel<String>(Channel.UNLIMITED)
        val splitter = SentenceSplitter()
        val player = launch { play(pieces) }
        // 流式朗读时:这段回复第一句没准备好的留给 play() 边合成边播,后面的句子一到就在后台整句合成,轮到时已经好了
        var streamTaken = false
        // 这段回复自己在后台起的合成;回复被打断时还没播的一并取消,不留在缓存里
        val mine = mutableListOf<Pair<String, Deferred<PcmAudioOut>>>()
        suspend fun enqueue(piece: String) {
            if (speakStream != null && !prepared.containsKey(piece)) {
                if (streamTaken) prepare(piece)?.let { mine += piece to it } else streamTaken = true
            }
            pieces.send(piece)
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {
                splitter.push(delta).forEach { enqueue(it) }
            }

            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? {
                val id = "cascade_${sessionTag}_${callIds.incrementAndGet()}"
                val result = CompletableDeferred<JsonObject>()
                pendingTools[id] = result
                emit(VolcRealtimeEvent.FunctionCall(id, name, arguments))
                return try {
                    result.await()
                } catch (e: CancellationException) {
                    if (pendingTools.remove(id) != null) orphanedTools[id] = name
                    throw e
                }
            }
        }
        try {
            try {
                block(ctx)
                splitter.flush()?.let { enqueue(it) }
            } finally {
                pieces.close()
            }
            player.join()
        } finally {
            mine.forEach { (piece, d) -> if (prepared.remove(piece, d)) d.cancel() }
        }
    }

    private suspend fun play(pieces: Channel<String>) {
        var started = false
        /** 送出一块声音;[first] 为这句的第一块,这时出这句的文字。 */
        suspend fun send(pcm: ByteArray, piece: String, first: Boolean) {
            if (pcm.isEmpty()) return
            if (!started) {
                started = true
                emit(VolcRealtimeEvent.AssistantAudioStarted)
            }
            if (first) emit(VolcRealtimeEvent.AssistantTranscript(piece))
            val chunk = OUTPUT_RATE * 2 * chunkMs / 1000
            var at = 0
            while (at < pcm.size) {
                while (audibleUntil - clock() > aheadMs) delay(chunkMs.toLong())
                val end = minOf(pcm.size, at + chunk)
                val bytes = pcm.copyOfRange(at, end)
                at = end
                val now = clock()
                audibleUntil = maxOf(audibleUntil, now) + bytes.size * 1000L / (OUTPUT_RATE * 2)
                emit(VolcRealtimeEvent.Audio(bytes))
            }
        }
        for (piece in pieces) {
            val ready = preparedSpeech(piece)
            if (ready == null && speakStream != null && !prepared.containsKey(piece)) {
                // 边合成边播;出错时还没出声就退回整句合成,已经出声就跳过这句剩下的
                var any = false
                try {
                    speakStream.invoke(piece).collect { part ->
                        val pcm = toOutput(part)
                        if (pcm.isNotEmpty()) {
                            send(pcm, piece, first = !any)
                            any = true
                        }
                    }
                    failures.set(0)
                    if (any) continue
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (any) continue
                }
            }
            val audio = try {
                ready ?: preparedSpeech(piece) ?: speak(piece)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (fatal(e)) return
                continue
            }
            failures.set(0)
            send(toOutput(audio), piece, first = true)
        }
        if (started) {
            emit(VolcRealtimeEvent.AssistantTextEnded)
            emit(VolcRealtimeEvent.AssistantAudioEnded)
        }
    }

    /** 取走先合成好的这句;没有、被取消或合成失败为 null(失败的那句也从缓存里拿掉,下次重来)。 */
    private suspend fun preparedSpeech(piece: String): PcmAudioOut? {
        val d = prepared[piece] ?: return null
        return try {
            d.await().also { prepared.remove(piece, d) }
        } catch (e: CancellationException) {
            if (!d.isCancelled) throw e
            prepared.remove(piece, d)
            null
        } catch (_: Exception) {
            prepared.remove(piece, d)
            null
        }
    }

    private fun toOutput(audio: PcmAudioOut): ByteArray {
        if (audio.sampleRate == OUTPUT_RATE) return audio.pcm
        val samples = Pcm16.toSamples(audio.pcm)
        return Pcm16.toBytes(Pcm16.resample(samples, audio.sampleRate, OUTPUT_RATE))
    }

    private fun emit(event: VolcRealtimeEvent) {
        if (!closed) out.trySend(event)
    }

    companion object {
        const val INPUT_RATE = 16_000
        const val OUTPUT_RATE = 24_000
        private const val FRAME = INPUT_RATE / 50

        /** 一段话按朗读切成的句子;先合成好的缓存按它存取,和 [speakReply] 切出来的对得上。 */
        internal fun pieces(text: String): List<String> {
            val splitter = SentenceSplitter()
            return splitter.push(text) + listOfNotNull(splitter.flush())
        }
    }
}
