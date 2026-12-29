package com.wangzan101.mika.chat

import android.net.Uri
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.TaskActions
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.media.ReadAloudService
import com.wangzan101.mika.memory.AppLearningActions
import com.wangzan101.mika.settings.VoiceSettingsState
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceCatalogSnapshot
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 目录迁移后，系统朗读和云端朗读都只看目录里的选择，旧设置里可能没有模型。 */
internal fun canReadAloud(settings: VoiceSettingsState, catalog: VoiceCatalogSnapshot): Boolean {
    if (!settings.enabled) return false
    if (!catalog.legacyMigrationComplete) return settings.choice != null
    val ref = catalog.selections.tts ?: return false
    return ref.capability == VoiceCapability.TTS && catalog.error == null && catalog.services.any { it.id == ref.serviceId } &&
        catalog.models.any { it.serviceId == ref.serviceId && it.id == ref.modelId && it.tts != null }
}

/**
 * 对话页 [ChatViewModel] 的装配:把任务中心、对话记录、语音、附件、前台(含它的 brain 和起标题)等接上。
 * 由 [MikaApp.chat] 建一份,跟进程走。
 */
internal fun chatViewModel(app: MikaApp): ChatViewModel = with(app) {
        val catalog = VoiceModelEnvironment.get(app).catalog.state
        ReadAloudService.observe(app)
        appScope.launch(Dispatchers.Default) { com.wangzan101.mika.frontdesk.warmTextDesk() }
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            taskState.state,
            taskState.takeoverStage,
            object : TaskActions {
                override fun start(goal: String, conversationId: String) = TaskService.start(app, goal, conversationId)
                override fun steer(conversationId: String, messageId: String, text: String) = TaskService.start(app, text, conversationId, messageId)
                override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) =
                    TaskService.enqueueFollowUp(app, conversationId, messageId, text, startIfIdle = startIfIdle)
                override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
                    app.followUpQueue.cancel(messageId) != null
                override fun drainFollowUps(conversationId: String) = TaskService.drainFollowUps(app, conversationId)
                override fun withdrawSteer(conversationId: String, messageId: String) = taskState.run(conversationId)?.withdrawSteer(messageId) ?: false
                override fun show(conversationId: String) = taskState.show(conversationId)

                // 按下那一刻就换成该对话任务的编号:之后切了对话、或那个任务换了,动作也不会落到别的任务上
                private fun key(conversationId: String) = taskState.run(conversationId)?.key
                override fun cancelIn(conversationId: String) { key(conversationId)?.let { TaskService.cancel(app, it) } }
                override fun resumeIn(conversationId: String) { key(conversationId)?.let { TaskService.resume(app, it) } }
                override fun takeOverIn(conversationId: String) { key(conversationId)?.let { TaskService.takeOver(app, runKey = it) } }
                override fun handBackIn(conversationId: String) { key(conversationId)?.let { TaskService.handBack(app, runKey = it) } }
                override fun finishedMyselfIn(conversationId: String) { key(conversationId)?.let { TaskService.finishedMyself(app, runKey = it) } }
                override fun skipIn(conversationId: String) { key(conversationId)?.let { TaskService.skip(app, runKey = it) } }
                override fun answerIn(conversationId: String, text: String) { key(conversationId)?.let { TaskService.answer(app, text, it) } }
                override fun approveIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approve(app, key, it) } }
                override fun approveForTaskIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approveForTask(app, key, it) } }
                override fun declineIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.decline(app, key, it) } }
                override fun togglePipSoundIn(conversationId: String) { taskState.run(conversationId)?.togglePipSound() }
            },
            conversations,
            mainModels = com.wangzan101.mika.chat.ui.ProviderMainModelCatalog(providers),
            // 通话里在等主人回话时,这个对话里的下一句就是回话
            ownerAnswer = { id, text -> ownerQuestions.answerIn(id, text) },
            followUps = followUpQueue.changes,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
            // 虚拟屏上打开过 App,或在用内置浏览器:画中画才有画面可看(只建了空屏的不算)
            screenOpen = tasks.previewOpen
                .stateIn(appScope, SharingStarted.Eagerly, tasks.agentAppShown.value || tasks.webScreenOpen.value),
            endedRunId = taskState.endedRunId,
            // 按对话取它自己的任务,不用服务对外那一份(并行时那是显示中的别的任务)
            liveRunId = { taskState.run(it)?.runId?.value },
            endedRunIds = taskState.endedRunIds,
            shownTask = taskState.shownTask,
            activeConversations = taskState.activeConversations,
            // 给人看的那句(见 TaskRun.shownGoal):数据来源的 Run 显示它的名字,条件检查显示条件原文,别的显示 goal
            runGoal = { taskState.run(it)?.shownGoal },
            runState = { taskState.run(it)?.state },
            runStage = { taskState.run(it)?.takeoverStage },
            // 在跑的那次按任务自己记着的来源(运行记录的小结隔几步才写一次);已结束的读运行记录
            runOrigin = { id ->
                taskState.runs.value.firstOrNull { it.runId.value == id }?.provenance?.origin
                    ?.takeIf { it != com.wangzan101.mika.core.run.RunOrigin.Ui }?.name?.lowercase()
                    ?: runRecords.reader().summary(id)?.origin
            },
            runNotes = memory.notes,
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            // 附件进对话的工作区,不需要运行环境已准备好:设备支持就给附件按钮
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(appScope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            sharedFiles = taskState.sharedFiles,
            generatedAudios = taskState.audios,
            generatedVideos = taskState.videos,
            generatedMiniApps = taskState.miniapps,
            playAudio = { id, path -> chatMedia.playWorkspaceAudio(id, path) },
            generatedPhotos = taskState.photos,
            playVideo = { id, path -> chatMedia.playWorkspaceVideo(id, path) },
            videoPosterLoader = { id, path -> chatMedia.videoPoster(id, path) },
            activities = taskState.activities,
            steers = taskState.steers,
            summarizing = taskState.summarizing,
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) })
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            keptPage = pageKeeper.page,
            closeKept = { pageKeeper.close(com.wangzan101.mika.core.cap.web.KeptPageClose.User) },
            branchWorkspace = AndroidBranchWorkspace(app),
            // 标题后面加当前界面语言的「分支」后缀;源标题太长时先截短,后缀留着
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.wangzan101.mika.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            voiceReady = combine(voiceSettings.state, catalog, ::canReadAloud)
                .stateIn(appScope, SharingStarted.Eagerly, canReadAloud(voiceSettings.state.value, catalog.value)),
            autoRead = voiceSettings.state.map { it.autoRead }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.autoRead),
            voicePlayback = voicePlayer.state,
            reading = voicePlayer.reading,
            speakText = { text -> chatMedia.speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            // 聊天走前台:和通话共用这条会话的前台与账本;没配思考模型时为 null,发出去会引导去设置
            desk = com.wangzan101.mika.chat.ui.DeskChatDeps(
                desk = { id -> desks.desk(id) },
                executor = { id, words -> desks.executor(id, words) },
                brain = { id, mainOverride -> com.wangzan101.mika.frontdesk.textDeskBrain(app, id, mainOverride) },
                answeredElsewhere = { app.crossDevice.ready() },
                title = { id, first -> com.wangzan101.mika.frontdesk.titleDeskConversation(app, id, first) },
                // 和外部入口共用:同一段对话一个回话队列
                turns = deskTurns,
            ),
        )
}
