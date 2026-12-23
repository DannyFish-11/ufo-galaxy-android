package com.wangzan101.mika.cap.phone.a11y

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.core.screen.uistate.SkipNode
import com.wangzan101.mika.core.screen.uistate.SkipScan
import com.wangzan101.mika.core.screen.uistate.normalize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 开屏广告的定向查找(见 [com.wangzan101.mika.core.screen.uistate.ScreenPort.skipScan])。
 * 用 findAccessibilityNodeInfosByText / ByViewId 让系统在 App 进程里搜,只传回命中的控件,不把整棵树拉过来;
 * 开屏页一次几毫秒,大页面也就一两百毫秒。思路参考 GKD 的 fastQuery 和 Android-Touch-Helper,代码是自己写的。
 */
internal class SplashScan(
    /** 这块屏上的窗口;屏还没有时为 null。 */
    private val windows: () -> List<AccessibilityWindowInfo>?,
    /** 屏的宽和高(像素)。 */
    private val size: () -> Pair<Int, Int>,
    /** 点这个控件(或它可点的祖先),不行再手势点它中心。 */
    private val clickNode: suspend (AccessibilityNodeInfo) -> Boolean,
) {
    /** Mika 自己的屏(任务里打开 App 的那块)。 */
    constructor(screen: AndroidScreen) : this(
        { if (screen.hasDisplay) screen.windows() else null },
        { screen.screenWidth to screen.screenHeight },
        { screen.click(it) },
    )

    private val found = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    /** 最上面 App 的那些窗口根节点和包名;读不到时包名为 null。 */
    private fun roots(all: List<AccessibilityWindowInfo>): Pair<String?, List<AccessibilityNodeInfo>> {
        val roots = ScreenReader.contentWindows(all).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
        val pkg = roots.firstOrNull()?.packageName?.toString() ?: return null to emptyList()
        return pkg to roots.filter { it.packageName?.toString() == pkg }
    }

    /** [ids]:记住的这个 App 的按钮 id(完整名),最先查;看得见的命中了,这轮就不再查字和通用 id。 */
    suspend fun scan(thorough: Boolean, ids: List<String> = emptyList()): SkipScan? = withContext(Dispatchers.IO) {
        val all = windows() ?: return@withContext null
        val (w, h) = size()
        val (pkg, mine) = roots(all)
        var visible = emptyList<AccessibilityNodeInfo>()
        if (pkg != null && ids.isNotEmpty()) {
            val known = LinkedHashSet<AccessibilityNodeInfo>()
            for (root in mine) ids.forEach { known += root.findAccessibilityNodeInfosByViewId(it).orEmpty() }
            visible = known.filter { it.isVisibleToUser }
        }
        if (visible.isEmpty()) {
            val hits = LinkedHashSet<AccessibilityNodeInfo>()
            if (pkg != null) for (root in mine) {
                TEXTS.forEach { hits += root.findAccessibilityNodeInfosByText(it).orEmpty() }
                if (thorough) {
                    MORE_TEXTS.forEach { hits += root.findAccessibilityNodeInfosByText(it).orEmpty() }
                    IDS.map { "$pkg:id/$it" }.filter { it !in ids }.forEach { hits += root.findAccessibilityNodeInfosByViewId(it).orEmpty() }
                }
            }
            visible = hits.filter { it.isVisibleToUser }
        }
        val rect = Rect()
        found.clear()
        val nodes = visible.mapIndexed { i, n ->
            n.getBoundsInScreen(rect)
            found[i] = n
            SkipNode(
                key = i,
                text = (n.text ?: n.contentDescription)?.toString().orEmpty(),
                id = n.viewIdResourceName,
                bounds = listOf(normalize(rect.left, w), normalize(rect.top, h), normalize(rect.right, w), normalize(rect.bottom, h)),
                centerX = rect.centerX(), centerY = rect.centerY(),
            )
        }
        SkipScan(pkg, nodes, w, h)
    }

    suspend fun click(key: Int): Boolean {
        val n = found[key] ?: return false
        return withContext(Dispatchers.IO) { n.refresh() && clickNode(n) }
    }

    /** 有字或可点、看得见的控件数,数到 [cap] 就停。 */
    suspend fun content(cap: Int): Int? = withContext(Dispatchers.IO) {
        val (pkg, mine) = roots(windows() ?: return@withContext null)
        if (pkg == null) return@withContext 0
        var n = 0
        for (root in mine) {
            if (n >= cap) break
            n += root.breadthFirst(MAX_VISIT).filter {
                it.isVisibleToUser && (it.isClickable || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
            }.take(cap - n).count()
        }
        n
    }

    companion object {
        /**
         * 系统按「包含、不分大小写」匹配文字和描述。每查一个词都要 App 主线程答一次(刚启动时它正忙,一次几十毫秒),
         * 所以每轮只查最常见的两个,其余的隔几轮查一次。
         */
        val TEXTS = listOf("跳过", "skip")
        val MORE_TEXTS = listOf("跳過", "关闭广告")
        /** 常见广告 SDK 和 App 自己的跳过按钮 id(跳过按钮常常没字,只有 id)。 */
        val IDS = listOf("tt_splash_skip_btn", "skip", "skip_view", "skip_btn", "btn_skip", "tv_skip", "splash_skip", "ksad_splash_skip_view")
        /** 开屏页的树小,几十个节点就走完;大页面数满上限或走到这么多就停。 */
        const val MAX_VISIT = 300
    }
}
