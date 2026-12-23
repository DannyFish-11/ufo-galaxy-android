package com.wangzan101.mika.voicecall.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.mika.ui.components.appDetailsIntent
import com.wangzan101.mika.R
import com.wangzan101.mika.calls.CallRealtimeSession
import com.wangzan101.mika.calls.CallVoiceProfile
import com.wangzan101.mika.calls.CallVoiceProtocol
import com.wangzan101.mika.calls.VolcRealtimeClient
import com.wangzan101.mika.calls.VolcRealtimeConfig
import com.wangzan101.mika.calls.VolcRealtimeCredentials
import com.wangzan101.mika.calls.VolcRealtimeException
import com.wangzan101.mika.core.agent.Turn as ChatTurn
import com.wangzan101.mika.core.assembly.DeskToolIndex
import com.wangzan101.mika.core.frontdesk.DeskPersona
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.frontdesk.opening
import com.wangzan101.mika.frontdesk.DeskRegistry
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.voice.cascade.CallUse
import com.wangzan101.mika.voice.cascade.CascadeEngine
import com.wangzan101.mika.voice.model.CallEngine
import com.wangzan101.mika.voice.model.VoiceErrorCategory
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.model.VoiceModelError
import com.wangzan101.mika.voice.ui.MicDenial
import com.wangzan101.mika.voice.vendors.GeminiLiveRealtimeClient
import com.wangzan101.mika.voicecall.AndroidVoiceCallAudio
import com.wangzan101.mika.voicecall.EndReason
import com.wangzan101.mika.voicecall.VoiceCallAudioRoute
import com.wangzan101.mika.voicecall.VoiceCallFeed
import com.wangzan101.mika.voicecall.ECHO_WINDOW_CAPACITY_CHARS
import com.wangzan101.mika.voicecall.RingBuffer
import com.wangzan101.mika.voicecall.VoiceCallRequest
import com.wangzan101.mika.voicecall.VoiceCallSession
import com.wangzan101.mika.voicecall.VOICECALL_IDLE_CUE
import com.wangzan101.mika.voicecall.VoiceCallState
import com.wangzan101.mika.voicecall.VoiceCallTranscript
import com.wangzan101.mika.voicecall.VoiceDeskBridge
import com.wangzan101.mika.voicecall.deskReportSpeech
import com.wangzan101.mika.voicecall.typedDeskResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import android.graphics.Bitmap
import com.wangzan101.mika.voicecall.VoiceCallTaskLink
import com.wangzan101.mika.voicecall.VoiceCallConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * 一通通话的页面侧持有物:会话、前台有没有任务在办([busy])、免提、转写、上屏的对话流,以及页面此刻显不显;
 * [screens] 是此刻有虚拟屏(或网页)的任务会话,任务卡上据此显示「看画面」;[frames] 按任务给出那块屏的实时画面。
 */
@Stable
class VoiceCallHolder(
    val session: VoiceCallSession,
    val busy: StateFlow<Boolean>,
    val audioRoute: VoiceCallAudioRoute,
    val transcript: VoiceCallTranscript,
    val feed: VoiceCallFeed,
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    /** 这一通接着的会话:通话记录、跳回聊天都按它。 */
    val conversationId: String = "",
) {
    /** 这一通的编号(通话记录里的那条)。 */
    val callId: String get() = transcript.callId

    /** 通话页上正在看哪件任务的画面(任务会话编号);收起再亮回来还接着看。 */
    var watching by mutableStateOf<String?>(null)
}

/** 通话页此刻在哪个阶段:门禁(还没通话)或通话中。 */
sealed interface VoiceCallStage {
    data class Gate(val stage: VoiceCallGateStage) : VoiceCallStage
    data class InCall(val call: VoiceCallHolder) : VoiceCallStage
}

/**
 * 通话页的装配与状态控制。生产依赖全部注入([deps]);一通电话从 [start] 开始:
 * 缺凭据/缺权限先进门禁,齐了才建会话。通话接着这条会话的前台:模型调的前台工具由 [VoiceDeskBridge] 执行,
 * 一律在通话协程域里 launch,不在会话事件循环里等;后台任务的汇报由前台交回通话说出来。
 */
@Stable
class VoiceCallController(
    internal val deps: VoiceCallDeps,
    private val micGranted: () -> Boolean,
    private val micPermanentlyDenied: () -> Boolean,
    private val markMicDenied: () -> Unit,
) {
    var stage by mutableStateOf<VoiceCallStage?>(null)
        private set

    /** 把通话页摆到最上面(它在页面栈里就退回到它,不在就压进去);宿主接导航。 */
    var showPage: () -> Unit = {}
    /** 通话页离开页面栈(它在最上面时退一页);宿主接导航。 */
    var hidePage: () -> Unit = {}

    /** 有一通没结束的通话(在通、在连、出错等重试都算):其他页面顶上据此显示「通话中 · 回到通话」。 */
    val live: VoiceCallHolder?
        get() = (stage as? VoiceCallStage.InCall)?.call?.takeIf { it.session.state.value !is VoiceCallState.Ended }

    @Volatile private var currentRealtime: CallRealtimeSession? = null
    private var callScope: CoroutineScope? = null

    /** After migration both entry points resolve the active model through this one controller. */
    private val realtime = VoiceModelEnvironment.get(deps.context).realtime
    private val cascade = CascadeEngine(deps.context)

    /** Standard calls (listen → think → speak) need no realtime model; their gate is the cascade's readiness. */
    private fun standard(): Boolean = realtime.migrated && cascade.engine(CallUse.InApp) == CallEngine.Standard

    /** The active realtime profile; legacy reads the profile store, migrated reads the catalog. */
    private fun activeProfile(): CallVoiceProfile? {
        if (!realtime.migrated) return deps.profile()
        val ref = realtime.current() ?: return null
        return runCatching { realtime.profile(ref) }.getOrNull()
    }

    private fun activeCredentials(profile: CallVoiceProfile): VolcRealtimeCredentials? =
        if (realtime.migrated) runCatching { realtime.credentials() }.getOrNull()
        else deps.credentials(profile.id)

    /** 拆掉当前通话的协程域(换新一通、收起终态通话、宿主离开时);会话自身已是终态或会被调用方先落终态。 */
    private fun cancelCallScope() {
        callScope?.cancel()
        callScope = null
        currentRealtime = null
    }

    /** 入口(听筒按钮/胶囊菜单/直开 extra):活的通话只重新亮出,终态的换新一通。 */
    fun start() {
        val current = stage
        if (current is VoiceCallStage.InCall) {
            if (current.call.session.state.value !is VoiceCallState.Ended) {
                showPage()
                return
            }
            // 终态的通话即将被新一通或门禁替换:先幂等释放它的音频路由
            runCatching { current.call.audioRoute.end() }
        }
        if (standard()) {
            if (cascade.blocker(CallUse.InApp) != null) {
                stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedListenSpeak)
                return
            }
            when {
                micGranted() -> openCall()
                micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
                else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
            }
            return
        }
        val profile = activeProfile()
        if (profile == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        // 协议不支持应用内通话时不静默失败,门禁页说明并引到配置
        if (!profile.protocol.supportsInAppCall) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        if (!profile.credentialsConfigured || activeCredentials(profile) == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        when {
            micGranted() -> openCall()
            micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
            else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
        }
    }

    /** 系统权限框的结果:给了直接开;没给且不再询问,换「去设置」。 */
    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            openCall()
        } else {
            markMicDenied()
            stage = VoiceCallStage.Gate(
                if (micPermanentlyDenied()) VoiceCallGateStage.PermissionDenied else VoiceCallGateStage.NeedPermission,
            )
        }
    }

    /** 回到前台时重查:在设置里开了权限就直接开。 */
    fun onResume() {
        val current = stage
        if (current is VoiceCallStage.Gate && (current.stage == VoiceCallGateStage.NeedPermission || current.stage == VoiceCallGateStage.PermissionDenied) && micGranted()) openCall()
    }

    /** 收起:通话页退出页面栈。通话还活着就接着通(前台服务保活);失败不重试的落 Ended 收场;已结束的直接拆掉。 */
    fun collapse() {
        when (val current = stage) {
            is VoiceCallStage.Gate -> stage = null
            is VoiceCallStage.InCall -> {
                hidePage()
                when (current.call.session.state.value) {
                    is VoiceCallState.Ended -> {
                        // 终态通话被丢弃:释放音频路由(状态监听里可能已释放,end 幂等)
                        runCatching { current.call.audioRoute.end() }
                        stage = null
                        cancelCallScope()
                    }
                    is VoiceCallState.Failed -> {
                        // 失败不重试直接收起:落终态收场后把页面一并拆掉(只 end 不收页,用户得再点一次)
                        current.call.session.end(EndReason.Hangup)
                        runCatching { current.call.audioRoute.end() }
                        stage = null
                        cancelCallScope()
                    }
                    else -> Unit
                }
            }
            null -> Unit
        }
    }

    /**
     * 点了通话页上的任务卡:通话接着通,在通话页上面打开那件任务的「运行过程」,从那里返回就回到通话页;
     * 还没开跑(排队中)、找不到运行的,退回打开那件任务的会话。
     */
    fun openTask(taskId: String, phase: DeskTaskPhase) {
        val run = VoiceCallTaskLink.runFor(phase, deps.liveRun(taskId)) { deps.turns(taskId) }
        if (run == null) deps.openConversation(taskId) else deps.openRun(run)
    }

    /**
     * 宿主要离开了:没终的通话挂断并释放音频路由,转写在 close 里 NonCancellable 写完。
     * 宿主销毁时 [VoiceCallHost] 里监听会话状态的 LaunchedEffect 已被取消,收不到 Ended,
     * 音频路由只能在这里释放,否则热插拔回调与通信设备覆盖会一直留到进程结束。
     */
    fun teardown() {
        val current = stage as? VoiceCallStage.InCall ?: return
        // 每一步独立兜底:session.end 抛异常也不跳过路由释放与作用域/转写收尾
        runCatching {
            if (current.call.session.state.value !is VoiceCallState.Ended) current.call.session.end(EndReason.Hangup)
        }
        runCatching { current.call.audioRoute.end() }
        stage = null
        cancelCallScope()
        // 页面销毁后状态收集也随之没了:写回在这里兜底。先等会话收尾(最后一段转写先落进聚合),
        // close 幂等且 NonCancellable,已写过不重复、域被取消也写完。
        val session = current.call.session
        val transcript = current.call.transcript
        // 必须挂在比页面长寿的作用域上:teardown 只在组合销毁时触发,此时 deps.scope 正被取消,
        // 在那里 launch 的函数体根本轮不到执行、join 也会因父作用域取消而抛掉 close
        deps.appScope.launch {
            session.awaitFinished()
            transcript.close()
        }
    }

    private fun openCall() {
        // 旧的一通要被新一通替换:先幂等释放它的音频路由(正常终态时状态监听已经释放过)
        (stage as? VoiceCallStage.InCall)?.let { runCatching { it.call.audioRoute.end() } }
        cancelCallScope()
        val standard = standard()
        val profile = if (standard) null else activeProfile()
        if (!standard && (profile == null || !profile.protocol.supportsInAppCall)) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        // 通话接着发起它的会话(停在任务会话里时接回它的前台会话);没有会话时占一条,任务和转写都挂在它下面。
        val conversation = VoiceCallConversation.pick(deps.conversationId(), deps.deskParent, deps.newConversation)
        // 边说边存:说完一轮就写进会话(挂在应用级作用域上,通话页没了也写完)
        val transcript = VoiceCallTranscript(
            conversationId = { conversation },
            appendTurn = deps.appendTurn,
            writeScope = deps.appScope,
            recordCall = deps.recordCall,
        )
        val desk = deps.desks.desk(conversation)
        // 通话页每次从空白开始,只放这一通的;整条对话在聊天页
        val feed = VoiceCallFeed()
        val echoWindow = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(echoWindow)
        val executor = deps.desks.executor(conversation, gate)
        val bridge = VoiceDeskBridge(desk, executor, { currentRealtime }, ::deskReportSpeech, onSpoken = echoWindow::append)
        // 会话的回调要回头告诉会话(打字结果已显示):先声明,下面建好
        lateinit var session: VoiceCallSession
        val idleMinutes = VoiceModelEnvironment.get(deps.context).catalog.state.value.selections.idleMinutes
        val callScope = CoroutineScope(SupervisorJob(deps.scope.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.Default)
        this.callScope = callScope
        val deskToolJobs = ConcurrentHashMap<String, Job>()
        session = VoiceCallSession(
            scope = callScope,
            audio = AndroidVoiceCallAudio(deps.context),
            foregroundResumed = deps.foregroundResumed,
            connect = connect@{
                if (standard) {
                    return@connect try {
                        cascade.open(
                            CallUse.InApp,
                            DeskPrompt.user(spoken = true, persona = deps.persona(), toolIndex = DeskToolIndex.text),
                            DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
                            language = null,
                            prior = deps.turns(conversation),
                            background = deps.desks.background(conversation),
                            meter = deps.meter(conversation),
                        ).also { currentRealtime = it }
                    } catch (e: VoiceModelError) {
                        val kind = when (e.category) {
                            VoiceErrorCategory.UNSUPPORTED -> VolcRealtimeException.Kind.MODEL_UNAVAILABLE
                            VoiceErrorCategory.AUTH_FAILED -> VolcRealtimeException.Kind.AUTH
                            VoiceErrorCategory.RATE_LIMITED -> VolcRealtimeException.Kind.RATE_LIMITED
                            VoiceErrorCategory.TIMEOUT -> VolcRealtimeException.Kind.TIMEOUT
                            VoiceErrorCategory.NETWORK -> VolcRealtimeException.Kind.NETWORK
                            VoiceErrorCategory.MISSING_CREDENTIALS,
                            VoiceErrorCategory.INCOMPLETE_CONFIG -> VolcRealtimeException.Kind.AUTH
                            VoiceErrorCategory.PROTOCOL_ERROR,
                            VoiceErrorCategory.SYSTEM_UNAVAILABLE,
                            VoiceErrorCategory.CANCELLED -> VolcRealtimeException.Kind.PROTOCOL
                        }
                        throw VolcRealtimeException(kind)
                    }
                }
                val profile = profile!!
                val credentials = activeCredentials(profile)
                    ?: throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH)
                // 实时模型没有每轮的背景附注:开场时把任务板和相关记忆放进说明(记忆按这条会话最近一句用户原话检索一次),
                // 之后的变化由前台汇报念给它听。
                val board = deps.desks.background(conversation).opening(deps.turns(conversation)).orEmpty().take(MAX_OPENING_BOARD_CHARS)
                if (profile.protocol == CallVoiceProtocol.GEMINI_LIVE) {
                    // Gemini Live 走 BidiGenerateContent 自己的通道,Volc 客户端带不动;
                    // 前台工具在 setup 帧里声明,functionCall/toolResponse 由会话自己处理。
                    val prompt = listOf(
                        DeskPrompt.user(spoken = true, persona = deps.persona(), toolIndex = DeskToolIndex.text),
                        board,
                    ).filter { it.isNotBlank() }.joinToString("\n\n")
                    GeminiLiveRealtimeClient().connect(profile, credentials, prompt).also { currentRealtime = it }
                } else {
                    VolcRealtimeClient(endpoint = profile.endpoint).connect(
                        credentials,
                        VolcRealtimeConfig(
                            systemPrompt = board,
                            speaker = profile.speaker,
                            model = profile.model,
                            agentTools = true,
                            protocol = profile.protocol,
                            deskPersona = deps.persona(),
                        ),
                    ).also { currentRealtime = it }
                }
            },
            greeting = tr(R.string.voicecall_greeting),
            echoWindow = echoWindow,
            // 多久没新内容就挂:「通话方式」里设的分钟数,0 是不自动挂
            idleMs = idleMinutes.takeIf { it > 0 }?.let { it * 60_000L },
            idleCue = VOICECALL_IDLE_CUE,
            idleLine = tr(R.string.voicecall_idle_line),
            requestGate = gate,
            onDeskCall = { callId, name, args ->
                val job = callScope.launch(start = CoroutineStart.LAZY) {
                    val result = bridge.onFunctionCall(callId, name, args)
                    startedTask(result)?.let(transcript::onTask)
                }
                deskToolJobs[callId] = job
                job.invokeOnCompletion { deskToolJobs.remove(callId, job) }
                job.start()
            },
            onDeskCallCancellation = { callIds ->
                callIds.forEach { deskToolJobs[it]?.cancel() }
            },
            onTypedText = { text ->
                callScope.launch {
                    // 实时会话不收文字:打的字原样派成一件任务,结果在本地说一句
                    val result = bridge.dispatchTyped(text)
                    startedTask(result)?.let(transcript::onTask)
                    typedDeskResult(result).let {
                        transcript.onAssistant(it)
                        feed.onAssistant(it)
                    }
                    session.onLocalReply()
                }
            },
            onUserTranscript = { text, isFinal ->
                feed.onUser(text, isFinal)
                if (isFinal) transcript.onUser(text)
            },
            onAssistantTranscript = { text, isFinal ->
                feed.onAssistant(text)
                if (isFinal) transcript.onAssistant(text)
            },
            onAssistantDraft = feed::onAssistantDraft,
        )
        // 已有活动会话时服务拒第二通:立即销毁新会话,不让它占音频
        val attached = runCatching { deps.attachService(session) }.getOrElse {
            session.end(EndReason.Hangup)
            return
        }
        if (!attached) {
            session.end(EndReason.Hangup)
            return
        }
        // 通话活着才接着前台;结束了(页面藏着也一样)就松开,聊天页接回去,之后的汇报不再落到兜底
        callScope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.attachWhileLive(session.state)
            // 这时已换成下一通的话不动它的会话
            if (this@VoiceCallController.callScope === callScope) currentRealtime = null
        }
        // 前台的任务板进对话流:每件任务一张卡,进展加步骤;任务有了进展也算通话里的新内容,静默挂断重新计时
        callScope.launch {
            desk.active.collect {
                feed.onTasks(it)
                session.onActivity()
            }
        }
        val busy = desk.active
            .map { views -> views.any { it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.Queued } }
            .stateIn(callScope, SharingStarted.Eagerly, false)
        stage = VoiceCallStage.InCall(
            VoiceCallHolder(session, busy, VoiceCallAudioRoute(deps.context), transcript, feed, deps.screens, deps.frames, conversation),
        )
        showPage()
    }

    /** 派单结果里开始或排上队的任务编号;别的结果为 null。 */
    private fun startedTask(result: kotlinx.serialization.json.JsonObject): String? {
        val status = (result["status"] as? JsonPrimitive)?.content
        if (status != "started" && status != "queued") return null
        return (result["task_id"] as? JsonPrimitive)?.content
    }

    private companion object {
        /** 实时会话开场说明里任务板和记忆最多放这么多字(说明总长有上限)。 */
        const val MAX_OPENING_BOARD_CHARS = 4_000
    }
}

/** 通话页的生产依赖;都是函数,宿主(ChatScreen 所在层)按 App 容器填。 */
class VoiceCallDeps(
    val context: android.content.Context,
    val scope: CoroutineScope,
    /** 应用级作用域(比页面长寿):页面销毁后仍要跑完的收尾用它。 */
    val appScope: CoroutineScope,
    val profile: () -> CallVoiceProfile,
    val credentials: (String) -> VolcRealtimeCredentials?,
    val foregroundResumed: StateFlow<Boolean>,
    /** 各会话的前台:通话接着发起会话的那一个。 */
    val desks: DeskRegistry,
    val conversationId: () -> String?,
    /** 没有发起会话时(聊天页是空白新对话、从胶囊直开)占一条会话,聊天页也停到这条上;返回它的编号。 */
    val newConversation: () -> String,
    /** 前台派出的任务会话属于哪条前台会话;不是任务会话为 null。 */
    val deskParent: (String) -> String? = { null },
    /** 一条会话已有的轮次,标准模式开场时给思考模型接上前文。 */
    val turns: (String) -> List<ChatTurn>,
    val appendTurn: suspend (String, ChatTurn) -> Unit,
    /** 给会话记一条通话记录(接通时一条,挂断时补上结束)。 */
    val recordCall: suspend (String, com.wangzan101.mika.chat.ConversationCall) -> Unit = { _, _ -> },
    val attachService: (VoiceCallSession) -> Boolean,
    /** 前台此刻用的人格(称呼和人格层),每次接通时取一次。 */
    val persona: () -> DeskPersona = { DeskPersona() },
    /** 打开一条会话(点任务卡、那件任务还没有运行可看时进它的会话)。 */
    val openConversation: (String) -> Unit = {},
    /** 在通话页上面打开一次运行的「运行过程」;从那页返回就回到通话页。 */
    val openRun: (runId: String) -> Unit = {},
    /** 一条会话的通话记录([com.wangzan101.mika.chat.ConversationCall]),写过就更新。 */
    val calls: (String) -> kotlinx.coroutines.flow.Flow<List<com.wangzan101.mika.chat.ConversationCall>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    /** 到聊天页里那条会话、那一通开头的地方(通话记录里点一条)。 */
    val openCallRecord: (conversationId: String, callId: String) -> Unit = { _, _ -> },
    /** 这件任务(会话编号)此刻在跑的那次运行;没在跑为 null。 */
    val liveRun: (String) -> String? = { null },
    /** 此刻有虚拟屏或网页的任务会话。 */
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** 这件任务(会话编号)那块屏的实时画面;没有在跑的为 null。 */
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    /** 对话用量计量器;标准模式通话记入这条对话。 */
    val meter: (String) -> com.wangzan101.mika.core.model.usage.ConversationMeter? = { null },
)

/** 通话的控制器:宿主([VoiceCallHost])和通话页([VoiceCallScreen])共用这一个,放在导航外面。 */
@Composable
fun rememberVoiceCallController(deps: VoiceCallDeps): VoiceCallController {
    val context = LocalContext.current
    return remember(deps) {
        VoiceCallController(
            deps,
            micGranted = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            },
            micPermanentlyDenied = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
                    MicDenial.Call.blocked(context)
            },
            markMicDenied = { MicDenial.Call.record(context, denied = true) },
        )
    }
}

/**
 * 通话的宿主(放在导航外面,一直在):跟着 [openSignal] 的变化开(或回到)通话;门禁的三个按钮、权限回执、
 * 回前台重查都接好。通话页本身是页面栈里的一页([VoiceCallScreen]),[showPage]/[hidePage] 接导航。
 * 宿主不感知前台服务在不在——保活是服务的事,这里只看会话状态。
 */
@Composable
fun VoiceCallHost(
    controller: VoiceCallController,
    openSignal: Int,
    onGoConfigure: (VoiceCallGateStage) -> Unit,
    showPage: () -> Unit,
    hidePage: () -> Unit,
) {
    val context = LocalContext.current
    SideEffect {
        controller.showPage = showPage
        controller.hidePage = hidePage
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.onPermissionResult(granted)
    }
    LaunchedEffect(openSignal) { if (openSignal > 0) controller.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onResume() }
    DisposableEffect(controller) { onDispose { controller.teardown() } }

    // 通话的状态推进:接通接管免提路由并记下这一通,终态恢复路由并写回转写和通话记录(NonCancellable 在 close 内)
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    LaunchedEffect(call) {
        if (call == null) return@LaunchedEffect
        call.session.state.collect { state ->
            when (state) {
                is VoiceCallState.Active -> {
                    call.audioRoute.begin()
                    call.transcript.onConnected(state.startedAt)
                }
                is VoiceCallState.Failed -> call.audioRoute.end()
                is VoiceCallState.Ended -> {
                    call.audioRoute.end()
                    call.transcript.close(state.reason.wire)
                }
                else -> Unit
            }
        }
    }

    val gate = controller.stage as? VoiceCallStage.Gate ?: return
    VoiceCallGate(
        gate.stage,
        onRequestPermission = { permission.launch(Manifest.permission.RECORD_AUDIO) },
        onOpenSettings = {
            context.startActivity(appDetailsIntent(context))
        },
        onGoConfigure = {
            controller.collapse()
            onGoConfigure(gate.stage)
        },
        onCollapse = controller::collapse,
    )
}

/**
 * 页面栈里的通话页:只放这一通。返回键、左上收起都是退一页(通话接着通,其他页顶上有「通话中」那条);
 * 点任务卡在上面开「运行过程」,返回回到这里。没有通话可放(进程重建、通话已拆掉)时直接退出这一页,[onGone] 接导航。
 */
@Composable
fun VoiceCallScreen(controller: VoiceCallController, onGone: () -> Unit) {
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    if (call == null) {
        LaunchedEffect(Unit) { onGone() }
        return
    }
    BackHandler { controller.collapse() }
    val deps = controller.deps
    val calls by remember(call) { deps.calls(call.conversationId) }.collectAsState(emptyList())
    VoiceCallPage(
        call,
        onCollapse = controller::collapse,
        onOpenTask = { controller.openTask(it.taskId, it.phase) },
        calls = calls,
        onOpenRecord = { deps.openCallRecord(call.conversationId, it) },
    )
}
