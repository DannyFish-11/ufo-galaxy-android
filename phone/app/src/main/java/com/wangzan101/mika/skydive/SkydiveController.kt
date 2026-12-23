package com.wangzan101.mika.skydive

import android.content.Context
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.skydive.SkydiveStage
import com.wangzan101.mika.cap.phone.skydive.SkydiveWebRtc
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveEnd
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLive
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveProtocol
import com.wangzan101.mika.core.cap.phone.skydive.signInForSkydive
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.SkydiveAccountStore
import com.wangzan101.mika.settings.ui.models.AndroidSignInBrowser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 实时操控页背后的东西:登录、开虚拟屏([SkydiveStage])、连 Skydive([SkydiveLive])、停下 / 你接管 / 交还。
 * 进程里一份:用户去浏览器登录时页面不在前台,登录照样跑完;离开页面([leave])时屏和连接一起放掉。
 */
internal object SkydiveController {
    private const val TAG = "SkydiveController"

    enum class Phase { SignIn, SigningIn, NoPlan, NoPhone, Unsupported, Connecting, Live, Paused, Ended }

    /** 为什么暂停:用户按的、一会儿没动静、Mika 退到后台(回来时自动续上)。 */
    enum class PauseReason { Manual, Idle, Background }

    /** 连着却这么久没动静(你没说话、没打字、没碰屏,它也没干活)就自动暂停:连着就在耗额度。 */
    const val IDLE_PAUSE_MS = 120_000L
    /** 麦克风音量超过这个算你在说话。 */
    private const val SPEAKING_LEVEL = 0.12f
    /** 放出来的声音超过这个算 Skydive 在说话。 */
    const val SKYDIVE_TALKING = 0.04f
    val speakLevel get() = SkydiveWebRtc.speakLevel

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _phase = MutableStateFlow(Phase.SignIn)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    /** 结束 / 登录失败时的一句原因。 */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()
    private val _live = MutableStateFlow<SkydiveLive?>(null)
    val live: StateFlow<SkydiveLive?> = _live.asStateFlow()
    private val _stage = MutableStateFlow<SkydiveStage?>(null)
    val stage: StateFlow<SkydiveStage?> = _stage.asStateFlow()
    val fast = MutableStateFlow(false)
    val voice = MutableStateFlow(true)
    val mic = MutableStateFlow(false)
    private var connecting: Job? = null
    private var signingIn: Job? = null
    private val _pauseReason = MutableStateFlow<PauseReason?>(null)
    val pauseReason: StateFlow<PauseReason?> = _pauseReason.asStateFlow()
    @Volatile private var lastActivity = 0L

    /** 有动静了(说话、打字、碰屏、它在干活):自动暂停从现在重新算。 */
    private fun touch() { lastActivity = System.currentTimeMillis() }

    private fun hasMicPermission(context: Context): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun resetMic() {
        mic.value = false
        SkydiveWebRtc.setMicOn(false)
    }

    /**
     * 暂停:断开 Skydive(画面不推、声音不传、不耗额度),虚拟屏和上面的 App 都留着,续上时还是原来的画面。
     */
    fun pause(reason: PauseReason) {
        if (_phase.value != Phase.Live && _phase.value != Phase.Connecting) return
        _pauseReason.value = reason
        _phase.value = Phase.Paused
        // 先停掉等连接结束的那段,再断开:不然它一看到连接结束就把页面换成「断开了」
        val job = connecting
        connecting = null
        job?.cancel()
        _live.value?.close()
        _live.value = null
        resetMic()
        _stage.value?.context?.let { SkydiveWebRtc.routeToSpeaker(it, false) }
    }

    /** 续上:重新连 Skydive,虚拟屏还是原来那块。 */
    fun resume(context: Context) {
        if (_phase.value != Phase.Paused) return
        _pauseReason.value = null
        connect(context)
    }

    /** Mika 退到后台:连着就暂停,回来自动续上。 */
    fun backgrounded() { if (_phase.value == Phase.Live || _phase.value == Phase.Connecting) pause(PauseReason.Background) }

    fun foregrounded(context: Context) { if (_phase.value == Phase.Paused && _pauseReason.value == PauseReason.Background) resume(context) }

    fun account(context: Context) = SkydiveAccountStore.get(context).account

    /** 进页面:没登录先登录;手机操作从没设置过([phoneReady] 为假)直接说没设置好;否则开屏、连上。 */
    fun enter(context: Context, phoneReady: Boolean = true) {
        val app = context.applicationContext
        if (signingIn?.isActive == true) return
        if (SkydiveAccountStore.get(app).account.value == null) { _phase.value = Phase.SignIn; return }
        if (_live.value?.state?.value.let { it != null && it !is SkydiveLive.State.Ended }) return
        if (!phoneReady && _stage.value == null) { _phase.value = Phase.NoPhone; return }
        connect(app)
    }

    fun signIn(context: Context) {
        val app = context.applicationContext
        if (signingIn?.isActive == true) return
        val store = SkydiveAccountStore.get(app)
        val browser = AndroidSignInBrowser(app)
        _problem.value = null
        _phase.value = Phase.SigningIn
        signingIn = scope.launch {
            val ok = try {
                val account = withContext(Dispatchers.IO) {
                    signInForSkydive(store.auth, browser::open, { e -> browser.page(e?.let { tr(R.string.skydive_signin_failed) }) })
                }
                store.save(account)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MikaLog.w(TAG, "sign-in failed: ${e.javaClass.simpleName}: ${e.message?.take(80)}")
                _problem.value = tr(R.string.skydive_signin_failed)
                false
            }
            browser.returnToApp()
            if (ok) connect(app) else _phase.value = Phase.SignIn
        }
    }

    /** 登录页上的「取消」:不等浏览器那边了,本机回调随协程一起关掉。 */
    fun cancelSignIn() {
        signingIn?.cancel()
        signingIn = null
        _problem.value = null
        _phase.value = Phase.SignIn
    }

    fun signOut(context: Context) {
        closeSession()
        SkydiveAccountStore.get(context).save(null)
        _phase.value = Phase.SignIn
    }

    /** 开屏(还没有时)并连 Skydive;连不上按原因换到对应的页。 */
    fun connect(context: Context) {
        val app = context.applicationContext
        connecting?.cancel()
        _live.value?.close()
        _live.value = null
        resetMic()
        _problem.value = null
        _phase.value = Phase.Connecting
        connecting = scope.launch {
            if (!withContext(Dispatchers.Default) { SkydiveWebRtc.supported(app) }) { _phase.value = Phase.Unsupported; return@launch }
            val stage = _stage.value ?: SkydiveStage.open(app, SkydiveHomeActivity::class.java.name)?.also { _stage.value = it }
            if (stage == null) { _phase.value = Phase.NoPhone; return@launch }
            val store = SkydiveAccountStore.get(app)
            val port = stage.port(
                ProviderStore.shortHttp,
                { fresh -> store.tokens.get(fresh) },
                mic = skydiveMicForConnect(hasMicPermission(app)),
            )
            val live = SkydiveLive(port, stage.screen, scope, model = { if (fast.value) SkydiveProtocol.FAST_MODEL else SkydiveProtocol.DEFAULT_MODEL })
            _live.value = live
            val ok = withContext(Dispatchers.IO) { live.start() }
            if (ok) {
                SkydiveWebRtc.setSpeakerOn(voice.value)
                SkydiveWebRtc.routeToSpeaker(app, true)
                // 语音是主角:允许过麦克风就一进来就在听;没权限就保持关闭、不启底层录音
                val micOn = skydiveMicForConnect(hasMicPermission(app))
                mic.value = micOn
                SkydiveWebRtc.setMicOn(micOn)
                _phase.value = Phase.Live
                touch()
                // 自动暂停:说话、它在干活都算有动静;等着你说的时候一阵没动静就断开
                launch { SkydiveWebRtc.micLevel.collect { if (it > SPEAKING_LEVEL) touch() } }
                // 它在说话也算有动静;第一次听到它出声记一笔(看它这个模式到底说不说话)
                launch {
                    var heard = false
                    SkydiveWebRtc.speakLevel.collect {
                        if (it > SKYDIVE_TALKING) {
                            touch()
                            if (!heard) { heard = true; android.util.Log.i(TAG, "heard skydive voice level=$it") }
                        }
                    }
                }
                launch { live.state.collect { if (it !is SkydiveLive.State.Idle) touch() } }
                launch {
                    while (true) {
                        kotlinx.coroutines.delay(5_000)
                        if (live.state.value is SkydiveLive.State.Idle && System.currentTimeMillis() - lastActivity > IDLE_PAUSE_MS) {
                            pause(PauseReason.Idle)
                            return@launch
                        }
                    }
                }
                // 连接中途断了、服务端关了:页面换成「断开了」,给重新连接
                ended(live.state.first { it is SkydiveLive.State.Ended } as SkydiveLive.State.Ended, store)
            } else {
                resetMic()
                ended(live.state.value as? SkydiveLive.State.Ended, store)
            }
        }
    }

    private fun ended(s: SkydiveLive.State.Ended?, store: SkydiveAccountStore) {
        // 暂停是我们自己断开的,不算出错
        if (_phase.value == Phase.Paused) return
        resetMic()
        MikaLog.w(TAG, "skydive ended: ${s?.end} ${s?.detail?.take(120)}")
        _phase.value = when (s?.end) {
            SkydiveEnd.NotEligible -> Phase.NoPlan
            SkydiveEnd.SignInNeeded -> { store.save(null); Phase.SignIn }
            else -> { _problem.value = s?.detail ?: s?.end?.name; Phase.Ended }
        }
    }

    /** 用户最近说(打)的一句,舞台下沿的字幕大字写它。 */
    private val _lastSaid = MutableStateFlow("")
    val lastSaid: StateFlow<String> = _lastSaid.asStateFlow()
    val micLevel get() = SkydiveWebRtc.micLevel

    /** 手机上装着的 App(包名 → 名字),找「话里点了哪个 App」用;第一次用时读一遍。 */
    @Volatile private var labels: List<Pair<String, String>>? = null

    /**
     * 说一句。话里提到了手机上装着的 App 时,把它的准确名字附上;开不开、开哪个由 Skydive 按意思决定,
     * 它用 Cmd+空格 搜名字、回车就能打开。
     */
    fun say(text: String) {
        touch()
        _lastSaid.value = text
        val live = _live.value ?: return
        val context = _stage.value?.context
        if (context == null) { live.say(text); return }
        scope.launch {
            val said = withContext(Dispatchers.IO) {
                withAppHint(text, mentionedApps(text, labels ?: appLabels(context).also { labels = it }))
            }
            live.say(said)
        }
    }

    private fun appLabels(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val en = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) }
        // 中文名、英文名各一条:话里说「微信」「WeChat」都认得出
        return pm.queryIntentActivities(intent, 0).filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .flatMap { ri ->
                val label = ri.loadLabel(pm).toString()
                listOfNotNull(ri.activityInfo.packageName to label,
                    com.wangzan101.mika.skydive.ui.englishLabel(pm, ri, en, label)?.let { ri.activityInfo.packageName to it })
            }
    }
    fun stop() { _live.value?.stop() }

    /** 用户碰了屏:Skydive 暂停,点或划照样落到屏上。 */
    fun userTap(nx: Float, ny: Float) {
        touch()
        val stage = _stage.value ?: return
        _live.value?.takeIf { it.state.value is SkydiveLive.State.Working }?.pause()
        scope.launch { stage.userTap(nx, ny) }
    }

    fun userStroke(points: List<Triple<Float, Float, Long>>) {
        touch()
        val stage = _stage.value ?: return
        _live.value?.takeIf { it.state.value is SkydiveLive.State.Working }?.pause()
        scope.launch { stage.userStroke(points) }
    }

    fun giveBack() { _lastSaid.value = ""; _live.value?.resume(tr(R.string.skydive_resume_note)) }

    /** 刚点了喇叭:true = 打开了,false = 静音了;两秒后清掉(屏下那行短暂写一句)。 */
    private val _soundNote = MutableStateFlow<Boolean?>(null)
    val soundNote: StateFlow<Boolean?> = _soundNote.asStateFlow()
    private var soundNoteJob: Job? = null

    fun setVoice(on: Boolean, note: Boolean = false) {
        voice.value = on
        SkydiveWebRtc.setSpeakerOn(on)
        if (note) {
            _soundNote.value = on
            soundNoteJob?.cancel()
            soundNoteJob = scope.launch { kotlinx.coroutines.delay(2000); _soundNote.value = null }
        }
    }
    fun setMic(context: Context, on: Boolean) {
        val next = skydiveMicAfterToggle(on, _phase.value, hasMicPermission(context)) ?: return
        if (next) touch()
        mic.value = next
        SkydiveWebRtc.setMicOn(next)
    }

    fun setFast(context: Context, on: Boolean) {
        if (fast.value == on) return
        fast.value = on
        if (_phase.value == Phase.Live) connect(context)
    }

    /** 离开页面:断开、放掉屏。登录还在跑时留着(用户在浏览器里)。 */
    fun leave() {
        closeSession()
        if (signingIn?.isActive != true) _phase.value = Phase.SignIn
    }

    private fun closeSession() {
        _pauseReason.value = null
        _stage.value?.context?.let { SkydiveWebRtc.routeToSpeaker(it, false) }
        connecting?.cancel()
        _live.value?.close()
        _live.value = null
        _stage.value?.close()
        _stage.value = null
        resetMic()
        _lastSaid.value = ""
    }
}

/** 实时操控建连时是否允许开启底层录音采集:只有已授予 RECORD_AUDIO 权限才开。 */
internal fun skydiveMicForConnect(recordAudioGranted: Boolean): Boolean = recordAudioGranted

/**
 * 实时操控切换麦克风后的目标状态(返回 null 表示忽略此次切换):
 * 关麦随时生效;开麦要求当前处于 [SkydiveController.Phase.Live] 且已授予 RECORD_AUDIO 权限。
 */
internal fun skydiveMicAfterToggle(
    requested: Boolean,
    phase: SkydiveController.Phase,
    recordAudioGranted: Boolean,
): Boolean? = when {
    !requested -> false
    phase == SkydiveController.Phase.Live && recordAudioGranted -> true
    else -> null
}
