package com.ufo.galaxy

import android.os.SystemClock
import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.lang.ref.WeakReference
import com.ufo.galaxy.agent.AutonomousExecutionPipeline
import com.ufo.galaxy.transport.AipTransportManager
import com.ufo.galaxy.agent.AgentRuntimeBridge
import com.ufo.galaxy.agent.EdgeExecutor
import com.ufo.galaxy.agent.LocalCollaborationAgent
import com.ufo.galaxy.agent.LocalGoalExecutor
import com.ufo.galaxy.config.LocalLoopConfig
import com.ufo.galaxy.config.RemoteConfigFetcher
import com.ufo.galaxy.data.AppConfig
import com.ufo.galaxy.data.AppSettings
import com.ufo.galaxy.data.SharedPrefsAppSettings
import com.ufo.galaxy.dialogue.LlamaDialogueModel
import com.ufo.galaxy.dialogue.PhoneDialogue
import com.ufo.galaxy.dialogue.TalkingLocalExecutor
import com.ufo.galaxy.grounding.VlmGroundingEngine
import com.ufo.galaxy.inference.LocalGroundingService
import com.ufo.galaxy.inference.LlamaServerController
import com.ufo.galaxy.inference.LocalModelClient
import com.ufo.galaxy.inference.LocalPlannerService
import com.ufo.galaxy.inference.NativeExecutable
import com.ufo.galaxy.local.DefaultLocalLoopExecutor
import com.ufo.galaxy.local.DefaultLocalLoopReadinessProvider
import com.ufo.galaxy.local.LocalLoopExecutor
import com.ufo.galaxy.local.LocalLoopReadinessProvider
import com.ufo.galaxy.loop.CarryOn
import com.ufo.galaxy.loop.ExecutorBridge
import com.ufo.galaxy.loop.LocalPlanner
import com.ufo.galaxy.loop.LoopController
import com.ufo.galaxy.model.ModelAssetManager
import com.ufo.galaxy.model.ModelDownloader
import com.ufo.galaxy.model.ModelFetch
import com.ufo.galaxy.network.GalaxyWebSocketClient
import com.ufo.galaxy.network.NetworkDiagnostics
import com.ufo.galaxy.network.OfflineTaskQueue
import com.ufo.galaxy.network.TailscaleAdapter
import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.observability.MetricsRecorder
import com.ufo.galaxy.planner.VlmPlanner
import com.ufo.galaxy.runtime.RuntimeController
import com.ufo.galaxy.runtime.AndroidCanonicalContinuousIngressSessionManager
import com.ufo.galaxy.runtime.LocalInferenceRuntimeManager
import com.ufo.galaxy.runtime.PhaseStateMachine
import com.ufo.galaxy.runtime.RuntimeHostDescriptor
import com.ufo.galaxy.service.AccessibilityActionExecutor
import com.ufo.galaxy.service.AccessibilityScreenshotProvider
import com.ufo.galaxy.service.AndroidBitmapScaler
import com.ufo.galaxy.service.ReadinessChecker
import com.ufo.galaxy.service.ReadinessState
import com.ufo.galaxy.history.SessionHistoryStore
import com.ufo.galaxy.trace.LocalLoopTraceStore
import com.ufo.galaxy.shared.protocol.DeviceIdProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * UFO Galaxy Android Application
 * 应用程序入口，负责全局初始化
 */
class UFOGalaxyApplication : Application() {
    
    companion object {
        private const val TAG = "UFOGalaxyApp"

        /** 关跨设备时等中心交还上下文的最长时间(阶段 3 桥接 Agent)。 */
        private const val BRIDGE_RETURN_GRACE_MS = 2_000L

        /** 一件整段目标最多做几步、最多做多久:「打开应用 → 找到 → 填好 → 发出」一般十步上下,每步几秒。 */
        private const val LOCAL_GOAL_MAX_STEPS = 20
        private const val LOCAL_GOAL_TIMEOUT_MS = 300_000L

        /** 多久看一次配对令牌该不该续。 */
        private const val TOKEN_CHECK_INTERVAL_MS = 30 * 60 * 1000L
        
        // 通知渠道 ID
        const val CHANNEL_SERVICE = "ufo_galaxy_service"
        const val CHANNEL_MESSAGES = "ufo_galaxy_messages"
        const val CHANNEL_ALERTS = "ufo_galaxy_alerts"
        
        /**
         * WeakReference wrapper for the Application instance to prevent memory leaks (A1-FIX).
         * The static reference is cleared in [onTerminate] to allow GC of all heavyweight objects.
         */
        private var instanceRef: WeakReference<UFOGalaxyApplication> = WeakReference(null)
        // @JvmName 消除与 `var instance` 生成的 getter getInstance() 的 JVM 签名冲突
        // (Platform declaration clash)。此函数 Kotlin 侧无调用者,改 JVM 名零影响。
        @JvmName("getInstanceWeakRef")
        fun getInstance(): UFOGalaxyApplication? = instanceRef.get()

        // companion 里的 lateinit 就绪判断必须在 companion 内做:从【实例方法】直接写
        // `isRuntimeControllerInitialized()` 会报 "backing field ... not accessible"
        // (跨作用域访问 companion 属性的后备字段)。这些薄封装供实例方法调用。
        fun isWebSocketClientInitialized() = ::webSocketClient.isInitialized

        /**
         * 这台手机的 id,全 App 只有这一个:配对、认证、登记、交任务、回结果都用它。
         *
         * 此前有四个(「厂商_型号」、带后缀的安装 id、机型哈希、地址里那个):令牌签给其中一个,结果却以另一个的
         * 名义回去,中心把它记到一台不存在的设备头上。
         */
        fun localDeviceId(): String =
            if (isWebSocketClientInitialized()) webSocketClient.currentDeviceId()
            else "${android.os.Build.MANUFACTURER}_${android.os.Build.MODEL}"

        /** 让配对令牌一直有效(到期前续、续不了就提示重新配对)。 */
        lateinit var pairingTokenKeeper: com.ufo.galaxy.config.PairingTokenKeeper
            private set
        fun isRuntimeControllerInitialized() = ::runtimeController.isInitialized
        fun isLocalInferenceRuntimeManagerInitialized() = ::localInferenceRuntimeManager.isInitialized
        fun isMetricsRecorderInitialized() = ::metricsRecorder.isInitialized
        fun isModelDownloaderInitialized() = ::modelDownloader.isInitialized
        
        // CRITICAL-6: Use nullable var instead of lateinit so it can be cleared in onTerminate.
        // Callers should use [getInstance()] which returns a WeakReference-backed nullable.
        var instance: UFOGalaxyApplication? = null
            private set
        
        // 全局 WebSocket 客户端 — WeakReference to prevent GC root chain (A1-FIX)
        private var webSocketClientRef: WeakReference<GalaxyWebSocketClient> = WeakReference(null)
        lateinit var webSocketClient: GalaxyWebSocketClient
            private set
        
        // 本地模型资产管理器
        lateinit var modelAssetManager: ModelAssetManager
            private set

        // 模型下载器：用于在模型文件缺失或损坏时按需下载
        lateinit var modelDownloader: ModelDownloader
            private set

        /** 下载缺的模型文件(同一时间只有一个在下)。 */
        lateinit var modelFetch: ModelFetch
            private set

        // 本地推理服务：统一 VLM(MAI-UI-2B)规划器
        lateinit var plannerService: LocalPlannerService
            private set

        // 本地推理服务：统一 VLM(MAI-UI-2B)grounding 引擎(与规划器共用同一模型/服务)
        lateinit var groundingService: LocalGroundingService
            private set

        // EdgeExecutor（本地 AIP v3 任务执行编排器）
        lateinit var edgeExecutor: EdgeExecutor
            private set

        // LocalGoalExecutor: handles goal_execution and parallel_subtask locally
        lateinit var localGoalExecutor: LocalGoalExecutor
            private set

        // LocalCollaborationAgent: coordinates parallel_subtask via LocalGoalExecutor
        lateinit var localCollaborationAgent: LocalCollaborationAgent
            private set

        // AutonomousExecutionPipeline: gates goal_execution/parallel_subtask behind AppSettings flags
        lateinit var autonomousExecutionPipeline: AutonomousExecutionPipeline
            private set

        // LoopController: local closed-loop automation pipeline (natural language → loop)
        lateinit var loopController: LoopController
            private set

        // LocalLoopReadinessProvider: single source of truth for local-loop subsystem readiness
        lateinit var localLoopReadinessProvider: LocalLoopReadinessProvider
            private set

        // LocalLoopTraceStore: in-memory store of recent local-loop execution traces (PR-E / PR-G)
        val localLoopTraceStore: LocalLoopTraceStore = LocalLoopTraceStore()

        /**
         * Stable per-app-launch runtime session identifier (M1).
         *
         * Generated once when the application process starts via [java.util.UUID.randomUUID] and
         * remains constant for the lifetime of the process.  Propagated as [AipMessage.runtime_session_id]
         * on every outbound AIP v3 message so the gateway can correlate all messages that
         * originate from the same device run without relying on `session_id` or `trace_id`.
         */
        val runtimeSessionId: String = java.util.UUID.randomUUID().toString()

        /**
         * Persistent session history store (PR-H).
         *
         * Retains lightweight [com.ufo.galaxy.history.SessionHistorySummary] records for
         * completed local-loop sessions across app restarts. Backed by SharedPreferences
         * (initialised in [initSessionHistoryStore]); falls back to in-memory mode before
         * [onCreate] completes.
         */
        @Volatile
        var sessionHistoryStore: SessionHistoryStore = SessionHistoryStore()
            private set

        /**
         * Active [LocalLoopConfig] for the local-loop pipeline; `null` before initialisation.
         * Exposed for the debug panel to inspect the current config at runtime.
         */
        @Volatile
        var localLoopConfig: LocalLoopConfig? = null
            private set

        // LocalLoopExecutor: canonical entrypoint for UI/voice-driven local goal execution.
        // Gateway goal execution (goal_execution / parallel_subtask) flows exclusively through
        // AutonomousExecutionPipeline → LocalGoalExecutor to ensure runtime and feature gates.
        lateinit var localLoopExecutor: LocalLoopExecutor
            private set

        /** 整段目标的本地循环(不含对话);中心经桥接 Agent 交来的事走这里。 */
        lateinit var goalLoopExecutor: LocalLoopExecutor
            private set

        /** 做到一半的事,记在盘上。 */
        lateinit var carryOn: CarryOn
            private set

        private const val READY_WAIT_MS = 120_000L

        /** 手机手里的那份对话上下文,主界面、悬浮窗、桥接 Agent 用同一个。 */
        lateinit var phoneDialogue: PhoneDialogue
            private set

        // RuntimeController: manages cross-device ON/OFF lifecycle, registration, and fallback
        lateinit var runtimeController: RuntimeController
            private set

        // Canonical continuous ingress session manager shared by streaming/perception pathways.
        val continuousIngressSessionManager: AndroidCanonicalContinuousIngressSessionManager =
            AndroidCanonicalContinuousIngressSessionManager()

        // LocalInferenceRuntimeManager: lifecycle authority for the on-device planner+grounding pair
        lateinit var localInferenceRuntimeManager: LocalInferenceRuntimeManager
            private set

        // AgentRuntimeBridge: bridges eligible tasks to Agent Runtime / OpenClawd when cross-device is ON
        lateinit var agentRuntimeBridge: AgentRuntimeBridge
            private set

        /**
         * Canonical runtime-host descriptor for this Android instance (PR-5).
         *
         * Populated in [initRuntimeHostDescriptor] after [initWebSocketClient] so the
         * descriptor is available before the first WebSocket connection is established.
         * `null` only during the brief window between application start and
         * [initRuntimeHostDescriptor] completing; always non-null by the time any
         * cross-device message is processed.
         */
        @Volatile
        var runtimeHostDescriptor: RuntimeHostDescriptor? = null
            private set

        // 全局配置
        lateinit var appConfig: AppConfig
            private set

        // 持久化应用设置（跨设备开关及能力标志）
        lateinit var appSettings: AppSettings
            private set

        // TailscaleAdapter: Tailscale 网络检测与自动发现（网络与诊断增强包）
        lateinit var tailscaleAdapter: TailscaleAdapter
            private set

        // NetworkDiagnostics: 网络诊断模块（网络与诊断增强包）
        lateinit var networkDiagnostics: NetworkDiagnostics
            private set

        // MetricsRecorder: 指标记录器（网络与诊断增强包）
        lateinit var metricsRecorder: MetricsRecorder
            private set

        // C9-FIX: Canonical three-phase state machine (SILENT / LIMINAL / MANIFEST).
        // Shared between GalaxyConnectionService (writes phase transitions) and
        // MainViewModel (reads currentPhase for UI visualization).
        val phaseStateMachine: PhaseStateMachine = PhaseStateMachine()

        /**
         * SECURITY-FIX: Application-wide CoroutineScope with SupervisorJob for structured concurrency.
         * All application-level coroutines should use this scope instead of creating throwaway scopes.
         * Cancelled in [onTerminate] to prevent coroutine leaks.
         */
        val applicationScope: CoroutineScope = CoroutineScope(
            Dispatchers.IO + SupervisorJob() + kotlinx.coroutines.CoroutineName("UFOGalaxyApplication")
        )

        /**
         * Latest readiness snapshot. Reflects the last call to [ReadinessChecker.checkAll].
         * Initialised to all-false on startup; updated after [initModelAssetManager] and
         * again by [GalaxyConnectionService] after models are loaded.
         */
        @Volatile
        var readinessState: ReadinessState = ReadinessState(
            modelReady = false,
            accessibilityReady = false,
            overlayReady = false
        )
            private set

        // SECURITY: Sanitizes URLs to prevent sensitive data (tokens, credentials) from
        // being logged. Strips query parameters, user info, and path details — preserves
        // only protocol, host, and port for diagnostic purposes.
        fun sanitizeUrlForLogging(url: String): String {
            return try {
                val parsed = java.net.URI(url)
                val port = when {
                    parsed.port > 0 -> ":${parsed.port}"
                    else -> ""
                }
                "${parsed.scheme}://${parsed.host}$port/[REDACTED]"
            } catch (_: java.net.URISyntaxException) {
                "[INVALID_URL]"
            }
        }
    }
    
    override fun onCreate() {
        super.onCreate()

        // SECURITY-FIX: APK signature verification (anti-tampering).
        // Must run BEFORE any sensitive initialization so that a repackaged
        // app cannot execute our code with a forged signature.
        if (!com.ufo.galaxy.security.SignatureVerifier.verifyAppSignature(this)) {
            throw SecurityException("Application signature verification failed. App cannot start.")
        }

        instance = this
        instanceRef = WeakReference(this)
        Log.d(TAG, "Application instance set (DEBUG=${BuildConfig.DEBUG})")

        // A1-FIX: Set global uncaught exception handler to catch and log crashes (B8-FIX)
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e(TAG, "CRASH on thread ${thread.name}: ${throwable.message}", throwable)
            GalaxyLogger.log("CRASH", mapOf(
                "thread" to thread.name,
                "exception" to (throwable.message ?: ""),
                "stacktrace" to android.util.Log.getStackTraceString(throwable)
            ))
        }

        Log.i(TAG, "UFO Galaxy Application 启动")

        // Initialise structured observability logger (must be first, before any log calls).
        GalaxyLogger.init(this)

        // Attempt to load native inference runtimes (llama.cpp, NCNN).
        // This is a best-effort load; failures are logged and the app continues in
        // degraded mode routing inference to the remote V2 service.
        com.ufo.galaxy.runtime.NativeInferenceLoader.loadAll().also { result ->
            Log.i(TAG, "Native inference runtimes: llama.cpp=${result.llamaCppAvailable} ncnn=${result.ncnnAvailable}")
        }
        
        // 初始化配置
        initConfig()

        // Fetch gateway config from /api/v1/config to auto-fill WS URL (M3).
        // Runs in the background; failures keep the local config intact.
        initRemoteGatewayConfig()
        
        // 初始化模型资产管理器
        initModelAssetManager()
        
        // 创建通知渠道
        createNotificationChannels()
        
        // Run capability readiness self-checks (non-blocking; results stored in appSettings).
        runReadinessChecks()
        
        // 初始化推理服务
        initInferenceServices()
        
        // 初始化 WebSocket 客户端
        initWebSocketClient()

        // Initialise RuntimeHostDescriptor — Android as first-class runtime host (PR-5).
        // Must be called after initWebSocketClient() so setRuntimeHostDescriptor() can
        // register the descriptor on the client before the first WS connection.
        initRuntimeHostDescriptor()

        // Initialise RuntimeController (requires webSocketClient, appSettings, loopController).
        initRuntimeController()

        // 初始化网络与诊断增强模块
        initNetworkDiagnosticsModules()

        // Initialise AgentRuntimeBridge (requires webSocketClient, appSettings, metricsRecorder).
        initAgentRuntimeBridge()

        // Initialise persistent session history store (PR-H).
        initSessionHistoryStore()

        // 跨设备整体方案阶段 3:手机上的桥接 Agent(收中心派来的 Agent、交接上下文、对话桥接、委派、交还)。
        com.ufo.galaxy.bridge.BridgeAgent.install(
            client = webSocketClient,
            scope = applicationScope,
            // 中心交来的是整段目标,不是人对手机说的话:直接进本地循环,不过手机的对话
            loopExecutor = { runCatching { goalLoopExecutor }.getOrNull() },
            loopStatus = { runCatching { loopController.status }.getOrNull() },
            history = { sessionHistoryStore.recent(5) },
            dialogue = phoneDialogue
        )

        // 手机的直接动作:中心经 devices__invoke 让手机做一件事(通知、定位、传感器、查通讯录 / 日程、
        // 备好短信 / 拨号 / 日程让人点、打开应用、截屏),做完回 command_result。只报做得了的。
        com.ufo.galaxy.phone.PhoneCommands.install(webSocketClient, this, applicationScope) {
            localLoopReadinessProvider.getReadiness().whyNotWholeGoals()
        }
        com.ufo.galaxy.phone.PhoneFiles.install(webSocketClient, this, applicationScope)
        // 上次做到一半被系统杀掉的事接着做
        applicationScope.launch(Dispatchers.IO) { pickUpUnfinished() }
        // 中心智能体问人:弹通知、把人点的选项回给中心(手机声明了能回答提问,见 PhoneSelfDescription)
        com.ufo.galaxy.phone.PhoneDecisions.install(webSocketClient, this)
        // 手机自己操作屏幕时,通知栏里有一个停止
        com.ufo.galaxy.loop.LocalRunNotice.install(this, applicationScope, loopController.status)

        // Ensure model files are present at startup so that local loop and cross-device
        // runtime are both ready regardless of whether GalaxyConnectionService has started.
        // SECURITY-FIX: Use applicationScope instead of throwaway CoroutineScope for lifecycle-bound coroutines.
        applicationScope.launch {
            ensureModelsAtStartup()
        }
        
        Log.i(TAG, "UFO Galaxy Application 初始化完成")
    }

    private suspend fun pickUpUnfinished() {
        if (carryOn.left.isEmpty()) return
        val fx = com.ufo.galaxy.phone.AndroidPhoneEffects(this)
        carryOn.pickUp(
            closedByPerson = closedByPerson(),
            whyNot = {
                // 无障碍服务和本地模型要一会儿才回来
                var why = localLoopReadinessProvider.getReadiness().whyNotWholeGoals()
                val giveUp = SystemClock.elapsedRealtime() + READY_WAIT_MS
                while (why != null && SystemClock.elapsedRealtime() < giveUp) {
                    delay(2_000)
                    why = localLoopReadinessProvider.getReadiness().whyNotWholeGoals()
                }
                why
            },
            run = goalLoopExecutor::execute,
            tell = { text ->
                phoneDialogue.add(PhoneDialogue.ROLE_ASSISTANT, text, shared = false)
                runCatching { fx.notify("Galaxy", text) }
            },
            toCenter = com.ufo.galaxy.bridge.BridgeAgent::finishGoal,
        )
    }

    /** 上一个进程是不是人关掉的(设置里强行停止、从最近任务里划掉)。Android 11 以下问不到,按不是算。 */
    private fun closedByPerson(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        val last = getSystemService(android.app.ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(null, 0, 1)?.firstOrNull() ?: return false
        return last.reason == android.app.ApplicationExitInfo.REASON_USER_REQUESTED ||
            last.reason == android.app.ApplicationExitInfo.REASON_USER_STOPPED
    }

    override fun onTerminate() {
        super.onTerminate()
        // A1-FIX: Explicitly release all static references to prevent memory leaks.
        // onTerminate() is not guaranteed on real devices, but is called in tests/emulators.
        // Process termination also cleans up; this is a safety net.
        // ROUND-2-FIX: Null-safe termination — only call cancel()/stop() on components
        // that were actually initialized (lateinit isInitialized guard).
        if (isModelDownloaderInitialized()) modelDownloader.cancel()
        if (isRuntimeControllerInitialized()) runtimeController.cancel()
        if (isLocalInferenceRuntimeManagerInitialized()) localInferenceRuntimeManager.cancel()
        if (isMetricsRecorderInitialized()) metricsRecorder.stop()
        // R3-3-FIX: Destroy WebSocket client to cancel its internal scope and close the
        // socket, preventing coroutine leaks and stale connection orphans.
        if (isWebSocketClientInitialized()) webSocketClient.destroy()
        // SECURITY-FIX: Cancel applicationScope to prevent coroutine leaks (P2-FIX)
        applicationScope.cancel()
        // CRITICAL-6: Clear all static references to allow GC of the Application graph
        instance = null
        instanceRef.clear()
        webSocketClientRef.clear()
        Log.i(TAG, "UFO Galaxy Application 终止 — all static references cleared (CRITICAL-6)")
    }
    
    /**
     * Fetches `/api/v1/config` from the gateway in the background (M3 – config discovery).
     *
     * Uses [RemoteConfigFetcher] with a v1-first, 404-fallback strategy. On success, the
     * returned [org.json.JSONObject] is passed to [AppSettings.applyGatewayConfig] so that
     * `galaxyGatewayUrl` / `gatewayHost` / `gatewayPort` are updated before the WebSocket
     * connection is established. On any failure, the local config is preserved unchanged.
     *
     * The fetch is intentionally asynchronous and does **not** block the main thread; the WS
     * client is initialised with whatever URL is current at [initWebSocketClient] time.
     */
    private fun initRemoteGatewayConfig() {
        // One-shot background fetch; intentionally uses a throwaway scope (same as
        // ensureModelsAtStartup). The fetch completes quickly (≤15 s total timeout
        // via RemoteConfigFetcher.defaultClient) so the scope is eligible for GC
        // as soon as the coroutine finishes. If the app is destroyed mid-flight
        // OkHttp's connection teardown will complete without blocking anything.
        applicationScope.launch {
            try {
                val fetcher = RemoteConfigFetcher(restBaseUrl = appSettings.effectiveRestBaseUrl())
                val config = fetcher.fetchConfig()
                if (config != null) {
                    val previousWsUrl = appSettings.effectiveGatewayWsUrl()
                    val previousToken = appSettings.gatewayToken
                    appSettings.applyGatewayConfig(config)
                    val updatedWsUrl = appSettings.effectiveGatewayWsUrl()
                    val updatedToken = appSettings.gatewayToken
                    val connectionRelevantChanged = previousWsUrl != updatedWsUrl || previousToken != updatedToken
                    if (isWebSocketClientInitialized()) {
                        webSocketClient.updateRuntimeConnectionConfig(
                            serverUrl = updatedWsUrl,
                            gatewayToken = updatedToken,
                            runtimeSessionId = runtimeSessionId,
                            deviceId = appSettings.deviceId
                        )
                    }
                    Log.i(
                        TAG,
                        "Remote gateway config applied (connection_changed=$connectionRelevantChanged)"
                    )
                    if (connectionRelevantChanged && isRuntimeControllerInitialized() && appSettings.crossDeviceEnabled) {
                        val reconnected = runtimeController.reconnect()
                        Log.i(TAG, "Remote gateway config live reconnect result=$reconnected")
                    }
                } else {
                    Log.d(TAG, "Remote gateway config not available; keeping local config")
                }
            } catch (e: Exception) {
                Log.w(TAG, "initRemoteGatewayConfig failed — keeping local config: ${e.message}")
            }
        }
    }

    /**
     * 初始化配置
     *
     * [appSettings] is initialised first so that the persisted [AppSettings.crossDeviceEnabled]
     * value (default: false) can be used to populate [AppConfig] and the WebSocket client.
     *
     * [AppConfig] now holds only build-time / identity fields.  All local-chain execution
     * settings (planner tokens, timeouts, scaling) are read from [appSettings], which seeds
     * its defaults from `assets/config.properties` and falls back to compile-time constants.
     * Build-time [BuildConfig] fields for those settings serve as last-resort fallbacks only.
     */
    private fun initConfig() {
        appSettings = SharedPrefsAppSettings(this)
        appConfig = AppConfig(
            serverUrl = BuildConfig.GALAXY_SERVER_URL,
            apiVersion = BuildConfig.API_VERSION,
            isDebug = BuildConfig.DEBUG,
            crossDeviceEnabled = appSettings.crossDeviceEnabled
        )
        // SECURITY: Log only sanitized URL — never log the full server URL with possible credentials.
        val sanitizedConfigUrl = sanitizeUrlForLogging(appConfig.serverUrl)
        Log.d(TAG, "Config loaded: serverUrl=$sanitizedConfigUrl crossDevice=${appSettings.crossDeviceEnabled}")
    }

    /**
     * Runs the three capability readiness self-checks at startup.
     *
     * Results are stored in [appSettings] and in [readinessState] so the UI and
     * [GalaxyWebSocketClient] capability_report can reflect the current state.
     * If any check fails, [AppSettings.degradedMode] will be true and the UI will
     * show a non-blocking status indicator; autonomous execution is still attempted
     * but may produce limited results.
     */
    private fun runReadinessChecks() {
        readinessState = ReadinessChecker.checkAll(this)
        Log.i(
            TAG,
            "Readiness: model=${readinessState.modelReady} " +
                "accessibility=${readinessState.accessibilityReady} " +
                "overlay=${readinessState.overlayReady} " +
                "degraded=${readinessState.degradedMode}"
        )
    }

    /**
     * Re-runs readiness checks and refreshes [readinessState].
     * Call from any component after a permission grant or service state change.
     */
    fun refreshReadiness() {
        runReadinessChecks()
    }

    /**
     * 初始化本地模型资产管理器并在应用启动时预检模型文件。
     * Actual model loading (inference server ping) is deferred to GalaxyConnectionService.
     */
    private fun initModelAssetManager() {
        modelAssetManager = ModelAssetManager(this)
        modelDownloader = ModelDownloader(modelAssetManager.modelsDir)
        // 核对文件放在后台(ensureModelsAtStartup):这里是主线程,一两个 GB 算摘要会卡住启动
        modelFetch = ModelFetch(modelAssetManager, modelDownloader)
    }
    
    /**
     * 创建通知渠道
     */
    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            
            // 服务通知渠道
            val serviceChannel = NotificationChannel(
                CHANNEL_SERVICE,
                "Galaxy 服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "UFO Galaxy 后台服务通知"
                setShowBadge(false)
            }
            
            // 消息通知渠道
            val messageChannel = NotificationChannel(
                CHANNEL_MESSAGES,
                "消息通知",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "来自 Galaxy 的消息通知"
                enableVibration(true)
            }
            
            // 警报通知渠道
            val alertChannel = NotificationChannel(
                CHANNEL_ALERTS,
                "重要警报",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "重要的系统警报"
                enableVibration(true)
                enableLights(true)
            }
            
            notificationManager.createNotificationChannels(
                listOf(serviceChannel, messageChannel, alertChannel)
            )
            
            Log.d(TAG, "通知渠道已创建")
        }
    }
    
    /**
     * 初始化 WebSocket 客户端
     *
     * The client is initialised with [AppSettings.crossDeviceEnabled] so the persisted
     * toggle state is respected from the very first connection attempt.
     * Initial capability metadata is pre-populated from [appSettings] so that the
     * handshake sent on [onOpen] already carries the correct flags even before
     * [GalaxyConnectionService.loadModels] runs.
     *
     * An [OfflineTaskQueue] backed by SharedPreferences is injected so that queued
     * task results survive app restarts (messages older than 24 h are discarded on load).
     *
     * Config priority for the server URL: SharedPreferences (gateway_host/port/tls) →
     * assets/config.properties → compile-time default (via [AppSettings.effectiveGatewayWsUrl]).
     */
    private fun initWebSocketClient() {
        val queuePrefs = getSharedPreferences(OfflineTaskQueue.TAG, MODE_PRIVATE)
        val offlineQueue = OfflineTaskQueue(prefs = queuePrefs)
        val wsUrl = appSettings.effectiveGatewayWsUrl()
        val client = GalaxyWebSocketClient(
            serverUrl = wsUrl,
            crossDeviceEnabled = appSettings.crossDeviceEnabled,
            offlineQueue = offlineQueue,
            allowSelfSigned = appSettings.effectiveAllowSelfSigned(),
            gatewayToken = appSettings.gatewayToken,
            runtimeSessionId = runtimeSessionId,
            configuredDeviceId = appSettings.deviceId
        )
        // 把配对时拿到的**全部**可达地址交给连接层。只交一个地址等于换个网就连不上，
        // 而用户看到的只是"连不上" —— 没有线索说该换哪条路。空表时连接层沿用 wsUrl。
        client.setConnectionCandidates(appSettings.effectiveCandidateWsUrls())
        webSocketClient = client
        webSocketClientRef = WeakReference(client)
        // PR-AIP-UNIFIED: Register WebSocket to unified transport manager.
        // All GatewayClient consumers now go through AipTransportManager.
        AipTransportManager.getInstance().registerAdapter("websocket", client)
        client.setDeviceMetadata(appSettings.toMetadataMap())
        if (appSettings.deviceId.isBlank()) {
            // 设置里也存这一个 id:连接地址、诊断都从设置里取
            appSettings.deviceId = client.currentDeviceId()
            client.updateRuntimeConnectionConfig(
                serverUrl = appSettings.effectiveGatewayWsUrl(),
                deviceId = appSettings.deviceId
            )
            client.setConnectionCandidates(appSettings.effectiveCandidateWsUrls())
        }
        keepPairingTokenFresh(client)
        // SECURITY: Log only sanitized URL (protocol + host only) — never log full URL
        // which may contain gateway tokens or other sensitive query parameters.
        val sanitizedUrl = sanitizeUrlForLogging(wsUrl)
        Log.d(TAG, "WebSocket client initialized: url=$sanitizedUrl allowSelfSigned=${appSettings.effectiveAllowSelfSigned()} (offlineQueue restored size=${offlineQueue.size})")
    }

    /** 启动时、每次连上时、之后每半小时看一次令牌该不该续;网关不认了就记下来,界面据此提示重新配对。 */
    private fun keepPairingTokenFresh(client: GalaxyWebSocketClient) {
        val keeper = com.ufo.galaxy.config.PairingTokenKeeper(
            token = { appSettings.gatewayToken },
            store = { appSettings.gatewayToken = it },
            // 配对时拿到的每条路,再加手填的那个
            paths = { appSettings.effectiveCandidateWsUrls() + appSettings.effectiveRestBaseUrl() },
            deviceId = client::currentDeviceId,
            onRenewed = { token -> client.updateRuntimeConnectionConfig(gatewayToken = token) },
        )
        pairingTokenKeeper = keeper
        client.addListener(object : GalaxyWebSocketClient.Listener {
            override fun onConnected() {
                applicationScope.launch { keeper.renewIfDue() }
            }
            override fun onDisconnected() = Unit
            override fun onMessage(message: String) = Unit
            override fun onError(error: String) = Unit
            override fun onAuthRejected(reason: String) = keeper.onRejectedByGateway(reason)
        })
        applicationScope.launch {
            while (true) {
                keeper.renewIfDue()
                kotlinx.coroutines.delay(TOKEN_CHECK_INTERVAL_MS)
            }
        }
    }

    /**
     * Toggles the cross-device collaboration switch at runtime.
     *
     * Delegates entirely to [RuntimeController], which is the sole lifecycle authority for
     * the cross-device runtime:
     *  - When [enabled] is false: [RuntimeController.stop] disconnects the WS, resets
     *    [AppSettings.crossDeviceEnabled], and transitions to LocalOnly.
     *  - When [enabled] is true: [AppSettings.crossDeviceEnabled] is updated and
     *    [RuntimeController.connectIfEnabled] syncs the WS client state and initiates a
     *    best-effort reconnect. Callers that need the full registration flow with timeout and
     *    failure notification should use [RuntimeController.startWithTimeout] directly.
     *
     * Must only be called after [initRuntimeController] has completed (i.e., post-[onCreate]).
     */
    fun setCrossDeviceEnabled(enabled: Boolean) {
        Log.i(TAG, "setCrossDeviceEnabled $enabled")
        if (!enabled) {
            // 跨设备整体方案阶段 3:桥接 Agent 装着时先请中心交还上下文,等它回来(最多
            // BRIDGE_RETURN_GRACE_MS)再断开;人接下来说的话立刻回到手机本地。没等到也照样断开 ——
            // 中心那边已经记下了,下次连上时链路会补发。
            if (com.ufo.galaxy.bridge.BridgeAgent.requestReturn()) {
                appSettings.crossDeviceEnabled = false
                applicationScope.launch {
                    com.ufo.galaxy.bridge.BridgeAgent.awaitReturned(BRIDGE_RETURN_GRACE_MS)
                    // 等的这一会儿里人又把跨设备打开了:别把新连接断掉
                    if (!appSettings.crossDeviceEnabled) runtimeController.stop()
                }
                return
            }
            // RuntimeController.stop() handles WS disconnect, settings update, and state transition.
            runtimeController.stop()
        } else {
            // Persist the intent first so connectIfEnabled() reads the correct value.
            appSettings.crossDeviceEnabled = true
            // RuntimeController.connectIfEnabled() syncs the WS client and triggers reconnect.
            runtimeController.connectIfEnabled()
        }
    }

    /**
     * 初始化本地推理服务和 EdgeExecutor
     * Model loading (server ping / prewarm) is performed by GalaxyConnectionService on start.
     * Model file paths from ModelAssetManager are passed to each engine so that the
     * inference server can locate the weight files on first launch.
     *
     * All local-chain execution settings are sourced from [appSettings] — the single
     * effective settings authority — rather than from [AppConfig] or [BuildConfig] directly.
     */
    private fun initInferenceServices() {
        // 规划后端唯一:走 llama.cpp 服务进程(mtmd 多模态)的 HTTP 客户端。
        //
        // 此前这里按 `NativeInferenceLoader.isLlamaCppAvailable()` 优先选一个 JNI 规划器
        // (LlamaCppPlannerService),那条路已删除,原因是它结构上不可能看见屏幕:
        //   · nativeLoadModel(path, threads) 没有 mmproj 入参 —— 视觉投影根本没加载;
        //   · nativeCompletion(handle, prompt: String, ...) 只吃文本;
        //   · 于是截图被当作 `<image>BASE64</image>` **字面文本**拼进 prompt ——
        //     几万个 token 顶爆上下文,却一个像素的视觉信息都传不进去;
        //   · 它也没覆写四参 plan(...),接口默认实现会静默丢弃无障碍树结构化上下文。
        // 更糟的是选择条件只看 `System.loadLibrary("llama")` 成没成:把官方 libllama.so
        // (只导出 C API、没有本仓假定的 JNI 胶水符号)放进 jniLibs 就会命中该分支,
        // nativeLoadModel 抛 UnsatisfiedLinkError → 规划器永远加载不上,而**本来能工作的
        // HTTP 路径连试都不会试**。这正是文档里宣称已退役的 MobileVLM"从未看见过屏幕"
        // 的失效形态,不能在原生路径上再复现一遍。
        //
        // 多模态该由 llama.cpp 自己的 mtmd 承担(LlamaServerController 以 --mmproj 拉起),
        // 不自建一套 JNI 视觉胶水。
        Log.i(TAG, "Planner backend: VlmPlanner (llama.cpp server, multimodal via --mmproj)")
        plannerService = VlmPlanner(
            modelPath = modelAssetManager.vlmModelPath,
            maxTokens = appSettings.plannerMaxTokens,
            temperature = appSettings.plannerTemperature,
            timeoutMs = appSettings.plannerTimeoutMs
        )

        // 定位(grounding)与规划共用同一个 MAI-UI-2B 模型 / 同一个 llama.cpp 服务
        // (单模型双职)。历史 NCNN/SeeClick 栈已退役:SeeClick 官方仓不存在 NCNN 端口,
        // 该定位后端在生产上从未真正供给成功过。
        groundingService = VlmGroundingEngine(
            modelPath = modelAssetManager.vlmModelPath,
            mmprojPath = modelAssetManager.vlmMmprojPath,
            timeoutMs = appSettings.groundingTimeoutMs
        )
        // 双通道感知:无障碍树结构化快照与截图同帧采集,注入规划/定位并参与坐标仲裁。
        val uiSnapshotProvider = com.ufo.galaxy.perception.AccessibilityUiSnapshotProvider()
        edgeExecutor = EdgeExecutor(
            screenshotProvider = AccessibilityScreenshotProvider(),
            plannerService = plannerService,
            groundingService = groundingService,
            accessibilityExecutor = AccessibilityActionExecutor(),
            imageScaler = AndroidBitmapScaler(),
            scaledMaxEdge = appSettings.scaledMaxEdge,
            // 规划生成预算与规划器实际用的 maxTokens 同源,否则预算是按一个想象中的数算的。
            plannerGenerationReserve = appSettings.plannerMaxTokens,
            settleMs = EdgeExecutor.DEFAULT_SETTLE_MS,
            continuousIngressProvider = { continuousIngressSessionManager.currentSnapshot() },
            uiSnapshotProvider = uiSnapshotProvider
        )
        val deviceId = DeviceIdProvider.getOrCreateDeviceId(this)
        localGoalExecutor = LocalGoalExecutor(
            edgeExecutor = edgeExecutor,
            deviceId = deviceId
        )
        localCollaborationAgent = LocalCollaborationAgent(goalExecutor = localGoalExecutor)
        autonomousExecutionPipeline = AutonomousExecutionPipeline(
            settings = appSettings,
            goalExecutor = localGoalExecutor,
            collaborationAgent = localCollaborationAgent,
            deviceId = deviceId
        )
        loopController = LoopController(
            localPlanner = LocalPlanner(plannerService = plannerService),
            executorBridge = ExecutorBridge(
                groundingService = groundingService,
                accessibilityExecutor = AccessibilityActionExecutor(),
                imageScaler = AndroidBitmapScaler(),
                scaledMaxEdge = appSettings.scaledMaxEdge,
                uiSnapshotProvider = uiSnapshotProvider
            ),
            screenshotProvider = AccessibilityScreenshotProvider(),
            maxSteps = LOCAL_GOAL_MAX_STEPS,
            goalTimeoutMs = LOCAL_GOAL_TIMEOUT_MS,
            // 规划送图的预算按真机屏幕算,所以缩放器必须是真的那个(默认的 NoOp 只给单测用)。
            imageScaler = AndroidBitmapScaler(),
            plannerGenerationReserve = appSettings.plannerMaxTokens,
            // 循环自己也要拿树:截图拿不到时(API < 30 / FLAG_SECURE 窗口 / 撞上节流),
            // 树是唯一的定位与变化检测依据 —— 没有它,那三种情况下整条会话直接终止。
            uiSnapshotProvider = uiSnapshotProvider
        )
        localLoopReadinessProvider = DefaultLocalLoopReadinessProvider(
            modelAssetManager = modelAssetManager,
            plannerService = plannerService,
            groundingService = groundingService
        )
        // Build LocalLoopConfig from the effective settings authority so that runtime
        // planner/grounding parameters reflect the full configuration hierarchy.
        localLoopConfig = LocalLoopConfig.from(appSettings)
        val unfinished = getSharedPreferences("ufo_galaxy_unfinished", Context.MODE_PRIVATE)
        carryOn = CarryOn(object : CarryOn.Store {
            override fun load(): String? = unfinished.getString("items", null)

            @SuppressLint("ApplySharedPref") // 要当场落盘:下一刻进程可能就没了
            override fun save(text: String) { unfinished.edit().putString("items", text).commit() }
        })
        goalLoopExecutor = DefaultLocalLoopExecutor(
            loopController = loopController,
            readinessProvider = localLoopReadinessProvider,
            carryOn = carryOn,
            onFinished = { sessionHistoryStore.save(it) }
        )
        val dialoguePrefs = getSharedPreferences("ufo_galaxy_dialogue", Context.MODE_PRIVATE)
        phoneDialogue = PhoneDialogue(object : PhoneDialogue.Store {
            override fun load(): String? = dialoguePrefs.getString("turns", null)
            override fun save(text: String) = dialoguePrefs.edit().putString("turns", text).apply()
        })
        // 人在手机上说的话由手机自己接时:听懂 → 聊天直接回,要动手交给 goalLoopExecutor
        localLoopExecutor = TalkingLocalExecutor(
            dialogue = phoneDialogue,
            model = LlamaDialogueModel(
                client = LocalModelClient(timeoutMs = appSettings.plannerTimeoutMs),
                ready = { plannerService.isModelLoaded() },
                contextSize = LlamaServerController.DEFAULT_CONTEXT_SIZE
            ),
            loop = goalLoopExecutor
        )
        localInferenceRuntimeManager = LocalInferenceRuntimeManager(
            plannerService = plannerService,
            groundingService = groundingService,
            modelAssetManager = modelAssetManager,
            // 闭环自启动:llama-server 随 APK 以 jniLibs/<abi>/libllama-server.so 发,
            // 安装时解压到只读的 nativeLibraryDir,App 自己拉起,不依赖外部手工起进程。
            //
            // 这里**不能**用 filesDir:targetSdk 35 下私有数据目录带 SELinux 标签
            // app_data_file,不允许 execve —— 无论文件推没推进去、权限位怎么改。
            // 详见 inference/NativeExecutable 的说明。
            llamaServerController = LlamaServerController(
                binaryPath = NativeExecutable.llamaServerPath(this),
                modelPath = modelAssetManager.vlmModelPath,
                mmprojPath = modelAssetManager.vlmMmprojPath
            )
        )
        Log.d(TAG, "推理服务已初始化")
    }

    /**
     * Initialises [RuntimeController], which manages the cross-device ON/OFF lifecycle.
     *
     * Must be called after [initInferenceServices] and [initWebSocketClient] because both
     * [loopController] and [webSocketClient] must be available.
     */
    private fun initRuntimeController() {
        runtimeController = RuntimeController(
            webSocketClient = webSocketClient,
            settings = appSettings,
            loopController = loopController,
            hostDescriptor = runtimeHostDescriptor
        )
        Log.d(TAG, "RuntimeController 已初始化")
    }

    /**
     * Initialises the [RuntimeHostDescriptor] singleton and registers it with the
     * [GalaxyWebSocketClient] (PR-5 — Android as first-class runtime host).
     *
     * The descriptor is constructed using the stable device identity from
     * [android.os.Build] and the logical device role from [appSettings].  It is
     * initialised in the [RuntimeHostDescriptor.HostParticipationState.INACTIVE] state;
     * [RuntimeController] transitions it to [RuntimeHostDescriptor.HostParticipationState.ACTIVE]
     * when an [com.ufo.galaxy.runtime.AttachedRuntimeSession] is opened (PR-7), and back to
     * [RuntimeHostDescriptor.HostParticipationState.INACTIVE] when the session is detached.
     *
     * Must be called after [initWebSocketClient] so that [webSocketClient] is available for
     * [GalaxyWebSocketClient.setRuntimeHostDescriptor].
     */
    private fun initRuntimeHostDescriptor() {
        val deviceId = DeviceIdProvider.getOrCreateDeviceId(this)
        val descriptor = RuntimeHostDescriptor.of(
            deviceId = deviceId,
            deviceRole = appSettings.deviceRole,
            formationRole = RuntimeHostDescriptor.FormationRole.PRIMARY
        )
        runtimeHostDescriptor = descriptor
        webSocketClient.setRuntimeHostDescriptor(descriptor)
        Log.d(
            TAG,
            "RuntimeHostDescriptor 已初始化: host_id=${descriptor.hostId} " +
                "device_id=${descriptor.deviceId} role=${descriptor.deviceRole} " +
                "formation_role=${descriptor.formationRole.wireValue} " +
                "participation_state=${descriptor.participationState.wireValue}"
        )
    }

    /**
     * Initialises the network-diagnostics enhancement modules:
     * - [TailscaleAdapter]: Tailscale detection and auto-discovery
     * - [NetworkDiagnostics]: HTTP + WS health checks
     * - [MetricsRecorder]: WS reconnect / registration failure / task metrics
     *
     * Must be called after [initConfig] (needs [appSettings]).
     */
    private fun initNetworkDiagnosticsModules() {
        tailscaleAdapter = TailscaleAdapter(appSettings, applicationContext)
        networkDiagnostics = NetworkDiagnostics(appSettings, DeviceIdProvider.getOrCreateDeviceId(this))
        metricsRecorder = MetricsRecorder(appSettings, CoroutineScope(Dispatchers.IO + SupervisorJob()))
        metricsRecorder.start()
        Log.d(TAG, "网络与诊断增强模块已初始化")
    }

    /**
     * Initialises [AgentRuntimeBridge], which delegates eligible tasks to Agent Runtime /
     * OpenClawd when the cross-device switch is ON.
     *
     * Must be called after [initWebSocketClient] and [initNetworkDiagnosticsModules]
     * because both [webSocketClient] and [metricsRecorder] must be available.
     */
    private fun initAgentRuntimeBridge() {
        agentRuntimeBridge = AgentRuntimeBridge(
            gatewayClient = AipTransportManager.getInstance(),
            settings = appSettings,
            metricsRecorder = metricsRecorder
        )
        Log.d(TAG, "AgentRuntimeBridge 已初始化")
    }

    /**
     * Initialises the [SessionHistoryStore] singleton backed by SharedPreferences (PR-H).
     *
     * Called after [initConfig] so that [getSharedPreferences] is available. The
     * in-memory-only default assigned at companion-object init time is replaced with the
     * SharedPreferences-backed instance here.
     */
    private fun initSessionHistoryStore() {
        val prefs = getSharedPreferences("ufo_galaxy_session_history", Context.MODE_PRIVATE)
        sessionHistoryStore = SessionHistoryStore(prefs = prefs)
        Log.d(TAG, "SessionHistoryStore 已初始化 (${sessionHistoryStore.size()} entries loaded)")
    }

    /**
     * Verifies local model files at startup and downloads any that are missing or corrupted.
     *
     * This ensures that both the local [LoopController] and the cross-device runtime
     * have access to local models as soon as the app starts — regardless of whether
     * [com.ufo.galaxy.service.GalaxyConnectionService] has been started yet.
     *
     * Download failures are logged but never block app startup.
     */
    private suspend fun ensureModelsAtStartup() {
        try {
            val complete = modelFetch.ensure()
            Log.i(TAG, "ensureModelsAtStartup: complete=$complete")
            refreshReadiness()
        } catch (e: Exception) {
            Log.e(TAG, "ensureModelsAtStartup failed: ${e.message}", e)
        }
    }
    
    /**
     * 获取 WebSocket 客户端
     */
    fun getWebSocket(): GalaxyWebSocketClient = webSocketClient
    
    /**
     * 获取配置
     */
    fun getConfig(): AppConfig = appConfig
}
