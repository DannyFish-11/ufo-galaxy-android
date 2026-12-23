package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.device.SystemPackages
import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.wangzan101.mika.core.cap.phone.SplashAdSkipper
import com.wangzan101.mika.core.screen.uistate.SkipScan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 用户自己打开 App 时跳开屏广告:主屏上换到一个新 App(冷启动或从后台回来)就盯 [WATCH_MS],界面一变就查一次,
 * 用和 Mika 屏上一样的定向查找([SplashScan])和规则([SplashAdSkipper.watch]),出了「跳过」就点。
 * [allowed] 说这个包能不能碰(开关关了、用户禁了这个 App、正在填验证码时不碰)。
 */
internal class MainSplashSkip(private val service: ScreenAccessibility, private val allowed: (String) -> Boolean) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var last: String? = null
    private var watch: Job? = null

    /** 换到这些包不算打开了 App:Mika 自己、系统界面、桌面。 */
    private val ignored: Set<String> by lazy {
        val home = service.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }
        setOf(service.packageName, SystemPackages.SYSTEM_UI, "android") + home
    }

    private val scan = SplashScan(
        windows = { service.windowsOn(Display.DEFAULT_DISPLAY) },
        size = ::mainSize,
        clickNode = { n ->
            val target = generateSequence(n) { it.parent }.take(CLICK_PARENTS).firstOrNull { it.isClickable && it.isEnabled }
            // watch 在节点点击失败时已经会按坐标补点。
            target?.injectClick(Display.DEFAULT_DISPLAY) == true
        },
    )

    private val port = object : SplashAdSkipper.Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan? = scan.scan(thorough, ids)
        override val memory = SplashButtons.of(service)
        override suspend fun clickSkip(key: Int) = scan.click(key)
        override suspend fun tap(x: Int, y: Int): Boolean =
            mainSplashTap(service.tapsResult(Display.DEFAULT_DISPLAY, x.toFloat(), y.toFloat(), 1, TAP_MS, 0))
        override suspend fun settle(ms: Long) = delay(ms)
        override fun changes() = service.eventsFor(Display.DEFAULT_DISPLAY).filter { it.eventType and AndroidScreen.IGNORED_EVENTS == 0 }.map { }
    }

    init {
        scope.launch {
            for (u in changed) {
                val top = ScreenReader.topPackage(service.windowsOn(Display.DEFAULT_DISPLAY)) ?: continue
                if (top == last) continue
                last = top
                watch?.cancel()
                if (top in ignored || !allowed(top)) continue
                watch = SplashAdSkipper.watch(scope, port, top, WATCH_MS) { Log.i(TAG, "skipped splash ad in $top: ${it.label}") }
            }
        }
    }

    /** 主屏上窗口换了(打开了新页面、换了 App);只是个信号,在后台读窗口。 */
    fun onWindowState() { changed.trySend(Unit) }

    fun close() = scope.cancel()

    private fun mainSize(): Pair<Int, Int> {
        val wm = service.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.maximumWindowMetrics.bounds.let { return it.width() to it.height() }
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    companion object {
        private const val TAG = "MikaSplash"
        /** 换到一个 App 之后盯多久:冷启动的广告一般三四秒内出,有的等首页出来才弹,主屏上手机忙时要六七秒(和 GKD 一样盯十秒)。 */
        const val WATCH_MS = 10_000L
        private const val TAP_MS = 50L
        private const val CLICK_PARENTS = 5
    }
}

/** 仅确认完成才记为已点;未发出(如落指前窗口变化)放弃本次点击继续观察;结果未确认则停表防重复点。 */
internal fun mainSplashTap(result: GestureDelivery): Boolean = when (result) {
    GestureDelivery.COMPLETED -> true
    GestureDelivery.BLOCKED, GestureDelivery.NOT_SENT -> false
    GestureDelivery.UNCONFIRMED -> throw CancellationException("Splash tap interrupted")
}
