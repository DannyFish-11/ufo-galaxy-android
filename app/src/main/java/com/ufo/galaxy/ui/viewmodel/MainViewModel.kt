package com.ufo.galaxy.ui.viewmodel

import android.app.Application
import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ufo.galaxy.UFOGalaxyApplication
import com.ufo.galaxy.data.ChatMessage
import com.ufo.galaxy.data.MessageRole
import com.ufo.galaxy.config.DevicePairingClient
import com.ufo.galaxy.debug.LocalLoopDebugViewModel
import com.ufo.galaxy.input.InputRouter
import com.ufo.galaxy.local.LocalLoopOptions
import com.ufo.galaxy.network.GalaxyWebSocketClient
import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.runtime.RuntimeController
import com.ufo.galaxy.runtime.CrossDeviceSetupError
import com.ufo.galaxy.runtime.ExecutionRouteTag
import com.ufo.galaxy.runtime.InflightContinuityDisposition
import com.ufo.galaxy.runtime.PhaseStateMachine
import com.ufo.galaxy.runtime.TakeoverFallbackEvent
import com.ufo.galaxy.speech.SpeechInputManager
import com.ufo.galaxy.speech.SpeechState
import com.ufo.galaxy.transport.AipTransportManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * A single error entry recorded for the diagnostics panel.
 *
 * @param ts     Unix timestamp in milliseconds when the error was observed.
 * @param reason Human-readable error description.
 */
data class ErrorEntry(val ts: Long, val reason: String)

/**
 * A single task entry recorded for the diagnostics panel.
 *
 * @param ts      Unix timestamp in milliseconds when the task was received or completed.
 * @param taskId  The task identifier.
 * @param outcome Short outcome string (e.g. "received", "success", "failed", "timeout", "cancelled").
 */
data class TaskEntry(val ts: Long, val taskId: String, val outcome: String)

/**
 * 主界面 UI 状态
 */
data class MainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val isLoading: Boolean = false,
    val isScrollExpanded: Boolean = true,
    val isConnected: Boolean = false,
    val error: String? = null,
    val isListening: Boolean = false,
    val partialSpeechResult: String = "",
    /** Mirrors [AppSettings.crossDeviceEnabled]; drives the settings toggle in the UI. */
    val crossDeviceEnabled: Boolean = false,
    /** True when local model files are present and verified. */
    val modelReady: Boolean = false,
    /** True when the HardwareKeyListener accessibility service is enabled. */
    val accessibilityReady: Boolean = false,
    /** True when the SYSTEM_ALERT_WINDOW overlay permission is granted. */
    val overlayReady: Boolean = false,
    /** True when any readiness check has failed; autonomous execution may be limited. */
    val degradedMode: Boolean = false,
    /** Number of outgoing task results currently queued offline (read-only debug info). */
    val queueSize: Int = 0,
    /** Number of consecutive reconnect attempts since last successful connect (read-only debug info). */
    val reconnectAttempt: Int = 0,
    // ── Diagnostics (PR15) ───────────────────────────────────────────────────
    /** Task id of the most recently received task_assign or goal_execution. */
    val lastTaskId: String = "",
    /** Most recent error reason (from WS error or task result error field). */
    val lastErrorReason: String = "",
    /** True while the diagnostics panel is visible. */
    val showDiagnostics: Boolean = false,
    // ── Diagnostics UX (PR17) ────────────────────────────────────────────────
    /** Up to 5 most recent errors recorded in the current session, newest-last. */
    val recentErrors: List<ErrorEntry> = emptyList(),
    /** Up to 5 most recent task ids and their outcomes, newest-last. */
    val recentTaskIds: List<TaskEntry> = emptyList(),
    /** True when the active network connection appears reachable (WS connected). */
    val networkOk: Boolean = false,
    /** True when the OS battery-optimisation exemption has been granted for this app. */
    val batteryOptimizationsDisabled: Boolean = false,
    /**
     * Non-null when the cross-device runtime failed to register (network error or timeout).
     * The value is the human-readable failure reason. Set back to null via
     * [MainViewModel.clearRegistrationFailure] after the user dismisses the dialog.
     */
    val registrationFailure: String? = null,
    /**
     * PR-27 — Typed category of the most recent registration failure; non-null when
     * [registrationFailure] is also non-null.
     *
     * Consumers use this to present category-appropriate recovery actions in the
     * registration failure dialog:
     *  - [CrossDeviceSetupError.Category.CONFIGURATION] → "Open Settings" CTA.
     *  - [CrossDeviceSetupError.Category.NETWORK] → "Retry" CTA.
     *  - [CrossDeviceSetupError.Category.CAPABILITY_NOT_SATISFIED] → "Open Permissions" CTA.
     *
     * Reset to `null` together with [registrationFailure] by
     * [MainViewModel.clearRegistrationFailure].
     */
    val registrationFailureCategory: CrossDeviceSetupError.Category? = null,
    // ── Network settings (网络与诊断增强包) ──────────────────────────────────
    /** True while the network settings screen is shown. */
    val showNetworkSettings: Boolean = false,
    /** True while a network diagnostics run is in progress. */
    val isDiagnosticsRunning: Boolean = false,
    /** Text of the last completed diagnostics run; null if not yet run. */
    val diagnosticsReport: String? = null,
    // ── Local-loop debug panel (PR-G) ─────────────────────────────────────────
    /** True while the local-loop debug panel is visible. Debug-only entry point. */
    val showLocalLoopDebug: Boolean = false,
    // ── PR-29: Execution route tracking ──────────────────────────────────────
    /**
     * The execution route that produced the most recent task result, or `null` if no task
     * has completed yet since [MainViewModel] was created.
     *
     * Updated by [MainViewModel] whenever a result arrives via any path:
     *  - [ExecutionRouteTag.LOCAL] — local [com.ufo.galaxy.local.LocalLoopExecutor] result.
     *  - [ExecutionRouteTag.CROSS_DEVICE] — server message via WebSocket.
     *  - [ExecutionRouteTag.FALLBACK] — delegated takeover failure (TakeoverFallbackEvent).
     *  - [ExecutionRouteTag.DELEGATED] — successful delegated takeover completion.
     *
     * **Lifecycle**: persists across individual tasks within a session — it always reflects
     * the last completed task's route and is never reset between tasks.  It starts as `null`
     * and remains `null` until the first task result of any kind is received.
     *
     * Exposed as a diagnostic field; not shown in user-facing chat text.
     */
    val lastExecutionRoute: ExecutionRouteTag? = null,
    // ── PR-30: Operator-facing observability additions ────────────────────────
    /**
     * PR-30 — Per-route execution counts accumulated since [MainViewModel] was created.
     *
     * Incremented every time [lastExecutionRoute] is set.  Each entry maps an
     * [ExecutionRouteTag] to the number of results that arrived via that path during the
     * current session.  Zero-count entries are omitted (not present in the map).
     *
     * Exposed for operator-facing diagnostics (see [MainViewModel.buildDiagnosticsText])
     * and for regression tests that verify route-count bookkeeping.
     */
    val executionRouteCounts: Map<ExecutionRouteTag, Int> = emptyMap(),
    /**
     * PR-30 — Category of the **last** observed setup / registration failure, or `null`
     * when no failure has occurred in the current session.
     *
     * Unlike [registrationFailureCategory] — which is cleared together with
     * [registrationFailure] when the user dismisses the dialog — this field is **never
     * cleared**.  It provides a persistent operator-visible signal of the most recent
     * setup failure category, useful for diagnosing rollout issues without relying on
     * dialog-dismiss timing.
     *
     * Set by the [MainViewModel] observer of [RuntimeController.setupError].
     */
    val lastSetupFailureCategory: CrossDeviceSetupError.Category? = null,
    // ── PR-31: Rollout-control snapshot ──────────────────────────────────────
    /**
     * PR-31 — Snapshot of all rollout-control flags as reported by
     * [RuntimeController.rolloutControlSnapshot].
     *
     * Null before the first emission from [RuntimeController] (typically immediately after
     * the ViewModel observes the flow for the first time).  The snapshot is updated
     * whenever the underlying flags change (e.g. after [RuntimeController.applyKillSwitch]
     * or after settings are saved).
     *
     * Exposed for operator-facing diagnostics and regression tests.
     */
    val rolloutControlSnapshot: com.ufo.galaxy.runtime.RolloutControlSnapshot? = null,
    // ── PR-33: Reconnect resilience and recovery UX ───────────────────────────
    /**
     * PR-33 — Current reconnect recovery state, driven by
     * [com.ufo.galaxy.runtime.RuntimeController.reconnectRecoveryState].
     *
     * Surface layers observe this to show a product-grade "Recovering…" indicator during
     * short WS disconnects so the user understands the system is self-healing rather than
     * fully broken.  Transitions:
     *
     *  - [com.ufo.galaxy.runtime.ReconnectRecoveryState.IDLE] — connected or stopped; normal UI.
     *  - [com.ufo.galaxy.runtime.ReconnectRecoveryState.RECOVERING] — show subtle banner.
     *  - [com.ufo.galaxy.runtime.ReconnectRecoveryState.RECOVERED] — briefly show "Connected".
     *  - [com.ufo.galaxy.runtime.ReconnectRecoveryState.FAILED] — show "Reconnect" CTA.
     */
    val reconnectRecoveryState: com.ufo.galaxy.runtime.ReconnectRecoveryState =
        com.ufo.galaxy.runtime.ReconnectRecoveryState.IDLE,
    /**
     * Android-local classification for any previously in-flight delegated task after a restart
     * or recovery boundary. This lets the UI show "lost" / "requires reconciliation" instead
     * of implying the prior execution is still running.
     */
    val inflightContinuityState: InflightContinuityDisposition =
        InflightContinuityDisposition.RESUMED_CLEANLY,
    /** Task id referenced by [inflightContinuityState], when Android has one. */
    val inflightContinuityTaskId: String? = null,
    // 智能体处理这台手机那件请求的进度(SILENT = 手上没有这台手机的事)。不是电脑的三态。
    // Updated by observing PhaseStateMachine.currentPhase in MainViewModel.
    val currentPhase: PhaseStateMachine.Phase = PhaseStateMachine.Phase.SILENT,
    // ── 设备配对(零输入·别处批准)──────────────────────────────────────────────
    /**
     * 配对进行中的可读状态(供设置页显示"等待批准…/已配对/被拒"等);null=未在配对。
     * 由 [MainViewModel.pairThisDevice] 驱动,配对结束(成功/失败)后回落 null 或终态短语。
     */
    val pairingStatus: String? = null,
    /** True 期间"配对此设备"按钮置灰,防重复发起。 */
    val isPairing: Boolean = false
)

/**
 * 主界面 ViewModel
 * 管理聊天状态、与 Galaxy 服务器的通信和语音输入
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    
    companion object {
        private const val TAG = "MainViewModel"
        private const val NEEDS_REPAIR_TEXT = "电脑不认这台手机了(令牌过期或已被移除),请到「网络设置」重新配对"
        /** Outcome written when a task_assign/goal_execution is first received. */
        internal const val OUTCOME_RECEIVED  = "received"
    }
    
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    
    private val webSocketClient: GalaxyWebSocketClient
        get() = UFOGalaxyApplication.webSocketClient

    /**
     * Unified input router shared by this ViewModel and [com.ufo.galaxy.service.EnhancedFloatingService].
     *  - crossDeviceEnabled=false → local; [LocalLoopExecutor.execute] runs in [viewModelScope] and
     *    [onLocalResult] updates the chat and clears isLoading.
     *  - crossDeviceEnabled=true + WS connected → AIP v3 task_submit uplink; isLoading cleared
     *    later by [handleServerMessage] / [wsListener].
     *  - crossDeviceEnabled=true + WS NOT connected → [onError] surfaces the reason; isLoading
     *    is cleared immediately.
     */
    private val inputRouter: InputRouter by lazy {
        InputRouter(
            settings = UFOGalaxyApplication.appSettings,
            webSocketClient = AipTransportManager.getInstance(),
            localLoopExecutor = UFOGalaxyApplication.localLoopExecutor,
            coroutineScope = viewModelScope,
            onLocalResult = { result ->
                val presentation = UnifiedResultPresentation.fromLocalResult(result)
                // Record the outcome for the diagnostics panel.
                pushTaskId(result.sessionId, presentation.outcome)

                // PR-30: Structured execution-route log for operator diagnostics.
                GalaxyLogger.log(
                    GalaxyLogger.TAG_EXEC_ROUTE,
                    mapOf("route" to ExecutionRouteTag.LOCAL.wireValue, "task_id" to result.sessionId)
                )

                val assistantMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = MessageRole.ASSISTANT,
                    content = presentation.summary,
                    timestamp = System.currentTimeMillis()
                )
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages + assistantMessage,
                        isLoading = false,
                        // PR-29: record which execution path produced this result.
                        lastExecutionRoute = ExecutionRouteTag.LOCAL,
                        // PR-30: increment per-route counter for operator diagnostics.
                        executionRouteCounts = incrementRouteCount(state.executionRouteCounts, ExecutionRouteTag.LOCAL)
                    )
                }
                maybeSpeakResponse(presentation.summary)
            },
            onError = { reason ->
                Log.e(TAG, "InputRouter error: $reason")
                pushError(reason)
                _uiState.update { it.copy(error = reason, isLoading = false) }
            },
            conversationBridge = { text -> com.ufo.galaxy.bridge.BridgeAgent.say(text) }
        )
    }

    /**
     * 跨设备整体方案阶段 3:中心派来的桥接 Agent 装上之后,人说的话进中心智能体的同一个会话,
     * 回答从这里回到对话列表;关跨设备时中心交还的摘要也落在这里。
     */
    private val bridgeListener = object : com.ufo.galaxy.bridge.BridgeAgent.Listener {
        override fun onReply(text: String, success: Boolean) {
            val reply = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = MessageRole.ASSISTANT,
                content = text,
                timestamp = System.currentTimeMillis()
            )
            _uiState.update { state ->
                state.copy(
                    messages = state.messages + reply,
                    isLoading = false,
                    lastExecutionRoute = ExecutionRouteTag.CROSS_DEVICE,
                    executionRouteCounts = incrementRouteCount(state.executionRouteCounts, ExecutionRouteTag.CROSS_DEVICE)
                )
            }
            maybeSpeakResponse(text)
        }

        /** 中心说的一句进度:作为一条状态放进对话,还在处理(不收加载、不朗读)。 */
        override fun onProgress(text: String) {
            val note = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = MessageRole.SYSTEM,
                content = text,
                timestamp = System.currentTimeMillis()
            )
            _uiState.update { it.copy(messages = it.messages + note) }
        }

        override fun onReturned(summary: String, openItems: List<String>) {
            if (summary.isBlank() && openItems.isEmpty()) return
            val note = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = MessageRole.SYSTEM,
                content = buildString {
                    append("中心交还了上下文")
                    if (summary.isNotBlank()) append(":").append(summary)
                    if (openItems.isNotEmpty()) append("(还有 ${openItems.size} 件没做完)")
                },
                timestamp = System.currentTimeMillis()
            )
            _uiState.update { it.copy(messages = it.messages + note) }
        }
    }
    
    // 语音输入管理器
    private val speechManager: SpeechInputManager by lazy {
        SpeechInputManager(getApplication<Application>().applicationContext)
    }

    // 语音输出管理器(设备侧 TTS)—— 全模态输出的另一半:让助手在手机上【出声】。
    private val speechOutputManager: com.ufo.galaxy.speech.SpeechOutputManager by lazy {
        com.ufo.galaxy.speech.SpeechOutputManager(getApplication<Application>().applicationContext)
    }

    // 仅在【语音发起】的这一轮把助手回复念出来(文字输入的轮次不吵)。
    @Volatile private var speakNextResponse = false

    /** 若本轮由语音发起,把助手回复念出来(念一次即清标记);TTS 不可用会静默降级不崩。 */
    private fun maybeSpeakResponse(text: String) {
        if (speakNextResponse) {
            speakNextResponse = false
            speechOutputManager.speak(text)
        }
    }

    private val wsListener = object : GalaxyWebSocketClient.Listener {
        override fun onConnected() {
            Log.d(TAG, "WebSocket 已连接")
            _uiState.update { it.copy(isConnected = true, error = null, networkOk = true) }
        }

        override fun onDisconnected() {
            Log.d(TAG, "WebSocket 已断开")
            _uiState.update { it.copy(isConnected = false, networkOk = false) }
        }

        override fun onMessage(message: String) {
            Log.d(TAG, "收到消息: $message")
            handleServerMessage(message)
        }

        override fun onError(error: String) {
            Log.e(TAG, "WebSocket 错误: $error")
            val said = if (error.startsWith(GalaxyWebSocketClient.AUTH_REJECTED_ERROR)) NEEDS_REPAIR_TEXT else error
            pushError(said)
            _uiState.update { it.copy(error = said, isLoading = false) }
        }

        override fun onTaskAssign(taskId: String, taskAssignPayloadJson: String, traceId: String?) {
            pushTaskId(taskId, OUTCOME_RECEIVED)
        }
    }
    
    init {
        Log.d(TAG, "MainViewModel 初始化")
        setupWebSocketListener()
        setupSpeechListener()
        addWelcomeMessage()
        // Restore persisted cross-device setting and readiness state into UI state.
        val settings = UFOGalaxyApplication.appSettings
        _uiState.update {
            it.copy(
                crossDeviceEnabled = settings.crossDeviceEnabled,
                modelReady = settings.modelReady,
                accessibilityReady = settings.accessibilityReady,
                overlayReady = settings.overlayReady,
                degradedMode = settings.degradedMode
            )
        }
        // Observe offline queue size and reconnect attempt count from the WS client.
        // Both flows are collected in viewModelScope, which is tied to the ViewModel's
        // lifecycle and cancelled automatically in onCleared() — no resource leak.
        viewModelScope.launch {
            webSocketClient.queueSize.collect { size ->
                _uiState.update { it.copy(queueSize = size) }
            }
        }
        // 令牌用不了了(过期 / 被移除):配对那一栏一直写着,直到重新配上
        viewModelScope.launch {
            UFOGalaxyApplication.pairingTokenKeeper.needsRepair.collect { needed ->
                _uiState.update {
                    when {
                        needed -> it.copy(pairingStatus = NEEDS_REPAIR_TEXT)
                        it.pairingStatus == NEEDS_REPAIR_TEXT -> it.copy(pairingStatus = null)
                        else -> it
                    }
                }
            }
        }
        viewModelScope.launch {
            webSocketClient.reconnectAttemptCount.collect { attempts ->
                if (attempts > _uiState.value.reconnectAttempt) {
                    // New reconnect attempt — record in metrics
                    UFOGalaxyApplication.metricsRecorder.recordWsReconnect()
                }
                _uiState.update { it.copy(reconnectAttempt = attempts) }
            }
        }
        // PR-27: Observe typed setup errors as the single canonical failure observer.
        // This consolidates the deprecated registrationError (string) and setupError (typed)
        // observers into one: CrossDeviceSetupError.reason carries the same human-readable
        // string, while category drives recovery UI branching.
        // PR-30: Also update [MainUiState.lastSetupFailureCategory] — a persistent diagnostic
        // field that is never cleared, unlike [registrationFailureCategory].
        UFOGalaxyApplication.runtimeController.setupError
            .onEach { err ->
                Log.w(
                    TAG,
                    "CrossDevice setup error: category=${err.category.wireValue} " +
                        "canRetry=${err.canRetry} reason=${err.reason}"
                )
                UFOGalaxyApplication.metricsRecorder.recordRegistrationFailure()
                pushError(err.reason)
                _uiState.update {
                    it.copy(
                        registrationFailure = err.reason,
                        crossDeviceEnabled = false,
                        registrationFailureCategory = err.category,
                        // PR-30: persist last category for operator-facing diagnostics.
                        lastSetupFailureCategory = err.category
                    )
                }
            }
            .launchIn(viewModelScope)
        // PR-23: Observe takeover-level failures and keep diagnostics state consistent.
        // PR-26: Unified result presentation — fallback events now also surface a user-facing
        // assistant message so the chat experience is consistent regardless of which path
        // (local / cross-device / delegated / fallback) produced the outcome.
        // PR-29: Sets [MainUiState.lastExecutionRoute] to [ExecutionRouteTag.FALLBACK] so the
        // diagnostics panel reflects that the last task ended via a delegated-takeover failure.
        // PR-30: Emits [GalaxyLogger.TAG_EXEC_ROUTE] (FALLBACK) and increments route counts.
        UFOGalaxyApplication.runtimeController.takeoverFailure
            .onEach { event ->
                Log.w(
                    TAG,
                    "Takeover failure: id=${event.takeoverId} task=${event.taskId} " +
                        "cause=${event.cause.wireValue} reason=${event.reason}"
                )
                // PR-30: Structured execution-route log for operator diagnostics.
                GalaxyLogger.log(
                    GalaxyLogger.TAG_EXEC_ROUTE,
                    mapOf(
                        "route" to ExecutionRouteTag.FALLBACK.wireValue,
                        "task_id" to event.taskId.ifEmpty { event.takeoverId },
                        "cause" to event.cause.wireValue
                    )
                )
                val presentation = UnifiedResultPresentation.fromFallbackEvent(event)
                // Record in the diagnostics recent-error list.
                pushError(event.reason)
                // Record the failure outcome for the diagnostics recent-task list.
                pushTaskId(event.taskId.ifEmpty { event.takeoverId }, presentation.outcome)
                // Surface the fallback result as a user-visible assistant message so
                // the chat experience is identical to local and cross-device paths.
                val assistantMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = MessageRole.ASSISTANT,
                    content = presentation.summary,
                    timestamp = System.currentTimeMillis()
                )
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages + assistantMessage,
                        isLoading = false,
                        // PR-29: record which execution path produced this result.
                        lastExecutionRoute = ExecutionRouteTag.FALLBACK,
                        // PR-30: increment per-route counter for operator diagnostics.
                        executionRouteCounts = incrementRouteCount(state.executionRouteCounts, ExecutionRouteTag.FALLBACK)
                    )
                }
                maybeSpeakResponse(presentation.summary)
            }
            .launchIn(viewModelScope)
        // PR-31: Observe rollout-control snapshot changes and surface them in UI state
        // so the diagnostics panel always shows the current rollout-control posture.
        UFOGalaxyApplication.runtimeController.rolloutControlSnapshot
            .onEach { snapshot ->
                Log.d(TAG, "Rollout control snapshot updated: killSwitch=${snapshot.killSwitchActive} " +
                    "crossDevice=${snapshot.crossDeviceAllowed} delegated=${snapshot.delegatedExecutionAllowed} " +
                    "fallback=${snapshot.fallbackToLocalAllowed} goal=${snapshot.goalExecutionAllowed}")
                _uiState.update { it.copy(rolloutControlSnapshot = snapshot) }
            }
            .launchIn(viewModelScope)
        // PR-33: Observe reconnect recovery state and surface it in UI state so the
        // user sees a product-grade "Recovering…" indicator during short WS disconnects
        // rather than just seeing the connected flag toggle off without explanation.
        UFOGalaxyApplication.runtimeController.reconnectRecoveryState
            .onEach { recoveryState ->
                Log.d(TAG, "Reconnect recovery state: ${recoveryState.wireValue}")
                _uiState.update { it.copy(reconnectRecoveryState = recoveryState) }
            }
            .launchIn(viewModelScope)
        UFOGalaxyApplication.runtimeController.inflightContinuityRecovery
            .onEach { recovery ->
                Log.d(
                    TAG,
                    "Inflight continuity recovery: state=${recovery.disposition.wireValue} " +
                        "task=${recovery.taskId ?: "none"} source=${recovery.source}"
                )
                _uiState.update {
                    it.copy(
                        inflightContinuityState = recovery.disposition,
                        inflightContinuityTaskId = recovery.taskId,
                        isLoading = if (
                            recovery.disposition == InflightContinuityDisposition.LOST_INFLIGHT ||
                            recovery.disposition == InflightContinuityDisposition.REQUIRES_RECONCILIATION
                        ) {
                            false
                        } else {
                            it.isLoading
                        }
                    )
                }
            }
            .launchIn(viewModelScope)
        // C9-FIX: Observe PhaseStateMachine.currentPhase and surface it in MainUiState
        // so the UI (ConnectionStatusBar, floating island) can visualise the current
        // three-phase state (SILENT / LIMINAL / MANIFEST).
        UFOGalaxyApplication.phaseStateMachine.currentPhase
            .onEach { phase ->
                Log.d(TAG, "PhaseStateMachine phase updated: ${phase.wireValue}")
                _uiState.update { it.copy(currentPhase = phase) }
            }
            .launchIn(viewModelScope)
    }
    
    /**
     * 设置 WebSocket 监听器
     */
    private fun setupWebSocketListener() {
        webSocketClient.addListener(wsListener)
        com.ufo.galaxy.bridge.BridgeAgent.addListener(bridgeListener)
        com.ufo.galaxy.bridge.BridgeAgent.dialogProvider = {
            _uiState.value.messages
                .filter { it.role != MessageRole.SYSTEM }
                .map { (if (it.role == MessageRole.USER) "user" else "assistant") to it.content }
        }
    }
    
    /**
     * 设置语音识别监听器
     */
    private fun setupSpeechListener() {
        speechManager.onResult = { result ->
            Log.d(TAG, "语音识别结果: $result")
            _uiState.update { 
                it.copy(
                    inputText = result,
                    isListening = false,
                    partialSpeechResult = ""
                ) 
            }
            // 自动发送;语音发起 → 标记本轮回复要念出来
            if (result.isNotBlank()) {
                speakNextResponse = true
                sendMessage(result)
            }
        }
        
        speechManager.onPartialResult = { partial ->
            _uiState.update { it.copy(partialSpeechResult = partial) }
        }
        
        speechManager.onError = { error ->
            Log.e(TAG, "语音识别错误: $error")
            _uiState.update { 
                it.copy(
                    isListening = false,
                    partialSpeechResult = "",
                    error = error
                ) 
            }
        }
    }
    
    /**
     * 添加欢迎消息
     */
    private fun addWelcomeMessage() {
        val welcomeMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = MessageRole.ASSISTANT,
            content = "你好！我是 UFO Galaxy 智能助手。\n\n我可以帮助你：\n• 控制智能设备\n• 执行自动化任务\n• 回答问题和提供建议\n\n有什么我可以帮助你的吗？",
            timestamp = System.currentTimeMillis()
        )
        _uiState.update { it.copy(messages = listOf(welcomeMessage)) }
    }
    
    /**
     * 处理服务器消息
     *
     * PR-26: Uses [UnifiedResultPresentation.fromServerMessage] so that cross-device /
     * delegated results surface through the same presentation path as local results.
     * PR-29: Sets [MainUiState.lastExecutionRoute] to [ExecutionRouteTag.CROSS_DEVICE]
     * so the diagnostics panel reflects that this result arrived via the Gateway WebSocket.
     * PR-30: Emits [GalaxyLogger.TAG_EXEC_ROUTE] and increments [MainUiState.executionRouteCounts].
     */
    private fun handleServerMessage(message: String) {
        viewModelScope.launch {
            try {
                val presentation = UnifiedResultPresentation.fromServerMessage(message)
                // PR-30: Structured execution-route log for operator diagnostics.
                GalaxyLogger.log(
                    GalaxyLogger.TAG_EXEC_ROUTE,
                    mapOf("route" to ExecutionRouteTag.CROSS_DEVICE.wireValue)
                )
                val assistantMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = MessageRole.ASSISTANT,
                    content = presentation.summary,
                    timestamp = System.currentTimeMillis()
                )
                
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages + assistantMessage,
                        isLoading = false,
                        // PR-29: record which execution path produced this result.
                        lastExecutionRoute = ExecutionRouteTag.CROSS_DEVICE,
                        // PR-30: increment per-route counter for operator diagnostics.
                        executionRouteCounts = incrementRouteCount(state.executionRouteCounts, ExecutionRouteTag.CROSS_DEVICE)
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "处理消息失败", e)
                _uiState.update { it.copy(error = e.message, isLoading = false) }
            }
        }
    }
    
    /**
     * 更新输入文本
     */
    fun updateInput(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }
    
    /**
     * 发送消息
     *
     * Cross-device enabled + WS connected: sends a [TaskSubmitPayload] uplink so the
     * gateway can plan and return a [task_assign] for local execution.
     * Local-only (crossDeviceEnabled=false or disconnected): runs [EdgeExecutor] directly.
     */
    fun sendMessage(text: String? = null) {
        val messageText = text ?: _uiState.value.inputText.trim()
        if (messageText.isEmpty()) return
        // Double-submit guard: ignore if a task is already in-flight.
        if (_uiState.value.isLoading) {
            Log.d(TAG, "sendMessage: already loading, ignoring duplicate submit")
            return
        }

        Log.d(TAG, "发送消息: $messageText")

        // Track the last submitted goal for the local-loop debug panel re-run action.
        _lastGoal = messageText

        // 添加用户消息
        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = MessageRole.USER,
            content = messageText,
            timestamp = System.currentTimeMillis()
        )

        _uiState.update { state ->
            state.copy(
                messages = state.messages + userMessage,
                inputText = "",
                isLoading = true
            )
        }

        // Delegate to unified InputRouter.
        // LOCAL  → onLocalResult callback resets isLoading on completion.
        // CROSS_DEVICE → server reply resets isLoading via handleServerMessage / wsListener.
        // ERROR  → onError callback already cleared isLoading; nothing more to do here.
        val routeMode = inputRouter.route(messageText)
        if (routeMode == InputRouter.RouteMode.CROSS_DEVICE) {
            Log.i(TAG, "sendMessage: route_mode=cross_device")
        }
    }

    /**
     * Executes [goal] via the canonical [LocalLoopExecutor] (local-only path).
     *
     * Retained for edge cases where direct local execution is needed outside of
     * [inputRouter]. Normal code paths use [inputRouter.route] which launches
     * [LocalLoopExecutor.execute] internally and delivers the result via [onLocalResult].
     *
     * PR-26: Uses [UnifiedResultPresentation.fromLocalResult] for consistent formatting.
     * PR-29: Sets [MainUiState.lastExecutionRoute] to [ExecutionRouteTag.LOCAL].
     * PR-30: Emits [GalaxyLogger.TAG_EXEC_ROUTE] and increments [MainUiState.executionRouteCounts].
     */
    private suspend fun executeLocally(goal: String) {
        val result = UFOGalaxyApplication.localLoopExecutor.execute(LocalLoopOptions(instruction = goal))
        val presentation = UnifiedResultPresentation.fromLocalResult(result)

        // Record the outcome for the diagnostics panel.
        pushTaskId(result.sessionId, presentation.outcome)

        // PR-30: Structured execution-route log for operator diagnostics.
        GalaxyLogger.log(
            GalaxyLogger.TAG_EXEC_ROUTE,
            mapOf("route" to ExecutionRouteTag.LOCAL.wireValue, "task_id" to result.sessionId)
        )

        val assistantMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = MessageRole.ASSISTANT,
            content = presentation.summary,
            timestamp = System.currentTimeMillis()
        )
        _uiState.update { state ->
            state.copy(
                messages = state.messages + assistantMessage,
                isLoading = false,
                // PR-29: record which execution path produced this result.
                lastExecutionRoute = ExecutionRouteTag.LOCAL,
                // PR-30: increment per-route counter for operator diagnostics.
                executionRouteCounts = incrementRouteCount(state.executionRouteCounts, ExecutionRouteTag.LOCAL)
            )
        }
    }
    
    /**
     * 开始语音输入
     */
    fun startVoiceInput() {
        Log.d(TAG, "开始语音输入")
        
        if (!speechManager.isAvailable()) {
            _uiState.update { it.copy(error = "语音识别不可用") }
            return
        }
        
        _uiState.update { it.copy(isListening = true, partialSpeechResult = "") }
        speechManager.startListening("zh-CN")
    }
    
    /**
     * 停止语音输入
     */
    fun stopVoiceInput() {
        Log.d(TAG, "停止语音输入")
        speechManager.stopListening()
        _uiState.update { it.copy(isListening = false) }
    }
    
    /**
     * 取消语音输入
     */
    fun cancelVoiceInput() {
        Log.d(TAG, "取消语音输入")
        speechManager.cancel()
        _uiState.update { it.copy(isListening = false, partialSpeechResult = "") }
    }
    
    /**
     * Refreshes readiness flags from [AppSettings] into [MainUiState].
     *
     * Should be called after a permission grant, accessibility service state change,
     * or after [UFOGalaxyApplication.refreshReadiness] has run.
     */
    fun refreshReadiness() {
        val settings = UFOGalaxyApplication.appSettings
        _uiState.update {
            it.copy(
                modelReady = settings.modelReady,
                accessibilityReady = settings.accessibilityReady,
                overlayReady = settings.overlayReady,
                degradedMode = settings.degradedMode
            )
        }
    }

    /**
     * 切换卷轴展开状态
     */
    fun toggleScroll() {
        _uiState.update { it.copy(isScrollExpanded = !it.isScrollExpanded) }
    }
    
    /**
     * 展开卷轴
     */
    fun expandScroll() {
        _uiState.update { it.copy(isScrollExpanded = true) }
    }
    
    /**
     * 收起卷轴
     */
    fun collapseScroll() {
        _uiState.update { it.copy(isScrollExpanded = false) }
    }
    
    /**
     * 清除错误
     */
    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    /**
     * Toggles the cross-device collaboration setting.
     *
     * - When toggling **on**: checks if the gateway is configured (non-placeholder address).
     *   If not configured, opens the network settings screen for the user to set up the
     *   gateway address (or auto-discover via Tailscale) instead of failing silently.
     *   If configured, delegates to [RuntimeController.startWithTimeout], which is the
     *   **sole lifecycle authority** responsible for enabling the WS client and updating
     *   [AppSettings.crossDeviceEnabled].
     * - When toggling **off**: delegates to [RuntimeController.stop], which disconnects
     *   the WebSocket, resets [AppSettings.crossDeviceEnabled], and transitions to
     *   [RuntimeController.RuntimeState.LocalOnly].
     * - Updates [MainUiState.crossDeviceEnabled] immediately so the toggle reflects user
     *   intent; [RuntimeController] will revert both the setting and the UI state if
     *   registration fails.
     */
    fun toggleCrossDeviceEnabled() {
        val newValue = !_uiState.value.crossDeviceEnabled
        Log.i(TAG, "toggleCrossDeviceEnabled → $newValue")
        // Update UI state immediately to reflect user's intent.
        _uiState.update { it.copy(crossDeviceEnabled = newValue) }
        if (newValue) {
            // Check if gateway is configured before attempting connection.
            val settings = UFOGalaxyApplication.appSettings
            val gatewayConfigured = settings.gatewayHost.isNotBlank() ||
                isRealUrl(settings.galaxyGatewayUrl)
            if (!gatewayConfigured) {
                // Gateway not configured — revert toggle and prompt user to set up.
                Log.i(TAG, "toggleCrossDeviceEnabled: gateway not configured → opening settings")
                _uiState.update { it.copy(crossDeviceEnabled = false, showNetworkSettings = true) }
                return
            }
            // Delegate entirely to RuntimeController — it sets settings.crossDeviceEnabled,
            // enables the WS client, and handles failure/fallback internally.
            viewModelScope.launch {
                val ok = UFOGalaxyApplication.runtimeController.startWithTimeout()
                if (!ok) {
                    // Registration failed — setupError observer will update UI with category-aware error.
                    _uiState.update { it.copy(crossDeviceEnabled = false) }
                }
            }
        } else {
            // 经应用层关:桥接 Agent 装着时先请中心交还上下文再断开(阶段 3);否则直接
            // RuntimeController.stop()(重置 settings.crossDeviceEnabled、断开 WS)。
            UFOGalaxyApplication.instance?.setCrossDeviceEnabled(false) ?: UFOGalaxyApplication.runtimeController.stop()
        }
    }

    /**
     * Clears [MainUiState.registrationFailure] and [MainUiState.registrationFailureCategory]
     * after the user has dismissed the dialog.
     */
    fun clearRegistrationFailure() {
        _uiState.update { it.copy(registrationFailure = null, registrationFailureCategory = null) }
    }

    /**
     * Retries cross-device registration after a failure.
     *
     * PR-27 — Category-aware retry logic:
     *  - [CrossDeviceSetupError.Category.CONFIGURATION] → clears the failure dialog and
     *    opens the network settings screen instead of attempting a connection that would
     *    fail again for the same configuration reason.
     *  - [CrossDeviceSetupError.Category.NETWORK] → clears the failure dialog and
     *    immediately re-attempts connection via [toggleCrossDeviceEnabled], which is
     *    equivalent to the user manually flipping the toggle back on after it was
     *    automatically disabled by [RuntimeController.handleFailure].
     *
     * PR-29 — CAPABILITY_NOT_SATISFIED tightening:
     *  - [CrossDeviceSetupError.Category.CAPABILITY_NOT_SATISFIED] → opens the network
     *    settings screen (where readiness flags are visible) instead of blindly retrying.
     *    Retrying without granting the missing permission / readiness would fail immediately
     *    with the same error, so directing the user to settings is the only meaningful path.
     *
     * When no category is recorded (e.g. the dialog was shown by an older code path without
     * category enrichment), falls back to the direct retry path.
     *
     * Called from the "Retry" / "Open Settings" button in the registration failure dialog
     * displayed in [com.ufo.galaxy.ui.MainActivity].
     */
    fun retryRegistration() {
        val category = _uiState.value.registrationFailureCategory
        _uiState.update { it.copy(registrationFailure = null, registrationFailureCategory = null) }
        when (category) {
            CrossDeviceSetupError.Category.CONFIGURATION -> {
                // Configuration error: opening settings is the only meaningful recovery path.
                Log.i(TAG, "retryRegistration: configuration error → opening network settings")
                // PR-30: Log the recovery action for operator diagnostics.
                GalaxyLogger.log(
                    GalaxyLogger.TAG_SETUP_RECOVERY,
                    mapOf("category" to category.wireValue, "action" to "open_settings")
                )
                _uiState.update { it.copy(showNetworkSettings = true) }
            }
            CrossDeviceSetupError.Category.CAPABILITY_NOT_SATISFIED -> {
                // PR-29: Capability error: retrying without granting the missing
                // permission/capability would fail immediately.  Direct to settings
                // so the user can satisfy the capability requirement first.
                Log.i(TAG, "retryRegistration: capability error → opening network settings for readiness review")
                // PR-30: Log the recovery action for operator diagnostics.
                GalaxyLogger.log(
                    GalaxyLogger.TAG_SETUP_RECOVERY,
                    mapOf("category" to category.wireValue, "action" to "open_permissions")
                )
                _uiState.update { it.copy(showNetworkSettings = true) }
            }
            else -> {
                // Network error (or unknown): attempt re-connection.
                // crossDeviceEnabled was set to false when the failure occurred; toggling now
                // will set it to true and attempt a new startWithTimeout().
                // PR-30: Log the recovery action for operator diagnostics.
                GalaxyLogger.log(
                    GalaxyLogger.TAG_SETUP_RECOVERY,
                    mapOf(
                        "category" to (category?.wireValue ?: "category_unknown"),
                        "action" to "retry_connect"
                    )
                )
                toggleCrossDeviceEnabled()
            }
        }
    }

    // ── Network settings (网络与诊断增强包) ──────────────────────────────────

    /** Opens the network settings screen. */
    fun openNetworkSettings() {
        _uiState.update { it.copy(showNetworkSettings = true) }
    }

    /** Closes the network settings screen. */
    fun closeNetworkSettings() {
        _uiState.update { it.copy(showNetworkSettings = false) }
    }

    /**
     * Saves network settings to [AppSettings] and optionally triggers a WS reconnect.
     *
     * PR-27 — When [reconnect] is true and cross-device is currently enabled, uses
     * [RuntimeController.reconnect] (stop + startWithTimeout atomically) so that the
     * new settings take effect cleanly without leaving the runtime in an inconsistent
     * intermediate state.
     *
     * @param reconnect When true, reconnects the runtime with the new configuration.
     */
    fun saveNetworkSettings(
        gatewayHost: String,
        gatewayPort: Int,
        useTls: Boolean,
        allowSelfSigned: Boolean,
        deviceId: String,
        restBase: String,
        metricsEndpoint: String,
        reconnect: Boolean = false
    ) {
        val s = UFOGalaxyApplication.appSettings
        // BUG-FIX(round2): AppSettings.gatewayHost throws IllegalArgumentException on blank
        // input, and NetworkSettingsScreen only validates the port field — saving with a
        // blank host crashed the app on the main thread. Reject the save the same way the
        // screen rejects an invalid port: surface an error and leave all settings untouched.
        if (gatewayHost.isBlank()) {
            val reason = "网关主机不能为空，请填写主机地址后再保存"
            Log.w(TAG, "saveNetworkSettings: blank gateway host rejected")
            pushError(reason)
            _uiState.update { it.copy(error = reason) }
            return
        }
        val oldEffectiveWsUrl = s.effectiveGatewayWsUrl()
        val oldEffectiveRestUrl = s.effectiveRestBaseUrl()
        s.gatewayHost = gatewayHost.trim()
        s.gatewayPort = gatewayPort
        s.useTls = useTls
        s.allowSelfSigned = allowSelfSigned
        s.deviceId = deviceId.trim()
        // Only update restBaseUrl when the user filled the field; otherwise leave existing value
        if (restBase.isNotBlank()) s.restBaseUrl = restBase.trim()
        s.metricsEndpoint = metricsEndpoint.trim()
        val wsChanged = oldEffectiveWsUrl != s.effectiveGatewayWsUrl()
        val restChanged = oldEffectiveRestUrl != s.effectiveRestBaseUrl()
        UFOGalaxyApplication.webSocketClient.updateRuntimeConnectionConfig(
            serverUrl = s.effectiveGatewayWsUrl(),
            gatewayToken = s.gatewayToken,
            runtimeSessionId = UFOGalaxyApplication.runtimeSessionId,
            deviceId = s.deviceId
        )
        Log.i(TAG, "saveNetworkSettings: host=${s.gatewayHost} port=${s.gatewayPort} tls=${s.useTls} reconnect=$reconnect")
        val shouldReconnect = _uiState.value.crossDeviceEnabled && (reconnect || wsChanged || restChanged)
        if (shouldReconnect) {
            // PR-27: Use RuntimeController.reconnect() for atomic stop + startWithTimeout.
            viewModelScope.launch {
                val ok = UFOGalaxyApplication.runtimeController.reconnect()
                if (!ok) {
                    _uiState.update { it.copy(crossDeviceEnabled = false) }
                }
            }
        }
    }

    /**
     * Triggers Tailscale auto-discovery via [com.ufo.galaxy.network.TailscaleAdapter].
     * If a gateway is found, writes the host to [AppSettings] and updates the UI.
     */
    fun autoDiscoverTailscale() {
        viewModelScope.launch {
            val adapter = UFOGalaxyApplication.tailscaleAdapter
            val foundHost = adapter.autoDiscoverNode50()
            if (foundHost != null) {
                adapter.applyGatewayHost(foundHost)
                Log.i(TAG, "autoDiscoverTailscale: found gateway $foundHost")
            } else {
                Log.w(TAG, "autoDiscoverTailscale: no gateway found")
                pushError("自动探测未找到可用的网关节点")
            }
        }
    }

    /**
     * Detects the device's own Tailscale IP and writes it to [AppSettings.gatewayHost].
     * Used by the "一键填入 Tailscale" button.
     */
    fun fillTailscaleIp() {
        viewModelScope.launch {
            val adapter = UFOGalaxyApplication.tailscaleAdapter
            val ip = adapter.getLocalTailscaleIp()
            if (ip != null) {
                UFOGalaxyApplication.appSettings.gatewayHost = ip
                Log.i(TAG, "fillTailscaleIp: $ip")
            } else {
                pushError("未检测到 Tailscale 网络，请确认已安装并登录 Tailscale")
            }
        }
    }

    /**
     * 凭桌面面板上的**短码或二维码链接**配对本设备:一次 HTTP 换回本机专属令牌 +
     * 可达路径清单,落进存储,随即重连。
     *
     * 换掉了什么:此前是「本机发起入伙请求 → 轮询等桌面批准 → 领取」的三段式,
     * 手表那侧又是 OAuth device flow。三种设备三条路,凭证形态与失败模式各不相同,
     * 而它们要接的是同一台机器。现在三仓统一到 `/api/v1/pair/claim`。
     *
     * 用户要做的:在桌面面板点「出示名片」,把 6 位短码念/输过来,或者扫那个二维码。
     * 那个码本身就是凭证 —— 一次性、10 分钟过期、用后即焚。
     *
     * @param code 6 位短码。与 [link] 二选一。
     * @param link 扫码得到的 `galaxy://pair?...` 链接。与 [code] 二选一。
     */
    fun pairThisDevice(code: String? = null, link: String? = null) {
        if (_uiState.value.isPairing) return
        val s = UFOGalaxyApplication.appSettings
        val restBase = s.effectiveRestBaseUrl()
        if (restBase.isBlank()) {
            pushError("请先在网络设置里填写网关地址(或用 Tailscale 一键填入)后再配对")
            return
        }
        // 关键:用 WS 客户端【将用于鉴权握手的那个规范 id】去登记,并持久化到设置,
        // 使 enroll / 领取 / 之后每次握手 / 重启 全用同一 id —— 否则 token 绑到裸"厂商_型号",
        // 而握手用"厂商_型号-8hex",id 不匹配 → 鉴权被拒("已配对"却连不上)。
        val deviceId = UFOGalaxyApplication.webSocketClient.currentDeviceId()
        if (s.deviceId != deviceId) s.deviceId = deviceId
        val deviceName = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
        if (code.isNullOrBlank() && link.isNullOrBlank()) {
            pushError("请先在桌面面板点「出示名片」，再把 6 位短码输进来或扫那个二维码")
            return
        }
        _uiState.update { it.copy(isPairing = true, pairingStatus = "正在接入…") }
        viewModelScope.launch {
            val result = try {
                DevicePairingClient(restBaseUrl = restBase).claim(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    deviceType = "android",
                    code = code,
                    link = link,
                )
            } catch (e: Exception) {
                Log.e(TAG, "pairThisDevice failed", e)
                DevicePairingClient.PairingResult(ok = false, error = e.message ?: "unknown")
            }
            if (result.ok && !result.token.isNullOrBlank()) {
                s.gatewayToken = result.token!!
                // 候选路径必须跟令牌一起存下来。只留 gatewayHost 那一个地址的话，
                // 换个网就连不上，而用户看到的只是"连不上"，没有线索说该换哪条。
                s.gatewayCandidatesJson = candidatesToJson(result.candidates)
                // 换了网关就把"上次通的那条"清掉 —— 留着会让下次先去试一条
                // 属于旧网关的路径，白等一轮超时。
                s.lastGoodCandidateKind = ""
                UFOGalaxyApplication.pairingTokenKeeper.onPaired()
                Log.i(
                    TAG,
                    "pairThisDevice: paired, token stored, ${result.candidates.size} 条可达路径; reconnecting"
                )
                _uiState.update { it.copy(isPairing = false, pairingStatus = "已配对 ✓") }
                // 刚拿到的候选路径要立刻交给连接层 —— 存进设置但不交出去的话，
                // 这一整套多路径就要等到下次冷启动才生效，而"配完对连不上"恰恰
                // 发生在此刻。
                UFOGalaxyApplication.webSocketClient.setConnectionCandidates(s.effectiveCandidateWsUrls())
                // 用新 token 刷新 WS 配置并(若已开跨设备)重连,口径与 saveNetworkSettings 一致。
                UFOGalaxyApplication.webSocketClient.updateRuntimeConnectionConfig(
                    serverUrl = s.effectiveCandidateWsUrls().firstOrNull() ?: s.effectiveGatewayWsUrl(),
                    gatewayToken = s.gatewayToken,
                    runtimeSessionId = UFOGalaxyApplication.runtimeSessionId,
                    deviceId = deviceId
                )
                if (_uiState.value.crossDeviceEnabled) {
                    UFOGalaxyApplication.runtimeController.reconnect()
                }
            } else {
                // 失败原因必须分档：可重输的、要等的、要换码的、网络问题的，
                // 用户下一步该做的事完全不同。糊成一句"配对失败"等于没说。
                val why = when (result.error) {
                    "need_code_or_link" -> "请输入短码或扫二维码"
                    "missing_device_id" -> "本机标识为空，无法配对（请重启应用）"
                    "too_many_attempts" -> "短码错太多次，稍等几分钟再试"
                    "network_error" -> "连不上网关（检查地址/网络）"
                    "no_token_issued" -> "已接纳但没发到令牌 —— 桌面可能把本机设成了拉黑"
                    else -> "配对失败：${result.error ?: "未知原因"}"
                }
                Log.w(TAG, "pairThisDevice: $why (status=${result.status})")
                _uiState.update { it.copy(isPairing = false, pairingStatus = null) }
                pushError(why)
            }
        }
    }

    /**
     * Runs the full network diagnostics suite and stores the report in [MainUiState.diagnosticsReport].
     */
    fun runNetworkDiagnostics() {
        if (_uiState.value.isDiagnosticsRunning) return
        _uiState.update { it.copy(isDiagnosticsRunning = true, diagnosticsReport = null) }
        viewModelScope.launch {
            try {
                val diagnostics = UFOGalaxyApplication.networkDiagnostics
                val report = diagnostics.runAll()
                _uiState.update { it.copy(isDiagnosticsRunning = false, diagnosticsReport = report.toText()) }
                Log.i(TAG, "Network diagnostics complete: allOk=${report.allOk}")
            } catch (e: Exception) {
                _uiState.update { it.copy(isDiagnosticsRunning = false, diagnosticsReport = "诊断失败: ${e.message}") }
                Log.e(TAG, "runNetworkDiagnostics failed", e)
            }
        }
    }
    
    /**
     * Activity onResume 时调用
     */
    fun onResume() {
        Log.d(TAG, "onResume - 通过 RuntimeController 恢复连接状态")
        // Delegate to RuntimeController — the sole lifecycle authority — to restore the WS
        // connection if cross-device is currently enabled in settings.  Direct
        // webSocketClient.connect() calls are not permitted outside RuntimeController.
        UFOGalaxyApplication.runtimeController.connectIfEnabled()
        // Refresh readiness flags — overlay/accessibility state may have changed while
        // the app was in the background (e.g. user visited settings to grant permissions).
        refreshReadiness()
        // Refresh health-check fields for the diagnostics panel.
        _uiState.update {
            it.copy(
                networkOk = webSocketClient.isConnected(),
                batteryOptimizationsDisabled = checkBatteryOptimizationsDisabled()
            )
        }
    }
    
    /**
     * Activity onPause 时调用
     */
    fun onPause() {
        Log.d(TAG, "onPause")
        // 保持连接，不断开
    }
    
    override fun onCleared() {
        super.onCleared()
        Log.d(TAG, "MainViewModel 销毁")
        webSocketClient.removeListener(wsListener)
        com.ufo.galaxy.bridge.BridgeAgent.removeListener(bridgeListener)
        com.ufo.galaxy.bridge.BridgeAgent.dialogProvider = null
        speechManager.release()
        speechOutputManager.release()
    }

    // ── Diagnostics (PR15) ───────────────────────────────────────────────────

    /**
     * Shows or hides the diagnostics panel.
     */
    fun toggleDiagnostics() {
        _uiState.update { it.copy(showDiagnostics = !it.showDiagnostics) }
    }

    /**
     * Returns the [GalaxyLogger] log file ([java.io.File]) ready to be attached
     * to an Android share [Intent], or `null` when no log file exists yet.
     */
    fun getLogFile(): java.io.File? = GalaxyLogger.getLogFile()

    // ── Diagnostics UX helpers (PR17) ────────────────────────────────────────

    /**
     * Appends [reason] to the front of [MainUiState.recentErrors], keeping at most 5 entries.
     * Also updates [MainUiState.lastErrorReason] for backward compatibility.
     */
    private fun pushError(reason: String) {
        val entry = ErrorEntry(ts = System.currentTimeMillis(), reason = reason)
        _uiState.update { s ->
            s.copy(
                lastErrorReason = reason,
                recentErrors = (s.recentErrors + entry).takeLast(5)
            )
        }
    }

    /**
     * Appends a [TaskEntry] to [MainUiState.recentTaskIds], keeping at most 5 entries.
     * Also updates [MainUiState.lastTaskId] for backward compatibility.
     */
    private fun pushTaskId(taskId: String, outcome: String) {
        val entry = TaskEntry(ts = System.currentTimeMillis(), taskId = taskId, outcome = outcome)
        _uiState.update { s ->
            s.copy(
                lastTaskId = taskId,
                recentTaskIds = (s.recentTaskIds + entry).takeLast(5)
            )
        }
    }

    /**
     * Checks whether the OS has exempted this app from battery optimisations.
     *
     * Returns `false` on API < 23 (the API did not exist yet) or when the check itself
     * fails (the method should never throw, but we guard defensively).
     */
    internal fun checkBatteryOptimizationsDisabled(): Boolean {
        return try {
            val pm = getApplication<Application>()
                .getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(getApplication<Application>().packageName)
        } catch (e: Exception) {
            Log.w(TAG, "Battery optimization check failed: ${e.message}")
            false
        }
    }

    /**
     * Builds a plain-text diagnostics snapshot suitable for clipboard copy or sharing.
     *
     * The snapshot includes connection state, readiness flags, health-check results,
     * the last 5 errors, and the last 5 task outcomes.
     *
     * PR-30: Also includes per-route execution counts and last setup failure category
     * for operator-facing rollout diagnostics.
     */
    fun buildDiagnosticsText(): String {
        val s = _uiState.value
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("=== UFO Galaxy Diagnostics ===")
            appendLine("Time: $ts")
            appendLine()
            appendLine("-- Connection --")
            appendLine("State: ${if (s.isConnected) "Connected" else "Disconnected"}")
            appendLine("Network OK: ${s.networkOk}")
            appendLine("Reconnect attempts: ${s.reconnectAttempt}")
            appendLine("Offline queue: ${s.queueSize}")
            appendLine()
            appendLine("-- Readiness --")
            appendLine("Model files: ${if (s.modelReady) "Ready" else "Not ready"}")
            appendLine("Accessibility: ${if (s.accessibilityReady) "Enabled" else "Disabled"}")
            appendLine("Overlay (SYSTEM_ALERT_WINDOW): ${if (s.overlayReady) "Granted" else "Denied"}")
            appendLine("Degraded mode: ${if (s.degradedMode) "Yes" else "No"}")
            appendLine()
            appendLine("-- Health Checklist --")
            appendLine("Network OK: ${s.networkOk}")
            appendLine("Permissions OK: ${s.accessibilityReady && s.overlayReady}")
            appendLine("Battery optimizations disabled: ${s.batteryOptimizationsDisabled}")
            appendLine()
            appendLine("-- UI Consumption Boundary --")
            appendLine(
                "UI role: ${UnifiedResultPresentation.UiConsumptionClass.UI_VISIBLE_SUMMARY_DIAGNOSTICS.wireValue}"
            )
            appendLine(
                "UI authority posture: ${UnifiedResultPresentation.AuthorityBoundaryClass.PROJECTION_ONLY_NOT_AUTHORITY.wireValue}"
            )
            appendLine("Control authority source: runtime_controller_and_backend_contract")
            appendLine()
            // PR-29: Include last execution route so post-release diagnostics can identify
            // which execution path was used for the most recent task.
            appendLine("-- Last Execution Route --")
            appendLine("Route: ${s.lastExecutionRoute?.wireValue ?: "none"}")
            appendLine()
            appendLine("-- In-flight Continuity --")
            appendLine("State: ${s.inflightContinuityState.wireValue}")
            appendLine("Task: ${s.inflightContinuityTaskId ?: "none"}")
            appendLine()
            // PR-30: Per-route execution counts for operator-facing rollout diagnostics.
            appendLine("-- Execution Routes (this session) --")
            if (s.executionRouteCounts.isEmpty()) {
                appendLine("  (no tasks completed)")
            } else {
                ExecutionRouteTag.values().forEach { tag ->
                    val count = s.executionRouteCounts[tag] ?: 0
                    if (count > 0) appendLine("  ${tag.wireValue}: $count")
                }
            }
            // PR-30: Last setup failure category for operator visibility.
            if (s.lastSetupFailureCategory != null) {
                appendLine("Last setup failure: ${s.lastSetupFailureCategory.wireValue}")
            }
            appendLine()
            // PR-31: Rollout-control snapshot for operator-facing kill-switch diagnostics.
            appendLine("-- Rollout Control --")
            val rcs = s.rolloutControlSnapshot
            if (rcs == null) {
                appendLine("  (not yet available)")
            } else {
                appendLine("  cross_device_allowed: ${rcs.crossDeviceAllowed}")
                appendLine("  delegated_execution_allowed: ${rcs.delegatedExecutionAllowed}")
                appendLine("  fallback_to_local_allowed: ${rcs.fallbackToLocalAllowed}")
                appendLine("  goal_execution_allowed: ${rcs.goalExecutionAllowed}")
                appendLine("  kill_switch_active: ${rcs.killSwitchActive}")
            }
            appendLine()
            appendLine("-- Recent Errors (last ${s.recentErrors.size}) --")
            if (s.recentErrors.isEmpty()) {
                appendLine("  (none)")
            } else {
                s.recentErrors.forEach { e ->
                    appendLine("  [${formatDiagTs(e.ts)}] ${e.reason}")
                }
            }
            appendLine()
            appendLine("-- Recent Tasks (last ${s.recentTaskIds.size}) --")
            if (s.recentTaskIds.isEmpty()) {
                appendLine("  (none)")
            } else {
                s.recentTaskIds.forEach { t ->
                    appendLine("  [${formatDiagTs(t.ts)}] ${t.taskId} → ${t.outcome}")
                }
            }
        }.trimEnd()
    }

    private fun formatDiagTs(ts: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ts))

    /**
     * PR-30 — Returns a new map with the count for [route] incremented by one.
     *
     * Keeps the existing entries unchanged and returns a new [Map] instance (immutable
     * update semantics, safe for use inside [_uiState].update calls).
     */
    private fun incrementRouteCount(
        counts: Map<ExecutionRouteTag, Int>,
        route: ExecutionRouteTag
    ): Map<ExecutionRouteTag, Int> =
        counts + (route to ((counts[route] ?: 0) + 1))

    // ── Local-loop debug panel (PR-G) ─────────────────────────────────────────

    /**
     * Debug-only ViewModel for the local-loop debug panel.
     *
     * Lazily constructed the first time [openLocalLoopDebug] is called so that it
     * has zero overhead in normal (non-debug) usage.
     */
    val localLoopDebugViewModel: LocalLoopDebugViewModel by lazy {
        LocalLoopDebugViewModel(
            readinessProvider = UFOGalaxyApplication.localLoopReadinessProvider,
            traceStore = UFOGalaxyApplication.localLoopTraceStore,
            configProvider = { UFOGalaxyApplication.localLoopConfig },
            historyStore = UFOGalaxyApplication.sessionHistoryStore,
            lastGoalProvider = { _lastGoal },
            rerunGoalAction = { goal -> sendMessage(goal) }
        )
    }

    /** Stores the most recently submitted goal so the debug panel can offer "Re-run". */
    private var _lastGoal: String? = null

    /** Shows the local-loop debug panel and triggers an initial data refresh. */
    fun openLocalLoopDebug() {
        _uiState.update { it.copy(showLocalLoopDebug = true) }
        localLoopDebugViewModel.refresh()
    }

    /** Hides the local-loop debug panel. */
    fun closeLocalLoopDebug() {
        _uiState.update { it.copy(showLocalLoopDebug = false) }
    }

    /**
     * Returns true when [url] looks like a real, configured URL (not a placeholder).
     *
     * 判定移到了 [com.ufo.galaxy.network.GatewayAddress]（纯函数、可在 JVM 单测里跑），
     * 这里只保留调用。
     *
     * 原实现只认 `100.x.x.x` 这类字面占位，**漏了环回**。而出厂默认恰恰是
     * `wss://localhost:9000`（见 `assets/config.properties`）—— 它在手机上永远连不通，
     * 却被判成"已配置的真地址"。后果不只是连不上：[toggleCrossDeviceEnabled] 会因此
     * 走进"已配置"分支，直连、超时、报一个网络错误，把用户引去查网络，
     * 而真正该发生的是引导他去发现/配对网关。
     */
    internal fun isRealUrl(url: String): Boolean =
        com.ufo.galaxy.network.GatewayAddress.isUsableGatewayUrl(url)

    /**
     * 把候选路径序列化成存进 [com.ufo.galaxy.data.AppSettings.gatewayCandidatesJson] 的形状。
     *
     * 刻意用 org.json 手写而不是引 kotlinx.serialization：这里只有三个平字段，
     * 为它多拉一个序列化框架进来不划算，而且这份 JSON 的格式必须与 V2 侧
     * `core/agent_card.build_candidates` 产出的完全一致 —— 手写反而更容易对着看。
     */
    private fun candidatesToJson(candidates: List<DevicePairingClient.Candidate>): String {
        if (candidates.isEmpty()) return ""
        val arr = org.json.JSONArray()
        candidates.forEach { c ->
            arr.put(
                org.json.JSONObject().apply {
                    put("kind", c.kind)
                    put("url", c.url)
                    put("priority", c.priority)
                }
            )
        }
        return arr.toString()
    }
}
