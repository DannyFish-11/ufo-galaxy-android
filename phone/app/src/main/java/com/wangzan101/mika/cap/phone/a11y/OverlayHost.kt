package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.AppLanguage
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.graphics.Rect
import android.view.KeyEvent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import android.view.Display
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 浮层窗口摆在哪:[gravity] 用 [android.view.Gravity] 的组合,[x]/[y] 是离那条边的像素。
 * 坐标按整块屏幕算(包括状态栏、刘海和底部手势条那几条),要避开哪里由调用方按 [OverlayArea] 定。
 */
data class OverlayPlacement(val gravity: Int, val x: Int = 0, val y: Int = 0)

/** 此刻屏幕(按当前方向)的宽高,和四边被状态栏、刘海、导航栏或手势条占掉的像素。 */
data class OverlayArea(
    val width: Int, val height: Int,
    val insetLeft: Int = 0, val insetTop: Int = 0, val insetRight: Int = 0, val insetBottom: Int = 0,
    /** 屏幕底部系统一定截走的手势区有多高(上滑回桌面那一带,手势导航时比导航栏高);读不到时为 0。 */
    val gestureBottom: Int = 0,
)

/**
 * 拖动窗口:手指按下后移过系统的触摸阈值才算拖动,这时窗口里正按着的按钮收到取消,不会再当成点按。
 * 可以只让窗口里的一块(把手,见 [OverlayWindow.draggable])能拖,别处的滑动照常交给里面的内容(例如滚动)。
 * [move]/[end] 给的是手指自按下以来在屏幕上移了多少像素(按屏幕坐标算,窗口跟着手指动也不会抖)。
 */
interface OverlayDrag {
    fun start()
    fun move(dx: Float, dy: Float)
    fun end(dx: Float, dy: Float)
}

/**
 * 长按:手指按下后不动(没移过触摸阈值)满 holdMs 才算长按,先移过阈值就是拖,之后不再算长按(见 [HoldGesture])。
 * 长按开始后窗口不跟着拖,手指在屏幕上的位置(屏幕坐标)交给这里;窗口里正按着的按钮这时收到取消,单击不再成立。
 */
interface OverlayHold {
    fun start(rawX: Float, rawY: Float)
    fun move(rawX: Float, rawY: Float)
    fun end(rawX: Float, rawY: Float)
    /** 系统把这串触摸收走了(例如窗口被拆、来电):这次长按不算数。 */
    fun cancel()
    /** 长按成立时轻震一下;只是把长按吞掉、什么都不做的接收方给 false,不震。 */
    val haptic: Boolean get() = true
}

/**
 * 一串触摸算点按、拖动还是长按(纯逻辑,时钟由调用方管):[down] 后先是 [Kind.Tap](还可能是点按);
 * 手指离按下处超过 [slopPx] 就是 [Kind.Drag];还是 Tap 时到点([timeout])就是 [Kind.Hold]。定下拖或长按后不再变,下一次 [down] 重来。
 */
class HoldGesture(private val slopPx: Float) {
    enum class Kind { Tap, Drag, Hold }

    var kind = Kind.Tap
        private set

    fun down(): Kind {
        kind = Kind.Tap
        return kind
    }

    /** 手指此刻离按下处 [dist] 像素。 */
    fun move(dist: Float): Kind {
        if (kind == Kind.Tap && dist > slopPx) kind = Kind.Drag
        return kind
    }

    fun timeout(): Kind {
        if (kind == Kind.Tap) kind = Kind.Hold
        return kind
    }
}

/**
 * 借无障碍服务在用户的屏幕(主屏)上画浮层:窗口类型是无障碍浮层,不需要「显示在其他应用上层」权限。
 * 只管机制:加窗口、换位置、拖动、切换能不能接收键盘、拆窗口;画什么由调用方给的 Compose 内容决定。
 * 窗口只有内容那么大,内容以外的地方照常交给下面的 App。
 * 服务断开时由 [ScreenAccessibility] 调 [closeAll],窗口跟着拆掉。只在主线程用。
 */
class OverlayHost internal constructor(private val service: ScreenAccessibility) {
    private val windows = mutableListOf<OverlayWindow>()
    private val injectedGestures = InjectedGestures { isolate ->
        forEachGestureWindow(windows.toList()) { it.isolateInjectedGestures(isolate) }
    }

    /** 正在注入手势:这时所有窗口都临时不接触摸(见 [OverlayWindow.isolateInjectedGestures])。 */
    internal val gesturesIsolated: Boolean get() = injectedGestures.isolated

    /**
     * 加一个包住内容大小的浮层窗口。平时不抢焦点、点不到的地方照常交给下面的 App;
     * [onOutside] 给了时,在窗口外面按下会通知它(收起卡片用)。[touchable] 为 false 时窗口只画、不接触摸(按在上面等于按在下面的 App 上)。
     * [allowOffscreen] 为 true 时窗口可以摆到屏幕外、系统不再把它夹回屏内;只给确实要半露在屏外的窗口(胶囊贴边)用,其余浮层保留这层保护。
     * [wide] 为 true 时窗口和屏幕一样宽(卡片要能一直滑到屏幕边上),高还是包住内容。
     * 加不上(服务已断开、系统不让)时返回 null,不抛错。
     */
    fun open(
        placement: OverlayPlacement,
        onOutside: (() -> Unit)? = null,
        touchable: Boolean = true,
        secure: Boolean = false,
        allowOffscreen: Boolean = false,
        wide: Boolean = false,
        content: @Composable () -> Unit,
    ): OverlayWindow? {
        val owners = OverlayOwners()
        val frame = OverlayFrame(service).apply {
            setViewTreeLifecycleOwner(owners)
            setViewTreeSavedStateRegistryOwner(owners)
            setViewTreeViewModelStoreOwner(owners)
            addView(
                ComposeView(AppLanguage.wrap(service)).apply { setContent(content) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            this.onOutside = onOutside
        }
        val params = WindowManager.LayoutParams(
            // 包住内容的窗口系统会先按对话框的宽度量,内容要占满屏宽时得明说
            if (wide) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // 胶囊贴边时把整块窗口挪出去只留侧键,要系统别把它夹回屏内
                (if (allowOffscreen) WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0) or
                (if (touchable && !injectedGestures.isolated) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                (if (secure) WindowManager.LayoutParams.FLAG_SECURE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            // 按整块屏幕摆,不让系统再把窗口挤进状态栏、导航栏以内:要避开哪里由调用方按 area() 定。
            // fitInsetsTypes 是安卓 11 起才有的;更早的系统没有这项,窗口本来就按整块屏幕摆。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            // 伸进刘海得用 ALWAYS(安卓 11 起);更早的系统用 SHORT_EDGES,竖屏下同样能画到刘海区。
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            place(placement)
        }
        val window = OverlayWindow(this, frame, params, owners, touchable)
        owners.start()
        return try {
            wm().addView(frame, params)
            windows += window
            window
        } catch (e: RuntimeException) {
            // 服务刚断开时窗口令牌已失效,或系统不允许这类窗口:当作没有浮层
            MikaLog.w(TAG, "overlay unavailable", e)
            owners.destroy()
            null
        }
    }

    /** 此刻屏幕的大小和四边被系统栏、刘海占掉的部分(转屏后跟着变)。读不到时退回显示尺寸,上下各留一条状态栏常见的高度。 */
    fun area(): OverlayArea = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) fallbackArea() else runCatching {
        val m = wm().currentWindowMetrics
        val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val g = runCatching { m.windowInsets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom }.getOrDefault(0)
        OverlayArea(m.bounds.width(), m.bounds.height(), i.left, i.top, i.right, i.bottom, gestureBottom = g)
    }.getOrElse { fallbackArea() }

    private fun fallbackArea(): OverlayArea {
        val d = service.resources.displayMetrics
        val bar = (FALLBACK_INSET_DP * d.density).toInt()
        return OverlayArea(d.widthPixels, d.heightPixels, insetTop = bar, insetBottom = bar)
    }

    /**
     * 用户屏幕上输入法的上边(屏幕坐标);没弹出时为 null。不论输入法是对着哪个 App 弹的(包括 Mika 自己的浮层),
     * 胶囊和卡片都据此让开。窗口一变就重读,读不到窗口时当作没弹出。
     */
    fun imeTop(): Flow<Int?> = service.windowChanges().onStart { emit(Unit) }
        .map { readImeTop() }
        .distinctUntilChanged()

    /** Enabled only for the optional fullscreen preference. No screenshots, text or app content. */
    fun fullscreenChanges(): Flow<Boolean> = flow {
        while (currentCoroutineContext().isActive) {
            // 读窗口尺寸和状态栏可见性要 Android 11;更早的系统不识别全屏
            emit(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) false else runCatching {
                val metrics = wm().currentWindowMetrics
                val windows = service.windowsOn(Display.DEFAULT_DISPLAY)
                val app = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }
                val bounds = app?.let { Rect().also(it::getBoundsInScreen) }
                val safe = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                FullscreenApp.matches(metrics.bounds.width(), metrics.bounds.height(),
                    metrics.windowInsets.isVisible(WindowInsets.Type.statusBars()),
                    bounds?.let { AppBounds(it.left, it.top, it.right, it.bottom) },
                    safe.bottom, safe.left, safe.top, safe.right)
            }.getOrDefault(false))
            delay(500)
        }
    }.distinctUntilChanged()

    private fun readImeTop(): Int? = runCatching {
        service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { w -> Rect().also(w::getBoundsInScreen) }
            ?.takeIf { !it.isEmpty }?.top
    }.getOrNull()

    /**
     * 自有注入手势执行期间让所有浮层不接触摸,手势落到胶囊或卡片的位置也交给下面的 App。
     * 结束后恢复每个窗口原本能不能接触摸;原本不接触摸的面板不会被误改成可触摸。嵌套手势只在外层结束时恢复。
     * 调用方取消协程时也等系统手势收尾再恢复:取消等待并不会撤掉已经注入系统的触摸。
     */
    suspend fun <T> passInjectedGesturesThrough(block: suspend () -> T): T = injectedGestures.passThrough(block)

    /**
     * 把此刻所有浮层临时藏起来,返回恢复动作。区域截图在截屏前调用,避免把球、卡片、键盘以外的自己的条也截进去。
     * 临时隐藏和窗口主人自己的显隐分开叠加(见 [OverlayWindow.setVisible]):藏着期间主人照样改显隐,恢复时只撤掉临时隐藏。
     * 之后新加的窗口(冻结帧)不在这份名单里,不会被一起藏住。
     */
    internal fun conceal(): OverlayConceal = OverlayConceal(windows.map { it.show })

    /** 等藏起来的那一帧交给合成器。没有窗口时也空等两帧,给输入法让开的时间。 */
    internal suspend fun awaitFrames() {
        val anchor = windows.firstOrNull { it.isOpen }
        if (anchor != null) anchor.awaitPresented()
        else repeat(2) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) }
            }
        }
    }

    /** 拆掉全部浮层(服务断开时)。 */
    fun closeAll() {
        windows.toList().forEach(OverlayWindow::close)
    }

    internal fun wm(): WindowManager = service.getSystemService(WindowManager::class.java)

    internal fun forget(window: OverlayWindow) {
        windows.remove(window)
    }

    private companion object {
        const val TAG = "MikaOverlay"
        const val FALLBACK_INSET_DP = 24
    }
}

/**
 * 一个浮层窗口的显隐:窗口主人要不要显示([want])和宿主的临时隐藏([setConcealed])分开记,
 * 实际可见 = 主人要显示 && 没在临时隐藏。临时隐藏期间主人改的显隐照样记下,撤掉临时隐藏后按主人最新的意思显示。
 */
internal class OverlayShow(private val apply: (visible: Boolean) -> Unit) {
    var wanted = true
        private set
    var concealed = false
        private set
    val visible: Boolean get() = wanted && !concealed

    fun want(visible: Boolean) {
        wanted = visible
        apply(this.visible)
    }

    fun setConcealed(concealed: Boolean) {
        this.concealed = concealed
        apply(visible)
    }
}

/** 一次 [OverlayHost.conceal]:立刻临时藏起名单里的窗口;[restore] 只撤掉这层临时隐藏,重复调用只有第一次生效。 */
internal class OverlayConceal(private val targets: List<OverlayShow>) {
    private var restored = false

    init {
        targets.forEach { it.setConcealed(true) }
    }

    fun restore() {
        if (restored) return
        restored = true
        targets.forEach { it.setConcealed(false) }
    }
}

/** [OverlayHost.open] 加上的一个窗口。拆掉之后再调用什么都不做。 */
class OverlayWindow internal constructor(
    private val host: OverlayHost,
    private val frame: OverlayFrame,
    private val params: WindowManager.LayoutParams,
    private val owners: OverlayOwners,
    private var touchable: Boolean,
) {
    var isOpen = true
        private set

    /** 主人的显隐([setVisible])和宿主的临时隐藏([OverlayHost.conceal])叠在一起决定实际可见。 */
    internal val show = OverlayShow { visible ->
        if (isOpen) {
            if (!visible && frame.visibility == View.VISIBLE) hiddenAt = SystemClock.uptimeMillis()
            frame.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        }
    }

    /** 窗口此刻的宽高(像素);还没排版时为 0。 */
    val width: Int get() = frame.width
    val height: Int get() = frame.height

    /** 换位置。 */
    fun place(placement: OverlayPlacement) {
        if (!isOpen || params.gravity == placement.gravity && params.x == placement.x && params.y == placement.y) return
        params.place(placement)
        update()
    }

    /**
     * 能拖动时给 [drag],不能拖给 null。[handle] 是只有按在这块里才拖(窗口内的像素坐标,例如卡片的标题栏),
     * 为 null 时按在哪都能拖;是空的时哪儿都不能拖。
     */
    fun draggable(drag: OverlayDrag?, handle: Rect? = null) {
        if (!isOpen) return
        frame.drag = drag
        frame.handle = handle?.let(::Rect)
    }

    /**
     * 能长按时给 [hold],不能给 null:按着不动 [holdMs] 毫秒是长按(和 [draggable] 的拖动互斥,先动了就是拖)。
     * 长按开始时轻震一下,窗口里的按钮收到取消。
     */
    fun holdable(hold: OverlayHold?, holdMs: Long = 400) {
        if (!isOpen) return
        frame.setHold(hold, holdMs)
    }

    /**
     * 铺满整块屏幕(例如按住说话时压暗背后的那一层),或回到包住内容大小。平时空着的窗口包住内容就没有大小,
     * 不占一块整屏的画布;要铺满时才铺满(包住内容的窗口系统会先按对话框的宽度量,内容填满也到不了整屏)。
     */
    fun setFullScreen(full: Boolean) {
        if (!isOpen) return
        val size = if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        if (params.width == size && params.height == size) return
        params.width = size
        params.height = size
        update()
    }

    /** 贴着屏幕边的窗口:手指从这里往里拉是拉它,不是系统的侧滑返回(只占窗口这么高的一段,别处照常能返回)。 */
    fun ownEdge() {
        if (isOpen) frame.ownEdge = true
    }

    /** 轻震一下。 */
    fun tick() {
        if (isOpen) frame.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    /** 能接收键盘时(见 [setFocusable])用户按了返回键;输入法开着时返回键先收起输入法,不到这里。 */
    fun onBack(onBack: (() -> Unit)?) {
        if (isOpen) frame.onBack = onBack
    }

    /** 按到窗口里面(不论按在哪)时调 [onTouch]:调用方据此恢复透明度,并读取这次真实触摸的落点和来源。 */
    fun onTouch(onTouch: ((MotionEvent) -> Unit)?) {
        if (isOpen) frame.onTouch = onTouch
    }

    /**
     * 接不接触摸:不接时只画,按在上面等于按在下面的 App 上(创建时的 [OverlayHost.open] 的 touchable)。
     * 正在注入手势时先记下,注入完按这个恢复。
     */
    fun setTouchable(touchable: Boolean) {
        if (!isOpen || this.touchable == touchable) return
        this.touchable = touchable
        isolateInjectedGestures(host.gesturesIsolated)
    }

    /** 注入手势期间临时不接触摸;结束时按这个窗口此刻的 [touchable] 恢复。 */
    internal fun isolateInjectedGestures(isolate: Boolean) {
        if (!isOpen) return
        val flags = if (touchable && !isolate) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags == params.flags) return
        params.flags = flags
        update()
    }

    /** 内容大小变了(胶囊换成卡片、转屏后重排)时调 [onResize],调用方据此重新摆位置。 */
    fun onResize(onResize: (() -> Unit)?) {
        if (isOpen) frame.onResize = onResize
    }

    /**
     * 整个窗口显示或隐藏。只把 Compose 内容清空会等下一次排版和换帧,旧帧可能还留在系统的窗口画布上;
     * 关闭、交替两个窗口时必须显式切换可见性,不能拿空内容当作已经不可见。
     */
    fun setVisible(visible: Boolean) {
        if (!isOpen) return
        show.want(visible)
    }

    /** 窗口此刻显示着:还没拆掉,也没被 [setVisible] 藏起来。 */
    val visible: Boolean get() = isOpen && frame.visibility == View.VISIBLE

    /** 上次被 [setVisible] 藏起来的时刻([SystemClock.uptimeMillis])。 */
    private var hiddenAt = 0L

    /**
     * 刚被 [setVisible] 藏起来,系统可能还没把它从屏幕上撤下:藏起来后的那次排版才把窗口设为隐藏,合成器下一个刷新才换上。
     * 藏起来超过 [GONE_SETTLE_MS] 的、显示着的、拆掉了的都不算。要它真的不在屏幕上(截屏)时见 [awaitOverlaysGone]。
     */
    val settling: Boolean get() = isOpen && frame.visibility != View.VISIBLE && SystemClock.uptimeMillis() - hiddenAt < GONE_SETTLE_MS

    /** 内容改成铺满窗口。全屏冻结帧要用它,包住内容的测量到不了屏幕边。 */
    fun fillContent() {
        if (!isOpen) return
        val child = frame.getChildAt(0) ?: return
        child.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        child.requestLayout()
    }

    /**
     * 能不能接收键盘:要在浮层里打字时打开(输入法才会弹出来对着它),收起时立刻关上,把焦点还给下面的 App。
     * [showIme] 为 false 时窗口能收返回键,但先不把输入法叫出来(冻结帧要保持 1:1,不能被键盘挤变形)。
     */
    fun setFocusable(focusable: Boolean, showIme: Boolean = focusable) {
        if (!isOpen) return
        val flags = if (focusable) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val mode = when {
            focusable && showIme ->
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            focusable ->
                WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            else -> WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        }
        if (flags == params.flags && params.softInputMode == mode) return
        params.flags = flags
        params.softInputMode = mode
        update()
        if (focusable) {
            frame.isFocusable = true
            frame.isFocusableInTouchMode = true
            frame.requestFocus()
        }
    }

    /** 藏起来或刚加上的那一帧交给合成器,再等两个刷新。 */
    internal suspend fun awaitPresented() {
        if (!isOpen) return
        withTimeoutOrNull(GONE_WAIT_MS) {
            suspendCancellableCoroutine { cont ->
                frame.viewTreeObserver.registerFrameCommitCallback { if (cont.isActive) cont.resume(Unit) }
                frame.invalidate()
            }
        }
        repeat(GONE_FRAMES) {
            suspendCancellableCoroutine { cont ->
                Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) }
            }
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        frame.release()
        host.forget(this)
        runCatching { host.wm().removeViewImmediate(frame) }
        owners.destroy()
    }

    private fun update() {
        runCatching { host.wm().updateViewLayout(frame, params) }.onFailure { close() }
    }

    internal companion object {
        /** 藏起来的那一帧交给系统后再等几个刷新:合成器在下一个刷新才换上它。 */
        const val GONE_FRAMES = 2
        const val GONE_WAIT_MS = 300L
        /** 用 [setVisible] 藏起来过了这么久,系统一定已经把它撤下了(几个刷新就够,这里宽一些)。 */
        const val GONE_SETTLE_MS = 200L
    }
}

private suspend fun nextFrame() {
    suspendCancellableCoroutine { cont -> Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) } }
}

/**
 * 几个刚被 [OverlayWindow.setVisible] 藏起来的窗口([OverlayWindow.settling]),等它们真的从屏幕上下去:藏起来后那一刷新排版把窗口设为隐藏,
 * 再等 [OverlayWindow.GONE_FRAMES] 个刷新合成器换上。一起等一次,不一个个等;都早已藏好(或显示着)时不等。
 */
suspend fun awaitOverlaysGone(windows: List<OverlayWindow?>) {
    if (windows.none { it?.settling == true }) return
    repeat(OverlayWindow.GONE_FRAMES + 1) { nextFrame() }
}

/**
 * 浮层窗口的根,里面是 Compose 内容。收窗口外的按下([onOutside]);能拖动时([drag])手指按在把手([handle],没有时整个窗口)里、
 * 移过触摸阈值就把这串触摸截下来,里面的按钮收到取消。拖动按屏幕坐标算。
 * 能长按时([hold])按下就开始计时,不动满时限就截下这串触摸交给 [hold](点按和拖动都不再成立)。
 */
internal class OverlayFrame(context: Context) : FrameLayout(context) {
    var onOutside: (() -> Unit)? = null
    var onResize: (() -> Unit)? = null
    var ownEdge = false
        set(on) {
            field = on
            systemGestureExclusionRects = if (on) listOf(Rect(0, 0, width, height)) else emptyList()
        }
    var onBack: (() -> Unit)? = null
    var onTouch: ((MotionEvent) -> Unit)? = null
    var drag: OverlayDrag? = null
    var handle: Rect? = null
    private var hold: OverlayHold? = null
    private var holdMs = 400L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val gesture = HoldGesture(slop.toFloat())
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tracking = false
    private var dragging = false
    private var holding = false
    /** 长按开始时自己发给里面内容的那个取消:它经过 [track] 时不当成系统的取消。 */
    private var ownCancel = false
    private val holdTimer = Runnable(::holdReached)
    /** 长按计时走主线程的 Handler,不走 View.postDelayed:后者在窗口还没挂上时要等挂上才跑。 */
    private val timer = Handler(Looper.getMainLooper())

    init {
        addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) {
                if (ownEdge) ownEdge = true
                onResize?.invoke()
            }
        }
    }

    /**
     * 换长按的接收方([hold] 为 null 是不能长按了)。同一个接收方再装一次(每次重画都会装)什么都不变;
     * 换了或拿掉时,正在进行的长按先通知旧的那个取消,这串触摸之后的抬起不再交给谁——否则旧的那个永远等不到收尾。
     */
    fun setHold(hold: OverlayHold?, holdMs: Long) {
        this.holdMs = holdMs
        if (hold === this.hold) return
        val old = this.hold
        this.hold = hold
        timer.removeCallbacks(holdTimer)
        if (holding) {
            holding = false
            tracking = false
            old?.cancel()
        }
    }

    fun release() {
        timer.removeCallbacks(holdTimer)
        hold = null
        holding = false
        drag = null
        handle = null
        onResize = null
        onOutside = null
        onBack = null
        onTouch = null
        tracking = false
        dragging = false
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.isSelfInput()) return true
        if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            val outside = onOutside ?: return false
            outside()
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) onTouch?.invoke(e)
        return super.dispatchTouchEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val back = onBack
        if (back != null && e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) back()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = track(e) && (dragging || holding)

    /** 按在内容里没有东西接的地方也能拖。 */
    @SuppressLint("ClickableViewAccessibility") // 拖动只是挪位置;读屏时用胶囊上的「移到另一边」
    override fun onTouchEvent(e: MotionEvent): Boolean = track(e)

    /** 跟着这串触摸;返回 true 表示还要接着收(能拖、能长按的时候)。 */
    private fun track(e: MotionEvent): Boolean {
        if (ownCancel) return true
        val d = drag
        val h = hold
        if (d == null && h == null) {
            timer.removeCallbacks(holdTimer)
            tracking = false
            dragging = false
            holding = false
            return false
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                lastX = e.rawX
                lastY = e.rawY
                tracking = handle?.contains(e.x.toInt(), e.y.toInt()) ?: true
                dragging = false
                holding = false
                gesture.down()
                timer.removeCallbacks(holdTimer)
                if (tracking && h != null) timer.postDelayed(holdTimer, holdMs)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                lastX = e.rawX
                lastY = e.rawY
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (holding) {
                    hold?.move(e.rawX, e.rawY)
                } else if (gesture.move(hypot(dx, dy)) == HoldGesture.Kind.Drag) {
                    timer.removeCallbacks(holdTimer)
                    if (d != null) {
                        if (!dragging) {
                            dragging = true
                            d.start()
                        }
                        d.move(dx, dy)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                timer.removeCallbacks(holdTimer)
                val up = e.actionMasked == MotionEvent.ACTION_UP
                if (holding) {
                    if (up) hold?.end(e.rawX, e.rawY) else hold?.cancel()
                } else if (dragging) d?.end(e.rawX - downX, e.rawY - downY)
                tracking = false
                dragging = false
                holding = false
            }
        }
        return tracking
    }

    /** 按着没动到了时限:成了长按。里面正按着的按钮马上收到取消(不等下一个触摸事件),点按、双击都不再成立。 */
    private fun holdReached() {
        val h = hold ?: return
        if (!tracking || dragging || gesture.timeout() != HoldGesture.Kind.Hold) return
        holding = true
        if (h.haptic) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        ownCancel = true
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            ownCancel = false
            cancel.recycle()
        }
        h.start(lastX, lastY)
    }
}

private fun WindowManager.LayoutParams.place(p: OverlayPlacement) {
    gravity = p.gravity
    x = p.x
    y = p.y
}

/** Compose 在 Activity 之外要自己配上生命周期、状态保存与 ViewModel 的宿主;窗口加上时进入 RESUMED,拆掉时销毁。 */
internal class OverlayOwners : SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun start() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        // 从没启动过的(加窗口前就失败)也要先进入 CREATED 才能销毁
        if (registry.currentState == Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.CREATED
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
