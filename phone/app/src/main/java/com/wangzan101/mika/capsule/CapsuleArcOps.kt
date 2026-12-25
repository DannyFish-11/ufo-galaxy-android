package com.wangzan101.mika.capsule

import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.wangzan101.mika.crossdevice.CrossDeviceState
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.miniapp.MiniAppActivity
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.cap.phone.a11y.OverlayPlacement
import com.wangzan101.mika.capsule.CapsuleController.Companion.BALL_DP
import com.wangzan101.mika.capsule.CapsuleController.Companion.EDGE_MARGIN_DP
import com.wangzan101.mika.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.wangzan101.mika.ui.theme.animationsOff
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 胶囊:扇形入口的开、关、摆窗口

/**
 * 扇形那一块窗口里按钮摆在哪(像素):[spots] 是各按钮的中心,x 是离窗口**外侧**(靠胶囊停的那条边;停右边是窗口右边)的距离,
 * y 是离窗口上边的距离;[from] 是胶囊中心(同样的量法),展开动效从那里长出来。[reach] 是窗口最多多宽:
 * 标签朝屏幕里伸,放不下时截断,不出屏幕。[cover] 是窗口至少多宽、多高(同样的量法):胶囊让开后留下的那块也在窗口里,
 * 再点胶囊那儿由扇形接住、收起,不漏给下面的 App。窗口本身按 [placement] 摆:外侧那条边固定,标签量出多宽窗口就朝里长多宽。
 */
internal data class ArcFrame(
    val side: DockSide,
    val spots: List<ArcSpot>,
    val from: ArcSpot,
    val reach: Int,
    val cover: ArcSpot,
    val placement: OverlayPlacement,
) {
    companion object {
        /**
         * 把 [ArcLayout.spots] 给的屏幕坐标 [screen] 换成窗口里的:窗口外侧、上边离最外、最上的按钮或胶囊那块 [keep] 各留 [pad](阴影边)。
         * 胶囊中心在 ([cx], [cy]),[keep] 是它让开前那个窗口占的地方(屏幕坐标);[half] 是按钮半径;
         * 标签最多伸到屏幕横坐标 [inner](停右边时是左边那条线,停左边时是右边那条线);[screenWidth] 是屏幕宽(停右边时窗口按离右边的距离摆)。
         */
        fun of(
            screen: List<ArcSpot>, side: DockSide, cx: Int, cy: Int, screenWidth: Int, inner: Int, half: Int, pad: Int, keep: IntRect,
        ): ArcFrame? {
            if (screen.isEmpty()) return null
            val top = minOf(screen.minOf { it.y } - half, keep.top) - pad
            val bottom = keep.bottom - top
            return if (side == DockSide.Right) {
                val outer = maxOf(screen.maxOf { it.x } + half, keep.right) + pad
                ArcFrame(
                    side, screen.map { ArcSpot(outer - it.x, it.y - top) }, ArcSpot(outer - cx, cy - top),
                    reach = outer - inner, cover = ArcSpot(outer - keep.left, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.RIGHT, screenWidth - outer, top),
                )
            } else {
                val outer = minOf(screen.minOf { it.x } - half, keep.left) - pad
                ArcFrame(
                    side, screen.map { ArcSpot(it.x - outer, it.y - top) }, ArcSpot(cx - outer, cy - top),
                    reach = inner - outer, cover = ArcSpot(keep.right - outer, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.LEFT, outer, top),
                )
            }
        }
    }
}

/**
 * 点胶囊展开扇形:按胶囊此刻的样子拼按钮(状态入口用胶囊此刻说的那件事的标题),沿胶囊停的那条边摆好那一块窗口再显示;
 * 胶囊同时让开,它占的那块记下来([arcFoot]),扇形窗口把它也盖住。摆不出来(还没排版、服务刚断开)时照旧展开卡片,这一下不落空。
 * 收起动效还没放完([arcClosing])时再展开:不用重新拼,按钮从此刻的大小长回去。
 * 扇形和卡片不同时开着:卡片开着时不展开(真实触摸点不到这里,读屏走到这里不算);卡片正在缩回时点胶囊,卡片直接收起再展开扇形。
 */
internal fun CapsuleController.openArc() {
    if (view == null) return
    if (expanded) {
        if (!closing) return
        resetCard()
        refresh()
        if (view == null) return
    }
    if (arcOpen && arcClosing) {
        arcClosing = false
        syncWindowVisibility()
        wake()
        return
    }
    arcFoot = window?.let { IntSize(it.width, it.height) }?.takeIf { it.width > 0 && it.height > 0 }
    if (!layoutArc()) {
        expand()
        return
    }
    arcOpen = true
    arcClosing = false
    wake()
    syncWindowVisibility()
    // 钉着的小应用可能改了名、删了:后台重读一次,读完扇形还开着就按新的重拼
    refreshMiniApps()
}

/**
 * 收起扇形(点外面、点空白处、再点胶囊、选了一个入口):胶囊马上回来,按钮缩回胶囊里,放完([arcClosed])窗口才显式藏起来、里面清空。
 * [instant] 或关了动画时直接收起:变成急事(胶囊得马上照急事的样子出来)、转屏(按旧位置摆的已经不对)时用。没开时什么都不做。
 */
internal fun CapsuleController.closeArc(instant: Boolean = false) {
    if (!arcOpen) return
    if (instant || animationsOff(context)) {
        arcClosing = true
        arcClosed()
        return
    }
    if (arcClosing) return
    arcClosing = true
    syncWindowVisibility()
    wake()
}

/** 扇形的收起动效放完了(或直接收起):窗口藏起来、里面清空,胶囊回来。不在收起时(收到一半又展开了)什么都不做。 */
internal fun CapsuleController.arcClosed() {
    if (!arcOpen || !arcClosing) return
    arcOpen = false
    arcClosing = false
    arcFoot = null
    syncWindowVisibility()
    wake()
}

/**
 * 按此刻的胶囊重拼扇形的按钮、重摆窗口(打开时、开着时状态变了,见 [render]):胶囊中心按它停的位置算(和 [place] 摆一颗同一套),
 * 上下按胶囊可摆范围看得见的边(让开状态栏、底部手势条和输入法)。胶囊让开前占的那块([arcFoot],没记下时按一颗算)也盖在窗口里。
 * 摆不出来返回 false。
 */
internal fun CapsuleController.layoutArc(): Boolean {
    val v = view ?: return false
    val w = arcWindow ?: return false
    val screen = windowOn?.overlays()?.area() ?: return false
    val a = area() ?: return false
    val items = CapsuleLauncher.items(
        v, statusTitle(v), flags.capsuleSlots(), savedTasks(), canTalk = canTalk(), miniApps = miniAppNames, unseen = model.unseen(),
        crossDevice = (context.applicationContext as MikaApp).crossDevice.state.value,
    )
    val room = room()
    val density = context.resources.displayMetrics.density
    val side = dock.side
    // 一颗的窗口连阴影边 [BALL_DP] 见方,看得见的一颗在正中;展开成胶囊时图标仍贴着停靠的那条边,中心不变
    val ball = dp(BALL_DP) / 2
    val cx = if (side == DockSide.Right) a.right - ball else a.left + ball
    val cy = placedY + ball
    // 胶囊那个窗口外侧贴着 a.right(停左边时是 a.left),上边在 placedY
    val foot = arcFoot ?: IntSize(dp(BALL_DP), dp(BALL_DP))
    val keep = if (side == DockSide.Right) IntRect(a.right - foot.width, placedY, a.right, placedY + foot.height)
        else IntRect(a.left, placedY, a.left + foot.width, placedY + foot.height)
    // 下边也让开系统手势区:最下面的隐藏按钮不落在上滑回桌面的那一带(点它容易变成回桌面)
    val bottom = minOf(a.bottom - room, screen.height - screen.gestureBottom)
    val spots = ArcLayout.spots(items.size, side, cx, cy, top = a.top + room, bottom = bottom, density = density)
    val margin = dp(EDGE_MARGIN_DP)
    val inner = if (side == DockSide.Right) screen.insetLeft + margin else screen.width - screen.insetRight - margin
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val frame = ArcFrame.of(spots, side, cx, cy, screen.width, inner, half, room, keep) ?: return false
    arcItems = items
    arcFrame = frame
    w.place(frame.placement)
    return true
}

/** 状态入口带的标题:胶囊此刻说的那件事(按 [CapsuleView.Shown.runKey] 对上)的目标,压成一行;没有那件事时为 null。 */
internal fun CapsuleController.statusTitle(v: CapsuleView.Shown): String? {
    val goal = statusRun(v)?.run?.goal ?: return null
    return CapsuleLauncher.oneLineTitle(goal)
}

/** 状态入口说的那件事:胶囊此刻说的那件(按 [CapsuleView.Shown.runKey] 对上);没有时为 null。 */
private fun CapsuleController.statusRun(v: CapsuleView.Shown): CardRun? {
    val key = v.runKey ?: return null
    return model.cardRuns().firstOrNull { it.run.key == key }
}

/**
 * 常用任务(和对话页同一份):还没读过时先读一次,文件还没有时和对话页一样用内置示例初始化。进程刚被拉起、还没开过 Mika 时,
 * 换进固定四格的那条、常用任务的列表也拿得到。读过以后直接返回。
 */
internal fun CapsuleController.savedTasks(): List<RecommendedTask> {
    val app = context.applicationContext as MikaApp
    val store = app.recommendedTasks
    store.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(app) })
    return store.tasks.value
}

/**
 * 固定四格发给哪个对话([CapsuleLauncher.target]):有任务在进行时是新对话,不用等读盘,点了马上开;
 * 否则先按用户此刻在哪个对话重读空闲卡片。读盘那一下胶囊没了、变成了急事([CapsuleLauncher.keepsLaunch]):这一下不算了,为 null。
 */
internal suspend fun CapsuleController.launchTarget(): CardView.Chat? {
    CapsuleLauncher.busyTarget(model.cardRuns())?.let { return it }
    val chat = loadIdle()
    idle = chat
    if (!CapsuleLauncher.keepsLaunch(view?.kind)) return null
    return CapsuleLauncher.target(model.cardRuns(), chat)
}

/**
 * 点了扇形里的一个入口:先收起扇形(收起动效放着时点的不算),再去那个入口该去的地方。固定四格发给 [launchTarget] 挑的那个对话:
 * 有任务在进行时另开新对话,不插进、不打断那件事,那件事只从状态入口进。
 * 去卡片的(状态入口、问这一屏、打字、新对话、常用任务、要先填的那条)直接收起不放动效:收起那 180ms 扇形窗口还压在卡片上面,
 * 会吞掉点在重叠处的那一下;问这一屏截屏前扇形也得已经不在屏幕上。这几个从点下到卡片出来,胶囊一直让开([launchCard])。
 * 去别处的(说话、直接发的那条、语音通话、教 Mika、打开 Mika、跨设备、隐藏)照常放收起动效。
 */
internal fun CapsuleController.onArcItem(item: ArcItem) {
    if (!arcOpen || arcClosing) return
    val slot = (item as? ArcItem.Slot)?.slot
    // 换进固定四格的那条常用任务;拼按钮之后又删掉了的,点了只收起
    val saved = slot?.takeIf { it.entry == LaunchEntry.Saved }?.let { s -> savedTasks().firstOrNull { it.id == s.taskId } }
    val toCard = when (slot?.entry) {
        null -> item is ArcItem.Status || item is ArcItem.Result
        LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.NewChat, LaunchEntry.Favorites -> true
        LaunchEntry.Saved -> saved != null && CapsuleLauncher.savedAction(saved) == SavedAction.Fill
        LaunchEntry.Talk, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenMika, LaunchEntry.MiniApp -> false
    }
    // 先立起 launching:扇形一收起胶囊就要回来,这一下它得接着让开
    if (toCard) launching = true
    closeArc(instant = toCard)
    when (item) {
        // 状态入口:就是现在点胶囊会展开的那张卡片(进度、结果、后台网页、提醒),开在标签说的那件事所在的对话上:
        // 在扇形里另发过一件(卡片跟着的换成了新对话)时,看的仍是标签上那件
        is ArcItem.Status -> launchCard {
            view?.let(::statusRun)?.run?.conversationId?.let { follow = it }
            expand()?.join()
        }
        // 还没看的结果:胶囊已不在说它,直接开那件事所在对话的卡片(回答已记在对话里)
        is ArcItem.Result -> launchCard { showResult(item.conversationId) }
        is ArcItem.CrossDevice -> when (item.state) {
            CrossDeviceState.NotPaired, CrossDeviceState.NeedsPairing -> openCrossDevice()
            else -> (context.applicationContext as MikaApp).toggleCrossDevice()
        }
        ArcItem.Hide -> actions.hideCapsule()
        is ArcItem.Slot -> when (item.slot.entry) {
            // 截屏放进卡片预览,等你说要问什么(截之前浮层照旧藏起来)
            LaunchEntry.AskScreen -> launchCard { launchTarget()?.let { previewScreen(into = it) } }
            // 点一下开始听,说完自动发出
            LaunchEntry.Talk -> scope.launch { launchTarget()?.let { beginTalk(byTouch = false, into = it) } }
            LaunchEntry.Type -> launchCard { launchTarget()?.let(::typeInto) }
            LaunchEntry.NewChat -> launchCard { typeInto(CardView.Chat(null, fresh = true)) }
            LaunchEntry.Favorites -> launchCard { launchTarget()?.let(::showSaved) }
            LaunchEntry.Saved -> saved?.let { task ->
                if (toCard) launchCard { launchTarget()?.let { pickSaved(task, it) } }
                else scope.launch { launchTarget()?.let { pickSaved(task, it) } }
            }
            LaunchEntry.VoiceCall -> actions.voiceChat()
            LaunchEntry.Teach -> openTeach()
            LaunchEntry.OpenMika -> open(null)
            LaunchEntry.MiniApp -> openMiniApp(item.slot.taskId)
        }
    }
}

/**
 * 长按扇形「问这一屏」:先立刻收起扇形并让胶囊接着让开,再走和相机长按同一套框选。
 * 完成才打开 [launchTarget] 那张卡片并挂上选区,不自动发出;取消不打开卡片、不重开扇形。
 * 先立 [capturing],避免 [launchCard] 在框选开始前就把胶囊放回来。
 */
internal fun CapsuleController.onArcItemLong(item: ArcItem) {
    if (!item.isAskScreen()) return
    startAskScreenRegionCapture()
}

internal fun CapsuleController.startAskScreenRegionCapture() {
    if (!arcOpen || arcClosing || capturing) return
    // 先让开再收扇形:收起时同步窗口可见性不会把胶囊放回来;随后立 capturing,框选期间胶囊的点按不算
    launching = true
    closeArc(instant = true)
    capturing = true
    launchCard {
        try {
            val target = launchTarget() ?: return@launchCard
            runRegionCapture(inputUi, into = target)
        } finally {
            // launchTarget 失败或中途取消时,不要把 capturing 留在 true、点不了胶囊
            if (capturing) {
                capturing = false
                syncWindowVisibility()
                syncPanelWindow()
            }
        }
    }
}

/**
 * 钉在四格里的小应用:打开它的界面(另起一个任务,和 Mika 主界面分开)。
 * 小应用已经删了时由界面自己提示「不在了」并关掉。
 */
private fun CapsuleController.openMiniApp(id: String?) {
    if (id == null) return
    MiniAppActivity.open(context, id)
}

/**
 * 后台重读钉在四格里的小应用的名字([CapsuleController.miniAppNames]);四格里没有小应用时不读盘。
 * 读到的和原来不一样、扇形还开着(不在收起)时按新的重拼。读不出时保留原来的。
 */
internal fun CapsuleController.refreshMiniApps() {
    if (flags.capsuleSlots().none { it.entry == LaunchEntry.MiniApp }) return
    scope.launch {
        val names = withContext(Dispatchers.IO) {
            runCatching { MiniApps.get(context).store.list().associate { it.id to it.name } }.getOrNull()
        } ?: return@launch
        if (names == miniAppNames) return@launch
        miniAppNames = names
        if (arcOpen && !arcClosing) layoutArc()
    }
}

/**
 * 去卡片的入口:从点下到卡片出来([CardOverlay] 里 cardOut),胶囊一直让开([launching],见 [capsuleWindowVisibility]),
 * 不先回来放一遍出现动效、再被卡片顶走;这时点胶囊也不算([tapCapsule])。[block] 做完(要读盘的等完)还没展开卡片
 * (这一下被丢掉、没地方开)时胶囊马上回来。又点了一个入口时,前一个不要了。
 */
private fun CapsuleController.launchCard(block: suspend () -> Unit) {
    launchJob?.cancel()
    launching = true
    syncWindowVisibility()
    val job = scope.launch(start = CoroutineStart.LAZY) {
        try {
            block()
        } finally {
            // 被后一个顶掉的不动 launching,由后一个收尾
            if (launchJob === coroutineContext[Job]) {
                launchJob = null
                if (!expanded) endLaunch()
            }
        }
    }
    launchJob = job
    job.start()
}

/** 去卡片的这一下结束了(卡片出来了、被丢掉、卡片收起):胶囊照常显示。 */
internal fun CapsuleController.endLaunch() {
    if (!launching) return
    launching = false
    syncWindowVisibility()
}

/** 「打字」「新对话」:展开 [chat] 那张聊天卡片(从不是后台网页那张),输入框直接拿到焦点。 */
internal fun CapsuleController.typeInto(chat: CardView.Chat) {
    if (view == null) return
    pinned = chat
    open()
    refresh()
    // 这一下变成了急事、卡片换成了那件事(没有输入框):不抢下面 App 的键盘
    if (card?.let(CapsuleCards::input) != null) openInput()
}

/** 扇形里还没看的结果:展开 [conversationId] 那个对话的卡片,看它办完回的话;展开着它就算看过(见 [render])。 */
internal fun CapsuleController.showResult(conversationId: String) {
    if (view == null) return
    pinned = CardView.Chat(conversationId)
    open()
    refresh()
}

/** 「常用任务」:展开卡片,里面是常用任务的小列表([SavedCard]);点一行发进 [chat] 或在 [chat] 那张卡片里先填。 */
internal fun CapsuleController.showSaved(chat: CardView.Chat) {
    if (view == null) return
    savedTasks()
    pinned = chat
    savedList = true
    open()
    refresh()
}

/**
 * 点了一条常用任务(列表里的一行,或换进固定四格的那一条):没待填的直接发进 [chat],胶囊上闪「已发出:…」,列表开着就收起;
 * 有待填的卡片换成 [FillCard]:每个待填项一个输入框,第一个拿到焦点、键盘弹出,每项都填了才能发([sendFill])。
 * 暂停了 Mika、在教 Mika 时不发,提示一句。
 */
internal fun CapsuleController.pickSaved(task: RecommendedTask, chat: CardView.Chat) {
    if (view == null) return
    when (CapsuleLauncher.savedAction(task)) {
        SavedAction.Send -> sendSaved(chat, task.prompt, task.title)
        SavedAction.Fill -> {
            savedList = false
            pinned = chat
            savedFill = SavedFill(task)
            open()
            refresh()
            // 卡片窗口能拿焦点,输入框里才打得进字(和卡片输入框打开时一样);这一下变成了急事、填写框让开了时不抢下面 App 的键盘
            if (expanded && savedFill != null) openInput()
        }
    }
}

/** [FillCard] 的发送键:每项都填了([SavedFill.text] 不为 null)才发,发的是填好的提示词。 */
internal fun CapsuleController.sendFill() {
    val fill = savedFill ?: return
    val chat = pinned ?: return
    val text = fill.text ?: return
    sendSaved(chat, text, fill.task.title)
}

/** 把一条常用任务([text] 是要发的提示词)作为新的一件发进 [chat];卡片开着就收起,收起时还是列表或填写框,不换成刚发出的那件。 */
private fun CapsuleController.sendSaved(chat: CardView.Chat, text: String, title: String) {
    if (sendBlocked()) return
    collapse()
    submit(chat, CardInputKind.Start, text, chat.target)
    showNote(CapsuleVoice.sent(CardInputKind.Start, title), CapsuleKind.Done, opensMika = false, NOTE_SENT_MS)
    refresh()
}
