package com.wangzan101.mika

import com.wangzan101.mika.diag.MikaLog
import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import com.wangzan101.mika.R
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.RuntimePreparer
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxOwner
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.cap.sandbox.SkillsSync
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.cap.web.SiteRegistry
import com.wangzan101.mika.cap.web.WebOwner
import com.wangzan101.mika.cap.web.cdp.WebDevtools
import com.wangzan101.mika.capsule.AppForeground
import com.wangzan101.mika.capsule.CapsuleController
import com.wangzan101.mika.chat.ConversationDeleter
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ProjectDeleter
import com.wangzan101.mika.chat.ProjectEnvStore
import com.wangzan101.mika.chat.ProjectStore
import com.wangzan101.mika.chat.SharedDraftStore
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.chat.chatViewModel
import com.wangzan101.mika.frontdesk.DeskRegistry
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.core.run.RunStore
import com.wangzan101.mika.core.model.usage.UsageLedger
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.ResourceTexts
import com.wangzan101.mika.i18n.UiText
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.record.DetailedTraces
import com.wangzan101.mika.record.RunRecordStore
import com.wangzan101.mika.knowledge.FileRouteStore
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.proactiveTarget
import com.wangzan101.mika.settings.proactiveTargeted
import com.wangzan101.mika.task.FileChildRunStore
import com.wangzan101.mika.task.FileOutboxStore
import com.wangzan101.mika.task.FileRunStateStore
import com.wangzan101.mika.task.LocalChannel
import com.wangzan101.mika.task.RemoteTaskHub
import com.wangzan101.mika.task.ResourceScheduler
import com.wangzan101.mika.task.RunRecovery
import com.wangzan101.mika.task.TaskCenterState
import com.wangzan101.mika.task.TaskEnvironment
import com.wangzan101.mika.task.TaskRecovery
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TriggerOutcomes
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.teach.TeachRuntime
import com.wangzan101.mika.chat.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * App 容器:进程里共用的服务都在这里建一份,经各自的 Owner 接口交给安卓入口(界面、服务、广播、provider),
 * 其余代码经构造参数拿到。助手进程(HelperMain、ShellService)没有这个对象,不用这里的任何服务。
 */
class MikaApp : Application(), WebOwner, SandboxOwner, TaskEnvironment.Owner, PhoneServices.Owner,
    MemoryRuntime.Owner, ProviderStore.Owner, FileRouteStore.Owner, TaskRecovery.Owner,
    com.wangzan101.mika.settings.VoiceSettings.Owner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 比页面长寿的作用域:页面销毁后仍要跑完的收尾(如通话转写写回)放这里。 */
    val appScope: CoroutineScope get() = scope

    /** 手机能力的服务:内置助手、共用的 shell 连接、配对、「去设置」提示。 */
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    /** 网页标签的 DevTools 会话入口:整个进程一份;连不上时经内置助手代连。 */
    override val webDevtools: WebDevtools by lazy { WebDevtools(phone.hub::openDevtoolsSocket) }

    /** 各任务的标签池共用的标签总数上限。 */
    val resources = ResourceScheduler()
    val detailedTraces by lazy { DetailedTraces(this) }

    /** 运行记录(`files/runs/`):整个进程一份,在跑集合和目录大小缓存都记在它身上。 */
    val runRecords: RunRecordStore by lazy { RunRecordStore(this) }

    val remoteTasks by lazy { RemoteTaskHub(this) }


    /** 通话功能：设置页负责开关与凭证；CallRuntime 是本地状态与实时语音的宿主，AndroidPhoneCallPort 是交给模型的工具入口。 */
    private val callRuntime = lazy { com.wangzan101.mika.calls.CallRuntime(this) }
    val calls by callRuntime
    internal val runningCalls get() = if (callRuntime.isInitialized()) calls else null
    val callPort by lazy { com.wangzan101.mika.calls.AndroidPhoneCallPort(calls) }

    /** 手机数据工具(短信、通话记录、联系人、日历、健康、设置……)的 App 侧实现。 */
    val phoneData by lazy {
        val phone = com.wangzan101.mika.cap.phone.PhoneServices.of(this)
        com.wangzan101.mika.cap.phonedata.AndroidPhoneData(this, { phone.shellManager.commandRunner }, { phone.hub.shell.value })
    }

    /** Web 控制台读的对话与运行中任务;只读,不参与任务执行。 */
    val remoteCompanion by lazy {
        com.wangzan101.mika.chat.RemoteConversationReader(conversations) { taskState.runs.value }
    }

    /** 微信渠道：凭证、监听和渠道适配器整个进程一份；任务仍由 TaskService 执行。 */
    val wechat by lazy {
        com.wangzan101.mika.wechat.WechatRuntime(this,
            com.wangzan101.mika.wechat.WechatStore(java.io.File(filesDir, "wechat"),
                com.wangzan101.mika.settings.KeystoreKeyCipher("mika-wechat-account")))
    }

    /** 跨设备:和配过对的电脑保持一条连接,两边是同一段对话;电脑交来的整件事由手机自己的智能体做。 */
    internal val centerHost by lazy { com.wangzan101.mika.crossdevice.PhoneCenterHost(this, ioScope) }
    val crossDevice by lazy {
        val store = com.wangzan101.mika.crossdevice.CrossDeviceStore(java.io.File(filesDir, "cross-device"),
            com.wangzan101.mika.settings.KeystoreKeyCipher("mika-cross-device"))
        com.ufo.galaxy.network.LanSockets.use(this)
        com.wangzan101.mika.crossdevice.CrossDevice(
            store, centerHost, ioScope, name = android.os.Build.MODEL, osVersion = android.os.Build.VERSION.RELEASE,
            network = com.wangzan101.mika.crossdevice.PrivateNetwork.of(this, store, ioScope),
            nearby = com.ufo.galaxy.network.GatewayDiscovery(this)::refind)
            .also { device -> ioScope.launch { conversations.changes.collect(device::catchUp) } }
    }

    /** 按钮、设置页的开关:关着就打开,开着就关掉。 */
    fun toggleCrossDevice() {
        if (crossDevice.on()) return turnOffCrossDevice()
        crossDevice.enable()
        com.wangzan101.mika.crossdevice.CrossDeviceService.ensureRunning(this)
    }

    /** 点了跨设备按钮:连过电脑的直接接上或断开;没连过、要重新配对的去 [openPage] 那一页。 */
    fun tapCrossDevice(openPage: () -> Unit) = when (crossDevice.state.value) {
        com.wangzan101.mika.crossdevice.CrossDeviceState.NotPaired,
        com.wangzan101.mika.crossdevice.CrossDeviceState.NeedsPairing -> openPage()
        else -> toggleCrossDevice()
    }

    /** 先等电脑把对话交回来,再停服务。 */
    fun turnOffCrossDevice() {
        ioScope.launch {
            crossDevice.disable()
            com.wangzan101.mika.crossdevice.CrossDeviceService.stop(this@MikaApp)
        }
    }

    /** 等人去电脑上点批准的时候离开这一页也接着等,点完就接上。 */
    suspend fun pairCrossDevice(addresses: List<String>, codeOrLink: String, onWaiting: (String?) -> Unit): String? =
        ioScope.async {
            crossDevice.pair(addresses, codeOrLink, onWaiting)
                .also { if (it == null) com.wangzan101.mika.crossdevice.CrossDeviceService.ensureRunning(this@MikaApp) }
        }.await()

    suspend fun unpairCrossDevice() {
        crossDevice.unpair()
        com.wangzan101.mika.crossdevice.CrossDeviceService.stop(this)
    }

    /** Telegram Bot channel: encrypted token, long-polling monitor, and Channel adapter. */
    val telegram by lazy {
        com.wangzan101.mika.telegram.TelegramRuntime(this,
            com.wangzan101.mika.telegram.TelegramStore(java.io.File(filesDir, "telegram"),
                com.wangzan101.mika.settings.KeystoreKeyCipher("mika-telegram-account")))
    }

    /** Discord 渠道：Bot Token、Gateway 监听与渠道适配器；任务仍由 TaskService 执行。 */
    val discord by lazy { com.wangzan101.mika.discord.DiscordRuntime(this) }

    /** Slack 渠道：Bot/App Token、Socket Mode 监听与渠道适配器；任务仍由 TaskService 执行。 */
    val slack by lazy { com.wangzan101.mika.slack.SlackRuntime(this) }

    /**
     * 远程渠道登记表:按 id 找渠道、问能否解锁、启动时拉起、关闭时停下都走这里。
     * 新增渠道在这里加一行(再加设置页入口、清单里的服务、备份列表里的加密文件各一行)。
     */
    val channels by lazy {
        com.wangzan101.mika.channel.RemoteChannels(listOf(
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.wechat.WechatChannel.ID) { wechat },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.telegram.TelegramChannel.ID) { telegram },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.discord.DiscordChannel.ID) { discord },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.slack.SlackChannel.ID) { slack },
        ))
    }

    /** 本机授权的主屏唤醒/解锁；电脑连接和无人值守定时任务共用同一条确定性流程。 */
    val deviceAccess by lazy { com.wangzan101.mika.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    /**
     * 电脑连接(MCP):开关、访问令牌(和服务商的 Key 一样加密存)、监听。局域网那种默认关着;
     * USB 那种由电脑经 adb 打开,只到这次关机为止(开机编号和 shell 里 `settings get global boot_count` 读到的一样)。
     */
    val mcp by lazy {
        val settingsDir = java.io.File(filesDir, "settings")
        val settings = com.wangzan101.mika.settings.McpSettings(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-mcp-token"),
            migrateTaskOwner = { remoteTasks.migrateOwner(it, com.wangzan101.mika.core.remote.RemoteOwnership.NETWORK) })
        val history = com.wangzan101.mika.task.PhoneHistory(conversations, runRecords, detailedTraces.store,
            live = { remoteTasks.list(100) })
        com.wangzan101.mika.mcp.McpRuntime(this, settings,
            com.wangzan101.mika.settings.McpUsbSettings(settingsDir,
                bootId = { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
                infoFile = { getExternalFilesDir(null)?.let { java.io.File(it, com.wangzan101.mika.core.mcp.McpUsb.INFO_FILE) } },
                migrateTaskOwner = { remoteTasks.migrateOwner(it, com.wangzan101.mika.core.remote.RemoteOwnership.USB) }),
            remoteTasks, deviceAccess,
            com.wangzan101.mika.settings.RelaySettings(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-remote-relay")),
            history, callPort, remoteCompanion,
            com.wangzan101.mika.settings.RelayOAuthStore(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-remote-oauth")))
    }
    val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }
    /** 询问 / 自主(默认自主);手机操作「做事时」里的「自主模式」经 [approvalControl] 改。 */
    val approvals: com.wangzan101.mika.settings.ApprovalStore by lazy { com.wangzan101.mika.settings.ApprovalStore(java.io.File(filesDir, "approvals.json")) }
    /** 全局的询问 / 自主和各任务自己的那一份。 */
    val approvalControl: com.wangzan101.mika.settings.ApprovalControl by lazy { com.wangzan101.mika.settings.ApprovalControl(approvals) }

    /** 外部 MCP server 的设置(与「连接电脑」的 inbound 设置分开)。 */
    val mcpServers by lazy {
        com.wangzan101.mika.settings.McpServerStore(
            java.io.File(filesDir, "settings"),
            com.wangzan101.mika.settings.KeystoreKeyCipher("mika-mcp-servers"),
            stdio = com.wangzan101.mika.core.cap.mcp.McpStdioLauncher { workspace, argv, environment ->
                val process = AndroidSandbox(this, SandboxState.get(this)).openProcess(workspace, argv, null, environment)
                object : com.wangzan101.mika.core.cap.mcp.McpStdioProcess {
                    override val stdin get() = process.stdin
                    override val stdout get() = process.stdout
                    override val stderr get() = process.stderr
                    override fun close() = process.close()
                }
            },
            catalog = com.wangzan101.mika.settings.McpCatalogAssets.load(this),
            packageProvisioner = com.wangzan101.mika.mcp.McpPackageManager(AndroidSandbox(this, SandboxState.get(this))),
        )
    }
    /** 已安装的插件:zip 安装、启停与只读技能;任务开始时给技能目录一份固定快照。 */
    val plugins by lazy {
        com.wangzan101.mika.plugin.PluginRegistry(filesDir, scope,
            log = { msg, e -> MikaLog.w("MikaPlugin", msg, e) })
    }

    /** 人格:命名的自定义提示词层,存在 settings 目录;不加密,不含密钥。 */
    val personas by lazy { com.wangzan101.mika.settings.PersonaStore(java.io.File(filesDir, "settings")) }
    override val tabBudget get() = resources.tabBudget

    /** 任务结束后留在后台接着运行的那一页;关掉时在来源对话那一轮记下原因(对话页那一轮下面显示「后台网页已关闭」)。 */
    override val pageKeeper: com.wangzan101.mika.cap.web.PageKeeper by lazy {
        com.wangzan101.mika.cap.web.PageKeeper(this, tabBudget).also { k ->
            k.onClosed = { p, reason ->
                p.runId?.let { runId ->
                    scope.launch(Dispatchers.IO) {
                        runCatching { conversations.updateTurn(p.conversationId, runId) { it.copy(keptPageClosed = reason.wire) } }
                            .onFailure { MikaLog.w("MikaApp", "could not note the kept page closing", it) }
                    }
                }
            }
        }
    }

    /** 记忆、个人技能、开关与结果卡片提示。 */
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    /** 本机的 token 用量账本:经模型配置建出的每个模型的每次调用都记在这里。 */
    val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    /** 手机自己的模型:文件(下载、删除)和拉起它的运行时。 */
    val onDevice by lazy { com.wangzan101.mika.ondevice.OnDeviceRuntime.create(this, scope) }

    /** 模型配置与 Key;建出的模型都套上计量,记到 [usage]。 */
    override val providers: ProviderStore by lazy {
        ProviderStore.create(this, usage, "Galaxy/${BuildConfig.VERSION_NAME}",
            proactiveUsage = usage::proactiveTokensToday,
            proactiveCalls = usage::proactiveCallsToday,
            externalConfigReferences = {
                conversations.referencedModelConfigIds() +
                    com.wangzan101.mika.voice.model.VoiceModelEnvironment.referencedThinkConfigIds(this)
            },
        ).also { store ->
            store.onDevice = onDevice.second
            voiceSettings.reconcileTtsChoice(store)
            scope.launch(Dispatchers.Main.immediate) {
                store.providers.collect { voiceSettings.reconcileTtsChoice(store) }
            }
        }
    }

    /** 语音转文字的选择:整个进程一份,设置页改了输入框立刻看得到(两份实例互相看不到对方的 set)。 */
    val speech: com.wangzan101.mika.voice.SpeechSettings by lazy { com.wangzan101.mika.voice.SpeechSettings.get(this) }

    /** 语音输入的入口,输入框和悬浮胶囊共用。 */
    val voice: com.wangzan101.mika.voice.VoiceInput by lazy { com.wangzan101.mika.voice.VoiceInput(this, speech, providers) }

    /** 用 ChatGPT 登录:跑在 App 的作用域里,期间开前台服务撑住进程(见 [com.wangzan101.mika.settings.ChatGptSignIns])。 */
    val chatGptSignIn by lazy {
        com.wangzan101.mika.settings.ChatGptSignIns(scope,
            keepAlive = { com.wangzan101.mika.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> MikaLog.w("MikaChatGpt", msg, e) })
    }

    /** 经验路线。 */
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    /** 异常退出后留下的系统改动的恢复;在跑的任务登记在这里。 */
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    /** 运行账本与送达账本:整个进程一份,任务服务和启动时的恢复共用(同一个文件不能有两份实例)。 */
    val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    // 送达账本裁剪时留着还没了结的运行善后要查的回执(见 RunRecovery.receiptsToKeep)
    val outbox: Outbox by lazy {
        Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runStore.all()) }))
    }

    /** 同对话下一件任务的持久队列:用户明确排队的和引导 fallback 都在这里,任务服务与界面共用。 */
    val followUpQueue: com.wangzan101.mika.task.FollowUpQueue by lazy {
        com.wangzan101.mika.task.FollowUpQueue(
            com.wangzan101.mika.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** 没结束的运行的善后(标中断、补送、告知):进程里只做一次,App 启动和任务服务启动都调它。 */
    val runRecovery: RunRecovery by lazy {
        val app = this
        val local = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId())
        }
        val labels = com.wangzan101.mika.ui.ToolLabels()
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else channels.channelFor(id) }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = runRecords.reader(), label = labels::label,
            appLabel = { com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, it) },
            languageTag = { com.wangzan101.mika.i18n.AppLanguage.resolved(app).tag },
            // 上个进程里任务等用户时发的「需要你」通知:任务已经不在,一并撤掉
            clearStaleNotices = { TaskService.clearStaleAttention(app) })
    }

    /** 站点登记表(登录过的网站等):设置页和标签池共用。 */
    override val webSites: SiteRegistry by lazy { SiteRegistry(java.io.File(filesDir, "web")) }

    /** `files/sandbox/` 的树锁:安装、重置、命令、下载、附件都在它的许可里写。 */
    override val sandboxTree = SandboxTree()

    /** 任务从 App 拿的模型来源、评测钩子、屏幕画面的开关。 */
    override val tasks = TaskEnvironment()

    /** 沙箱状态:安装服务更新的,设置页与 Agent 看到的是同一份。 */
    override val sandboxState: SandboxState by lazy { SandboxState(this) }

    /** 对话记录:整个进程一份,任务服务、聊天界面、结果卡片的按钮共用。 */
    val conversations: ConversationStore by lazy { ConversationStore(this) }

    /**
     * 电话里还没回的请示:问题写进所属会话,主人在会话里或通知里回,先到的算数。
     * 写会话放在一条单独的 IO 线上,问题和回答按先后落盘。
     */
    val ownerQuestions: com.wangzan101.mika.calls.OwnerQuestions by lazy {
        val io = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
        com.wangzan101.mika.calls.OwnerQuestions(
            write = { id, turn -> scope.launch(io) { runCatching { conversations.append(id, turn) } } },
            askedLine = { question, notified ->
                tr(R.string.calls_owner_ask_line, question) + if (notified) "" else "\n" + tr(R.string.calls_owner_ask_notify_off)
            },
            answeredLine = { tr(R.string.calls_owner_ask_answered) },
            withdrawnLine = { tr(R.string.calls_owner_ask_withdrawn) },
        )
    }

    /** 项目定义:整个进程一份。 */
    val projects: ProjectStore by lazy { ProjectStore(this) }

    /** 项目级环境变量(加密):项目工作区里跑的命令都带上。 */
    val projectEnv: ProjectEnvStore by lazy {
        ProjectEnvStore(
            java.io.File(filesDir, ProjectEnvStore.DIRECTORY),
            com.wangzan101.mika.settings.KeystoreKeyCipher(ProjectEnvStore.KEY_ALIAS),
        )
    }

    /** 沙箱工作区 [wire] 自带的环境变量:项目工作区给项目的,对话自己的工作区没有。 */
    fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    /** 对话编号到工作区的解析器(不依赖 [chat] 避免循环 lazy)。 */
    val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    /** 系统分享尚未发送的草稿和它的私有附件副本。 */
    val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    /** 用户自己打开的终端(按工作区):只从界面进,不交给任何任务,也不写运行记录。 */
    val terminals: com.wangzan101.mika.terminal.TerminalHub by lazy {
        com.wangzan101.mika.terminal.TerminalHub(this, conversations, projects)
    }

    /** 删项目:停掉旗下对话的当前任务、删除项目内对话与项目定义,并清掉共享工作区 `p-<id>`。 */
    val projectDeleter: ProjectDeleter by lazy {
        val app = this
        ProjectDeleter(
            projects, conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
            forgetRemoteTasks = { id ->
                if (com.wangzan101.mika.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            onDeleted = { pid, ids ->
                val imports = com.wangzan101.mika.task.DeviceImportStore.get(app)
                imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
                ids.forEach(imports::removeConversation)
                projectEnv.delete(pid)
            },
        )
    }

    private val deskRegistry = lazy { DeskRegistry(this) }

    /** 每条会话一个常驻前台:聊天页、语音通话等入口从这里拿同一个前台、它的工具执行器和背景。 */
    val desks: DeskRegistry by deskRegistry

    /** 前台的一轮(回话队列、原话核对、存下这一轮):聊天页和外部入口(别的 AI)共用,同一段对话只有一个回话队列。 */
    val deskTurns: com.wangzan101.mika.frontdesk.DeskTurns by lazy {
        val app = this
        com.wangzan101.mika.frontdesk.DeskTurns(
            conversations,
            { id, words -> desks.executor(id, words) },
            { id, first -> com.wangzan101.mika.frontdesk.titleDeskConversation(app, id, first) },
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            kotlinx.coroutines.Dispatchers.IO,
        )
    }

    /**
     * 给任务服务问的:运行 runKey 以 end 收尾时,是不是有前台正跟着这次运行、会把结局说出来(见 [DeskRegistry.reportsEnding]);
     * 是的话任务不再自己发「任务完成」。一个前台都还没建过时不为这一问去建。
     */
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    /** 删对话(侧栏长按):停掉它的当前任务并删工作区(同项目对话保留共享工作区),保留定时任务。 */
    val conversationDeleter: ConversationDeleter by lazy {
        val app = this
        ConversationDeleter(
            conversations, taskState.activeConversations,
            forgetRemoteTasks = { id ->
                if (com.wangzan101.mika.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteWorkspace = { id ->
                // 工作区里有附件、用户发来的屏幕、任务写的文件;沙箱里的命令碰得到这里,和命令、导入、重置互斥着删
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id ->
                com.wangzan101.mika.task.DeviceImportStore.get(app).removeConversation(id)
            },
        )
    }

    /** 用户发来的屏幕(跟着各自的对话存在工作区里)。 */
    val userScreens: com.wangzan101.mika.chat.UserScreenFiles by lazy { com.wangzan101.mika.chat.UserScreenFiles(this) }

    /** 应用访问(禁用了哪些 App):整个进程一份,设置页和各任务共用。 */
    val appAccess: com.wangzan101.mika.settings.AppAccessStore by lazy {
        com.wangzan101.mika.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    // 要写在 [proactive] 前面:委托在构造时按声明顺序取
    private val proactiveLazy = lazy {
        com.wangzan101.mika.proactive.ProactiveRuntime.create(this,
            { com.wangzan101.mika.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.wangzan101.mika.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.wangzan101.mika.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        ),
            // 小应用的通知数据来源开着时监听要一直连着(主动能力关着、锁屏时也是)
            keepBound = { com.wangzan101.mika.miniapp.NoticeFeedListener.keepBound(this) },
        ) { phone.shellManager.commandRunner }
    }

    /** 主动能力:通知白名单、监听与本机收件箱。 */
    val proactive by proactiveLazy

    /** [proactive] 建过没有。通知监听在主动能力关着、又还没建过时不为通知数据来源把它建起来。 */
    val proactiveCreated: Boolean get() = proactiveLazy.isInitialized()

    /** 首页推荐任务。文件还不存在时,由界面用当前语言的内置示例初始化一次。 */
    val recommendedTasks: com.wangzan101.mika.settings.RecommendedTaskStore by lazy {
        com.wangzan101.mika.settings.RecommendedTaskStore(java.io.File(filesDir, com.wangzan101.mika.settings.RecommendedTaskStore.FILE))
    }

    /** 各 Run 的队列与展示状态跟 App 进程走，Service 重建时继续使用同一份。 */
    val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    /** Mika 自己的界面此刻看不看得见。 */
    val foreground = AppForeground()

    /** 自身操作的进程内 UI 请求(开 Mika 的页/文件);任务服务发,MainActivity 处理。 */
    val selfUi = com.wangzan101.mika.self.SelfUi()

    /** 更新镜像:用户可增删改排序;检查更新和下载都按它走,官方 GitHub 始终兜底。 */
    /** Skydive 握手报的客户端版本;官方地址问不到时走和检查更新同一份镜像。 */
    val skydiveVersions: com.wangzan101.mika.core.cap.phone.skydive.SkydiveClientVersions by lazy {
        val prefs = getSharedPreferences("skydive_client", MODE_PRIVATE)
        val official = com.wangzan101.mika.core.cap.phone.skydive.SkydiveProtocol.CLIENT_VERSION_URL
        com.wangzan101.mika.core.cap.phone.skydive.SkydiveClientVersions(
            ProviderStore.shortHttp,
            urls = { (listOf(official) + com.wangzan101.mika.about.UpdateMirrors.candidates(official, updateMirrors.snapshot())).distinct() },
            load = { prefs.getString("version", null) },
            save = { prefs.edit().putString("version", it).apply() },
        )
    }
    val updateMirrors: com.wangzan101.mika.about.UpdateMirrorStore by lazy {
        com.wangzan101.mika.about.UpdateMirrorStore(java.io.File(filesDir, com.wangzan101.mika.about.UpdateMirrorStore.FILE))
    }

    /** 检查更新:查到的新版本跟进程走,侧栏、设置首页、关于页的红点看同一份。 */
    val updates: com.wangzan101.mika.about.UpdateChecker by lazy {
        com.wangzan101.mika.about.UpdateChecker(java.io.File(filesDir, "update-v1.json"), BuildConfig.VERSION_NAME,
            mirrorSettings = updateMirrors::snapshot,
            deviceAbis = com.wangzan101.mika.device.DeviceProfiles.identity.abis)
    }

    internal val apkUpdater by lazy {
        com.wangzan101.mika.about.ApkUpdater(this, mirrorSettings = updateMirrors::snapshot)
    }
    internal val automaticUpdates by lazy { com.wangzan101.mika.about.AutomaticUpdates(this, apkUpdater) }

    /** 浮在别的 App 上的悬浮胶囊。 */
    val capsule: CapsuleController by lazy { CapsuleController(this, taskState, foreground, resources.takeoverQueue) }

    /** Mika 自己的朗读播放器:全进程一个,聊天里的「朗读」和设置页的测试共用。 */
    val voicePlayer by lazy { com.wangzan101.mika.voice.VoicePlayer(this) }
    override val voiceSettings by lazy {
        com.wangzan101.mika.settings.VoiceSettings(getSharedPreferences(FeatureFlags.PREFS, MODE_PRIVATE))
    }

    /** 聊天页在本机放的音频、视频、朗读和视频封面。 */
    val chatMedia by lazy { com.wangzan101.mika.media.ChatMedia(this) }

    /** 人工示范。onCreate 里建好；在那之前的无障碍事件不采集。 */
    lateinit var teach: TeachRuntime
        private set
    val teachReady: Boolean get() = ::teach.isInitialized

    /** 对话页的状态跟进程走:界面关了再打开,正在跑的任务的步骤还在。装配见 [chatViewModel]。 */
    val chat: ChatViewModel by lazy { chatViewModel(this) }

    /**
     * 系统内存紧张时释放本机识别模型(几百 MB),下次用到再加载。界面刚退到后台(UI_HIDDEN)不算紧张:
     * 悬浮胶囊里的语音输入还在用。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
            com.wangzan101.mika.cap.phone.a11y.PhoneOcr.arabicScript?.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // 冷启动度量:主线程上每一步的耗时,走完记进诊断信息(见 StartupTimer)
        val t = com.wangzan101.mika.diag.StartupTimer()
        // 最先装上:之后的启动工作出错也有记录;顺带补记系统记下的上次退出(ANR、native 崩溃、低内存),数一下是不是连着崩
        t.step("log init") { MikaLog.init(filesDir) }
        t.step("crash guard") { com.wangzan101.mika.diag.CrashGuard.install(this) }
        // 发给模型的图一律转 JPEG:哪条路径没传编码器也用这一个(见 ModelImage.installed)
        com.wangzan101.mika.core.screen.vision.ModelImage.installed = com.wangzan101.mika.media.BitmapImageOps
        com.wangzan101.mika.cap.phone.a11y.PhoneOcr.arabicScript = com.wangzan101.mika.cap.phone.a11y.ArabicScriptOcr(this)
        // 环形日志定期落盘(没有新的就不写)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                MikaLog.flush()
            }
        }
        // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
        t.step("legacy voice migration") { runCatching { migrateLegacyVoice() } }
        // 以前加密存的非秘密数据(工作流、记忆、人设……)一次改写成明文,换手机时随系统备份带走;要在这些存储读写之前
        t.step("plain data migration") { runCatching { com.wangzan101.mika.backup.PlainData.migrate(this) } }
        // 清上次进程留下的东西、一次性整理:后台各自跑,一件失败不影响别的(清单见 StartupChores)
        runStartupChores(scope, startupChores())
        // 界面以外的文字(通知、服务、悬浮胶囊)按 App 语言取
        t.step("app language") { AppLanguage.applyDefaultLocale(this) }
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        // core 的任务失败、停止原因按失败码取当前语言的文案
        com.wangzan101.mika.core.agent.FailureTexts.localized = { com.wangzan101.mika.task.failureText(it) }
        com.wangzan101.mika.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        t.step("teach recover") {
            teach = TeachRuntime(this, taskState)
            teach.recover()
        }
        registerActivityLifecycleCallbacks(foreground)
        val flags = t.step("feature flags") { FeatureFlags.get(this) }
        // 设置 › 网络代理:Mika 自己的连接从第一个请求起就按它走;SOCKS 代理的账号密码经全进程的认证器给
        t.step("net proxy") {
            com.wangzan101.mika.settings.NetProxyStore.get(this)
            com.wangzan101.mika.core.net.NetProxy.shared.installSocksAuth()
        }
        // 内置浏览器:设了代理才给 WebView 设上(读设置要解密,放到后台;没设代理不为此加载 WebView)
        scope.launch(Dispatchers.IO) { runCatching { com.wangzan101.mika.cap.web.WebProxy.apply(this@MikaApp) } }
        // 设备档案要起 getprop 读系统属性:在后台先读好,按话筒(识别兼容路径)等主线程用到时不用等
        scope.launch(Dispatchers.IO) { com.wangzan101.mika.device.DeviceProfiles.current }
        t.step("capsule") { capsule.start() }
        // 内置助手的真实现,并开始看着助手(Mika 进程起来后,还活着的助手会自己交接 Binder)
        t.step("shell manager") { phone.shellManager.start() }
        // 连接一可用就补上默认打开的几项能力
        t.step("phone recovery") { phone.recovery.start() }
        // 内置助手每次连上,就把手机数据的权限一次补齐
        scope.launch(Dispatchers.IO) {
            com.wangzan101.mika.cap.phonedata.PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() }
        }
        // 告诉内置助手:Mika 被杀后要不要把它拉起来(胶囊一直显示或有任务在跑时才要)
        t.step("restore wish") {
            com.wangzan101.mika.cap.phone.setup.RestoreWishSync(
                phone.hub, flags.capsuleModeChanges().map { it == com.wangzan101.mika.capsule.CapsuleMode.Always }, taskState.busy, phone.recoverySettings.consent,
                phone.recovery.accessibility,
            ).start()
        }
        // 上次异常退出时留下的改动(App 被静音)在这里恢复
        scope.launch { taskRecovery.recover() }
        // 上次进程被杀时没结束的运行:现在就标为中断并告知,不等任务服务起来
        t.step("run recovery") { runRecovery.recover() }.let { if (it.isNotEmpty()) MikaLog.w("MikaTask", "${it.size} runs interrupted by process restart") }
        // 用户已绑定并打开的渠道恢复监听
        // 短时间里连着崩:先不自动拉起渠道和主动能力(它们常是被拉起后又崩的那一环);用户亲手打开 Mika 时再补上(见 [resumeSkippedAutoStart])
        if (com.wangzan101.mika.diag.CrashGuard.crashLoop) skippedAutoStart = true
        else {
            t.step("channels") { channels.ensureRunning() }
            t.step("cross-device") { com.wangzan101.mika.crossdevice.CrossDeviceService.ensureRunning(this) }
            if (flags.proactive()) t.step("proactive") { proactive.start() }
        }
        // 小应用的通知数据来源开着时启用监听、请系统绑上(不看主动能力)
        scope.launch(Dispatchers.IO) { com.wangzan101.mika.miniapp.NoticeFeedListener.sync(this@MikaApp) }
        // 先对一下设备时区,再排闹钟
        scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@MikaApp); TriggerRuntime.rearm(this@MikaApp) } }
        // 给电脑跑的「经 USB 连接」脚本;顺带清掉上次开机留下的 USB 连接信息
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { MikaLog.w("MikaMcp", "cannot write USB script", it) } }
        // 运行环境没准备好(首次启动、Mika 升级后)就在后台准备,不联网、对用户不可见
        t.step("runtime preparer") { RuntimePreparer.ensure(this) }
        // 导入的技能的文件跟打包的脚本一起同步进沙箱
        SkillsSync.imported = { memory.skills().importedFiles() }
        // 沙箱就绪(启动时已就绪,或刚装好)就把技能目录核对一次:App 更新带来的脚本马上能用
        scope.launch {
            SandboxState.get(this@MikaApp).status.first { it is SandboxStatus.Ready }
            val state = SandboxState.get(this@MikaApp)
            runCatching { SkillsSync.sync(SandboxDirs(this@MikaApp)) { state.status.value is SandboxStatus.Ready } }
        }
        val sinceProcessStart = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        com.wangzan101.mika.diag.StartupReport.last = t.finish(sinceProcessStart).also { android.util.Log.i("MikaStartup", it.summary()) }
    }

    /** One-time legacy voice migration; builds the read-only snapshot without initializing [calls]. */
    private fun migrateLegacyVoice() {
        val environment = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(this)
        val source = com.wangzan101.mika.voice.model.LegacyVoiceSnapshotSource {
            val profileStore = com.wangzan101.mika.calls.CallVoiceProfileStore.create(this)
            val activeProfileId = com.wangzan101.mika.calls.CallSettings.create(this).state.value.activeVoiceProfileId
            com.wangzan101.mika.voice.model.LegacyVoiceSnapshot(
                speech = speech.legacySnapshot(),
                tts = voiceSettings.legacySnapshot(),
                realtime = profileStore.legacySnapshot(activeProfileId),
            )
        }
        environment.migrateLegacy(source)
    }

    /** 这次进程起来时因为连着崩跳过了自动拉起;用户亲手打开 Mika 后由 [resumeSkippedAutoStart] 补上。 */
    @Volatile private var skippedAutoStart = false

    /** 用户亲手打开了 Mika:启动时因为连着崩跳过的自动拉起现在补上(渠道和电脑连接由界面自己补)。 */
    fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
        val flags = FeatureFlags.get(this)
        if (flags.proactive()) proactive.start()
    }
}

/** 环形日志多久落一次盘。 */
private const val LOG_FLUSH_MS = 5 * 60_000L
