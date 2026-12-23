package com.wangzan101.mika.core.cap.phone.skydive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.wangzan101.mika.core.screen.uistate.ScreenPort

/**
 * 一直开着的 Skydive 会话(实时操控页用):连上以后用户一句一句说([say]),Skydive 发来的指令当场执行;
 * 「停下」([stop])之后它再发的指令不执行(回执写被用户停了),下一句话再接着做;用户自己碰屏([pause])时同样不执行,
 * 交还([resume])时告诉它从现在的画面接着做。
 *
 * 界面看 [state](连接中、等你说、在做、你在操作、结束)、[step](它这一步在做什么)、[pointer](它的手指,画面上的比例坐标)
 * 和 [taps](落指,画波纹)。
 */
class SkydiveLive(
    private val port: SkydivePort,
    private val screen: ScreenPort,
    private val scope: CoroutineScope,
    private val model: () -> String = { SkydiveProtocol.DEFAULT_MODEL },
    private val now: () -> Long = System::currentTimeMillis,
    private val url: String = SkydiveProtocol.URL,
    private val quietMs: Long = QUIET_MS,
) {
    sealed interface State {
        data object Connecting : State
        /** 等你说;[done] 是刚做完一件(它发了 stop)。 */
        data class Idle(val done: Boolean = false, val stopped: Boolean = false) : State
        data object Working : State
        /** 你自己在屏上操作,它在等。 */
        data object Paused : State
        data class Ended(val end: SkydiveEnd, val detail: String? = null) : State
    }

    /** 它这一步做的事(界面按类别写成话)。 */
    data class Step(val kind: Kind, val text: String? = null) {
        enum class Kind { Tap, Swipe, Scroll, Type, Key, LongPress, Wait }
    }

    private val _state = MutableStateFlow<State>(State.Connecting)
    val state: StateFlow<State> = _state.asStateFlow()
    private val _step = MutableStateFlow<Step?>(null)
    val step: StateFlow<Step?> = _step.asStateFlow()
    /** 它的手指在画面上的位置(0–1 的比例);不在做时为 null。 */
    private val _pointer = MutableStateFlow<Pair<Float, Float>?>(null)
    val pointer: StateFlow<Pair<Float, Float>?> = _pointer.asStateFlow()
    private val _taps = MutableSharedFlow<Pair<Float, Float>>(extraBufferCapacity = 8)
    val taps: SharedFlow<Pair<Float, Float>> = _taps.asSharedFlow()
    /** 它最近说的一句(有文字的事件);没有为空。 */
    private val _said = MutableStateFlow("")
    val said: StateFlow<String> = _said.asStateFlow()

    @Volatile private var conn: SkydiveConnection? = null
    @Volatile private var closed = false
    private var loop: Job? = null
    @Volatile private var stopped = false
    @Volatile private var paused = false

    /** 连上;失败时 [state] 是 [State.Ended],返回 false。 */
    suspend fun start(): Boolean {
        _state.value = State.Connecting
        val c = when (val r = SkydiveConnection.open(port, screen, model(), url, now)) {
            is Connected.Failed -> { end(r.end, r.detail); return false }
            is Connected.Ok -> r.connection
        }
        // 连的时候页面已经关了
        if (closed) { c.close(); return false }
        conn = c
        // 先说明手机和电脑不一样的地方
        c.say(SkydiveProtocol.phonePrimer(port.launcher != null))
        _state.value = State.Idle()
        loop = scope.launch { receive(c) }
        return true
    }

    /** 说一句(第一句是要做的事,之后是插话);停下、暂停都解除。 */
    fun say(text: String) {
        val c = conn ?: return
        if (_state.value is State.Ended) return
        stopped = false
        paused = false
        _state.value = State.Working
        c.say(text)
    }

    /** 停下:它再发来的指令都不执行,直到下一句话。 */
    fun stop() {
        if (_state.value is State.Ended) return
        stopped = true
        _pointer.value = null
        _step.value = null
        _state.value = State.Idle(stopped = true)
    }

    /** 用户自己碰屏:暂停执行它的指令。 */
    fun pause() {
        if (_state.value is State.Ended) return
        paused = true
        _pointer.value = null
        _state.value = State.Paused
    }

    /** 交还:告诉它用户动过屏,从现在的画面接着做。 */
    fun resume(note: String) {
        if (!paused) return
        say(note)
    }

    fun close() {
        closed = true
        loop?.cancel()
        conn?.close()
        conn = null
        if (_state.value !is State.Ended) _state.value = State.Ended(SkydiveEnd.Closed)
    }

    private fun end(e: SkydiveEnd, detail: String?) {
        conn?.close()
        conn = null
        _pointer.value = null
        _state.value = State.Ended(e, detail)
    }

    private suspend fun receive(c: SkydiveConnection) {
        while (true) {
            // 在做时它停了一阵不发指令,就当这一轮做完了:它不一定发 computer.stop
            when (val ev = c.next(if (_state.value is State.Working) quietMs else null)) {
                Inbound.Quiet -> if (_state.value is State.Working) finishedTurn()
                is Inbound.Commands -> {
                    val finished = c.execute(
                        ev.commands,
                        skip = { if (paused) "user_in_control" else if (stopped) "stopped_by_user" else null },
                        before = { cmd ->
                            if (_state.value !is State.Working) _state.value = State.Working
                            describe(cmd)?.let { _step.value = it }
                        },
                        after = { cmd, _ -> track(cmd, c.driver) },
                    )
                    if (finished && !paused && !stopped) finishedTurn()
                }
                is Inbound.Said -> _said.value = ev.text.take(300)
                is Inbound.Ended -> {
                    if (_state.value !is State.Ended) end(ev.end, ev.detail)
                    return
                }
                Inbound.Ignored -> Unit
            }
        }
    }

    private fun finishedTurn() {
        _pointer.value = null
        _step.value = null
        _state.value = State.Idle(done = true)
    }

    companion object {
        /** 在做时这么久没有新指令,就当这一轮做完了。 */
        const val QUIET_MS = 5_000L
    }

    private fun track(c: Command, d: SkydiveDriver) {
        val p = d.cursorX.toFloat() / d.videoWidth to d.cursorY.toFloat() / d.videoHeight
        when (c) {
            is Command.Move, is Command.Drag, is Command.Release, is Command.Scroll -> _pointer.value = p
            is Command.Click, is Command.LongPress -> { _pointer.value = p; _taps.tryEmit(p) }
            else -> Unit
        }
    }

    private fun describe(c: Command): Step? = when (c) {
        is Command.Click -> Step(Step.Kind.Tap)
        is Command.Drag -> Step(Step.Kind.Swipe)
        is Command.Scroll -> Step(Step.Kind.Scroll)
        is Command.Text -> Step(Step.Kind.Type, c.text.take(40))
        is Command.Press -> Step(Step.Kind.Key, c.key)
        is Command.Hotkey -> Step(Step.Kind.Key, c.name)
        is Command.Key -> Step(Step.Kind.Key, c.name)
        is Command.LongPress -> Step(Step.Kind.LongPress)
        is Command.Sleep, Command.Wait -> Step(Step.Kind.Wait)
        else -> null
    }
}
