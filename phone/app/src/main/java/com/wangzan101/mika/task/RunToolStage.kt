package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.screen.uistate.IdleScroll
import com.wangzan101.mika.core.screen.uistate.PlacePace
import kotlin.random.Random
import com.wangzan101.mika.settings.ui.StatusCopy
import com.wangzan101.mika.cap.sandbox.GrantedFolderFiles
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.phone.setup.RootShell
import com.wangzan101.mika.cap.root.RootCommands
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.channel.AndroidChannelOwnerPort
import com.wangzan101.mika.core.run.ChildAgentRunner
import com.wangzan101.mika.core.screen.vision.VisionService
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.media.BitmapImageOps
import com.wangzan101.mika.cap.web.LazyWebPort
import com.wangzan101.mika.cap.web.WebStack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.assembly.pagePacing
import com.wangzan101.mika.core.cap.web.WEB

private const val DEVICE_FILES_CAPABILITY = "device_files"

/** 与核心 TaskTools.phoneFiles 相同的条件:只有机主主任务能拿到设备文件,子任务、群聊、MCP、只读运行都不给。 */
internal fun allowsDeviceFiles(runSpec: RunSpec): Boolean {
    val capabilities = runSpec.capabilities
    return runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
        !runSpec.readOnly &&
        (capabilities == null || DEVICE_FILES_CAPABILITY in capabilities)
}

internal fun allowsFolderGrants(status: SandboxStatus, runSpec: RunSpec) =
    status !is SandboxStatus.Unsupported && allowsDeviceFiles(runSpec)

// 运行装配:工具分发器
internal suspend fun TaskRun.assembleTools(a: RunAssembly, m: RunModels, ph: RunPhone, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?): RunTools {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val model = m.model
    val vision = m.vision
    val visionFallbacks = m.visionFallbacks
    val appAccess = ph.appAccess
    val metrics = ph.metrics
    val pace = ph.pace
    val accessedPhone = ph.accessedPhone
    val speed = mem.speed
    val memory = mem.memory
    val taskMemory = mem.taskMemory
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    // 外部 MCP server 只在主任务接;子任务/条件检查/评测不接,避免绕过父任务审批、影响评测可复现
    if (!conditionCheck && !guest) {
        // 连上的当场归 resources:收尾(含取消、失败、连到一半被停)关作用域时一起关,stdio server 的进程和沙箱租约跟着放掉
        mcpConnections = (service.application as MikaApp).mcpServers.connectionsFor(
            resources,
            com.wangzan101.mika.mcp.ConversationMcpResultStore(SandboxDirs(service), workspaceKey),
            workspaceKey.wire,
        )
        // 连接失败、超过总时限没连上的只在任务卡片上提示一句,不打断任务;详情在设置页的健康状态里
        mcpConnections?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
            val store = (service.application as MikaApp).mcpServers
            val names = store.servers.value.associate { it.id to it.name }
            (runState._state.value as? TaskState.Running)?.let {
                publish(it.copy(note = tr(R.string.mcp_servers_run_failed, failures.joinToString(", ") { f -> names[f.first] ?: f.first })))
            }
        }
    }
    // 各来源能拿到哪些能力统一查 OriginCapabilities;下面只再叠加本次运行的条件
    val allowed = OriginCapabilities.of(provenance)
    // 询问 / 自主:电脑交来的、对话里有通知提醒(别人写的字)的任务不管开关,照样先问;
    // 评测给了自动回答确认的,是在测确认关卡,也按询问跑
    val evalAsks = env.evalHooks.autoDecideConfirmation != null
    val runApproval = (service.application as MikaApp).approvalControl.start(alwaysAsk = allowed.alwaysAsk || noticeTainted || evalAsks)
        .also { a.approval = it }
    // 插件:环境变量、工具规格、提示词钩子共用同一个脚本入口
    val pluginRunner = com.wangzan101.mika.plugin.PluginScriptRunner(
        envProvider = { com.wangzan101.mika.settings.EnvVarStore.get(service).all() })
    val pluginTools = (service.application as MikaApp).plugins.toolSpecs()
    val promptHook = com.wangzan101.mika.plugin.PluginPromptHook(
        (service.application as MikaApp).plugins, pluginRunner, { model.name },
        { com.wangzan101.mika.settings.EnvVarStore.get(service).all() })
    // 小应用(设计稿 §10.1):不是条件检查就装上;存好、写进去之后对话里画卡片(run::addMiniApp)。
    // 子任务也拿这一份:它的 RunSpec 只读,只剩 miniapp_open、miniapp_query,范围跟着父任务。取不到就当没有,不挡任务
    val miniApps = runCatching {
        val apps = com.wangzan101.mika.miniapp.MiniApps
        if (apps.toolsWanted(conditionCheck)) apps.get(service).taskPort(this::addMiniApp) else null
    }.onFailure { MikaLog.w(TaskRun.TAG, "mini apps unavailable for this task", it) }.getOrNull()
    val searchSettings = com.wangzan101.mika.settings.WebSearchSettings.get(service)
    // 看图模型主任务和子代理共用一份:子代理也能看图,发给模型的图也按同一编码
    val visionService = vision?.let {
        VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
        })
    }
    // 子代理(spawn_agent):机主自己的任务(手机上、私聊渠道、定时)和电脑交来的任务(MCP)都给;子任务和主任务同一套确认,MCP 里付款照样先问。
    // 子任务和主任务一样能点、能滑、能填:一次只派一个时共用主任务的手机屏(主任务这时在等它),并排派的各开一个网页标签页
    val childRunner = if (allowed.childAgents && web != null) ChildAgentRunner(
        create = { childSpec, childResources ->
            val childWeb = if (childSpec.parallelChild) {
                WebStack.childPort(service, childSpec.id.value, metrics.widthPixels, metrics.heightPixels,
                    metrics.densityDpi, childResources, env.evalHooks.webAssetLoaders)
            } else web
            val childTools = toolDispatcher(accessedPhone, model.capabilities.vision,
                web = childWeb, webPacing = { pace.pagePacing() }, webPlacePace = { PlacePace.of(catalog.sitePace(it)) },
                webIdleScroll = { IdleScroll(Random.Default) },
                appPacing = { pace.appPacing() }, appTempo = { pace.of(it).tempo }, appCapped = { pace.capped(it) }, appIdleScroll = { IdleScroll(Random.Default) },
                vision = visionService, imageOps = BitmapImageOps,
                sandbox = sandbox, workspace = { workspaceKey.wire }, runSpec = childSpec,
                conversationId = conversationId, inlineScreen = speed.inlineScreen,
                stableRefs = speed.inlineScreen, deepLinks = speed.deepLinks,
                adaptiveVision = speed.adaptiveVision,
                // 子代理也能搜、能不开浏览器读网页:并行查资料时不必都退回浏览器
                webSearch = searchSettings.service(), webFetch = searchSettings.fetch(),
                miniapps = miniApps)
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                // 子任务跟着询问 / 自主;询问时它也过关卡,子任务里花钱的一步一律不做
                confirmations = runApproval.gate(), approvals = runApproval, autonomous = runApproval.startedAutonomous,
                promptTransform = { promptHook.transform(it) },
                // 子任务也操作手机(一次只派一个时,见 SpawnAgent):和主任务同一道每步关卡,也不碰 Mika 自己的界面
                gate = gate?.let { g -> stepGate(ph, g) { childTools.surface } } ?: {}, selfPackage = service.packageName,
                reviewFinalAnswer = false, flags = speed, outwardPacing = pace.outwardPacing(), personaLabel = personaLabel)
        },
        store = (service.application as MikaApp).childRuns,
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    // 自身端口:只给手机上的 UI 主任务;子任务、条件检查、定时、渠道、MCP 都没有。
    // 状态只读工具一直给;操作类工具等用户打开「允许 Mika 操作自己的界面」。
    val selfPort = if (allowed.selfPort && !conditionCheck) {
        (service.application as? MikaApp)?.let { app -> com.wangzan101.mika.self.AndroidSelfPort(app, conversationId, key) }
    } else null
    val deviceImports = if (allowed.deviceImports && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val folders = if (allowsFolderGrants(sandbox.status(), runSpec)) sandbox.folderFiles as? GrantedFolderFiles else null
    // 相册里找到的文件复制进工作区:读媒体同一项权限,定时、渠道任务也能用
    val mediaImports = deviceImports ?: if (!runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val tools = toolDispatcher(accessedPhone, model.capabilities.vision, catalog, recordFrames = true,
        vision = visionService,
        phoneData = (service.application as MikaApp).phoneData.takeIf { !conditionCheck },
        mediaImporter = mediaImports?.takeIf { !conditionCheck }?.let { imports ->
            val phoneData = (service.application as MikaApp).phoneData
            com.wangzan101.mika.core.cap.phonedata.MediaImporter { id, workspace ->
                val (uri, name) = phoneData.mediaSource(id)
                imports.fromMedia(uri.toString(), name, workspace) {
                    service.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(id)
                }
            }
        },
        phoneCalls = (service.application as MikaApp).callPort.takeIf {
            !conditionCheck && (service.application as MikaApp).calls.settings.state.value.enabled
        },
        // settings_list、settings_set 一直给;能改的只有 SelfConfigImpl 列出的几项可逆偏好
        selfConfig = com.wangzan101.mika.settings.SelfConfigImpl(FeatureFlags.get(service)),
        stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen,
        adaptiveVision = speed.adaptiveVision,
        deepLinks = speed.deepLinks, memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
        taskMemory = taskMemory,
        utterances = utterances, conversationId = conversationId,
        web = web,
        // 同一个网站一页一页看:操作节奏选了慢一些的档位时换页前补足停留;「快」只等页面加载完
        webPacing = { pace.pagePacing() },
        // 停留时像人一样把页面轻轻滚几下
        webIdleScroll = { IdleScroll(Random.Default) },
        // 在 App 里一步一步操作:动作之间停一会儿,限制浏览快慢的 App 停得更久、屏数有上限
        // (全局档位 + 设置里的按应用覆盖)
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        // 上传只认当前工作区里的普通文件(与沙箱同一套路径规则);技能目录、工作区外一律越界
        workspacePath = web?.let { { p: String -> sandbox.uploadCheck(workspaceKey, p) } },
        // 同项目对话共用 p:<projectId>,其余按对话隔离
        sandbox = sandbox, workspace = { workspaceKey.wire },
        deviceFiles = deviceImports?.takeIf { allowsDeviceFiles(runSpec) }?.let { imports ->
            AndroidDeviceFiles(phoneServices.hub, com.wangzan101.mika.settings.DeviceDirectoryStore.get(service), imports, folders)
        },
        audio = audioPort,
        image = imagePort,
        // 存相册由用户在对话里说，不另外确认；张数内部固定
        imageSaveEnabled = true,
        imageAskBeforeSave = false,
        imageMaxPerTask = com.wangzan101.mika.settings.ImageSettingsState.MAX_PER_TASK,
        video = videoPort,
        videoGeneration = videoGenerationPort,
        // 时长、比例、清晰度由模型每次按用户的话传;这里只是没说时的兜底
        videoMaxPerTask = com.wangzan101.mika.settings.VideoSettingsState.MAX_PER_TASK,
        videoDurationSec = com.wangzan101.mika.settings.VideoSettingsState.DEFAULT_DURATION_SEC,
        videoAspect = com.wangzan101.mika.settings.VideoSettingsState.DEFAULT_ASPECT,
        videoResolution = com.wangzan101.mika.settings.VideoSettingsState.DEFAULT_RESOLUTION,
        transcribeProvider = ::transcribePort,
        // 存音频和存图片一样:用户在对话里叫存就存,不另外确认
        audioSaveEnabled = true,
        audioAskBeforeSave = false,
        audioSpeakTool = audioSettings.state.value.speakTool,
        onSandboxCommand = { phoneRuntime.sandboxNote(StatusCopy.sandboxCommand(it, phoneRuntime.sandboxOnline())) },
        onSandboxProgress = { phoneRuntime.sandboxNote(StatusCopy.sandboxProgress(it, phoneRuntime.sandboxOnline())) },
        onSandboxPreparing = { phoneRuntime.sandboxNote(StatusCopy.RUNTIME_PREPARING) },
        onSandboxScript = { phoneRuntime.sandboxNote(StatusCopy.sandboxScript(phoneRuntime.sandboxOnline())) },
        imageOps = BitmapImageOps, runSpec = runSpec,
        userScreens = userScreens,
        // 定时计划:手机上和消息渠道里都能建;渠道里建的记下渠道,到点结果发回那里
        scheduleTrigger = when {
            !allowed.schedule -> null
            provenance.origin != RunOrigin.Channel -> { trigger -> TriggerRuntime.schedule(service, trigger) }
            else -> channelPeer?.let { peer -> { trigger -> TriggerRuntime.schedule(service, trigger.copy(channelPeer = peer)) } }
        },
        scheduleAdmin = if (allowed.scheduleAdmin) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        // 用户要求时写下或改写个人技能(和自学收下的放在同一处,设置里立刻能看到)
        personalSkills = memoryRuntime.skills(),
        // 用户在对话里给链接时导入别人的技能(进待确认)
        skillFetch = com.wangzan101.mika.skills.SkillSources.fetch,
        // 这个对话之前几轮的运行记录(只读;history_read 只认 runSpec 里这个对话的轮次)
        runRecords = (service.application as MikaApp).runRecords.reader(),
        // 这两天的通知原文和存着的各天、各周、各月的归纳(主动能力攒下的):给机主自己的任务;主动能力没开时不去碰它
        notices = if (allowed.notices && !conditionCheck && FeatureFlags.get(service).proactive()) {
            (service.application as MikaApp).proactive.noticeSource()
        } else null,
        // 机主结果推送:机主绑了渠道就给机主自己的任务,发不发由模型按用户的话定;绑定快照、复查与同文幂等都在发送器一侧
        channelOwner = if (allowed.channelOwner && !conditionCheck) {
            AndroidChannelOwnerPort(service.application as MikaApp, key).takeIf { it.channels().isNotEmpty() }
        } else null,
        mcpServers = mcpEndpoints(),
        // 仅用户明确配置并启用时提供通用搜索;否则继续用浏览器搜索。
        webSearch = searchSettings.service(),
        // 不开浏览器读网页:一直给(直接取);网页搜索选了 Ollama 时先经 Ollama 取
        webFetch = searchSettings.fetch(),
        // 已 root 的手机上用户打开了「允许 Mika 执行 root 命令」才登记 root 工具(子任务、条件检查不给)
        root = phoneServices.shellManager.root.takeIf { !conditionCheck && it.commandsAllowed() }
            ?.let { r -> RootCommands(RootShell::su, r::commandsAllowed) { a -> if (a == null) r.suGone() else r.commandsDenied(a) } },
        // 看/操作 Mika 自己:有自身端口(手机 UI 主任务)就都给
        self = selfPort,
        selfOperate = selfPort,
        pluginTools = pluginTools, pluginScriptRunner = pluginRunner,
        pluginArgsDir = java.io.File(service.cacheDir, "plugin-args"),
        miniapps = miniApps,
        // 设置里登录了 ChatGPT Skydive、这台手机开得了 WebRTC 才给(条件检查、子任务不给)
        skydive = skydivePort(conditionCheck || provenance.origin == RunOrigin.Child))
    dispatcher = tools
    tools.manualControl = manualControl
    manualTargetNow = target@{
        if (stopPressed || job?.isActive != true || takeover?.handedOver == true) return@target null
        val frame = runState._frames.value ?: return@target null
        if (dispatcher?.surface == WEB) {
            val stack = webStack ?: return@target null
            val tab = stack.pool.current(key) ?: return@target null
            if (!runState._webOpen.value || stack.handedOver || stack.onBorrowedTab) return@target null
            TaskRun.ManualTarget(stack.screen, "web:${tab.id}", frame.width, frame.height, stack.host.width, stack.host.height)
        } else {
            val p = phone ?: return@target null
            val display = p.display.current ?: return@target null
            if (runState._webOpen.value || !a.previewAllowed()) return@target null
            TaskRun.ManualTarget(accessedPhone, "phone:${display.displayId}", frame.width, frame.height, display.width, display.height)
        }
    }
    side.launch { manualControl.state.collect { loop?.state?.value?.let(::publish) } }
    return RunTools(runApproval, promptHook, tools)
}

/** 这个任务的 Skydive 入口:登录了且手机支持才有。 */
private fun TaskRun.skydivePort(excluded: Boolean): com.wangzan101.mika.core.cap.phone.skydive.SkydivePort? {
    if (excluded) return null
    val store = com.wangzan101.mika.settings.SkydiveAccountStore.get(service)
    if (store.account.value == null || !com.wangzan101.mika.cap.phone.skydive.AndroidSkydivePort.supported(service)) return null
    return com.wangzan101.mika.cap.phone.skydive.AndroidSkydivePort(
        service, com.wangzan101.mika.settings.ProviderStore.shortHttp,
        display = { phone?.display?.current },
        credentials = { fresh -> store.tokens.get(fresh) },
    )
}
