package com.wangzan101.mika.capsule

import android.animation.ValueAnimator
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.TypedValue
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.snapshotFlow
import android.graphics.Rect
import com.wangzan101.mika.record.RunRecordStore
import com.wangzan101.mika.cap.web.KeptPage
import com.wangzan101.mika.core.cap.web.KeptPageClose
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import kotlinx.coroutines.withContext
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.frontdesk.LiveTurn
import com.wangzan101.mika.cap.phone.a11y.OverlayDrag
import com.wangzan101.mika.cap.phone.a11y.OverlayHold
import com.wangzan101.mika.cap.phone.a11y.OverlayPlacement
import com.wangzan101.mika.cap.phone.a11y.OverlayWindow
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.DeviceStateWatcher
import com.wangzan101.mika.task.TaskCenterState
import com.wangzan101.mika.task.TaskRun
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TaskService.Companion.isActive
import com.wangzan101.mika.takeover.TakeoverQueue
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.FollowUpMode
import com.wangzan101.mika.chat.ui.PendingAttachment
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.Exchange
import com.wangzan101.mika.chat.ui.ExchangeStatus
import com.wangzan101.mika.ui.ToolLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 悬浮胶囊的接线:把各任务的状态([TaskCenterState.runs] 和每个 [TaskRun] 的状态、接管阶段、活动)、开关、
 * Mika 界面在不在前台([AppForeground])、屏幕亮没亮([DeviceStateWatcher])、无障碍服务在不在交给 [CapsuleModel],
 * 按它的结果经 [com.wangzan101.mika.cap.phone.a11y.OverlayHost] 加上、挪动或拆掉浮层窗口。
 * 点一颗或胶囊马上沿它停的那条边展开一圈扇形入口(见 [openArc]、[ArcOverlay]:一块浮层窗口,只盖扇形那片;再点胶囊、点扇形里按钮以外的地方或外面收起,
 * 扇形开着时一颗让开);有急事、App 已交到你手上时照旧直接展开卡片([CapsuleLauncher.opensArc]),扇形开着时变成急事就收起。
 * 扇形里的状态入口展开卡片([CapsuleCards] 定内容,只说一件事),点卡片外面、收起按钮或返回收回成一颗(看过的不再展开,模型记着);卡片和胶囊上的按钮都转成任务服务现有的动作。
 * 一颗和卡片各在一个窗口里、各待各的位置(见 [window]):展开时一颗那个窗口显式隐藏,卡片在自己的窗口里从那一颗的方位缩放、淡入,
 * 收起时缩回去,一颗再在边上冒出来([OverlayMotion]:只动图层,不挪窗口,也不逐帧改窗口大小)。
 * 读屏时胶囊上的「发送屏幕」操作([previewScreen])把用户此刻的屏幕截进那张卡片的输入框预览,
 * 不直接发出;用户看过预览、按发送后才和在卡片里发一句话走同一条路。卡片输入框左边的截屏按钮也挂在输入框上面,可以补一句再发。
 * 截的时候浮层先藏起来,截完再出来,一颗上闪一下。
 * 卡片底部的输入框点开时浮层才能接收键盘,发出、收起、点外面、按返回时马上还回去;输入法弹出时胶囊和卡片挪到它上面。
 * 长按一颗或胶囊说话(见 [CapsuleTalk]、[CapsuleVoicePanel]):按着时整屏压暗、胶囊旁边浮出面板和「取消」「改一改」两个落点,
 * 松开直接发给 [expand] 会展开的那张卡片(和发送屏幕同一套找目标),拖到「改一改」打开卡片、字在输入框里,拖到「取消」丢掉;
 * 发出、没听清、用不了时胶囊上闪一句([note])。面板在一颗那个窗口下面的另一个窗口里,不接触摸。
 * 卡片展开时才收那件事的画面(每秒至多 [PREVIEW_FPS] 张,没变不推)。平时是一颗图标,有事要说时展开成胶囊(模型定);
 * 可以拖,松手贴到最近的左边或右边;停的位置按边和高度比例记在 [FeatureFlags],转屏后按比例重新摆。
 * 开了贴边自动隐藏([CapsuleEdge])时缩成贴边的侧键:窗口**一直是一颗那么大**,只是整块挪到屏幕外只留 [SLIVER_DP],
 * 换状态时只挪窗口、不改窗口尺寸(系统不会跑窗口缩放过渡)。收起先放收起动效([CapsuleOverlays])。
 * 侧键往里拉就是当前那段对话的缩小版,往边上推回去就收起([EdgeKey])。
 * 卡片左右居中(对话卡片固定高,任务卡片按内容高、最多一样高),按着标题栏上下拖,上边的比例另记一份,换卡片时上边不动;
 * 对话卡片的来回从 [ConversationStore] 读(和对话页同一份),
 * 操作过的 App 从那一轮的运行记录([RunRecordStore])里读。
 * 浮层画不出来(服务刚断开、系统不让)时这个服务实例上不再重试,胶囊不出现,通知照旧。全部在主线程。
 */
class CapsuleController(
    internal val context: Context,
    internal val tasks: TaskCenterState,
    internal val foreground: AppForeground,
    /** 几个任务共用的接管队列:卡片和那一条上的先后从这里读。 */
    internal val takeoverQueue: TakeoverQueue,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val model = CapsuleModel(::reasonLabel)
    internal val flags = FeatureFlags.get(context)
    /** 任务结束后留在后台运行的那一页(没有任务时胶囊说它,卡片里能看画面、关掉)。 */
    internal val keeper get() = (context.applicationContext as MikaApp).pageKeeper
    internal val toolLabels by lazy { ToolLabels() }
    internal val appLabels = HashMap<String, String>()
    /** 各任务这一问一答此刻的样子,和对话页同一套推法(步骤、要你做的事、结果)。 */
    internal val exchanges = HashMap<String, Exchange>()

    internal var view by mutableStateOf<CapsuleView.Shown?>(null)
    internal var card by mutableStateOf<CardView?>(null)
    /** 同进程的排队队列;卡片按自己的对话数明确排队的项。 */
    internal var followUps by mutableStateOf<List<com.wangzan101.mika.task.QueuedFollowUp>>(emptyList())
    internal var preview by mutableStateOf<Bitmap?>(null)
    internal var zoomed by mutableStateOf(false)
    internal var dock by mutableStateOf(flags.capsuleDock())
    internal var edgeHidden by mutableStateOf(false)
    internal var inputUi by mutableStateOf(CardInputUi())
    /** 截到一屏时加一:一颗上闪一下。 */
    internal var flash by mutableIntStateOf(0)
    /** 点开胶囊后的扇形(见 [openArc]):开着没有,此刻的按钮(从上到下),它们在扇形窗口里的位置。 */
    internal var arcOpen by mutableStateOf(false)
    internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())
    internal var arcFrame by mutableStateOf<ArcFrame?>(null)
    /** 扇形正在收起:按钮缩回胶囊里,胶囊已经回来,放完([arcClosed])才把扇形窗口藏起来;这时扇形里的按钮点了不算。 */
    internal var arcClosing by mutableStateOf(false)
    /** 展开扇形前胶囊那个窗口多大:扇形窗口把这块也盖住(见 [ArcFrame.cover])。 */
    internal var arcFoot: IntSize? = null
    /** 点了扇形里去卡片的入口、卡片还没出来(见 [launchCard]):胶囊一直让开,点它不算。[launchJob] 是那一下还在等的(读盘)。 */
    internal var launching by mutableStateOf(false)
    internal var launchJob: Job? = null

    /** 正在截屏(浮层藏着):这时的点按、再截都不算。 */
    internal var capturing = false
    /** 正在进行的框选:胶囊收起、拆掉时随 [hide] 一起关掉(见 [RegionSession])。 */
    internal val regionSession = com.wangzan101.mika.capsule.region.RegionSession()
    /** 在卡片里发了话的那个对话:展开时跟着它的任务,好看到回答。 */
    internal var follow: String? = null
    /** 空闲卡片接着的最近那段对话(点开空闲图标时读一次)。 */
    internal var idle: CardView.Chat? = null
    /**
     * 扇形入口指定的聊天卡片(见 [launchTarget]:有任务在进行时是新对话):展开着时卡片就是它,不经 [CapsuleCards.of] 挑。
     * 收起([resetCard])、在里面开始说了([startIn] 之后卡片跟着 [follow] 看回答)、胶囊变成急事时清掉。
     */
    internal var pinned: CardView.Chat? = null
    /** 卡片里此刻是常用任务的小列表(扇形里点了「常用任务」,见 [SavedCard]);替掉卡片内容。 */
    /** 钉在四格里的小应用(编号 → 名字),后台读([refreshMiniApps]);还没读到为 null,那格照留、用「小应用」兜底。 */
    internal var miniAppNames: Map<String, String>? = null
    internal var savedList by mutableStateOf(false)
    /** 卡片里此刻在填一条常用任务的空(见 [FillCard]),填好发进 [pinned];和 [savedList] 一样替掉卡片内容、一起清掉。 */
    internal var savedFill by mutableStateOf<SavedFill?>(null)

    /** 长按说话;[talkIdle] 是空闲图标上开始说时去读的最近那段对话(说完发给它)。 */
    internal val talk = CapsuleTalk(context, { (context.applicationContext as MikaApp).voice }, scope, ::spoken)
    internal var talkIdle: Deferred<CardView.Chat>? = null
    /** 从扇形「说话」开始的这一段说完发去哪(见 [beginTalk]);长按说话、读屏的「说话」时为 null,照旧按卡片挑。 */
    internal var talkInto by mutableStateOf<CardView.Chat?>(null)
    /** 胶囊上临时闪的一句(已发出、没听清、用不了);到时自己消失。 */
    internal var note by mutableStateOf<CapsuleNote?>(null)
    internal var noteJob: Job? = null
    internal var noteCount = 0

    /**
     * 对话卡片的来回:[threadOf] 那个对话记下的全部轮次([past],后台从 [ConversationStore] 读,和对话页同一份;还没读到为 null),
     * 排最后 [shownTurns] 轮,接上还没记进去的任务;[thread] 是此刻给界面的。[threadMark] 是上次读时这个对话里有哪些任务、结束没有,
     * 变了(任务结束、拿掉,那一轮这时才记进对话)就重读。[placesOf] 按运行记录编号记着那一轮操作过的 App 和网站。
     */
    internal var thread by mutableStateOf<ChatThread?>(null)
    internal var threadOf: String? = null
    internal var past: List<PastTurn>? = null
    /** 这个对话起好的标题(没有时卡片用第一句话)。 */
    internal var pastTitle: String? = null
    internal var shownTurns = CapsuleThreads.PAGE
    internal var threadMark: Any? = null
    internal var threadJob: Job? = null
    /** 这个对话里说了、还没存下的几句,和派出去还在办的事(见 [watchSaid])。 */
    internal var said: List<LiveTurn> by mutableStateOf(emptyList())
    internal var doing: List<String> = emptyList()
    internal var saidJob: Job? = null

    /** 从这里说出去、还没答完的有几句:收着时侧键上的光跟着走,看得出在答。 */
    internal var answering by mutableIntStateOf(0)
    internal val placesOf = HashMap<String, List<String>>()
    internal val runRecords: RunRecordStore get() = (context.applicationContext as com.wangzan101.mika.MikaApp).runRecords

    /** 卡片看得见的最高高度(像素,按屏幕和输入法定);0 是还没摆过。[cardFraction] 是卡片上边的比例,记在 [FeatureFlags]。 */
    internal var cardHeight by mutableIntStateOf(0)
    internal var cardFraction = flags.capsuleCardFraction()
    /** 卡片标题栏在窗口里的位置:只有按着它能拖卡片。 */
    internal var cardHandle: Rect? = null
    /** 用户屏幕上输入法的上边;没弹出为 null。胶囊和卡片都让开它。 */
    internal var imeTop: Int? = null
    /**
     * 这一轮输入法弹出期间摆卡片用的上边:键盘变高时马上跟,变矮时忽略候选行、工具栏那种一行的高度
     * (见 [CapsuleDocking.tallestImeTop])。中文输入法打拼音时输入法多一行少一行,卡片不跟着反复变高矮、上下挪。
     * 输入法收起时清掉,下次弹出重新记。
     */
    internal var cardImeTop: Int? = null
    internal var imeJob: Job? = null

    /** 胶囊此刻的透明度(不碰它几秒后淡下去);[lastActive] 是上次碰到或状态变了的时刻。 */
    internal var alpha by mutableStateOf(1f)
    internal var lastActive = 0L
    internal var look: CapsuleLook? = null
    internal var lastLook: CapsuleLook? = null
    internal var fadeJob: Job? = null

    /** 卡片展开着;[closing] 是正在缩回胶囊那边(动效做完才真的收起)。 */
    internal var expanded = false
    internal var closing by mutableStateOf(false)
    /** 卡片真的开始出来了:这时一颗才让开(卡片排版、出来前一颗还在原处,不空着);卡片开始往回缩时一颗就回来。 */
    internal var cardOut by mutableStateOf(false)
    /** 展开前那一颗的中心(屏幕纵坐标)和卡片窗口的上边:卡片从那一颗的方位长出来、缩回去。 */
    internal var anchorY = 0
    internal var cardTop by mutableIntStateOf(0)
    internal var previewKey: String? = null
    internal var previewJob: Job? = null

    /** 「你来处理」那一条的高度比例(只在这次运行里记着)。 */
    internal var barFraction = 0f
    internal var dragging = false
    /** 手指正按着侧键拖:往里拉还是沿着边挪(见 [EdgeKey]);没有时为 null。 */
    internal var grip: EdgeGrip? = null
    /** 卡片是从侧键拉出来的:收起后边上直接还是那颗侧键,不先冒出一颗圆的。 */
    internal var pulled = false
    /** 开着的不是整张卡片,只有一条发送框([SayBar])。 */
    internal var slim by mutableStateOf(false)
    /** 发送框让开一会儿(去挑照片、在听你说话):说给哪段对话、当时写到哪了,回来照原样接上。 */
    internal var aside: AsideBar? = null
    /** 卡片被往边上推了多远(像素,朝停靠的那一边);推够了松手就收起。 */
    internal var cardPush by mutableStateOf(0f)
    private var pushing: Boolean? = null
    /** 正在放收起动效:这一颗正朝边上缩小淡出,播完([finishTuck])才换成贴边的侧键。 */
    internal var tucking by mutableStateOf(false)
    /** 收起动效放完、窗口已经挪到屏幕外,等下一帧再换成侧键(这一帧画面上什么都没有,不闪)。 */
    internal var tuckPending by mutableStateOf(false)
    internal var tuckJob: Job? = null
    internal var dragStartX = 0
    internal var dragStartY = 0
    internal var placedY = 0
    /** 卡片窗口的上边。 */
    internal var cardY = 0
    internal var snap: ValueAnimator? = null

    /**
     * 两个浮层窗口,各自待在自己的位置上,展开、收起时谁都不挪:[window] 放一颗、胶囊和那一条,停在边上;[cardWindow] 放卡片,
     * 左右居中(收起时显式设为不可见,里面随后空出来,不挡下面的 App)。一个窗口在一颗和卡片的位置间来回挪,系统会把挪动做成滑过去的动画
     * (安卓原版的窗口移动动画),看上去是一颗从中间滑回边上、卡片从边上滑到中间。
     */
    internal var window: OverlayWindow? = null
    internal var cardWindow: OverlayWindow? = null
    /** 扇形那一块窗口,在卡片窗口上面;平时显式设为不可见、里面是空的,不挡下面的 App。 */
    internal var arcWindow: OverlayWindow? = null
    /** 长按说话时的面板,在一颗那个窗口下面(压暗不盖住胶囊);平时空着没有大小。加不上时不能长按说话。 */
    internal var panelWindow: OverlayWindow? = null
    /** 窗口加在哪个服务实例上;服务换了,旧窗口已随旧实例拆掉。 */
    internal var windowOn: ScreenAccessibility? = null
    /** 在这个服务实例上加窗口失败过:不再试,等服务重连。 */
    internal var failedOn: ScreenAccessibility? = null
    internal var tick: Job? = null
    internal val ticks = MutableStateFlow(0)
    internal var last: Snapshot? = null

    internal val _showing = MutableStateFlow(false)
    /** 胶囊此刻真的显示在亮着的屏幕上;任务服务据此把「需要你」通知发得安静些。 */
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        val screen = DeviceStateWatcher(context) { -1 }
        val mode = flags.capsuleModeChanges()
        val fullscreen = combine(flags.capsuleHideFullscreenChanges(), ScreenAccessibility.instance, mode) { enabled, service, m ->
            service.takeIf { enabled && m != CapsuleMode.Off }
        }.flatMapLatest { service -> service?.overlays()?.fullscreenChanges() ?: flowOf(false) }
        scope.launch {
            combine(
                combine(
                    runs(),
                    combine(
                        mode,
                        flags.capsuleIdleOpacityChanges(),
                        flags.capsuleHideAtEdgeChanges(),
                        flags.capsuleCardScaleChanges(),
                    ) { m, opacity, hideAtEdge, cardScale -> RenderSettings(m, opacity, hideAtEdge, cardScale) },
                    foreground.visible, screen.locked, ScreenAccessibility.instance,
                ) { r, settings, f, l, a ->
                    Snapshot(r, settings.mode, f, l, a,
                        opacity = settings.opacity, hideAtEdge = settings.hideAtEdge, cardScale = settings.cardScale)
                }.combine(fullscreen) { s, full -> s.copy(fullscreen = full) },
                ticks,
                keeper.page,
                // 主动能力判为值得提醒、还没看的条数(只要个数)
                com.wangzan101.mika.proactive.NoticeHintList.unseenCount(context),
            ) { s, _, kept, notices -> s.copy(kept = kept, notices = notices) }
                // 用户在 Mika 里开着哪个对话:开着办完那件的对话就算看过结果
                .combine(ConversationStore.shared(context).current) { s, current -> s.copy(viewing = (current as? CurrentChat.Open)?.id) }
                .collect(::render)
        }
        // 「长按胶囊直接说话」开关变了:长按马上按新的来(见 [applyDrag])
        scope.launch { flags.capsuleHoldToTalkChanges().collect { applyDrag() } }
        // 设置里换了、排了固定四格:扇形开着时按新的四格重拼(正在收起时不动,让它缩完)
        scope.launch { (context.applicationContext as MikaApp).crossDevice.state.collect { if (arcOpen && !arcClosing) layoutArc() } }
        scope.launch { flags.capsuleSlotsChanges().collect { refreshMiniApps(); if (arcOpen && !arcClosing) layoutArc() } }
        // 小应用存了新版本(可能改了名)、回退了:钉着的那格跟着换名字
        scope.launch { com.wangzan101.mika.miniapp.MiniApps.get(context).changes.collect { refreshMiniApps() } }
        // 说话面板出来时铺满整屏(压暗背后),收起时显式收掉(见 [syncPanelWindow])
        scope.launch { snapshotFlow { talk.active to talkCancellable() }.collect { syncPanelWindow() } }
        // 排队条:卡片按自己的对话显示还有几件
        scope.launch { (context.applicationContext as MikaApp).followUpQueue.changes.collect { followUps = it } }
        // 停止后的交代写好(或写不成)时那一轮已改进对话:重读记下的轮次
        scope.launch { tasks.summarizing.collect { threadOf?.let(::loadPast) } }
        // 对话删掉了:见 [forget]
        scope.launch { ConversationStore.shared(context).deletions.collect(::forget) }
        // 卡片上这个对话变了(别的窗口说了话、存下了回答,用户改了名、后台起好了标题):重读
        scope.launch {
            val store = ConversationStore.shared(context)
            store.changes.collect { id -> if (id == threadOf) loadPast(id) }
        }
        // 转屏:按记下的边和比例重新摆;系统给新尺寸可能稍晚一点,过一会儿再摆一次
        context.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                // 扇形按转屏前的位置摆的:直接收起(不放动效),再点一下按新的位置展开
                closeArc(instant = true)
                // 屏幕尺寸换了,上一轮记的输入法位置不再作数;等输入法窗口的下一次变化重新记
                cardImeTop = null
                place()
                scope.launch {
                    delay(ROTATE_SETTLE_MS)
                    place()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
    }

    /** 导入备份后关闭 Mika:马上拆掉浮层,不等进程结束([com.wangzan101.mika.MikaRestart])。 */
    fun stopNow() {
        hide(clearLastLook = true)
    }

    internal data class RenderSettings(
        val mode: CapsuleMode,
        val opacity: CapsuleIdleOpacity,
        val hideAtEdge: Boolean,
        val cardScale: CapsuleCardScale,
    )

    internal data class Snapshot(
        val runs: List<CapsuleRun>, val mode: CapsuleMode, val mikaInForeground: Boolean, val locked: Boolean,
        val service: ScreenAccessibility?,
        /** 任务结束后留在后台运行的那一页。 */
        val kept: KeptPage? = null,
        val opacity: CapsuleIdleOpacity = CapsuleIdleOpacity.DEFAULT,
        val notices: Int = 0,
        /** 展开卡片的缩放档位,改了当场生效(见 [CardOverlay])。 */
        val cardScale: CapsuleCardScale = CapsuleCardScale.DEFAULT,
        val hideAtEdge: Boolean = false,
        val fullscreen: Boolean = false,
        /** 用户在 Mika 里此刻开着的对话(见 [CapsuleInputs.viewing])。 */
        val viewing: String? = null,
    )

    /**
     * 各任务此刻的样子。任务收尾后会从 [TaskCenterState.runs] 里拿掉;拿掉时它的状态已是终态,
     * 还带着它(到任务列表再变为止),模型才能记下「办好了」并停一会儿,停完以后再列着它模型也不算。
     * 没到终态就被拿掉的(服务被销毁)直接不算。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun runs(): Flow<List<CapsuleRun>> {
        var previous = emptyList<TaskRun>()
        return tasks.runs.flatMapLatest { current ->
            val gone = previous.filter { r -> current.none { it === r } && !r.state.value.isActive() }
            previous = current
            val all = current + gone
            exchanges.keys.retainAll(all.map { it.key }.toSet())
            if (all.isEmpty()) flowOf(emptyList())
            else combine(all.map { r ->
                // 此刻在操作画面:有自己的虚拟屏,或正在用内置浏览器(卡片据此选任务卡片还是对话卡片)。
                // 卡片上写的是给人看的那句([TaskRun.shownGoal]):数据来源、条件检查的 goal 是写给模型的
                combine(r.state, r.takeoverStage, r.activities, r.displayId, r.webOpen) { s, st, acts, display, web ->
                    CapsuleRun(
                        r.key, r.conversationId, s, st, r.shownGoal, exchange(r, s, acts),
                        runId = r.runId.value, onScreen = display >= 0 || web,
                    )
                }.combine(r.steers) { c, steers -> c.copy(steers = steers) }
            }) { it.toList() }.combine(takeoverQueue.changes) { list, _ ->
                // 接管队里的先后:排队变了(前面那件交还了)就重读,下一件马上成为「需要你」
                list.map { c ->
                    val owner = all.firstOrNull { it.key == c.key }?.takeover ?: return@map c
                    val ahead = takeoverQueue.ahead(owner)
                    if (ahead < 0) c else c.copy(queueAhead = ahead, queueBehind = takeoverQueue.behind(owner))
                }
            }
        }
    }

    internal fun exchange(r: TaskRun, s: TaskState, acts: List<RunEvent.Activity>): Exchange {
        val before = exchanges[r.key] ?: Exchange(r.shownGoal, emptyList(), ExchangeStatus.Working, live = true)
        return ChatViewModel.reduce(before.copy(activities = acts), s, ::appLabel, toolLabels::label).also { exchanges[r.key] = it }
    }

    /** 示范开始后收起卡片，免得盖住用户要指的地方。 */
    fun yieldToTeaching() {
        if (expanded) collapse()
    }

    /** 按着标题栏上下拖卡片(左右居中不动);松手记下上边的比例,下次展开、换卡片和转屏后按它摆。 */
    internal val cardDrag = object : OverlayDrag {
        override fun start() {
            dragging = true
            dragStartY = cardY
            pushing = null
        }

        override fun move(dx: Float, dy: Float) {
            // 先往哪边动就是哪件事:往边上推是收起,上下是挪位置
            if (pushing ?: (kotlin.math.abs(dx) > kotlin.math.abs(dy)).also { pushing = it }) return pushCard(dx)
            val w = cardWindow ?: return
            val a = cardArea() ?: return
            if (!dragging) return
            val base = area(ime = false) ?: a
            w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, CardDocking.dragY(dragStartY, dy, base, a, cardFull(base), w.height)))
        }

        override fun end(dx: Float, dy: Float) {
            val w = cardWindow
            val a = cardArea()
            val was = dragging
            dragging = false
            if (pushing == true) return letGoCard()
            if (!was || w == null || a == null) return
            val base = area(ime = false) ?: a
            val full = cardFull(base)
            cardFraction = CardDocking.release(CardDocking.dragY(dragStartY, dy, base, a, full, w.height), base, full)
            flags.setCapsuleCardFraction(cardFraction)
            place()
        }
    }

    /** 拖胶囊(左右上下)或「你来处理」那一条(只上下);卡片见 [cardDrag]。 */
    internal val drag = object : OverlayDrag {
        override fun start() {
            val w = window ?: return
            val a = area() ?: return
            snap?.cancel()
            // 刚收起、还差一帧换成侧键时抓住它:就当作已经是侧键
            if (tuckPending) commitTuck()
            if (edgeHidden) {
                gripKey()
                return
            }
            // 先立起 dragging:紧接着的 wake() 里会 fade,那里看见正在拖就不再 place,窗口不先跳回停靠位
            dragging = true
            wake()
            dragStartX = CapsuleDocking.dockedX(dock.side, a, w.width)
            dragStartY = placedY
        }

        override fun move(dx: Float, dy: Float) {
            val w = window ?: return
            val a = area() ?: return
            if (!dragging) return
            if (grip != null) return moveKey(dx, dy)
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar()) w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, y))
            else w.place(OverlayPlacement(Gravity.TOP or Gravity.LEFT, CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width), y))
        }

        override fun end(dx: Float, dy: Float) {
            val w = window
            val a = area()
            if (!dragging || w == null || a == null) {
                dragging = false
                grip = null
                return
            }
            dragging = false
            if (grip != null) return releaseKey(dy)
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar()) {
                barFraction = CapsuleDocking.fraction(y, a, dp(BAR_DP))
                place()
                return
            }
            val x = CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width)
            val base = area(ime = false) ?: a
            dock = CapsuleDocking.release(x, y, w.width, w.height, a, base)
            flags.setCapsuleDock(dock)
            wake()
            snapTo(x, y, CapsuleDocking.dockedX(dock.side, a, w.width))
        }
    }

    /** 一颗那个窗口交来的长按:开始说、手指移动算落点、松开按落点收尾。 */
    internal val talkHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = beginTalk(byTouch = true)

        override fun move(rawX: Float, rawY: Float) {
            if (talk.byTouch) talk.move(rawX, rawY, dp(TARGET_SLOP_DP))
        }

        override fun end(rawX: Float, rawY: Float) {
            if (!talk.byTouch) return
            talk.finish(CapsuleVoice.drop(rawX, rawY, talk.cancelAt, talk.editAt, dp(TARGET_SLOP_DP)))
        }

        override fun cancel() {
            if (talk.byTouch) talk.abort()
        }
    }

    /** 关了「长按胶囊直接说话」时的长按:截下来什么都不做,不震、不说话,也不当成点了一下。 */
    internal val ignoreHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = Unit
        override fun move(rawX: Float, rawY: Float) = Unit
        override fun end(rawX: Float, rawY: Float) = Unit
        override fun cancel() = Unit
        override val haptic = false
    }

    internal val actions = object : CardActions {
        override fun collapse() = this@CapsuleController.collapse()
        override fun stop(runKey: String) = TaskService.cancel(context, runKey)
        override fun takeOver(runKey: String) {
            // 和通知上的「我来处理」一样带着这次等待的编号:点在已经换掉的旧等待上不算数
            TaskService.takeOver(context, waitKey = runFor(runKey)?.takeover?.waitKey, runKey = runKey)
            collapse()
        }
        override fun resume(runKey: String) = TaskService.resume(context, runKey)
        override fun answer(runKey: String, text: String) = TaskService.answer(context, text, runKey)
        override fun approve(runKey: String, requestKey: Int) = TaskService.approve(context, requestKey, runKey)
        override fun approveForTask(runKey: String, requestKey: Int) = TaskService.approveForTask(context, requestKey, runKey)
        override fun decline(runKey: String, requestKey: Int) = TaskService.decline(context, requestKey, runKey)
        override fun openMika(conversationId: String) {
            open(conversationId)
            collapse()
        }
        override fun zoom(on: Boolean) = this@CapsuleController.zoom(on)
        override fun openInput() = this@CapsuleController.openInput()
        override fun draft(text: String) {
            inputUi = inputUi.copy(draft = text)
        }
        override fun send() = this@CapsuleController.send()
        override fun freshChat(fresh: Boolean) = this@CapsuleController.freshChat(fresh)
        override fun loadEarlier() = this@CapsuleController.loadEarlier()
        override fun captureScreen() = captureForCard()
        override fun captureRegion() = startRegionCapture()
        override fun dropScreen() {
            inputUi = inputUi.copy(screen = null)
        }
        override fun setFollowUpMode(mode: FollowUpMode) {
            inputUi = inputUi.copy(followUpMode = mode)
        }
        override fun pick(kind: PickKind) = this@CapsuleController.pick(kind)
        override fun dropFile(uri: String) {
            inputUi = inputUi.copy(files = inputUi.files.filterNot { it.uri == uri })
            AttachFiles.letGo(context, listOf(uri))
        }
        override fun openFile(file: PendingAttachment) {
            collapse()
            scope.launch { AttachFiles.openPending(context, file.uri, file.name) }
        }
        override fun closeKeptPage() {
            keeper.close(KeptPageClose.User)
            collapse()
        }
        override fun teach() {
            openTeach(inputUi.draft.trim().takeIf { it.isNotEmpty() })
            collapse()
        }
        override fun voiceChat() {
            val intent = com.wangzan101.mika.task.TaskService.openAppIntent(context)
                .putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_OPEN_VOICE_CALL, true)
            runCatching { context.startActivity(intent) }
            collapse()
        }
        override fun hideCapsule() {
            // 和设置 › 悬浮胶囊里选「关闭」同一处:开关一变,render 按 CapsuleModel 收掉胶囊和卡片(hide),任务和通知不受影响
            flags.setCapsuleMode(CapsuleMode.Off)
            android.widget.Toast.makeText(context, CardCopy.hiddenHint(tile = CapsuleTileService.isAvailable(context)), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    internal fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    internal companion object {
        const val TAG = "MikaCapsule"
        /** 看得见的胶囊离屏幕左右边、离状态栏和底部。 */
        const val EDGE_MARGIN_DP = 12
        const val TOP_GAP_DP = 8
        /** 胶囊、那一条连同阴影边的窗口高度(按比例摆高度时用)。 */
        const val PILL_DP = 40 + 16
        /**
         * 一颗(圆形图标)连同四周阴影边的窗口宽高:胶囊窗口平时就是这个大小,**藏起来时也不变小**,
         * 只是整块挪到屏幕外只留 [SLIVER_DP];出来时窗口尺寸不变,系统不会跑缩放过渡,拖动第一帧就跟手。
         */
        const val BALL_DP = 40 + 16
        /** 藏起来时露在屏幕边上的侧键宽度。 */
        const val SLIVER_DP = 20
        const val BAR_DP = 48 + 16
        const val SNAP_MS = 220L
        /** 收起动效放完后等下一帧才换侧键;超过这么久还没等到帧(浮层帧停了)就直接换。 */
        const val TUCK_COMMIT_MS = 50L

        const val ROTATE_SETTLE_MS = 300L
        /**
         * 输入法一下矮了这么多(dp)才当作换了面板(表情、手写这类),卡片跟着还原;拼音候选行、工具栏
         * 多一行少一行远不到这个高度,不跟,免得打字时卡片一直变大小(见 [CapsuleDocking.tallestImeTop])。
         */
        const val IME_SHRINK_JUMP_DP = 120
        /** 说话时两个落点各自外扩多少算拖到了。 */
        const val TARGET_SLOP_DP = 14
        /** 胶囊上闪的那句停多久:发出了、没听清、出错或用不了。 */
        const val NOTE_SENT_MS = 1_500L
        const val NOTE_SHORT_MS = 2_000L
        const val NOTE_LONG_MS = 3_500L
        /** 截屏前收起卡片里的输入法,最多等它这么久下去。 */
        const val IME_GONE_MS = 700L
        const val IME_POLL_MS = 30L
    }
}

/**
 * 一颗和卡片两个窗口此刻该不该显示;卡片收尾完成后无论动画停在哪一帧都不能再显示。扇形开着时一颗让开,扇形一开始收起([arcClosing])就回来。
 * [launching]:点了扇形里去卡片的入口,卡片还没出来(在读盘、在排版):一颗一直让开,不先回来再被卡片顶走、看着像没点上。
 */
internal data class CapsuleWindowVisibility(val capsule: Boolean, val card: Boolean)

internal fun capsuleWindowVisibility(
    expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean, arcClosing: Boolean = false, launching: Boolean = false,
): CapsuleWindowVisibility =
    CapsuleWindowVisibility(capsule = !launching && (!arcOpen || arcClosing) && (!expanded || !cardOut || closing), card = expanded)

/** 胶囊上临时闪的一句:[kind] 定前面的标记(办好了是勾、没办成是叹号);[opensMika] 时点它打开 Mika;[id] 每句不同(胶囊按它重新定宽)。 */
internal data class CapsuleNote(val text: String, val kind: CapsuleKind, val opensMika: Boolean, val id: Int)
