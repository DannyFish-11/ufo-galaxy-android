package com.wangzan101.mika.calls.ui

import androidx.activity.compose.BackHandler
import com.wangzan101.mika.ui.theme.LocalSkinBackdrop
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.calls.*
import com.wangzan101.mika.ui.NavSlide
import com.wangzan101.mika.ui.components.PlainListTheme
import com.wangzan101.mika.ui.components.*
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSpace
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.LocalMikaColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import com.wangzan101.mika.chat.ui.readiness
import com.wangzan101.mika.memory.ui.Row
import com.wangzan101.mika.settings.ui.models.Page

/** The current call and receiving controls come first; the rest expands without changing pages. */
@Composable
fun CallSettingsScreen(runtime: CallRuntime, onInstructions: (() -> Unit)? = null, onBack: () -> Unit,
    standalone: Boolean = false, onHelperSetup: () -> Unit = {}, onAbout: () -> Unit = {},
    initialHistoryCallId: String? = null,
    updateAvailable: Boolean = false, focusRequest: Int = 0, onOpenVoiceCatalog: () -> Unit = {},
    openStandbyChecklist: Boolean = false, onStandbyChecklistOpened: () -> Unit = {},
    /** 缺电话、通知、电池这类系统权限时跳到设置 › 权限那一行(SettingsFocusKey)。 */
    onOpenPermission: ((String) -> Unit)? = null) {
    var instructionsOpen by rememberSaveable { mutableStateOf(false) }
    var templatesOpen by rememberSaveable { mutableStateOf(false) }
    var personaOpen by rememberSaveable { mutableStateOf(false) }
    var voiceProfilesOpen by rememberSaveable { mutableStateOf(false) }
    var handledFocusRequest by rememberSaveable { mutableIntStateOf(0) }
    val workspaceState = rememberSaveableStateHolder()
    val taskDraft = rememberSaveable(saver = CallTaskDraft.Saver) { CallTaskDraft() }
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0 && focusRequest != handledFocusRequest) {
            instructionsOpen = false
            templatesOpen = false
            personaOpen = false
            voiceProfilesOpen = false
            handledFocusRequest = focusRequest
        }
    }
    // 待命通知「去处理」:先回到工作台,由工作台打开已有的待命检查页
    LaunchedEffect(openStandbyChecklist) {
        if (openStandbyChecklist) {
            instructionsOpen = false
            templatesOpen = false
            personaOpen = false
            voiceProfilesOpen = false
        }
    }
    // 这里的子页都不是导航路由,系统返回键要先关子页,不能直接退出整个电话页
    BackHandler(enabled = voiceProfilesOpen || instructionsOpen || templatesOpen || personaOpen) {
        voiceProfilesOpen = false
        instructionsOpen = false
        templatesOpen = false
        personaOpen = false
    }
    // 电话几页用简约列表:浅灰页面、纯白分组、图标不垫底块
    val subPage = when {
        voiceProfilesOpen && runtime.realtimeMigrated -> 1
        voiceProfilesOpen -> 2
        instructionsOpen -> 3
        templatesOpen -> 4
        personaOpen -> 5
        else -> 0
    }
    PlainListTheme {
        NavSlide(subPage, depth = { if (it == 0) 0 else 1 }) { page ->
            when (page) {
                // 迁移后旧的配置页不再用:在这里从语音目录里选通话用的实时模型,新增/编辑去目录
                1 -> CallVoiceScreen(
                    runtime, onBack = { voiceProfilesOpen = false }, onOpenServices = onOpenVoiceCatalog,
                )
                2 -> CallVoiceProfilesScreen(runtime) { voiceProfilesOpen = false }
                3 -> CallInstructionsScreen(runtime.instructions) { instructionsOpen = false }
                4 -> CallTemplatesScreen(runtime.templates) { templatesOpen = false }
                5 -> CallPersonaScreen(runtime.personas) { personaOpen = false }
                else -> workspaceState.SaveableStateProvider("call-workspace") {
                    CallSettingsWorkspace(runtime, taskDraft, onBack, onInstructions ?: { instructionsOpen = true },
                        { voiceProfilesOpen = true }, { templatesOpen = true }, { personaOpen = true }, standalone, onHelperSetup, onAbout, updateAvailable, focusRequest, initialHistoryCallId,
                        openStandbyChecklist, onStandbyChecklistOpened, onOpenPermission)
                }
            }
        }
    }
}

@Composable
private fun CallSettingsWorkspace(
    runtime: CallRuntime, taskDraft: CallTaskDraft,
    onBack: () -> Unit, onInstructions: () -> Unit, onVoiceProfiles: () -> Unit, onTemplates: () -> Unit,
    onPersona: () -> Unit,
    standalone: Boolean, onHelperSetup: () -> Unit, onAbout: () -> Unit, updateAvailable: Boolean,
    focusRequest: Int,
    initialHistoryCallId: String?,
    openStandbyChecklist: Boolean,
    onStandbyChecklistOpened: () -> Unit,
    onOpenPermission: ((String) -> Unit)?,
) {
    val config by runtime.settings.state.collectAsState()
    val state by runtime.state.collectAsState()
    val history by runtime.history.collectAsState()
    val persona by runtime.personas.state.collectAsState()
    val instructionRows by runtime.instructions.items.collectAsState()
    LaunchedEffect(runtime) { withContext(Dispatchers.IO) { runCatching { runtime.instructions.load() } } }
    val activeInstructions = instructionRows.count { it.enabled && (it.expiresAtMs == null || it.expiresAtMs > System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var controlBusy by remember { mutableStateOf(false) }
    var settingsBusy by remember { mutableStateOf(false) }
    var lastAction by remember { mutableIntStateOf(0) }
    var lastActionWasLockedDial by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<CallActionResult?>(null) }
    var tab by rememberSaveable { mutableStateOf(if (initialHistoryCallId != null) CallWorkspaceTab.History else CallWorkspaceTab.Receive) }
    LaunchedEffect(initialHistoryCallId) {
        if (initialHistoryCallId != null) tab = CallWorkspaceTab.History
    }
    val tabStates = rememberSaveableStateHolder()
    var liveNavigation by remember { mutableIntStateOf(0) }
    var handledLiveNavigation by remember { mutableIntStateOf(0) }
    var handledFocusRequest by rememberSaveable { mutableIntStateOf(0) }
    var taskNavigation by rememberSaveable { mutableIntStateOf(0) }
    var handledTaskNavigation by rememberSaveable { mutableIntStateOf(0) }
    var pendingReuse by remember { mutableStateOf<Pair<String, CallTaskBrief>?>(null) }
    var dialog by rememberSaveable { mutableStateOf<CallDialog?>(null) }
    var audioOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var checklistOpen by rememberSaveable { mutableStateOf(false) }
    val idle = state.phase == CallPhase.IDLE
    val pendingLockedDial = state.lockedDialRequestId
    val failureText = stringResource(R.string.calls_action_failed)
    val settingsErrorText = stringResource(R.string.calls_device_system_settings_failed)
    val device = rememberCallDeviceControls(runtime, onOpenPermission) { feedback = CallActionResult(false, settingsErrorText) }
    val ready = state.manualReady && device.readiness.phoneAllowed && device.readiness.callNotificationsAllowed
    val canStartStandby = state.autoAnswerReady && config.autoAnswer && idle && pendingLockedDial == null &&
        device.readiness.standbyNotificationsAllowed && !busy && !controlBusy && !settingsBusy

    LaunchedEffect(focusRequest) {
        if (focusRequest > 0 && focusRequest != handledFocusRequest) {
            tab = CallWorkspaceTab.Receive
            liveNavigation++
            handledFocusRequest = focusRequest
        }
    }
    // 待命受阻的通知只展开已有的待命检查页(原因与去设置都在那里);通话或锁屏拨号进行中不打断
    // 待命受阻的通知只展开已有的待命检查页(原因与去设置都在那里);通话或锁屏拨号进行中不打断。
    // 一次性请求:处理完就清,之后再进电话页不会重开。
    LaunchedEffect(openStandbyChecklist) {
        if (!openStandbyChecklist) return@LaunchedEffect
        if (idle && pendingLockedDial == null) {
            audioOpen = false
            settingsOpen = false
            dialog = null
            checklistOpen = true
        }
        onStandbyChecklistOpened()
    }

    fun perform(priority: Boolean = false, lockedDial: Boolean = false, action: suspend () -> CallActionResult) {
        if (if (priority) controlBusy else busy || controlBusy) return
        if (priority) controlBusy = true else busy = true
        val sequence = ++lastAction
        lastActionWasLockedDial = lockedDial
        feedback = null
        scope.launch {
            try {
                val result = action()
                if (sequence == lastAction) feedback = result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (sequence == lastAction) feedback = CallActionResult(false, failureText)
            } finally {
                if (priority) controlBusy = false else busy = false
            }
        }
    }

    suspend fun save(change: (CallConfig) -> CallConfig): Boolean {
        if (settingsBusy) return false
        settingsBusy = true
        return try {
            withContext(Dispatchers.IO) {
                synchronized(runtime.settings) { runtime.settings.save(change(runtime.settings.state.value)) }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            feedback = CallActionResult(false, failureText)
            false
        } finally {
            settingsBusy = false
        }
    }

    val prepare: () -> Unit = {
        perform {
            if (!runtime.settings.state.value.enabled && !save { it.copy(enabled = true) }) {
                CallActionResult(false, failureText)
            } else runtime.prepare()
        }
    }
    val startStandby: () -> Unit = { perform { runtime.startBackgroundStandby() } }
    fun reuse(number: String, brief: CallTaskBrief) {
        taskDraft.fill(number, brief)
        tab = CallWorkspaceTab.Task
        taskNavigation++
    }

    fun openDeviceSettings() {
        checklistOpen = true
    }

    val canConfigure = idle && pendingLockedDial == null && !busy && !controlBusy && !settingsBusy
    val voiceSummary = callVoiceSummary(runtime)
    val missing = callSetupMissing(config, state, device.readiness, runtime.activeVoiceProfile().credentialsConfigured)
    if (audioOpen) {
        BackHandler { audioOpen = false }
        CallAudioScreen(
            config, state.audioDetail?.display(), canConfigure,
            onMode = { mode -> scope.launch { save { it.copy(audioMode = mode, audioCheckFailed = false) } } },
            onBack = { audioOpen = false },
        )
        return
    }
    if (checklistOpen) {
        BackHandler { checklistOpen = false }
        CallChecklistPage(
            missing, config, state, device, voiceSummary, canConfigure, canStartStandby,
            onBack = { checklistOpen = false }, onVoice = onVoiceProfiles, onPrepare = prepare,
            onHelper = onHelperSetup, onStartStandby = startStandby, onAudio = { audioOpen = true },
        )
        return
    }
    if (settingsOpen) {
        BackHandler { settingsOpen = false }
        Page(stringResource(R.string.calls_settings_title), onBack = { settingsOpen = false }) {
            feedback?.takeIf { idle }?.let { CallFeedback(it) }
            CallPreferencesPage(
                config, state, voiceNeedsChange = CallSetupStep.Voice in missing,
                canConfigure = canConfigure, voiceSummary = voiceSummary,
                stopBusy = controlBusy || settingsBusy,
                onStop = { perform(priority = true) { runtime.stop() } },
                onVoiceProfiles = onVoiceProfiles,
                onDefaultSim = { id -> scope.launch { save { it.copy(defaultOutgoingSimId = id) } } },
                onSummaryEnabled = { enabled -> scope.launch { save { it.copy(summaryEnabled = enabled) } } },
                onRecordAudio = { enabled -> scope.launch { save { it.copy(recordAudio = enabled) } } },
            )
        }
        return
    }

    PageBackground(Modifier.testTag("call-settings")) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            if (standalone) TopBar(stringResource(R.string.app_name), MikaIcons.Gear, { settingsOpen = true },
                stringResource(R.string.calls_settings_title), right = {
                    BarIconButton(MikaIcons.Info, stringResource(R.string.about_check), onAbout, badge = updateAvailable)
                })
            else TopBar(stringResource(R.string.calls_title), MikaIcons.Back, onBack, stringResource(R.string.back), right = {
                BarIconButton(MikaIcons.Gear, stringResource(R.string.calls_settings_title), { settingsOpen = true })
            })
            if (!idle) {
                val callId = state.callId
                CurrentCallCard(
                    state = state, feedback = feedback,
                    canAnswer = ready && !busy && !controlBusy && callId != null && state.canAnswer,
                    canControl = !controlBusy && callId != null,
                    modifier = Modifier.padding(horizontal = MikaSpace.Page),
                    onAnswer = { callId?.let { perform { runtime.answer(it) } } },
                    onHangup = { callId?.let { perform(priority = true) { runtime.hangup(it) } } },
                    onTakeover = {
                        if (callId != null) perform(priority = true) {
                            withContext(Dispatchers.Main.immediate) {
                                val current = runtime.state.value
                                if (current.callId == callId && current.canTakeOver) runtime.takeover()
                                else CallActionResult(false, failureText)
                            }
                        }
                    },
                    onCancelAuto = { callId?.let { perform(priority = true) { runtime.cancelAutoAnswer(it) } } },
                    onSendDtmf = { expectedCallId, digits -> runtime.sendDtmf(expectedCallId, digits) },
                    onTranscript = {
                        tab = CallWorkspaceTab.Receive
                        liveNavigation++
                    },
                )
            }
            if (pendingLockedDial != null) {
                CallLockedDialPendingRow(state, enabled = !controlBusy) {
                    perform(priority = true, lockedDial = true) { runtime.cancelLockedDial(pendingLockedDial) }
                }
            }
            CallWorkspaceTabs(tab) { tab = it }
            tabStates.SaveableStateProvider(tab.name) {
                val scroll = rememberScrollState()
                LaunchedEffect(tab, liveNavigation, taskNavigation) {
                    when (tab) {
                        CallWorkspaceTab.Receive -> if (liveNavigation != handledLiveNavigation) {
                            scroll.scrollTo(0)
                            handledLiveNavigation = liveNavigation
                        }
                        CallWorkspaceTab.Task -> if (taskNavigation != handledTaskNavigation) {
                            scroll.scrollTo(0)
                            handledTaskNavigation = taskNavigation
                        }
                        CallWorkspaceTab.History -> Unit
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                        .padding(horizontal = MikaSpace.Page).padding(top = 8.dp, bottom = 24.dp)
                        .testTag("call-page-" + tab.name.lowercase()),
                ) {
                    val visibleFeedback = feedback?.takeIf {
                        idle && !(lastActionWasLockedDial && it.ok && state.lockedDialDetail != null)
                    }
                    if (tab == CallWorkspaceTab.Task && idle && pendingLockedDial == null && visibleFeedback == null) {
                        state.lockedDialDetail?.let { FooterNote(it.display()) }
                    }
                    if (tab != CallWorkspaceTab.Task) visibleFeedback?.let { CallFeedback(it) }
                    when (tab) {
                        CallWorkspaceTab.Receive -> CallReceivePage(
                            config, state, ready, missing,
                            controlsEnabled = !settingsBusy && !controlBusy && (!busy || config.autoAnswer),
                            canStartStandby = canStartStandby,
                            standbyNeedsSetup = ready && !device.readiness.standbyNotificationsAllowed,
                            onSetup = ::openDeviceSettings,
                            onToggle = { checked ->
                                scope.launch {
                                    if (save { it.copy(autoAnswer = checked) } && checked &&
                                        device.readiness.standbyNotificationsAllowed) startStandby()
                                }
                            },
                            onStartStandby = startStandby,
                            onRules = { dialog = CallDialog.Rules },
                            onBypass = { dialog = CallDialog.Bypass },
                            onProfile = { dialog = CallDialog.Profile }.takeIf { canConfigure },
                            onResume = { perform(priority = true) { runtime.resumeAutoAnswer() } },
                            onInstructions = onInstructions,
                            onPersona = onPersona,
                            personaSummary = personaSummary(persona),
                            instructionsCount = activeInstructions,
                        )
                        CallWorkspaceTab.Task -> {
                            if (missing.isNotEmpty()) CallReadyCard(missing, config, false, ::openDeviceSettings)
                            CallTaskScreen(
                            taskDraft, config, state, ready,
                            editable = pendingLockedDial == null && !busy && !controlBusy,
                            canDial = idle && pendingLockedDial == null && !busy && !controlBusy,
                            feedback = visibleFeedback, onSetup = ::openDeviceSettings,
                            voiceSummary = voiceSummary,
                            voiceBriefing = rememberCallVoiceBriefing(
                                runtime, taskDraft,
                                allowed = ready && idle && pendingLockedDial == null && !busy && !controlBusy,
                                profile = runtime.activeVoiceProfile(),
                            ) { submission ->
                                perform { runtime.dial(submission.number, simId = submission.simId, task = submission.brief) }
                            },
                            onConfirm = { submission ->
                                perform {
                                    runtime.dial(submission.number, simId = submission.simId, task = submission.brief)
                                }
                            },
                            onConfirmLocked = { submission ->
                                perform(lockedDial = true) {
                                    runtime.queueLockedDial(submission.number, simId = submission.simId, task = submission.brief)
                                }
                            },
                            templates = runtime.templates, onTemplates = onTemplates,
                            )
                        }
                        CallWorkspaceTab.History -> {
                            CallHistorySection(
                                history, state.historyWriteFailed, onMark = runtime::setHistoryHandled, onDelete = runtime::deleteHistory,
                                onRetrySummary = runtime::retrySummary,
                                onSaveDraft = runtime::saveFollowUpDraft,
                                focusRecordId = initialHistoryCallId,
                                onClear = runtime::clearHistory,
                                recordings = remember(runtime) {
                                    CallRecordingAccess(runtime.recordings::exists, runtime.recordings::decryptTo, runtime.records::deleteRecording)
                                },
                                onReuseTask = if (pendingLockedDial != null || busy || controlBusy) null else { number, brief ->
                                    if (taskDraft.hasContent) pendingReuse = number to brief else reuse(number, brief)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingReuse?.let { (number, brief) ->
        MikaDialog(
            onDismissRequest = { pendingReuse = null },
            title = { Text(stringResource(R.string.calls_task_replace_title)) },
            text = { Text(stringResource(R.string.calls_task_replace_note)) },
            confirmButton = {
                TextButton(enabled = !busy && !controlBusy, onClick = { pendingReuse = null; reuse(number, brief) }) {
                    Text(stringResource(R.string.calls_task_replace_action))
                }
            },
            dismissButton = { TextButton(onClick = { pendingReuse = null }) { Text(stringResource(R.string.calls_cancel)) } },
        )
    }

    when (dialog) {
        CallDialog.Rules, CallDialog.Bypass -> {
            val personal = dialog == CallDialog.Bypass
            CallNumberRuleEditor(config, personal, onDismiss = { dialog = null }) { mode, numbers, types, delay ->
                save { latest ->
                    if (personal) latest.copy(bypassIncomingNumbers = numbers)
                    else latest.copy(incomingScope = mode, allowedCallTypes = types, allowedIncomingNumbers = numbers, autoAnswerDelaySeconds = delay)
                }
            }
        }
        CallDialog.Profile -> CallGreetingDialog(config, onDismiss = { dialog = null }, onSave = { greeting ->
            save { latest -> latest.copy(greeting = greeting) }
        })
        null -> Unit
    }
}

private enum class CallDialog { Rules, Bypass, Profile }

private enum class CallWorkspaceTab(val label: Int) {
    Receive(R.string.calls_nav_receive), Task(R.string.calls_nav_task), History(R.string.calls_tab_history),
}

@Composable
private fun CallWorkspaceTabs(selected: CallWorkspaceTab, onSelect: (CallWorkspaceTab) -> Unit) {
    // 分段控件选中的一段要白色浮起;电话页的分组底是浅灰,这里用回全局配色
    CompositionLocalProvider(LocalMikaColors provides callTabColors()) {
        SegmentedControl(
            CallWorkspaceTab.entries.map { stringResource(it.label) }, selected.ordinal,
            { onSelect(CallWorkspaceTab.entries[it]) },
            Modifier.padding(horizontal = MikaSpace.Page).padding(top = 4.dp, bottom = 4.dp),
            tags = CallWorkspaceTab.entries.map { "call-tab-" + it.name.lowercase() },
        )
    }
}

/** 全局配色(未换成电话配色前的那套)。 */
@Composable
private fun callTabColors() = if (MikaTheme.colors.isDark) com.wangzan101.mika.ui.theme.DarkColors
    else com.wangzan101.mika.ui.theme.LightColors

@Composable
internal fun CallFeedback(result: CallActionResult) {
    FooterNote(result.text.display(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (result.ok) MikaTheme.colors.ink3 else MaterialTheme.colorScheme.error)
}

@Composable
internal fun CurrentCallCard(
    state: CallRuntimeState,
    feedback: CallActionResult?,
    canAnswer: Boolean,
    canControl: Boolean,
    modifier: Modifier = Modifier,
    onAnswer: () -> Unit,
    onHangup: () -> Unit,
    onTakeover: () -> Unit,
    onCancelAuto: () -> Unit,
    onTranscript: () -> Unit,
    onSendDtmf: (suspend (String, String) -> CallActionResult)? = null,
) {
    var showActiveTask by rememberSaveable(state.callId) { mutableStateOf(false) }
    if (showActiveTask && state.activeTask != null) {
        val task = state.activeTask
        MikaDialog(
            onDismissRequest = { showActiveTask = false },
            title = { Text(stringResource(R.string.calls_record_brief)) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.goal)
                    task.questions.forEach { Text("• $it") }
                    if (task.context.isNotBlank()) Text(task.context)
                    if (task.constraints.isNotBlank()) Text(task.constraints)
                }
            },
            confirmButton = { TextButton(onClick = { showActiveTask = false }) { Text(stringResource(R.string.calls_collapse)) } },
            modifier = Modifier.testTag("call-active-task-dialog"),
        )
    }
    var keypadCallId by remember { mutableStateOf<String?>(null) }
    val canUseKeypad = state.phase == CallPhase.ACTIVE && state.canSendDtmf && state.callId != null && onSendDtmf != null
    LaunchedEffect(state.callId, state.phase, canUseKeypad) {
        if (!canUseKeypad || keypadCallId != state.callId) keypadCallId = null
    }
    if (canUseKeypad && keypadCallId == state.callId) key(keypadCallId) {
        CallDtmfKeypadDialog(checkNotNull(keypadCallId), { keypadCallId = null }, checkNotNull(onSendDtmf), state.dtmfBusy)
    }

    val cancelAuto = state.autoAnswerStage == CallAutoAnswerStage.COUNTDOWN ||
        state.autoAnswerStage == CallAutoAnswerStage.PREPARING
    val ringing = state.phase == CallPhase.RINGING && state.autoAnswerStage != CallAutoAnswerStage.ANSWERING
    val cancelManual = ringing && state.canTakeOver && !cancelAuto
    val showTakeover = state.canTakeOver && !cancelAuto && !ringing
    val phase = when (state.autoAnswerStage) {
        CallAutoAnswerStage.COUNTDOWN -> state.autoAnswerRemainingSeconds?.let {
            stringResource(R.string.calls_auto_countdown, it)
        } ?: stringResource(R.string.calls_answer_pending)
        CallAutoAnswerStage.PREPARING -> stringResource(R.string.calls_auto_preparing)
        CallAutoAnswerStage.ANSWERING -> stringResource(R.string.calls_auto_answering)
        else -> if (state.aiActive) stringResource(R.string.calls_ai_active) else phaseLabel(state.phase)
    }
    MikaCard(modifier.padding(bottom = 6.dp).testTag("call-current")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconTile(MikaIcons.Phone, if (state.aiActive || cancelAuto) TileTone.Accent else TileTone.Neutral)
                Column(Modifier.weight(1f)) {
                    Text(phase, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val party = state.number?.let { "\u2066$it\u2069" }
                        ?: stringResource(R.string.calls_unknown_number).takeIf { state.direction == CallDirection.INCOMING }
                    val direction = state.direction?.let { directionLabel(it) }
                    val subtitle = listOfNotNull(direction, party).joinToString(" · ")
                    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MikaTheme.colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (state.aiActive || state.liveTranscript.isNotEmpty()) {
                    IconButton(onClick = onTranscript, modifier = Modifier.testTag("call-current-transcript")) {
                        Icon(MikaIcons.Message, contentDescription = stringResource(R.string.calls_live_transcript),
                            tint = MikaTheme.colors.accent)
                    }
                }
            }
            if (state.aiActive) state.voiceStage?.let { CallVoiceStageRow(it, Modifier.padding(start = 46.dp)) }
            state.liveTranscript.lastOrNull { it.text.isNotBlank() }?.let { latest ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(MikaShapes.Chip)
                        .background(MikaTheme.colors.fill)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("call-current-latest"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(callTranscriptSpeakerLabel(latest.role)),
                        style = MaterialTheme.typography.labelMedium, color = MikaTheme.colors.ink3,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 80.dp))
                    Text(latest.text, style = MaterialTheme.typography.bodySmall, color = MikaTheme.colors.ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            }
            if (ringing || showTakeover || cancelAuto || state.canHangUp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (ringing || showTakeover) {
                        val action = when {
                            cancelManual -> Triple(R.string.calls_cancel_ai_answer, onTakeover, "call-cancel-ai-answer")
                            showTakeover -> Triple(R.string.calls_takeover, onTakeover, "call-takeover")
                            else -> Triple(R.string.calls_answer, onAnswer, "call-answer")
                        }
                        MikaButton(stringResource(action.first), action.second,
                            Modifier.weight(1.25f).testTag(action.third),
                            enabled = if (cancelManual || showTakeover) canControl else canAnswer, maxLines = 2)
                    }
                    if (cancelAuto) MikaButton(stringResource(R.string.calls_auto_cancel), onCancelAuto,
                        Modifier.weight(1.25f).testTag("call-cancel-auto"),
                        kind = ButtonKind.Secondary, enabled = canControl, maxLines = 2)
                    if (state.canHangUp) TextButton(onClick = onHangup, enabled = canControl,
                        modifier = Modifier.weight(.85f).heightIn(min = 48.dp).testTag("call-hangup"),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    ) { Text(stringResource(R.string.calls_hangup), textAlign = TextAlign.Center,
                        color = if (canControl) MaterialTheme.colorScheme.error else MikaTheme.colors.ink3) }
                }
            }
            if (canUseKeypad) TextButton(
                onClick = { keypadCallId = state.callId }, enabled = canControl && !state.dtmfBusy,
                modifier = Modifier.testTag("call-dtmf-open"),
            ) { Text(stringResource(R.string.calls_dtmf_title)) }
            state.activeTask?.let { task ->
                TextButton(onClick = { showActiveTask = true }, modifier = Modifier.testTag("call-active-task")) {
                    Text(stringResource(R.string.calls_record_brief) + ": " + task.goal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            feedback?.let {
                Text(it.text.display(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (it.ok) MikaTheme.colors.ink3 else MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun LiveCallTranscript(callId: String?, lines: List<CallTranscriptLine>) {
    var expanded by rememberSaveable(callId) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.calls_live_transcript), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (lines.size > 3) TextButton(onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.calls_collapse else R.string.calls_expand))
        }
    }
    if (lines.isEmpty()) {
        Text(stringResource(R.string.calls_live_waiting), style = MaterialTheme.typography.bodySmall, color = MikaTheme.colors.ink3)
    } else Column(Modifier.testTag("call-live-transcript"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (if (expanded) lines else lines.takeLast(3)).forEach { line ->
            CallTranscriptText(line)
        }
    }
}

@Composable
internal fun CallReceivePage(
    config: CallConfig, state: CallRuntimeState, ready: Boolean, missing: List<CallSetupStep>, controlsEnabled: Boolean,
    canStartStandby: Boolean, standbyNeedsSetup: Boolean,
    onSetup: () -> Unit, onToggle: (Boolean) -> Unit, onRules: () -> Unit, onBypass: () -> Unit,
    onProfile: (() -> Unit)?,
    onResume: () -> Unit, onInstructions: () -> Unit, onStartStandby: () -> Unit,
    onPersona: (() -> Unit)? = null,
    personaSummary: String = "",
    /** 在用的交代有几条(开着、没过期),写在「给 AI 交代」行尾;0 条不写。 */
    instructionsCount: Int = 0,
) {
    // 都准备好了就不再占一张卡;缺什么才在顶上提示
    if (missing.isNotEmpty()) CallReadyCard(missing, config, standby = false, onOpen = onSetup)
    if (state.aiActive || state.liveTranscript.isNotEmpty()) {
        GroupCard {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LiveCallTranscript(state.callId, state.liveTranscript)
            }
        }
    }
    val autoLabel = stringResource(R.string.calls_auto_answer)
    val canTurnOn = ready && state.phase == CallPhase.IDLE && config.hasIncomingSelection
    val paused = state.autoAnswerStage == CallAutoAnswerStage.PAUSED
    // 默认接陌生号码要读通讯录:打开开关时顺手要权限,不用先进「接哪些来电」
    val contacts = if (config.incomingScope == IncomingScope.STRANGERS) rememberCallContacts(loadRows = false) else null
    GroupCard(Modifier.testTag("call-incoming-rules"), note = stringResource(R.string.calls_audio_check_note)) {
        ListRow(
            MikaIcons.Bell, autoLabel, autoAnswerSummary(config, state), first = true,
            tone = when (state.autoAnswerStage) {
                CallAutoAnswerStage.STANDBY -> TileTone.Ok
                CallAutoAnswerStage.PAUSED, CallAutoAnswerStage.BLOCKED -> TileTone.Warn
                else -> TileTone.Neutral
            },
        ) {
            MikaSwitch(
                config.autoAnswer, { checked ->
                    if (checked) contacts?.takeIf { it.actionLabel != null }?.action?.invoke()
                    onToggle(checked)
                },
                modifier = Modifier.testTag("call-auto-answer").semantics { contentDescription = autoLabel },
                enabled = controlsEnabled && (config.autoAnswer || canTurnOn),
            )
        }
        if (paused) ListRow(null, stringResource(R.string.calls_auto_resume), titleColor = MikaTheme.colors.ink,
            onClick = onResume.takeIf { controlsEnabled }, modifier = Modifier.testTag("call-resume-auto"))
        // 后台待命正常时不用看;停了、需要处理时才出来
        val standbyStopped = !state.backgroundStandbyRunning && !state.backgroundStandbyStarting
        if (config.autoAnswer && standbyStopped && (canStartStandby || standbyNeedsSetup)) {
            CallBackgroundStandbyRow(config, state, canStartStandby, onStartStandby, onSetup.takeIf { standbyNeedsSetup })
        }
        // 接哪些、等几秒在同一个弹窗里改,这里合成一行
        ListRow(MikaIcons.Person, stringResource(R.string.calls_rule_scope),
            stringResource(R.string.calls_rule_delay_summary, config.autoAnswerDelaySeconds), onClick = onRules,
            modifier = Modifier.testTag("call-rules-scope")) { RowValue(rulesSummary(config)); RowChevron() }
        ListRow(MikaIcons.Heart, stringResource(R.string.calls_bypass_title), onClick = onBypass,
            modifier = Modifier.testTag("call-rules-important")) {
            RowValue(if (config.bypassIncomingNumbers.isEmpty()) stringResource(R.string.calls_none_added)
                else stringResource(R.string.calls_numbers_count, config.bypassIncomingNumbers.size))
            RowChevron()
        }
    }

    GroupLabel(stringResource(R.string.calls_how_to_talk))
    GroupCard(note = stringResource(R.string.calls_privacy_note)) {
        // 开场白直接写在下面,不用点开才知道说什么;留空时写「等对方先开口」
        ListRow(MikaIcons.Message, stringResource(R.string.calls_greeting),
            greetingText(config).ifBlank { stringResource(R.string.calls_greeting_empty) }, first = true,
            onClick = onProfile, modifier = Modifier.testTag("call-settings-profile")) { RowChevron() }
        ListRow(MikaIcons.Doc, stringResource(R.string.calls_instructions_entry), onClick = onInstructions,
            modifier = Modifier.testTag("call-instructions")) {
            if (instructionsCount > 0) RowValue(stringResource(R.string.calls_instructions_count, instructionsCount))
            RowChevron()
        }
        if (onPersona != null) {
            ListRow(MikaIcons.Person, stringResource(R.string.call_persona_title), onClick = onPersona,
                modifier = Modifier.testTag("call-persona-entry")) { RowValue(personaSummary); RowChevron() }
        }
    }
}

/** ⑭: 不常改的:通话语音、双卡时的默认拨号卡、记录,和停用 AI 电话。准备清单从顶上的「还差几步」进,不在这里常驻。 */
@Composable
private fun CallPreferencesPage(
    config: CallConfig, state: CallRuntimeState, voiceNeedsChange: Boolean,
    canConfigure: Boolean, voiceSummary: String, stopBusy: Boolean,
    onStop: () -> Unit, onVoiceProfiles: () -> Unit,
    onDefaultSim: (String?) -> Unit,
    onSummaryEnabled: (Boolean) -> Unit,
    onRecordAudio: (Boolean) -> Unit,
) {
    var simOpen by rememberSaveable { mutableStateOf(false) }
    GroupCard {
        ListRow(MikaIcons.Mic, stringResource(R.string.calls_voice_title), first = true,
            onClick = onVoiceProfiles.takeIf { canConfigure }, modifier = Modifier.testTag("call-settings-voice")) {
            if (voiceNeedsChange) StatusPill(stringResource(R.string.calls_voice_needs_change), PillTone.Warn)
            else RowValue(callVoiceShort(voiceSummary))
            RowChevron()
        }
    }

    // 单卡手机没得选,不占一行
    if (state.simOptions.size > 1) {
        Spacer(Modifier.height(12.dp))
        GroupCard {
        val preferred = config.defaultOutgoingSimId
        val selected = state.simOptions.firstOrNull { it.id == preferred }
        val summary = when {
            selected != null -> selected.label
            preferred != null -> stringResource(R.string.calls_sim_unavailable)
            else -> stringResource(R.string.calls_sim_ask_each_time)
        }
        FoldRow(
            title = stringResource(R.string.calls_default_sim_settings),
            expanded = simOpen,
            onToggle = { simOpen = !simOpen },
            icon = MikaIcons.Phone,
            trailingText = summary,
            headerModifier = Modifier.testTag("call-settings-sim"),
            stateLabel = stringResource(if (simOpen) R.string.calls_collapse else R.string.calls_expand),
        ) {
            HorizontalDivider()
            RadioRow(stringResource(R.string.calls_sim_ask_each_time), preferred == null,
                onClick = { onDefaultSim(null) }, first = true, enabled = canConfigure)
            state.simOptions.forEach { sim ->
                RadioRow(sim.label, preferred == sim.id, onClick = { onDefaultSim(sim.id) }, enabled = canConfigure,
                    subtitle = if (sim.isDefault) stringResource(R.string.calls_default) else null)
            }
        }
        }
    }

    GroupLabel(stringResource(R.string.calls_settings_records))
    GroupCard(note = stringResource(R.string.calls_summary_cloud_consent)) {
        ListRow(MikaIcons.Spark, stringResource(R.string.calls_summary_enable), first = true,
            modifier = Modifier.toggleable(config.summaryEnabled, enabled = canConfigure, role = Role.Switch,
                onValueChange = onSummaryEnabled)) {
            MikaSwitch(config.summaryEnabled, null, modifier = Modifier.testTag("call-summary-enabled"), enabled = canConfigure)
        }
    }
    GroupCard(note = stringResource(R.string.calls_recording_note)) {
        ListRow(MikaIcons.Sound, stringResource(R.string.calls_recording_enable), first = true,
            modifier = Modifier.toggleable(config.recordAudio, enabled = canConfigure, role = Role.Switch,
                onValueChange = onRecordAudio)) {
            MikaSwitch(config.recordAudio, null, modifier = Modifier.testTag("call-recording-enabled"), enabled = canConfigure)
        }
    }

    // 不再有「启用」大开关:做完准备清单就是启用,不想用了在这里停用
    if (config.enabled) {
        Spacer(Modifier.height(16.dp))
        GroupCard(note = stringResource(R.string.calls_disable_sub)) {
            Box(
                Modifier.fillMaxWidth().clickable(enabled = !stopBusy, role = Role.Button, onClick = onStop)
                    .heightIn(min = 52.dp).testTag("call-disable"),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.calls_disable_short), style = MaterialTheme.typography.bodyLarge, color = MikaTheme.colors.bad) }
        }
    }
}

/** 通话语音在行尾只写「跟随语音设置 / 电话单独设置」,具体模型进去再看。 */
internal fun callVoiceShort(summary: String): String = summary.substringBefore(" · ")

@Composable
private fun autoAnswerSummary(config: CallConfig, state: CallRuntimeState): String? = when (state.autoAnswerStage) {
    // 只是关着时开关自己就说明了,不再写一遍
    CallAutoAnswerStage.OFF -> when {
        !config.enabled -> stringResource(R.string.calls_system_default)
        !state.manualReady -> stringResource(R.string.calls_needs_setup)
        else -> null
    }
    CallAutoAnswerStage.BLOCKED -> state.autoAnswerBlockedReason?.display() ?: stringResource(R.string.calls_needs_setup)
    CallAutoAnswerStage.STANDBY -> stringResource(R.string.calls_auto_standby_short)
    CallAutoAnswerStage.BUSY -> stringResource(R.string.calls_auto_busy)
    CallAutoAnswerStage.PAUSED -> {
        val until = config.autoAnswerPausedUntilMs
        if (until == null) stringResource(R.string.calls_auto_paused)
        else {
            val locale = LocalContext.current.resources.configuration.locales[0]
            val formatter = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
            stringResource(R.string.calls_auto_paused_until, formatter.format(Date(until)))
        }
    }
    CallAutoAnswerStage.COUNTDOWN, CallAutoAnswerStage.PREPARING, CallAutoAnswerStage.ANSWERING ->
        stringResource(R.string.calls_answer_pending)
}

@Composable
private fun rulesSummary(config: CallConfig): String = when {
    config.incomingScope == IncomingScope.STRANGERS -> stringResource(R.string.calls_scope_strangers_short)
    config.incomingScope == IncomingScope.ALL -> stringResource(R.string.calls_scope_all_short)
    config.incomingScope == IncomingScope.TYPES -> {
        val resources = LocalContext.current.resources
        config.allowedCallTypes.sortedBy { it.ordinal }.joinToString(", ") { resources.getString(it.title) }
            .ifEmpty { resources.getString(R.string.calls_pick_types) }
    }
    config.allowedIncomingNumbers.isEmpty() -> stringResource(R.string.calls_allowlist_empty_short)
    else -> stringResource(R.string.calls_list_count_short, config.allowedIncomingNumbers.size)
}

@Composable
internal fun CallExpandIcon(expanded: Boolean) {
    Icon(
        MikaIcons.Chevron, null, Modifier.size(16.dp).rotate(if (expanded) -90f else 90f), tint = MikaTheme.colors.ink3,
    )
}

@Composable
internal fun CallPrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    MikaButton(text, onClick, modifier.fillMaxWidth(), enabled = enabled)
}

@Composable
internal fun directionLabel(direction: CallDirection): String = stringResource(
    if (direction == CallDirection.INCOMING) R.string.calls_direction_in else R.string.calls_direction_out,
)

@Composable
private fun phaseLabel(phase: CallPhase): String = stringResource(when (phase) {
    CallPhase.DIALING -> R.string.calls_dialing
    CallPhase.RINGING -> R.string.calls_ringing
    CallPhase.CONNECTING -> R.string.calls_connecting
    CallPhase.ACTIVE -> R.string.calls_connected
    CallPhase.HOLDING -> R.string.calls_holding
    CallPhase.DISCONNECTING -> R.string.calls_disconnecting
    CallPhase.UNKNOWN -> R.string.calls_system_active
    CallPhase.IDLE -> R.string.calls_no_current
})

/** 界面上显示的开场白:存的是默认那句时按当前语言显示。 */
@Composable
private fun greetingText(config: CallConfig): String =
    if (CallPolicy.migrateDefaultGreeting(config.greeting) == CallPolicy.DEFAULT_GREETING) stringResource(R.string.calls_default_greeting)
    else config.greeting

/** 开场白:只改接起来先说的这一句。 */
@Composable
private fun CallGreetingDialog(config: CallConfig, onDismiss: () -> Unit, onSave: suspend (String) -> Boolean) {
    val localizedDefaultGreeting = stringResource(R.string.calls_default_greeting)
    val initial = greetingText(config)
    var greeting by rememberSaveable { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    MikaDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.calls_greeting)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MikaTextField(greeting, { greeting = it }, modifier = Modifier.fillMaxWidth().testTag("call-greeting-input"),
                    maxLines = 3, enabled = !busy,
                    supportingText = { Text(stringResource(R.string.calls_greeting_hint)) })
                if (error) Text(stringResource(R.string.calls_action_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val saved = if (greeting.trim() == localizedDefaultGreeting.trim()) CallPolicy.DEFAULT_GREETING else greeting
                        if (onSave(saved)) onDismiss() else error = true
                    } finally { busy = false }
                }
            }) { Text(stringResource(R.string.calls_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.calls_cancel)) } },
    )
}
