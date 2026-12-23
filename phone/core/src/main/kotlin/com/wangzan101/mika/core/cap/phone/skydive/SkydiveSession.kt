package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort

/** 一次 Skydive 会话怎么结束的。 */
enum class SkydiveEnd {
    /** 模型发了 computer.stop:它认为做完了。 */
    Done,
    /** 到了时限还没做完。 */
    TimedOut,
    /** 服务端关了会话或连接断了。 */
    Closed,
    /** 服务端报错(额度、参数……),见 [SkydiveOutcome.error]。 */
    Failed,
    /** 403:ChatGPT 拒绝了。可能是账号没有 Skydive 权限,也可能是 [SkydiveProtocol.CLIENT_VERSION] 太旧,应答里分不出来。 */
    NotEligible,
    /** 没登录或登录失效。 */
    SignInNeeded,
}

data class SkydiveOutcome(
    val end: SkydiveEnd,
    /** 执行了的指令,按顺序的简写(「点 (512,880)」「打字 5 个字」……),最多留最近 [MAX_LOG] 条。 */
    val actions: List<String>,
    val executed: Int,
    val failed: Int,
    /** 服务端说的话(有文字的事件拼起来),没有为空。 */
    val said: String = "",
    /** 收到过的、没处理的事件类型(看服务端还发了什么)。 */
    val otherEvents: Set<String> = emptySet(),
    val error: String? = null,
    val sessionId: String? = null,
    val elapsedMs: Long = 0,
    /** 启动前就绪手机屏失败(如 phone_unavailable);非空时 [SkydiveOperate] 按普通手机动作的不可用语义返回。 */
    val screenFailure: ActionResult.Failed? = null,
) {
    companion object { const val MAX_LOG = 40 }
}

/**
 * 跑一次 Skydive:在 [screen] 上开连接、握手、把 [goal] 交给它,收指令一条条执行并回执,直到它说做完、出错、断开或到 [maxMs]。
 * [onAction] 每执行一条报一次(给进度显示)。取消时连接一并关掉。
 */
class SkydiveSession(
    private val port: SkydivePort,
    private val screen: ScreenPort,
    private val model: String = SkydiveProtocol.DEFAULT_MODEL,
    private val now: () -> Long = System::currentTimeMillis,
    private val url: String = SkydiveProtocol.URL,
) {
    suspend fun run(goal: String, maxMs: Long, onAction: (String) -> Unit = {}): SkydiveOutcome {
        val started = now()
        val log = ArrayDeque<String>()
        var executed = 0
        var failed = 0
        val said = StringBuilder()
        val conn = when (val c = SkydiveConnection.open(port, screen, model, url, now)) {
            is Connected.Failed -> return SkydiveOutcome(c.end, emptyList(), 0, 0, error = c.detail, sessionId = c.sessionId, elapsedMs = now() - started, screenFailure = c.screenFailure)
            is Connected.Ok -> c.connection
        }
        fun outcome(end: SkydiveEnd, error: String? = null) = SkydiveOutcome(
            end, log.toList(), executed, failed, said.toString().trim().take(MAX_SAID), conn.otherEvents, error, conn.sessionId, now() - started,
        )
        conn.use {
            // 先说明这是手机(和实时操控页同一条说明),再交代要做的事
            conn.say(SkydiveProtocol.phonePrimer(port.launcher != null) + "\n\n" + goal)
            val deadline = started + maxMs
            while (true) {
                val left = deadline - now()
                if (left <= 0) return outcome(SkydiveEnd.TimedOut)
                when (val ev = conn.next(left)) {
                    is Inbound.Commands -> {
                        val stop = conn.execute(ev.commands, after = { c, code ->
                            if (code == null) executed++ else failed++
                            describe(c, conn.driver, code)?.let { line ->
                                log.addLast(line)
                                while (log.size > SkydiveOutcome.MAX_LOG) log.removeFirst()
                                onAction(line)
                            }
                        })
                        if (stop) return outcome(SkydiveEnd.Done)
                    }
                    is Inbound.Ended -> return outcome(ev.end, ev.detail)
                    is Inbound.Said -> said.append(ev.text)
                    Inbound.Quiet -> return outcome(SkydiveEnd.TimedOut)
                    Inbound.Ignored -> Unit
                }
            }
        }
    }

    private fun describe(c: Command, d: SkydiveDriver, failure: String?): String? {
        val (x, y) = d.toScreen(d.cursorX, d.cursorY)
        val line = when (c) {
            is Command.Click -> "tap ($x,$y)"
            is Command.Release -> if (d.releasedDrag) "swipe to ($x,$y)" else return null
            is Command.Hotkey -> "hotkey ${c.name}"
            is Command.Hold -> "hold ${c.key}"
            is Command.Scroll -> "scroll at ($x,$y) by (${c.dx?.value?.toInt() ?: 0},${c.dy?.value?.toInt() ?: 0})"
            is Command.Text -> "type ${c.text.length} chars"
            is Command.Press -> "key ${c.key}"
            is Command.Key -> "key ${c.name}"
            is Command.LongPress -> "long press ($x,$y)"
            is Command.Unknown -> "unknown ${c.type}"
            Command.Stop -> "stop"
            else -> return null
        }
        return if (failure == null) line else "$line failed: $failure"
    }

    companion object {
        const val MAX_SAID = 2000
    }
}
