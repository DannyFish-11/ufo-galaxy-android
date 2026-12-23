package com.ufo.galaxy.bridge

import android.util.Log
import com.ufo.galaxy.dialogue.PhoneDialogue
import com.ufo.galaxy.dialogue.spoken
import com.ufo.galaxy.history.SessionHistorySummary
import com.ufo.galaxy.local.LocalLoopExecutor
import com.ufo.galaxy.local.LocalLoopOptions
import com.ufo.galaxy.local.LocalLoopResult
import com.ufo.galaxy.loop.LoopStatus
import com.ufo.galaxy.network.GalaxyWebSocketClient
import com.ufo.galaxy.runtime.SourceRuntimePosture
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 应用层的桥接 Agent:把 [BridgeAgentRuntime] 接到连接、本地循环、历史与界面上。
 *
 * - 收:WebSocket 上的 `a2a` 帧交给运行时;每次重新登记后补发还没确认的。
 * - 上下文:手机手里那一份在 [PhoneDialogue]。交接时给中心它还没听过的几句(外加正在跑的本地循环进度、
 *   最近几次本地执行);中心交还时补回主线上的几句,手机自己的模型接着说。屏幕不传
 *   (所有者定的:截图只在中心要动手机时才传)。
 * - 委派:中心交来的整段目标用本地循环做([LocalLoopExecutor]),步数变化作为进度报回去。
 * - 回答与交还:交给界面登记的监听者([addListener])。
 *
 * 人说的话要不要走中心由 [com.ufo.galaxy.input.InputRouter] 问 [say]。
 */
object BridgeAgent {
    private const val TAG = "BridgeAgent"
    private const val MAX_TRAJECTORY = 5

    /** 界面上的事:回答到了、中心说了一句进度、上下文交还了。 */
    interface Listener {
        fun onReply(text: String, success: Boolean)
        /** 进度不是回答:不结束「正在处理」、不朗读。 */
        fun onProgress(text: String) = Unit
        fun onReturned(summary: String, openItems: List<String>) = Unit
    }

    @Volatile
    private var runtime: BridgeAgentRuntime? = null

    private val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile
    private var dialogue: PhoneDialogue? = null

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }

    fun removeListener(l: Listener) { listeners.remove(l) }

    /** 桥接 Agent 装上了没有。 */
    val installed: Boolean get() = runtime?.installed == true

    /** 人说的话交给中心智能体;没装上返回 false。 */
    fun say(text: String): Boolean {
        if (runtime?.say(text) != true) return false
        dialogue?.add(PhoneDialogue.ROLE_USER, text, shared = true)
        return true
    }

    /** 中心交来的、上一个进程没做完的那件事有了结果([result] 为空 = 没接着做,原因在 [why])。 */
    fun finishGoal(taskId: String, result: LocalLoopResult?, why: String) {
        runtime?.finishGoal(taskId, result?.let(::report) ?: buildJsonObject { put("success", false); put("error", why) })
    }

    private fun report(r: LocalLoopResult): JsonObject = buildJsonObject {
        put("success", r.isSuccess)
        put("status", r.status)
        put("steps", r.stepCount)
        put("summary", r.spoken())
        // 模型看着屏幕说办完了才算核对过;步骤走完了没人看过结果的,中心别当成一定做成了
        put("confirmed", r.isConfirmed)
        r.stopReason?.let { put("stop_reason", it) }
        r.error?.let { put("error", it) }
    }

    @Volatile
    private var returned = CompletableDeferred<Unit>()

    /** 关跨设备之前请中心交还上下文;没装上返回 false。 */
    fun requestReturn(): Boolean {
        returned = CompletableDeferred()
        return runtime?.requestReturn() == true
    }

    /** 等中心把上下文交还回来,最多等 [timeoutMs];等到了返回 true。 */
    suspend fun awaitReturned(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) { returned.await() } != null

    /**
     * 应用启动时接一次(WebSocket 客户端建好之后)。
     */
    fun install(
        client: GalaxyWebSocketClient,
        scope: CoroutineScope,
        loopExecutor: () -> LocalLoopExecutor?,
        loopStatus: () -> StateFlow<LoopStatus>?,
        history: () -> List<SessionHistorySummary>,
        dialogue: PhoneDialogue,
    ) {
        this.dialogue = dialogue
        val host = object : BridgeAgentRuntime.Host {
            override fun handoffContext(resumed: Boolean): JsonObject? {
                val fresh = dialogue.unshared()
                if (resumed && fresh.isEmpty()) return null
                fresh.lastOrNull()?.let { dialogue.markShared(it.ts) }
                return context(fresh, withTrajectory = !resumed)
            }

            private fun context(fresh: List<PhoneDialogue.Turn>, withTrajectory: Boolean): JsonObject = buildJsonObject {
                put("dialog", buildJsonArray {
                    fresh.forEach { t ->
                        add(buildJsonObject { put("role", t.role); put("text", t.text); put("ts", t.ts) })
                    }
                })
                val running = loopStatus()?.value as? LoopStatus.Running
                if (running != null) {
                    put("loop_progress", buildJsonObject {
                        put("step", running.stepIndex)
                        put("total", running.totalSteps)
                        put("action", running.currentAction)
                    })
                }
                if (withTrajectory) put("trajectory", buildJsonArray {
                    runCatching { history() }.getOrNull().orEmpty().take(MAX_TRAJECTORY).forEach { h ->
                        add(buildJsonObject {
                            put("action", h.originalGoal)
                            put("status", h.status)
                            put("steps", h.stepCount)
                        })
                    }
                })
            }

            override fun onReply(text: String, success: Boolean) {
                dialogue.add(PhoneDialogue.ROLE_ASSISTANT, text, shared = true)
                if (listeners.isEmpty()) Log.i(TAG, "reply arrived with no screen listening: ${text.take(60)}")
                listeners.forEach { it.onReply(text, success) }
            }

            override fun onProgress(text: String) {
                listeners.forEach { it.onProgress(text) }
            }

            override fun runGoal(
                taskId: String,
                goal: String,
                constraints: List<String>,
                progress: (JsonObject) -> Unit,
                done: (JsonObject) -> Unit,
            ) {
                val executor = loopExecutor()
                if (executor == null) {
                    done(buildJsonObject { put("success", false); put("error", "local loop not ready") })
                    return
                }
                scope.launch(Dispatchers.IO) {
                    val watch = launch {
                        var lastStep = -1
                        loopStatus()?.collect { s ->
                            if (s is LoopStatus.Running && s.stepIndex != lastStep) {
                                lastStep = s.stepIndex
                                progress(buildJsonObject {
                                    put("step", s.stepIndex)
                                    put("total", s.totalSteps)
                                    put("action", s.currentAction)
                                })
                            }
                        }
                    }
                    val result = try {
                        report(executor.execute(
                            LocalLoopOptions(goal, sourceRuntimePosture = SourceRuntimePosture.JOIN_RUNTIME, constraints = constraints, taskId = taskId)
                        ))
                    } catch (e: Exception) {
                        Log.w(TAG, "delegated goal failed: ${e.message}")
                        buildJsonObject { put("success", false); put("error", e.message ?: "local loop failed") }
                    } finally {
                        watch.cancel()
                    }
                    done(result)
                }
            }

            override fun onReturned(summary: String, openItems: List<String>, turns: List<Pair<String, String>>) {
                dialogue.takeBack(turns, openItems.size)
                Log.i(TAG, "context returned by the center (${openItems.size} open item(s))")
                listeners.forEach { it.onReturned(summary, openItems) }
                returned.complete(Unit)
            }
        }
        val rt = BridgeAgentRuntime({ client.currentDeviceId() }, { client.sendJson(it) }, host)
        runtime = rt
        client.addListener(object : GalaxyWebSocketClient.Listener {
            override fun onConnected() = Unit
            override fun onDisconnected() = Unit
            override fun onMessage(message: String) = Unit
            override fun onError(error: String) = Unit
            override fun onA2AFrame(frameJson: String) = rt.onFrame(frameJson)

            // 登记帧发出之后补发:中心按顺序处理同一条连接上的帧,登记先于补发的消息生效
            override fun onDeviceRegisterSent(deviceId: String, traceId: String?) {
                val n = rt.resendUnacked()
                if (n > 0) Log.i(TAG, "resent $n unacknowledged A2A message(s)")
            }
        })
    }
}
