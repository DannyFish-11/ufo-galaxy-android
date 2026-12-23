package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.device.SystemPackages
import com.wangzan101.mika.diag.MikaLog
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.wangzan101.mika.core.device.access.AppAccessState
import com.wangzan101.mika.core.screen.uistate.ScreenEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** Mika 的无障碍服务:操作和事件转给当前已连接实例,任务持有旧实例时也能在重连后恢复。 */
open class ScreenAccessibility : AccessibilityService() {
    /** 原始事件的订阅方,见 [addEventListener]。 */
    fun interface EventListener {
        fun onEvent(service: ScreenAccessibility, event: AccessibilityEvent)
    }


    private class DisplayEvent(val displayId: Int, val event: AccessibilityEvent)

    internal val editorState = A11yInputMethodState()

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod {
        editorState.finish()
        return MikaInputMethod(this)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // 不少 App 把显示结果的文字控件标成「对无障碍不重要」,不读它们就看不到结果;配置文件里已声明,
        // 这里再按运行时补一次,防止系统沿用旧的服务配置
        serviceInfo?.let { info ->
            val inputMethodFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            } else {
                0
            }
            val flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or inputMethodFlag
            if (flags != info.flags) {
                info.flags = flags
                serviceInfo = info
            }
        }
        eventTexts.clear()
        uiEvents.incrementAndGet()
        gestureWindows.changed(Display.INVALID_DISPLAY)
        eventClocks.resetAll()
        windowDisplays.invalidate()
        _instance.value?.editorState?.finish()
        _instance.value = this
        splash = MainSplashSkip(this) { pkg ->
            val app = application as? com.wangzan101.mika.MikaApp
            app != null && com.wangzan101.mika.settings.FeatureFlags.get(this).splashSkip() &&
                app.appAccess.current().denial(pkg) == null
        }
        // 配对时读码、引导页打勾都看它;连上和断开各记一句,排查「明明开着却当没开」
        Log.i(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "accessibility service unbound")
        clearInstance()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        super.onDestroy()
    }

    private fun clearInstance() {
        editorState.finish()
        if (_instance.compareAndSet(this, null)) eventTexts.clear()
        eventClocks.resetAll()
        windowDisplays.invalidate()
        overlayHost?.closeAll()
        overlayHost = null
        splash?.close()
        splash = null
    }

    /** 用户自己打开 App 时跳开屏广告。 */
    private var splash: MainSplashSkip? = null

    private var overlayHost: OverlayHost? = null
    private val gestureWindows = GestureWindows()

    /** 主屏上点了会开出 App 的地方所在的包:系统界面(通知栏)和桌面(含最近任务)。 */
    private val launchSurfaces: Set<String> by lazy {
        val home = runCatching {
            packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)
                .mapNotNull { it.activityInfo?.packageName }
        }.getOrDefault(emptyList())
        (home + SystemPackages.SYSTEM_UI).filter { it != packageName }.toSet()
    }

    /** 在用户屏幕上画浮层用的宿主(只在主线程用);服务断开时它加的窗口一起拆掉。 */
    fun overlays(): OverlayHost = overlayHost ?: OverlayHost(this).also { overlayHost = it }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance.value !== this) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        ) {
            windowDisplays.invalidate()
        }
        var cachedDisplayId = UNRESOLVED_DISPLAY
        fun resolvedDisplayId(): Int {
            if (cachedDisplayId == UNRESOLVED_DISPLAY) cachedDisplayId = displayOf(event)
            return cachedDisplayId
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && editorState.active) {
            val pkg = event.packageName?.toString()
            val owner = editorState.activeOwner()
            if (owner != null && event.displayId == owner.displayId && event.windowId == owner.windowId) {
                val source = runCatching { event.source }.getOrNull()
                val keeping = isContainerKeepingFocusedOwner(source, owner.node)
                editorState.focusChanged(event.displayId, event.windowId, source, pkg, keeping)
            } else if (owner == null && pkg != null && editorState.hasPendingFor(pkg)) {
                val source = runCatching { event.source }.getOrNull()
                val ownerNow = editorState.activeOwner()
                val keeping = if (ownerNow != null && event.displayId == ownerNow.displayId && event.windowId == ownerNow.windowId) {
                    isContainerKeepingFocusedOwner(source, ownerNow.node)
                } else false
                editorState.focusChanged(event.displayId, event.windowId, source, pkg, keeping)
            } else {
                editorState.focusChanged(event.displayId, event.windowId, null, pkg)
            }
        }
        // 所有屏共用计数。其他屏的事件至多让连续点击多等一次,不用为此查询屏号或复制事件。
        if (event.eventType and AndroidScreen.IGNORED_EVENTS == 0) {
            uiEvents.incrementAndGet()
            // 有活跃追踪的屏时按屏号更新持久事件时钟并唤醒等待方;无活跃屏时不查屏号。
            if (eventClocks.hasActive()) {
                val id = resolvedDisplayId()
                if (id != Display.INVALID_DISPLAY) eventClocks.onEvent(id)
            }
        }
        // 只数主屏上的用户交互,不留文字等内容;回锁义务据此判断用户有没有接着用手机
        if (event.eventType in MAIN_INTERACTIONS && resolvedDisplayId() == Display.DEFAULT_DISPLAY) {
            mainInteractions.incrementAndGet()
            // 用户在主屏上点了能开出 App 的地方(通知栏、桌面、最近任务):只有这几处开的 App 会落到焦点所在的 Mika 屏上。
            // 用户在自己的 App 里点来点去不算,不然任务这时开的 App 会被当成用户开的(挪到主屏、不静音)
            if (event.eventType in MAIN_TAPS && event.packageName?.toString() in launchSurfaces) lastMainTapAt = android.os.SystemClock.uptimeMillis()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowGeneration.incrementAndGet()
            // 旧系统的窗口移除事件可能已查不到屏号,此时所有待发坐标都要失效。
            val display = resolvedDisplayId()
            gestureWindows.changed(display)
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && splash != null && display == Display.DEFAULT_DISPLAY) splash?.onWindowState()
            if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) windowChanges.tryEmit(Unit)
        }
        val app = application as? com.wangzan101.mika.MikaApp
        // Do not copy local consent fields into teaching/observers.
        if (app != null && app.appAccess.sensitiveUi && event.packageName?.toString() == app.packageName) return
        val access = app?.appAccess?.current()
        if (access != null && access.denial(event.packageName?.toString()) != null) return
        // 只记 Mika 正在操作的屏;用户自己在别的屏上打的字不留
        if (EventTextCache.isTrackedEvent(event.eventType) && eventClocks.hasActive() && eventClocks.tracks(resolvedDisplayId())) recordEventText(event, app, access)
        for (l in listeners) l.onEvent(this, event)
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && notifications.subscriptionCount.value > 0) {
            val notification = event.parcelableData as? Notification
            val title = notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val body = notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(" ").ifBlank { event.text.joinToString(" ") }
            notifications.tryEmit(ScreenEvent("notification", event.packageName?.toString(), text.take(2_000)))
        }
        // 没人订阅就不复制、不查屏号,事件很密
        if (events.subscriptionCount.value == 0) return
        val displayId = resolvedDisplayId()
        if (displayId == Display.INVALID_DISPLAY) return
        // API 33 以下系统会在回调返回后回收事件对象,订阅方异步读取前先复制一份
        val copy = copyEvent(event)
        events.tryEmit(DisplayEvent(displayId, copy))
    }

    private fun recordEventText(
        event: AccessibilityEvent,
        app: com.wangzan101.mika.MikaApp?,
        access: AppAccessState?,
    ) {
        val pkg = event.packageName?.toString()
        if (!EventTextCache.shouldCapture(
                eventType = event.eventType,
                isPassword = event.isPassword,
                packageName = pkg,
                ownPackage = app?.packageName,
                sensitiveUi = app?.appAccess?.sensitiveUi == true,
                access = access,
            )
        ) return
        val extracted = EventTextCache.extractText(event.eventType, event.text, event.itemCount)
        val text = when (extracted) {
            is EventTextCache.Extraction.Update -> extracted.text
            EventTextCache.Extraction.Clear -> null
            EventTextCache.Extraction.Ignore -> return
        }
        val copy = runCatching { copyEvent(event) }.getOrNull() ?: return
        eventTexts.record(event.windowId, pkg, text, copy)
    }

    override fun onInterrupt() = gestureWindows.changed(Display.INVALID_DISPLAY)

    /** 指定屏上的窗口;该屏没有窗口(或不存在)时为空列表。 */
    fun windowsOn(displayId: Int): List<AccessibilityWindowInfo> {
        val service = instance.value ?: return emptyList()
        // getWindowsOnAllDisplays 是安卓 11 起才有的;更早的系统只有主屏那一份 getWindows。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return service.windowsOnAllDisplays[displayId].orEmpty()
        if (displayId != Display.DEFAULT_DISPLAY) return emptyList()
        @Suppress("DEPRECATION")
        val main = service.windows
        return main.orEmpty()
    }

    /** 供只关心是否已投递的调用方使用。需要决定能否补点时用 [gestureResult]。 */
    suspend fun gesture(displayId: Int, path: Path, durationMs: Long): Boolean =
        gesture(displayId, listOf(path), durationMs)

    suspend fun gesture(displayId: Int, paths: List<Path>, durationMs: Long): Boolean =
        gestureResult(displayId, paths, durationMs).sent

    /**
     * 在落指前的停顿之前取一次:真要落指时,[points] 底下还是不是原来的窗口。
     * 这块屏没有窗口事件就不用再看;有事件(弹提示、收键盘、别处开关窗口)也只在落点底下真换了窗口时才作废,
     * 不因为屏上有动静就不点。读不到窗口时照常点。
     */
    internal fun gestureWindow(displayId: Int, points: List<Pair<Int, Int>>): () -> Boolean {
        val service = instance.value
        val quiet = service?.gestureWindows?.snapshot(displayId)
        val before = windowsUnder(displayId, points)
        return { (instance.value === service && quiet?.invoke() != false) || sameTarget(before, windowsUnder(displayId, points)) }
    }

    /** 每个点上最上面的窗口编号;没有窗口为 null。无障碍浮层让注入的手势穿过去,不算。 */
    private fun windowsUnder(displayId: Int, points: List<Pair<Int, Int>>): List<Int?> {
        val rect = android.graphics.Rect()
        val windows = windowsOn(displayId).filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }
        return points.map { (x, y) -> windows.firstOrNull { it.getBoundsInScreen(rect); rect.contains(x, y) }?.id }
    }

    internal suspend fun gestureResult(
        displayId: Int, paths: List<Path>, durationMs: Long, valid: () -> Boolean = { true },
    ): GestureDelivery = dispatch(displayId, paths.map { GestureDescription.StrokeDescription(it, 0, durationMs.coerceAtLeast(1)) }, valid)

    /** 在同一点上连点 [count] 下(一次手势里先后几笔)。 */
    suspend fun taps(displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long): Boolean =
        tapsResult(displayId, x, y, count, holdMs, gapMs).sent

    internal suspend fun tapsResult(
        displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long, valid: () -> Boolean = gestureWindow(displayId, listOf(x.toInt() to y.toInt())),
    ): GestureDelivery {
        val at = Path().apply { moveTo(x, y) }
        val strokes = (0 until count).map { i -> GestureDescription.StrokeDescription(at, i * (holdMs + gapMs), holdMs.coerceAtLeast(1)) }
        return dispatch(displayId, strokes, valid)
    }

    private suspend fun dispatch(
        displayId: Int, strokes: List<GestureDescription.StrokeDescription>, valid: () -> Boolean,
    ): GestureDelivery {
        if (displayId < 0 || !valid()) return GestureDelivery.BLOCKED
        val service = instance.value ?: return GestureDelivery.NOT_SENT
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) builder.setDisplayId(displayId)
        else if (displayId != Display.DEFAULT_DISPLAY) return GestureDelivery.NOT_SENT
        val gesture = builder.apply { strokes.forEach(::addStroke) }.build()
        val waitMs = gestureResultWaitMs(strokes.map { it.startTime to it.duration })
        val result = awaitGesture(
            waitMs,
            valid = valid,
            isolate = { send ->
                if (displayId == Display.DEFAULT_DISPLAY) service.overlays().passInjectedGesturesThrough {
                    SelfInputWindow.main.during(displayId) { send() }
                } else send()
            },
        ) { done ->
            service.dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) = done(true)
                override fun onCancelled(gestureDescription: GestureDescription) = done(false)
            }, null)
        }
        if (result != GestureDelivery.UNCONFIRMED) return result
        // 一直没回音,而服务在这期间被重新绑定了:这次手势其实被系统丢了,报没发出去,让调用方换通道再试
        if (instance.value !== service) {
            MikaLog.w(TAG, "gesture dropped: accessibility service disconnected while dispatching")
            return GestureDelivery.NOT_SENT
        }
        MikaLog.w(TAG, "gesture delivery unconfirmed on display $displayId")
        return result
    }

    /** 截一张用户屏幕(主屏)的结果:画面,或屏上有防截屏窗口,或截不到(错误码)。 */
    sealed interface MainShot {
        class Ok(val bitmap: Bitmap) : MainShot
        data object Secure : MainShot
        data class Failed(val code: Int) : MainShot
    }

    /**
     * 截一张主屏(用户看着的那块屏,包括 Mika 自己的浮层:要不要藏起来由调用方定)。系统限制两次截图至少隔一会儿,
     * 太快时等一秒再截一次。画面是软件位图(可以读像素、编码)。
     */
    suspend fun takeMainScreenshot(): MainShot {
        val first = screenshotOnce()
        if (first !is MainShot.Failed || first.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return first
        kotlinx.coroutines.delay(SCREENSHOT_INTERVAL_MS)
        return screenshotOnce()
    }

    private suspend fun screenshotOnce(): MainShot {
        val service = instance.value ?: return MainShot.Failed(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        // takeScreenshot 是安卓 11 起才有的;更早的系统当作截不到,不让胶囊的截屏路径崩掉。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
        // 系统不保证一定回音:过了余量就按截不到处理
        val shot = awaitSystemCallback(SYSTEM_CALLBACK_GRACE_MS) { done ->
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bitmap = runCatching {
                        result.hardwareBuffer.use { buffer ->
                            val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@runCatching null
                            hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                        }
                    }.getOrNull()
                    val shot: MainShot = bitmap?.let(MainShot::Ok) ?: MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                    // 已经不等了(过了时限)才到的画面没人用,马上还回去
                    if (!done(shot)) (shot as? MainShot.Ok)?.bitmap?.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    // 屏上有防截屏窗口:安卓 14 起有专门的错误码;更早的系统截出来是黑的,由调用方看画面判断
                    val secure = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                    done(if (secure) MainShot.Secure else MainShot.Failed(errorCode))
                }
            })
        }
        if (shot != null) return shot
        MikaLog.w(TAG, "screenshot result not reported within $SYSTEM_CALLBACK_GRACE_MS ms")
        return MainShot.Failed(SHOT_TIMED_OUT)
    }

    /**
     * 发生在指定屏上的无障碍事件。通道跨实例保留,只有当前连接的服务发布事件。
     */
    fun eventsFor(displayId: Int): Flow<AccessibilityEvent> =
        events.filter { it.displayId == displayId }.map { it.event }

    fun notificationEvents(): Flow<ScreenEvent> = notifications

    /** 窗口变了的信号(见 [windowChanges]);通道跨服务实例保留。 */
    fun windowChanges(): Flow<Unit> = windowChanges

    /**
     * 事件所在的屏。API 33 起事件自带屏号;更早的系统按事件的窗口号去各屏窗口里找,
     * 找不到(如没有窗口号的通知类事件)就丢弃。
     */
    fun displayOf(event: AccessibilityEvent): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return event.displayId
        val windowId = event.windowId
        if (windowId == -1) return Display.INVALID_DISPLAY
        return windowDisplays.resolve(windowId, ::loadWindowDisplays)
    }

    private fun loadWindowDisplays(): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        // 安卓 11 起才有「各屏的窗口」;更早的系统只有主屏一份,只在主屏里找。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            for (w in windows.orEmpty()) map[w.id] = Display.DEFAULT_DISPLAY
            return map
        }
        val all = windowsOnAllDisplays
        for (i in 0 until all.size()) {
            val displayId = all.keyAt(i)
            for (w in all.valueAt(i).orEmpty()) map[w.id] = displayId
        }
        return map
    }

    companion object {
        private const val EVENT_BUFFER = 64
        private const val UNRESOLVED_DISPLAY = Int.MIN_VALUE
        /** 两次截图之间系统要求的间隔(安卓原版是一秒)。 */
        private const val SCREENSHOT_INTERVAL_MS = 1_000L
        /** 等不到截图结果时用的码:系统没有超时错误码,和它自己的错误码分开,日志里看得出是没回音。 */
        private const val SHOT_TIMED_OUT = -1

        // 保持热流:调用方用 UNDISPATCHED 先订阅再操作,不要因服务切换引入异步订阅窗口。
        // 事件只作观察用,订阅方处理不过来时丢最旧的,不阻塞系统回调
        private val events = MutableSharedFlow<DisplayEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        /** 窗口变了(加上、拿掉、挪动,包括输入法弹出收起):只是个信号,订阅方自己去读窗口。 */
        private val windowChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val uiEvents = java.util.concurrent.atomic.AtomicLong()
        internal fun uiRevision(): Long? = if (instance.value == null) null else uiEvents.get()

        private val eventClocks = DisplayEventClocks(android.os.SystemClock::uptimeMillis)
        private val windowDisplays = WindowDisplayCache(invalidDisplay = Display.INVALID_DISPLAY)
        /** 指定屏的持久界面事件时钟;通道跨服务实例保留。 */
        internal fun eventClock(displayId: Int): EventClock = eventClocks.clockFor(displayId)
        /** 虚拟屏释放时移除其持久事件时钟。 */
        internal fun releaseDisplayClock(displayId: Int) {
            eventClocks.release(displayId)
            if (!eventClocks.hasActive()) eventTexts.clear()
            windowDisplays.invalidate()
        }

        private val windowGeneration = java.util.concurrent.atomic.AtomicLong()

        /** 窗口每加上、拿掉、换页一次就加一(任何屏上的都算);只用来判断「窗口自上次以来变没变」,值本身没有含义。 */
        fun windowGeneration(): Long = windowGeneration.get()

        /** 主屏上用户动过手的次数(点击、长按、滚动、改字、触摸开始);不留事件内容,只数次数。 */
        private val mainInteractions = java.util.concurrent.atomic.AtomicLong()
        private val MAIN_INTERACTIONS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )

        /** 主屏交互的当前计数;只用来判断「自上次以来用户动没动过主屏」,值本身没有含义。 */
        fun mainInteractionCount(): Long = mainInteractions.get()

        private val MAIN_TAPS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED, AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )


        /** 用户最近一次在主屏上点通知栏、桌面或最近任务的时刻(uptime 毫秒);没点过为 0。 */
        @Volatile var lastMainTapAt = 0L
            private set
        private val notifications = MutableSharedFlow<ScreenEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        private val listeners = java.util.concurrent.CopyOnWriteArrayList<EventListener>()

        private val eventTexts = EventTextCache<AccessibilityEvent, AccessibilityNodeInfo>(
            resolve = { resolveEventTextSource(it) },
            dispose = { disposeEventCopy(it) },
        )

        /** 读屏遇到自身无 text/description 的非密码节点时，在工作线程按窗口局部懒解析并查询近期事件补盲文本。 */
        internal fun fallbackTextFor(node: AccessibilityNodeInfo): String? {
            if (eventTexts.isEmpty) return null
            val service = instance.value ?: return null
            if (node.secretEditor || node.isShowingHintText) return null
            val pkg = node.packageName?.toString()
            if (!isPackageAllowed(service, pkg)) return null
            return eventTexts.textFor(
                key = node,
                packageName = pkg,
                windowId = node.windowId,
                allowRead = { cachedPkg -> isPackageAllowed(service, cachedPkg) },
            )
        }

        private fun copyEvent(event: AccessibilityEvent): AccessibilityEvent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityEvent(event)
            else @Suppress("DEPRECATION") AccessibilityEvent.obtain(event)

        private fun disposeEventCopy(event: AccessibilityEvent) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                runCatching { event.recycle() }
            }
        }

        private fun resolveEventTextSource(event: AccessibilityEvent): EventTextCache.ResolvedNode<AccessibilityNodeInfo>? {
            val service = instance.value ?: return null
            val source = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) event.getSource(0)
                else event.source
            }.getOrNull() ?: return null
            val pkg = source.packageName?.toString() ?: event.packageName?.toString()
            val windowId = source.windowId.takeIf { it != EventTextCache.NO_WINDOW } ?: event.windowId
            return EventTextCache.ResolvedNode(
                key = source,
                windowId = windowId,
                packageName = pkg,
                password = event.isPassword || source.secretEditor,
                allowed = isPackageAllowed(service, pkg),
            )
        }

        private fun isPackageAllowed(service: ScreenAccessibility, packageName: String?): Boolean {
            val app = service.application as? com.wangzan101.mika.MikaApp ?: return true
            if (app.appAccess.sensitiveUi && (packageName == null || packageName == app.packageName)) return false
            return app.appAccess.current().denial(packageName) == null
        }

        /**
         * 订阅原始事件(来电标签、教 Mika 等别的功能各自注册):已按 App 访问名单滤掉不许看的,在系统回调线程上同步调用,
         * 事件对象回调返回后可能被回收,要在回调里读完。
         */
        fun addEventListener(listener: EventListener) { listeners += listener }

        private const val TAG = "MikaA11y"
        private val _instance = MutableStateFlow<ScreenAccessibility?>(null)
        /** 已连接的服务实例;服务未开启或已断开时为 null。 */
        val instance: StateFlow<ScreenAccessibility?> = _instance.asStateFlow()
    }
}
