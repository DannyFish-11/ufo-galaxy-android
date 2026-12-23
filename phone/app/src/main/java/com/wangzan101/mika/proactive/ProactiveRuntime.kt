package com.wangzan101.mika.proactive

import com.wangzan101.mika.diag.MikaLog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.util.Log
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.usage.ProactiveBudget
import com.wangzan101.mika.core.proactive.CatchUp
import com.wangzan101.mika.device.MainScreen
import com.wangzan101.mika.core.proactive.GrantResult
import com.wangzan101.mika.core.proactive.ListenerGrant
import com.wangzan101.mika.core.proactive.LiveUpdates
import com.wangzan101.mika.core.proactive.NoticeDedup
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.NoticeHints
import com.wangzan101.mika.core.proactive.NoticeInbox
import com.wangzan101.mika.core.proactive.NoticeRecord
import com.wangzan101.mika.core.proactive.NoticeShapes
import com.wangzan101.mika.core.proactive.NoticeView
import com.wangzan101.mika.core.proactive.NoticeSource
import com.wangzan101.mika.core.proactive.NoticeTalk
import com.wangzan101.mika.core.proactive.TriageConsent
import com.wangzan101.mika.core.proactive.TriageTarget
import com.wangzan101.mika.core.device.shell.ShellCommandRunner
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.backup.PlainData
import com.wangzan101.mika.settings.KeystoreKeyCipher
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 主动能力(入口在设置首页,默认关着):读用户选定的 App 的通知,筛选、去重后放进内存里的收件箱。
 * 用户确认过把通知文字发给哪个服务商、哪个模型(轻量,没有用主模型)之后:[TriageRunner] 按 App 分批判成忽略、记下或
 * 值得提醒,结果只在内存里;[LearnRunner] 从中归纳话题、联系人和各级消息归纳,加密存在本机。没确认过、或实际要用的
 * 服务商和模型与确认过的不一样时,什么都不发。
 *
 * 熄屏或锁屏时不读:看到锁着就记下时间并请系统解绑监听;解锁后请系统重绑,连上时把锁屏之后发出、还在通知栏里的补上。
 * 请了重绑却没连上(系统自己没绑上监听,那个请求对它无效)时,让系统重新登记一次,见 [ListenerReconnect]。
 * 锁屏状态由 [ProactiveLockWatch] 看:广播只当「该重新看一眼」,状态每次从系统读;熄屏时不定时做任何事,不让手机为这个功能醒。
 * 所有处理都在一条串行的协程上做,系统回调只是把事情丢过去。
 */
class ProactiveRuntime(
    context: Context,
    private val flags: FeatureFlags,
    val allowed: NoticeAllowStore,
    /** 「应用访问」此刻的样子(见 [AppGate])。 */
    private val access: () -> AppGate,
    /** 「应用访问」变了就发一次(收集时先给现在的):禁用之后,已经收下的一并去掉。 */
    private val accessChanges: Flow<AppGate>,
    /** 「由 Mika 助手授权」用的 shell 命令通道;只在用户点了按钮时才取,功能关着时不碰手机能力。 */
    private val shellRunner: () -> ShellCommandRunner,
    /** 判定要用的模型、用量和「有任务在跑」;判定关着时不碰。 */
    private val triageHooks: TriageHooks,
    /**
     * 别处(小应用的通知数据来源)此刻要监听连着:为真时这里不请系统解绑(功能关着、锁屏时本来会解绑),
     * 只照旧不读——关着时不收,锁着时略过、解锁后补收。见 [com.wangzan101.mika.miniapp.NoticeFeedListener]。
     */
    private val keepBound: () -> Boolean = { false },
) {
    private val app = context.applicationContext
    private val prefs = ProactivePrefs(app.getSharedPreferences(ProactivePrefs.FILE, Context.MODE_PRIVATE))
    // 上次选了「不读」、名单文件却没写成的 App:先照办,再做别的(下面没有哪一步在这之前读名单)
    init { AllowEdits.replay(allowed, prefs) }
    private val mainScreen = MainScreen(app)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val component = ComponentName(app, NoticeListenerService::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val lock = ProactiveLockWatch({ ProactiveLockWatch.Reading(mainScreen.on, keyguard.isKeyguardLocked) }, scope)

    val inbox = NoticeInbox()
    private val dedup: NoticeDedup = NoticeDedup.decode(prefs.dedup)
    /** 被 App 反复重发的状态显示(导航播报之类)认出来就不收;只在内存里。 */
    private val live = LiveUpdates()
    private val policy = ProactiveLockPolicy(prefs.lastLockedAtMs)

    private val _enabled = MutableStateFlow(false)
    /** 总开关(在这个版本上能用、并且开着)。判定和归纳都只看它。 */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** 开着就发给模型页里选好的那一家那个模型(有轻量模型用轻量模型),不另外问;关着什么都不发。 */
    private fun consentNow(): TriageConsent? = if (_enabled.value) triageHooks.target()?.let(TriageConsent::of) else null
    /** 主动能力每天的 Token 上限:Mika 内部定,不给用户调。 */
    val triageLimit: StateFlow<Long> = MutableStateFlow(ProactiveBudget.DEFAULT_DAILY_LIMIT).asStateFlow()
    /** 判定和归纳共用:主动能力的后台请求一次只发一个。 */
    private val requests = RequestSlot()
    private val triage = TriageRunner(
        inbox, triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        log = { Log.i(TAG, it) },
        slot = requests,
    )
    val triageState = triage.state

    private val _appsAuto = MutableStateFlow(prefs.appsAuto)
    /** 「读取这些 App」是打开时自动选的、用户还没改过。 */
    val appsAuto: StateFlow<Boolean> = _appsAuto.asStateFlow()
    private val learn = LearnRunner(
        triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        eligible = { pkg -> BlockedApps.learnEligible(pkg, allowed.current(), access().blocked) },
        slot = requests,
        // 敏感类推断不做:健康、财务、宗教、政治、性取向、伴侣关系一概不留
        sensitive = { false },
        store = TopicPoolFile(app.filesDir, PlainData.codec(TopicPoolFile.KEY_ALIAS)),
        // 任务里一直可以问通知:原文加密存在本机,最多两天
        digest = { true },
        journalStore = NoticeJournalFile(app.filesDir, KeystoreKeyCipher(NoticeJournalFile.KEY_ALIAS)),
        digestStore = DigestFile(app.filesDir, PlainData.codec(DigestFile.KEY_ALIAS)),
        appLabel = { com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, it) },
        contactStore = ContactPoolFile(app.filesDir, PlainData.codec(ContactPoolFile.KEY_ALIAS)),
        purges = prefs,
        log = { Log.i(TAG, it) },
    )
    val learnState = learn.state
    val learnContactsView = learn.contactsView

    @Volatile private var service: NoticeListenerService? = null

    /** 通知栏里现有的通知(phone_data_read kind=notifications 用);监听服务没连上时 null。 */
    fun activeNotifications(): Array<StatusBarNotification>? = service?.let { runCatching { it.activeNotifications }.getOrNull() }
    private val connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = connected.asStateFlow()

    init {
        // 主动能力关着时通知数据来源可能已经让监听连上了,运行时是后来(打开主动能力时)才建的:
        // 连着的照实接过来——对已经绑着的监听,重绑请求什么都不做,不会再有连上的回调
        NoticeListenerService.current?.let {
            service = it
            connected.value = true
        }
    }

    /** 在跑(功能开着)时才有的看守:锁屏广播与状态收集。 */
    private var watching: Job? = null
    private var receiver: BroadcastReceiver? = null
    /** 别的显示组醒着时主屏灭了没有 SCREEN_OFF:看主屏自己的状态变化补上。 */
    private var unwatchMain: (() -> Unit)? = null
    /** 请过重绑之后等着看连上没有的那一下(见 [reconnectLater])。 */
    private var reconnecting: Job? = null

    /** 总开关:入口在设置首页,每个版本都看得到、关得掉。 */
    private fun wanted(): Boolean = flags.proactive()

    /** 功能开着时,进程起来时调一次(MikaApp 只在开关开着时调)。 */
    fun start() {
        val on = wanted()
        _enabled.value = on
        if (on) enableComponent()
        if (on) scope.launch { begin() }
    }

    /**
     * 导入备份后关闭 Mika 时调([com.wangzan101.mika.MikaRestart]):停下看守并请系统解绑,开关和白名单都不动。
     */
    fun pause() {
        scope.launch {
            end()
            unbind()
        }
    }

    /**
     * 设置页的总开关:唯一改开关的入口。打开就用模型页里选好的模型(没配模型时先开着收,不发任何东西)。
     * 关掉时读过的都不留:通知原文、内存里没处理完的,和归纳出的话题、联系人、各级归纳一起删。
     */
    fun setEnabled(on: Boolean) {
        flags.setProactive(on)
        prefs.clearOldConsent()
        if (on) preselectApps()
        _enabled.value = on
        scope.launch {
            if (on) {
                // 打开之前已在通知栏里的积压一条都不收
                prefs.enabledAtMs = System.currentTimeMillis()
                enableComponent()
                begin()
            } else {
                // 关掉只请系统解绑,不把组件停用:真机上(Android 16)组件一停用,系统就把通知使用权收回,
                // 再打开得让用户重新授权。解绑后系统不再送通知;进程重启被系统重新绑上时,[onConnected] 里再解绑。
                end()
                unbind()
                inbox.clear()
                triage.clear()
                learn.clear()
                learn.clearAll()
                dedup.clear()
                live.clear()
                prefs.clearDedup()
            }
        }
    }

    /**
     * 系统设置里有没有给 Mika 通知使用权。问通知服务本身,不读 `enabled_notification_listeners` 那个设置项:
     * 真机上使用权被收回后那个设置项里还留着旧值。
     */
    fun authorized(): Boolean = runCatching {
        app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    }.getOrDefault(false)

    private val granting = Mutex()

    /**
     * 用户在主动能力页点「由 Mika 助手授权」并确认后调:经内置助手(或已配对的连接)以 shell 身份给监听开通知使用权。
     * 只由用户操作触发,不在后台自动调;用户离开页面也跑完(授权生效了要重绑)。同一时间只跑一次(后来的排队,轮到时已授权就直接算成功)。
     * 生效后照解锁的路子请系统重绑,不用离开页面。日志里只记结果类别和截短的命令输出,没有通知内容。
     */
    suspend fun grantViaHelper(): GrantResult = execScope.async { granting.withLock { grantLocked() } }.await()

    private suspend fun grantLocked(): GrantResult {
        val command = ListenerGrant.command(component.packageName, component.className)
        val r = ListenerGrant.run(
            command,
            // 命令通道里的调用会阻塞、不响应取消:放到单独的协程里跑,超时只放弃等待,不必等它返回
            exec = { cmd -> execScope.async { shellRunner().exec(cmd) }.await() },
            authorized = ::authorized,
            ensureEnabled = ::enableComponent,
            onGranted = { scope.launch { if (watching != null && !connected.value) run(listOf(ProactiveLockPolicy.Action.Rebind)) } },
        )
        when (r) {
            is GrantResult.Refused -> Log.i(TAG, "helper grant refused: ${r.output}")
            else -> Log.i(TAG, "helper grant: ${r.javaClass.simpleName}")
        }
        return r
    }

    private val execScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---- 判定 ----

    /** 判定实际会用的服务商和模型;没配模型为 null。只在主动能力开着时由本页取。 */
    fun triageTarget(): TriageTarget? = triageHooks.target()

    /**
     * 用户在页面上勾选、取消勾选一个 App:选了的读它的通知,也从它归纳。取消时它已收的事件、存着的原文、
     * 各级归纳里依据过它的句子一并去掉——总开关关着时也照做。改过之后名单不再自动选。
     *
     * 返回名单存下来没有。没存下来(存储满了之类)时:要加进名单的不加,存着的东西都不动;
     * 「不读」照样生效、该删的照删(这是用户要的,不看文件写没写成),并记下来重启后补做。页面据此提示再试一次。
     */
    fun setAppReading(packageName: String, read: Boolean): Boolean {
        prefs.appsEdited = true
        prefs.appsAuto = false
        _appsAuto.value = false
        val saved = AllowEdits.set(allowed, prefs, packageName, read)
        if (!saved && read) return false
        scope.launch { if (!read) learn.forgetApps(setOf(packageName)) else learn.poke() }
        return saved
    }

    /** 打开主动能力时:用户从没改过名单、名单还是空的,进入自动选,先选上默认短信 App(见 [AppAutoPick])。 */
    private fun preselectApps() {
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(app) }.getOrNull()
        val picked = AppAutoPick.onEnable(prefs.appsEdited, allowed.current(), sms) ?: return
        prefs.appsAuto = true
        _appsAuto.value = true
        picked.forEach { allowed.setAllowed(it, true) }
    }

    /** 名单还是自动选的时候:这条通知是消息,就把它的 App 加进名单(见 [AppAutoPick])。 */
    private fun autoPick(sbn: StatusBarNotification, pkg: String) {
        if (!_appsAuto.value || pkg in allowed.current()) return
        if (AppAutoPick.adds(true, pkg, allowed.current(), NoticeMapper.isMessage(sbn))) allowed.setAllowed(pkg, true)
    }

    /**
     * 任务读这两天通知用的来源(notices_read 工具)。主动能力没开:null,工具就不出现。读的时候再按那一刻的开关和选了的 App 过滤一遍(任务跑着的时候用户可能改了设置)。
     */
    fun noticeSource(): NoticeSource? {
        if (!(_enabled.value && FeatureFlags.get(app).proactive())) return null
        return object : NoticeSource {
            override val zone: java.time.ZoneId get() = java.time.ZoneId.systemDefault()
            override fun appLabel(packageName: String) = com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, packageName)
            // 等太久、存着的那份读不出、任务跑着的时候被关掉:null,工具报读不出来(不是「什么都没收到」)
            override suspend fun read(fromMs: Long, toMs: Long): NoticeView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.notices(fromMs, toMs) }.await()
                }
            override suspend fun digests(level: com.wangzan101.mika.core.proactive.DigestLevel): com.wangzan101.mika.core.proactive.DigestsView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.digests(level) }.await()
                }
        }
    }

    fun retryTriage() {
        scope.launch { triage.retryFailed() }
    }

    /** 主动能力今天已用的 Token 和请求数。 */
    fun triageUsage(): Pair<Long, Long> = triageHooks.tokensToday() to triageHooks.callsToday()

    fun usageVersion(): StateFlow<Long> = triageHooks.usageVersion()

    /** 理由用界面的语言写。 */
    private fun triageLanguage(): String {
        val tag = runCatching { AppLanguage.current(app).tag }.getOrNull()
        val locale = tag?.let(java.util.Locale::forLanguageTag) ?: app.resources.configuration.locales[0]
        return classifierLanguage(locale)
    }

    // ---- 服务转来的回调 ----

    internal fun onConnected(s: NoticeListenerService) = scope.launch {
        service = s
        connected.value = true
        if (watching == null) {
            // 功能关着,或没在看守:不读,请系统解绑
            unbind()
            return@launch
        }
        run(policy.connected(readLocked(), System.currentTimeMillis()))
    }

    internal fun onDisconnected(s: NoticeListenerService) = scope.launch {
        if (service === s) {
            service = null
            connected.value = false
        }
    }

    internal fun onPosted(sbn: StatusBarNotification) = scope.launch {
        if (watching == null) return@launch
        if (readLocked()) {
            run(policy.ignoredWhileLocked(sbn.postTime, connected.value))
            return@launch
        }
        ingest(sbn)
    }

    internal fun onSeen(key: String, reason: Int) = scope.launch {
        hintBoard.dismissed(key)
        inbox.remove(key)
        learn.removed(key, reason)
        // 用户处理掉了这一条:同一个键的下一条从头数,不接着算成「同一条在重发」(见 [LiveUpdates.ended])
        live.ended(key)
    }

    // ---- 内部 ----

    private fun begin() {
        if (watching != null) return
        val r = object : BroadcastReceiver() {
            // 广播在主线程上来:丢到串行协程上读,和轮询、[readLocked] 不并发
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch { lock.refresh() }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(r, filter)
        }
        receiver = r
        unwatchMain = mainScreen.watch { scope.launch { lock.refresh() } }
        lock.start()
        var handled = lock.locked.value
        run(policy.start(handled, connected.value))
        watching = scope.launch {
            // 只处理和上次不同的值:开始看守之后、收集起来之前的变化也不会漏掉
            launch { lock.locked.collect { locked ->
                if (locked == handled) return@collect
                handled = locked
                run(if (locked) policy.locked(System.currentTimeMillis(), connected.value) else policy.unlocked(connected.value))
            } }
            // 取消勾选的 App,它已收的记录一并去掉
            launch {
                allowed.state.collect { set ->
                    inbox.removePackages { it in set }
                    // 取消勾选的 App 正在发的那一批判定也取消(和「应用访问」里禁用一样)
                    triage.dropApps { it in set }
                    learn.poke()
                }
            }
            // 在「应用访问」里禁用了的 App,它已收的记录、待判定、待归纳的一并去掉,在发的请求取消
            launch { accessChanges.collect { gate -> BlockedApps.accessChanged(gate, inbox, triage, learn) } }
            // 判定只在看守期间跑;锁屏状态和看守用的是同一份
            launch { triage.watch(lock.locked) { readLocked() } }
            launch { learn.watch(lock.locked) { readLocked() } }
        }
    }

    private fun end() {
        reconnecting?.cancel()
        reconnecting = null
        watching?.cancel()
        watching = null
        lock.stop()
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
        unwatchMain?.invoke()
        unwatchMain = null
    }

    private fun readLocked(): Boolean {
        lock.refresh()
        return lock.locked.value
    }

    private fun run(actions: List<ProactiveLockPolicy.Action>) {
        for (a in actions) when (a) {
            is ProactiveLockPolicy.Action.PersistLockedAt -> prefs.lastLockedAtMs = a.atMs
            ProactiveLockPolicy.Action.Unbind -> unbind()
            ProactiveLockPolicy.Action.Rebind -> {
                runCatching { NotificationListenerService.requestRebind(component) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
                reconnectLater()
            }
            ProactiveLockPolicy.Action.CatchUp -> catchUp()
        }
    }

    /**
     * 请过重绑之后过一会儿再看:还是没连上,多半是系统自己没绑上(见 [ListenerReconnect]),那个请求对它无效,
     * 换成先按组件名解绑、再重绑。每次请重绑只补这一次;再不行等下一次解锁或打开 Mika。
     */
    private fun reconnectLater() {
        reconnecting?.cancel()
        reconnecting = scope.launch {
            delay(ListenerReconnect.WAIT_MS)
            val step = ListenerReconnect.next(watching != null, readLocked(), connected.value, authorized(), Build.VERSION.SDK_INT)
            // 第二个条件和 [ListenerReconnect.next] 里的是同一个,这里再写一遍只为让编译期的版本检查看得见
            if (step != ListenerReconnect.Step.Reregister || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@launch
            runCatching {
                NotificationListenerService.requestUnbind(component)
                NotificationListenerService.requestRebind(component)
            }.onSuccess { Log.i(TAG, "listener not bound after rebind, asked the system to register it again") }
                .onFailure { Log.i(TAG, "re-register refused: ${it.javaClass.simpleName}") }
        }
    }

    /**
     * 解绑请求发出后系统就不再送回调了,断开的回调可能晚到:请求发出去就当已断开,
     * 免得这段时间里解锁被当成「还连着」而不去重绑。
     * 别处要监听连着([keepBound])时不解绑:还连着,[connected] 照实留着,解锁时按「还连着」直接补收。
     */
    private fun unbind() {
        if (runCatching(keepBound).getOrDefault(false)) return
        val s = service ?: return
        if (s.unbindQuietly()) {
            service = null
            connected.value = false
        }
    }

    private fun catchUp() {
        // 监听没连着、通知栏读不出来:这次没补成,还欠着(下次解锁、连上、来新通知时再试)
        val s = service ?: return
        val active = s.activeOrNull() ?: return Unit.also { Log.i(TAG, "catch-up read failed, still owed") }
        // 通知栏读出来了:先和收件箱对一遍——锁屏那一阵监听是解绑的,被处理掉、撤回、超时的通知没有回调,
        // 不对的话它们一直留在收件箱里、提醒的数字上,点开还会写成一条早就没了的提醒。
        // 拿通知栏里的全部键来对(不只是我们读的那些 App 的);这样去掉的不算用户「点开」或「划掉」,不记给归纳
        try {
            val dropped = inbox.retainKeys(active.mapNotNullTo(HashSet()) { it.key })
            if (dropped > 0) Log.i(TAG, "catch-up dropped $dropped records no longer in the shade")
            val records = active.mapNotNull { sbn -> gatedRecord(sbn) }
            // 锁屏时间往前留几秒:解绑前已排队、被系统丢掉的回调也补得上,重复的由去重挡掉
            CatchUp.select(records, prefs.enabledAtMs, policy.lockedAtMs - CATCH_UP_SLACK_MS).forEach(::admit)
        } finally {
            // 欠的是「把通知栏读一遍」:读出来了就算还上。哪一条收的时候出了错不让它一直欠着(每来一条通知都重试、每次都卡在同一条上)
            policy.caughtUp()
        }
    }

    /** [sbn] 是没锁屏时到的(调用方已经看过锁屏状态)。 */
    private fun ingest(sbn: StatusBarNotification) {
        try {
            val r = gatedRecord(sbn) ?: return
            // 实时到的通知也守住「打开之前的不收」(系统偶尔把旧通知重发一遍)
            if (r.postedAtMs > prefs.enabledAtMs) admit(r)
        } finally {
            // 上一次补收没读成还欠着:趁现在有通知来、监听连着,再试一次(先收刚到的这一条;重复的由去重挡掉)
            if (policy.catchUpOwed) run(policy.retry(locked = false, connected = connected.value))
        }
    }

    /** 包名这一关在读通知内容之前:不在白名单里(或是 Mika 自己、或被应用访问禁用)的连内容都不读。 */
    private fun gatedRecord(sbn: StatusBarNotification): NoticeRecord? {
        val pkg = sbn.packageName ?: return null
        autoPick(sbn, pkg)
        if (!BlockedApps.readable(pkg, allowed.current(), access())) return null
        return NoticeMapper.read(sbn)?.copy(importance = service?.importanceOf(sbn.key))?.toRecord()
    }

    private fun admit(raw: NoticeRecord) {
        inbox.noteReceived()
        // 清洗之后按 App 的写法把会话、说话的人、那句话拆开(QQ、微信;见 [NoticeShapes]),后面都用拆好的
        val r = NoticeShapes.apply(NoticeFilter.sanitize(raw))
        if (!BlockedApps.admits(r, allowed.current(), access())) return
        // 被 App 一遍遍重发的状态显示(导航播报之类)不收;刚认出来时,它前面收进来的那几条也去掉(见 [LiveUpdates])
        when (live.observe(r)) {
            LiveUpdates.Verdict.Normal -> {}
            LiveUpdates.Verdict.Live -> return
            LiveUpdates.Verdict.BecameLive -> {
                // 只记是哪个 App、出不出声,不记内容
                Log.i(TAG, "status display, not taken: ${r.packageName} silent=${r.silent}")
                hintBoard.withdraw(r.key)
                inbox.remove(r.key)
                learn.dropLive(r.key, r.packageName, r.postedAtMs - LiveUpdates.WINDOW_MS)
                return
            }
        }
        val admitted = dedup.admit(r) ?: return
        prefs.dedup = dedup.encode()
        inbox.add(r)
        // 归纳拿这回才见到的那几条消息(会话样式的通知),不只是通知的正文
        learn.capture(r, admitted.newMessages)
    }

    /**
     * 清单里监听组件默认是停用的(没用过这个功能的人,系统「通知使用权」列表里没有 Mika);第一次打开功能时启用,
     * 之后不再停用(停用会让系统收回使用权,见 [setEnabled])。和小应用的通知数据来源共用 [ListenerComponent]。
     */
    private fun enableComponent() = ListenerComponent.enable(app)

    // ---- 值得提醒(见 [NoticeHints]):只在内存里,胶囊上只给条数;点开时才写成对话里 Mika 的一条消息(见 [NoticeTalks]) ----

    private val hintBoard = NoticeHints()
    /** 判为值得提醒、还在收件箱里的几条,和还没看过的条数。 */
    val hints: StateFlow<NoticeHints.State> = hintBoard.state

    private val talks = NoticeTalks(com.wangzan101.mika.chat.ConversationStore.shared(app), prefs)

    /**
     * 用户点开了提醒(悬浮窗上的数字,或主动能力页那一行):把还没看的几条写成 Mika 的一条消息,放进今天的提醒对话,
     * 设为当前对话,这几条记为看过(见 [NoticeTalks.open])。返回那个对话的 id;没有可开的、写不进去为 null。不调模型。
     */
    suspend fun openHintTalk(): String? {
        val now = System.currentTimeMillis()
        return try {
            talks.open(hintBoard, now) { fresh ->
                NoticeTalk.compose(fresh.map { talkItem(it, now) }, talkCopy())?.let {
                    NoticeTalks.Draft(
                        it.text, tr(R.string.notice_talk_title, DateUtils.formatDateTime(app, now, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)),
                        shown = it.shown,
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not open the notice talk: ${e.javaClass.simpleName}")
            null
        }
    }

    /** App 名按包名从系统读(不用通知里的字);时间是当天的只写几点几分。 */
    private fun talkItem(h: com.wangzan101.mika.core.proactive.NoticeHint, now: Long) = NoticeTalk.Item(
        app = com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, h.packageName),
        time = DateUtils.formatSameDayTime(h.postedAtMs, now, java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).toString(),
        title = h.title, text = h.text, reason = h.reason,
    )

    private fun talkCopy() = NoticeTalk.Copy(
        intro = { tr(R.string.notice_talk_intro, it) },
        reason = { tr(R.string.notice_hint_reason, it) },
        more = { tr(R.string.notice_talk_more, it) },
        outro = tr(R.string.notice_talk_outro),
    )

    init {
        // 收件箱、判定结果、总开关变了才对一遍;不计时
        scope.launch {
            combine(inbox.state, triage.state, _enabled) { box, t, on -> Triple(box.records, t.marks, on) }
                .collect { (records, marks, on) -> hintBoard.sync(records, marks, on) }
        }
    }

    companion object {
        /** 任务读通知时最多等多久(读文件、解密在主动能力那条协程上)。 */
        private const val NOTICES_WAIT_MS = 5_000L

        private const val TAG = "MikaProactive"
        private const val CATCH_UP_SLACK_MS = 5_000L

        fun create(
            context: Context, access: () -> AppGate, accessChanges: Flow<AppGate>, triage: TriageHooks,
            keepBound: () -> Boolean,
            shellRunner: () -> ShellCommandRunner,
        ) = ProactiveRuntime(
            context, FeatureFlags.get(context),
            NoticeAllowStore(File(context.applicationContext.filesDir, "proactive-allow.json")), access, accessChanges, shellRunner, triage,
            keepBound,
        )
    }
}

/**
 * 让模型用界面的语言写理由:中文按文字体系分,和资源目录(values-zh / values-b+zh+Hant)一致;
 * 没写文字体系时台湾、香港、澳门按繁体。其他语言不看地区(如 en-HK 仍是英文)。
 */
internal fun classifierLanguage(locale: java.util.Locale): String = when {
    locale.language == "zh" && (locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))) ->
        "Traditional Chinese"
    locale.language == "zh" -> "Simplified Chinese"
    else -> locale.getDisplayLanguage(java.util.Locale.ENGLISH)
}
