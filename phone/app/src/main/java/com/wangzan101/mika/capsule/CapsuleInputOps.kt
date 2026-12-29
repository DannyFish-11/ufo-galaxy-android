package com.wangzan101.mika.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.UserScreenSend
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.frontdesk.textDeskBrain
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.chat.ui.AttachCopy
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatReduce
import java.util.UUID
import kotlinx.coroutines.withContext
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.a11y.MainScreenCapture
import com.wangzan101.mika.cap.phone.a11y.awaitOverlaysGone
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.screen.user.CapturedScreen
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.chat.ui.FollowUpMode
import com.wangzan101.mika.chat.ui.ScreenCopy
import com.wangzan101.mika.chat.ui.screenThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.mika.capsule.CapsuleController.Companion.IME_GONE_MS
import com.wangzan101.mika.capsule.CapsuleController.Companion.IME_POLL_MS
import com.wangzan101.mika.capsule.CapsuleController.Companion.NOTE_LONG_MS

// 胶囊:输入框、发送与截屏附图
/** 点了输入框:这时才让浮层能接收键盘,输入法对着它弹出。 */
internal fun CapsuleController.openInput() {
    if (inputUi.open) return
    cardWindow?.setFocusable(true)
    inputUi = inputUi.copy(open = true)
}

/** 收起输入框,立刻把焦点还给下面的 App。 */
internal fun CapsuleController.closeInput() {
    if (!inputUi.open) return
    inputUi = inputUi.copy(open = false)
    cardWindow?.setFocusable(false)
}

/** 返回键:先收起输入框,再关放大的画面,最后收起卡片。在填常用任务的空([FillCard])时直接收起卡片,和点外面一样。 */
internal fun CapsuleController.back() {
    when {
        savedFill != null && expanded -> collapse()
        inputUi.open -> closeInput()
        zoomed -> zoom(false)
        expanded -> collapse()
    }
}

/** 放大或关掉画面;放大时卡片不能拖(没有标题栏)。 */
internal fun CapsuleController.zoom(on: Boolean) {
    zoomed = on
    applyDrag()
}

/**
 * 发出输入框里的话,和在对话页里发的走同一条路(都记进那个对话):在跑、等条件时插话给它,
 * Mika 问你时作为回答,办完后在同一个对话里接着说,空闲时接着最近的对话或开新对话;后两种之后卡片跟着那个对话的任务看回答。
 */
internal fun CapsuleController.send() {
    // 在教 Mika:输入框里的话原样留着,不清掉、不发
    if (sendBlocked()) return
    val ui = inputUi
    val c = card ?: return
    val kind = CapsuleCards.input(c)?.kind ?: return
    if (!ui.canSend) return
    val bar = showsBar()
    inputUi = CardInputUi()
    cardWindow?.setFocusable(false)
    say(c, kind, ui)
    refresh()
    // 只有一条发送框时没有地方看回答:收起来,答了在侧键旁边闪那一句
    if (bar) collapse()
}

/** 说出 [ui] 里的这一句:写的字、截下的屏幕、挑好的照片文件。文件先放进那段对话再发;有一份放不进去就都不发,照原样回到框里。 */
internal fun CapsuleController.say(c: CardView, kind: CardInputKind, ui: CardInputUi) {
    fun out(at: CardView, words: String) {
        val shot = ui.screen?.shot
        if (shot != null) deliver(at, kind, shot, words, ui.followUpMode)
        else submit(at, kind, words, CapsuleCards.conversationOf(at), ui.followUpMode)
    }
    if (ui.files.isEmpty()) return out(c, ui.draft.trim())
    scope.launch {
        val id = CapsuleCards.conversationOf(c) ?: ConversationStore.shared(context).newConversation()
        val uris = ui.files.map { it.uri }
        val got = AttachFiles.importInto(context, id, uris)
        if (got.failures.isNotEmpty()) {
            got.discard()
            if (!inputUi.canSend) inputUi = ui.copy(open = false)
            showNote(AttachCopy.rejected(got.failures), CapsuleKind.Failed, opensMika = false, NOTE_LONG_MS)
            return@launch
        }
        AttachFiles.letGo(context, uris)
        out(if (CapsuleCards.conversationOf(c) == null) CardView.Chat(id) else c, ChatReduce.withAttachments(ui.draft.trim(), got.added))
        refresh()
    }
}

/** 在教 Mika 时不发:提示一句,返回 true。 */
internal fun CapsuleController.sendBlocked(): Boolean {
    val app = context.applicationContext as? com.wangzan101.mika.MikaApp
    if (app != null && app.teachReady && app.teach.blocksTasks()) {
        android.widget.Toast.makeText(context, com.wangzan101.mika.i18n.tr(com.wangzan101.mika.R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        return true
    }
    return false
}

/** 按输入框此刻交给谁([kind])发出 [text];开始说时进 [conversationId](为 null 时新开一个)。 */
internal fun CapsuleController.submit(c: CardView, kind: CardInputKind, text: String, conversationId: String?, mode: FollowUpMode = FollowUpMode.Steer) {
    val run = when (c) {
        is CardView.Detail -> c.run.run
        is CardView.Chat -> c.run?.run
        is CardView.Kept -> null
    }
    when (kind) {
        CardInputKind.Steer -> run?.let {
            if (mode == FollowUpMode.Queue) {
                TaskService.enqueueFollowUp(context, it.conversationId, UUID.randomUUID().toString(), text)
            } else {
                TaskService.start(context, text, it.conversationId, messageId = UUID.randomUUID().toString())
            }
        }
        CardInputKind.Answer -> run?.let { TaskService.answer(context, text, it.key) }
        CardInputKind.Continue -> run?.let { startIn(it.conversationId, text) }
        CardInputKind.Start -> {
            startIn(conversationId ?: ConversationStore.shared(context).newConversation(), text)
        }
    }
}

/**
 * 截下的屏幕连同附言 [words] 发出:先存进这句话要去的那个对话(新对话这时就定下编号),
 * 再写成带屏幕的一句话([UserScreenMessage])照常发出;存不下就不发。
 */
internal fun CapsuleController.deliver(c: CardView, kind: CardInputKind, shot: CapturedScreen, words: String, mode: FollowUpMode = FollowUpMode.Steer) =
    UserScreenSend.send(
        context, scope, shot, words,
        conversationId = { CapsuleCards.conversationOf(c) ?: ConversationStore.shared(context).newConversation() },
        onExpired = { inputUi = inputUi.copy(screen = null) },
    ) { text, conversationId ->
        submit(c, kind, text, conversationId, mode)
        refresh()
    }

/**
 * 读屏的「发送屏幕」操作:展开 [expand] 会打开的那张卡片,把此刻的屏幕挂到现有输入框的预览上。
 * 这里只截屏和填 [PendingScreen],不保存进对话、不提交;用户检查预览后按现有发送键,才由 [send] 调 [deliver]。
 * 那张卡片没有输入框(要你接管、同意)时没有地方预览,就和 [expand] 一样只展开。
 * 扇形的「问这一屏」给了 [into]:就是那张聊天卡片(有任务在进行时是新对话,见 [launchTarget]),不再按 [CapsuleCards.of] 挑。
 */
internal fun CapsuleController.previewScreen(into: CardView.Chat? = null) {
    val v = view ?: return
    if (capturing) return
    scope.launch {
        if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) idle = loadIdle()
        val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
        val kind = target?.let(CapsuleCards::input)?.kind
        if (target == null || kind == null) {
            expand()
            return@launch
        }
        if (into != null) openBar(into) else {
            CapsuleCards.conversationOf(target)?.let { follow = it }
            open()
            refresh()
        }
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/** 卡片里的截屏按钮:截下来挂在输入框上面,补不补一句都行。 */
internal fun CapsuleController.captureForCard() {
    if (capturing) return
    scope.launch {
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/**
 * 藏起 Mika 自己的全部浮层后截下主屏。普通截屏截完就把浮层放回来;
 * 区域截图要拿着这一帧去框选,[keepHidden] 时由返回的 [FreshShot.conceal] 负责恢复。
 * 前台是 Mika 自己、没授权、截不到时为 null,浮层已经恢复。
 */
internal suspend fun CapsuleController.takeFreshShot(keepHidden: Boolean): FreshShot? {
    val service = windowOn ?: return null
    if (window == null || cardWindow == null) return null
    if (inputUi.open) {
        closeInput()
        withTimeoutOrNull(IME_GONE_MS) { while (imeTop != null) delay(IME_POLL_MS) }
    }
    val store = (context.applicationContext as MikaApp).appAccess
    val strict = store.current().blocked.isNotEmpty()
    val sources = MainScreenCapture.sourcePackages(service, strict) ?: return null
    if (context.packageName in sources) return null
    for (pkg in sources) {
        if (!store.current().canShare(pkg) && !com.wangzan101.mika.cap.phone.a11y.requestScreenShare(service, store, pkg, appLabel(pkg))) return null
    }
    val conceal = service.overlays().conceal()
    var keep = false
    try {
        // 扇形刚收起时可能还在屏幕上;conceal 把还显示的窗口藏起来后,等它们真的下去再截
        awaitOverlaysGone(listOf(arcWindow, window, cardWindow, panelWindow))
        service.overlays().awaitFrames()
        // 禁用了 App 时,截之前、截之后各核对一次窗口没换、仍然可以分享;没禁用就不用核对
        fun changed() = strict && (MainScreenCapture.sourcePackages(service, true) != sources || sources.any { !store.current().canShare(it) })
        if (changed()) return null
        val (shot, read) = MainScreenCapture.shoot(service)
        if (changed()) {
            (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
            return null
        }
        val result = FreshShot(sources, service.overlays().area(), shot, read, if (keepHidden) conceal else null)
        keep = keepHidden
        return result
    } finally {
        if (!keep) conceal.restore()
    }
}

/**
 * 截下用户此刻的屏幕:输入框开着先收起(等输入法下去),浮层藏起来、真的从屏幕上下去了再截,截完马上出来、一颗上闪一下;
 * 再在后台整理屏上的字。前台是 Mika 自己、截不到时为 null。
 */
internal suspend fun CapsuleController.captureScreen(): CapturedScreen? {
    val service = windowOn ?: return null
    capturing = true
    try {
        val fresh = takeFreshShot(keepHidden = false) ?: return null
        flash++
        wake()
        val area = fresh.area
        val r = MainScreenCapture.build(service, fresh.shot, fresh.read, area.insetTop, area.insetBottom) { ConfirmationNotifier.appLabel(context, it) }
        val store = (context.applicationContext as MikaApp).appAccess
        if (store.current().blocked.isNotEmpty() &&
            (fresh.sources.any { !store.current().canShare(it) } || MainScreenCapture.sourcePackages(service, true) != fresh.sources)) return null
        val captured = (r as? MainScreenCapture.Result.Captured)?.shot ?: return null
        return CapturedScreen(captured.jpeg, captured.screen, fresh.sources)
    } finally {
        capturing = false
        syncWindowVisibility()
        syncPanelWindow()
    }
}

/** 一次静默截屏。[conceal] 非空时浮层还藏着,用完要恢复。 */
internal class FreshShot(
    val sources: Set<String>,
    val area: com.wangzan101.mika.cap.phone.a11y.OverlayArea,
    val shot: ScreenAccessibility.MainShot,
    val read: com.wangzan101.mika.cap.phone.a11y.ScreenRead?,
    val conceal: com.wangzan101.mika.cap.phone.a11y.OverlayConceal?,
)

/** 这句话带着屏幕、照片或文件。 */
private fun carriesFiles(text: String) = UserScreenMessage.has(text) || AttachmentLines.parse(text).files.isNotEmpty()

/**
 * 在对话 [conversationId] 里说 [text]:和对话页打的字走同一条路([com.wangzan101.mika.frontdesk.DeskLine]),卡片就是那段对话的缩小版——
 * 跨设备连着时由电脑上的智能体答,没连着由手机自己的前台答,要动手的由前台派出去。回答在卡片里跟着写出来;卡片收着时说完闪一句。
 * 带着屏幕、照片、文件的一句,连着时也跟着这句话交给电脑;没连着时手机的前台收不了它们,就和直接对一件任务说的话
 * (任务自己的对话)、没配模型时一样,在这个对话里开始一件任务,卡片接着看它的回答。
 */
internal fun CapsuleController.startIn(conversationId: String, text: String) {
    val app = context.applicationContext as MikaApp
    CapsuleIdle.started(app.conversations, conversationId)
    val chat = CardView.Chat(conversationId, title = idle?.takeIf { it.target == conversationId }?.title ?: AttachmentLines.parse(ScreenCopy.plain(text)).words, current = true)
    if (idle != null) idle = chat
    if (expanded) pinned = chat
    scope.launch {
        val brain = withContext(Dispatchers.IO) {
            if (app.conversations.deskParent(conversationId) != null || (carriesFiles(text) && !app.crossDevice.ready())) null
            else textDeskBrain(app, conversationId, app.conversations.runMainChoice(conversationId))
        }
        if (brain == null) {
            TaskService.start(context, text, conversationId)
            follow = conversationId
            pinned = null
            refresh()
            return@launch
        }
        answering++
        val said = try {
            app.deskTurns.line(conversationId).say(brain, text, DeskTurn.RUN_PREFIX + UUID.randomUUID(), System.currentTimeMillis())
        } finally {
            answering--
        }
        if (expanded) return@launch
        val line = said.failure ?: ScreenCopy.plain(said.spoken).lineSequence().firstOrNull(String::isNotBlank) ?: return@launch
        showNote(line, if (said.failure == null) CapsuleKind.Done else CapsuleKind.Failed, opensMika = true, NOTE_LONG_MS)
    }
}
