package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.SkipNode
import com.wangzan101.mika.core.screen.uistate.SkipScan
import com.wangzan101.mika.core.screen.uistate.SplashMemory
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.screenAttempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 开屏广告:App 刚打开那几秒里屏上的「跳过」按钮。打开 App 之后、把界面交给模型之前,本地认出来直接点掉,
 * 省一步模型调用和广告倒计时。只在刚打开的这段时间里看,别处的「跳过」(引导页、视频片头)不归它管。
 *
 * 找法(安卓通用,不分品牌):不读整棵树,让系统按字和控件 id 定向查([ScreenPort.skipScan]),只拿回命中的几个控件。
 * 认法:文字或描述是「跳过」「跳过 3」「3s 跳过」「Skip Ad」「关闭广告」一类;或者没文字、id 里带 skip 的小按钮。
 * 按钮得小(不到半屏宽、八分之一屏高),整页元素不多(开屏页就那么几个)。
 * 控件树里读不到(广告画在画布或网页里)、整页又几乎没东西时,用本机识字找同样的字,按位置点。
 */
object SplashAd {
    /** 一个要点的「跳过」:像素坐标,[how] 是认出来的途径(tree / ocr)。 */
    data class Target(val x: Int, val y: Int, val label: String, val how: String)

    private val SKIP_WORD = "(跳过|跳過|skip)"
    private val COUNT = "(\\d{1,2}(s|秒|sec)?)"
    private val AD_WORD = "(广告|廣告|ads?)"
    private val SKIP_TEXT = Regex("^$COUNT?$SKIP_WORD$AD_WORD?$COUNT?$", RegexOption.IGNORE_CASE)
    private val CLOSE_AD_TEXT = Regex("^$COUNT?(关闭|關閉|close)$AD_WORD$COUNT?$|^$COUNT(关闭|關閉|close)$", RegexOption.IGNORE_CASE)
    private val PUNCT = Regex("[\\s|｜/()（）\\[\\]【】<>《》·•:：,，.。>»›-]+")
    private val SKIP_ID = Regex("skip|splash_?close|ad_?close|close_?ad", RegexOption.IGNORE_CASE)

    /** 整页有意义的元素不多于这个数时才去识字(控件树基本读不出东西)。 */
    const val OCR_PAGE_ELEMENTS = 10

    fun isSkipText(raw: String): Boolean {
        val t = raw.replace(PUNCT, "").lowercase()
        if (t.isEmpty() || t.length > 12) return false
        return SKIP_TEXT.matches(t) || CLOSE_AD_TEXT.matches(t)
    }

    /**
     * 在定向查找的结果里挑;[pkg] 是刚打开的 App,屏上不是它就不点。不看整页满不满:有的广告是盖在已经加载好的首页上的,
     * 靠字样(只有「跳过」加倒计时 / 「广告」)和按钮小来防误点。
     */
    fun pick(scan: SkipScan, pkg: String): SkipNode? {
        if (scan.packageName != pkg) return null
        return scan.nodes.firstOrNull { n ->
            small(n.bounds) && (isSkipText(n.text) || (n.text.isBlank() && n.id?.substringAfterLast('/')?.let(SKIP_ID::containsMatchIn) == true))
        }
    }

    /** 按识字结果找;[lines] 的边界是 0–999,换成像素。 */
    fun findInText(lines: List<VisibleTextLine>, width: Int, height: Int): Target? =
        lines.firstOrNull { isSkipText(it.text) && it.bounds.size == 4 && small(it.bounds) }?.let { l ->
            Target(px((l.bounds[0] + l.bounds[2]) / 2, width), px((l.bounds[1] + l.bounds[3]) / 2, height), l.text, "ocr")
        }

    /** bounds 已归一到 0–999。 */
    private fun small(b: List<Int>): Boolean =
        b.size == 4 && (b[2] - b[0]) in 1..500 && (b[3] - b[1]) in 1..125

    private fun px(n: Int, size: Int) = if (size <= 1) 0 else (n * (size - 1) / 999.0).toInt()
}

/**
 * 打开 [pkg] 之后跑一遍:界面一变就定向查一次(便宜,不读整棵树;没变化时每 [POLL_MS] 也查),出了「跳过」就点,接连有第二个也点;
 * 已经是正常页面、或等够了就停。没有定向查找的端口直接返回。
 * 识字(一秒多)放在旁边跑,不挡着查找和点击;识字出错当作没认到,不算打开失败。
 */
object SplashAdSkipper {
    /** 没等到界面变化时最多隔这么久也查一次(App 刚启动白屏时几乎不发事件,这时查一次只要几毫秒)。 */
    const val POLL_MS = 100L
    /** 两次查找至少隔这么久:启动时事件一阵一阵地来,每次都查会占着 App 的主线程。 */
    const val MIN_GAP_MS = 40L
    /** 打开后(或点过之后)多久没出广告就放行;页面一满(正常页)立刻放行,所以这只在开屏还空着时才会等满。 */
    const val APPEAR_MS = 4_000L
    const val AFTER_TAP_MS = 1_200L
    /** 一次打开最多点几下。 */
    const val MAX_TAPS = 3
    /** 正常页面:有意义的控件这么多,就当没广告了。 */
    const val LOADED_ELEMENTS = 25
    /** 一次打开最多花这么久。 */
    const val MAX_MS = 5_000L
    /** 看到正常页面之后再看这么久。 */
    const val LINGER_MS = 600L
    /**
     * 数整页控件最多等这么久,数不完就当页面大(正常页)。数的时候不查「跳过」:放到旁边数会和查找抢 App 的主线程,
     * 查找一次从几十毫秒拖到一秒多(真机试过),所以宁可在这里短暂停一下。
     */
    const val COUNT_BUDGET_MS = 250L
    /** 每隔几轮查一次全部的字和控件 id,其余几轮只查最常见的。 */
    const val THOROUGH_EVERY = 3
    /** 点完等界面有反应最多这么久;同一处还在就改用手势再点一次。 */
    const val TAP_SETTLE_MS = 500L

    /** 识字一次要一秒多:一次打开最多识这么多次,而且页面读得到、连着这么久几乎没东西才识。 */
    const val MAX_OCR = 2
    const val OCR_AFTER_SPARSE_MS = 1_000L
    const val OCR_TIMEOUT_MS = 1_500L

    data class Result(val tapped: List<SplashAd.Target>)

    /** 交出屏幕之后再在后台盯这么久(有的广告等首页出来才弹,比如打开后四五秒)。 */
    const val WATCH_MS = 6_000L
    const val WATCH_POLL_MS = 200L
    const val WATCH_TAPS = 2

    /** 盯广告要的那几样:定向查找、点控件、按坐标点、点完等一下。Mika 的屏和用户自己的屏各有一份。 */
    interface Port {
        suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan?
        val memory: SplashMemory
        suspend fun clickSkip(key: Int): Boolean
        /** 按坐标点一下;手势未发出时返回 false,本轮不记为已点并继续观察。 */
        suspend fun tap(x: Int, y: Int): Boolean
        suspend fun settle(ms: Long)
        /** 界面变了的信号。 */
        fun changes(): Flow<Unit>
    }

    /**
     * 等下一次该查的时候:界面一变就醒(离上次查不到 [MIN_GAP_MS] 时补足),一直没变最多等 [maxMs]。
     * 从建好起一直听着,查找期间来的变化也不会漏。
     */
    class Waker(scope: CoroutineScope, changes: Flow<Unit>) {
        private val ch = Channel<Unit>(Channel.CONFLATED)
        private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { ch.trySend(Unit) } }
        private val clock = kotlin.time.TimeSource.Monotonic
        private var last = clock.markNow()

        suspend fun next(maxMs: Long) {
            withTimeoutOrNull(maxMs) { ch.receive() }
            val since = last.elapsedNow().inWholeMilliseconds
            if (since < MIN_GAP_MS) delay(MIN_GAP_MS - since)
            last = clock.markNow()
        }

        fun close() = job.cancel()
    }

    /**
     * 记住点掉过的按钮:打开时取出这个 App 记住的 id 交给每轮查找;点了带 id 的按钮之后,下一次查找还在同一个 App、
     * 那个 id 不见了,就算点掉了,记下来。点完跳去别的 App(点到了广告)不记。
     */
    internal class Recall(private val memory: SplashMemory, private val pkg: String) {
        private val known = memory.ids(pkg)
        private var pending: String? = null

        /** 这一轮要先查的 id:记住的,加上刚点过、还没核实的那个(不查它就看不出它还在不在)。 */
        fun ids(): List<String> = pending?.let { (known + it).distinct() } ?: known

        fun tapped(node: SkipNode?) { pending = node?.id?.takeIf { it.contains(":id/") } }

        fun seen(scan: SkipScan) {
            val id = pending ?: return
            pending = null
            if (scan.packageName == pkg && scan.nodes.none { it.id == id }) memory.remember(pkg, id)
        }
    }

    fun port(screen: ScreenPort) = object : Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>) = screen.skipScan(thorough, ids)
        override val memory get() = screen.splashMemory
        override suspend fun clickSkip(key: Int) = screen.clickSkip(key)
        override suspend fun tap(x: Int, y: Int) = screen.tapSkip(x, y)
        override suspend fun settle(ms: Long) { screen.awaitChange(ms) }
        override fun changes() = screen.uiChanges()
    }

    fun watch(scope: CoroutineScope, screen: ScreenPort, pkg: String, onTap: (SplashAd.Target) -> Unit = {}): Job =
        watch(scope, port(screen), pkg, WATCH_MS, onTap)

    /**
     * 在 [scope] 里盯 [ms]:界面一变就做一次便宜的定向查找,出了「跳过」就点,点了调 [onTap]。
     * 换成别的 App、屏没了、点够了、查找或点击时端口出错(比如前台换成了用户禁用的 App)就停。在 Mika 的屏上时模型可能也在操作,广告盖在页面上它本来也点不了别处。
     */
    fun watch(scope: CoroutineScope, port: Port, pkg: String, ms: Long, onTap: (SplashAd.Target) -> Unit = {}): Job = scope.launch {
        val clock = kotlin.time.TimeSource.Monotonic.markNow()
        var round = 0
        val tapped = mutableListOf<SplashAd.Target>()
        val wake = Waker(this, port.changes())
        val recall = Recall(port.memory, pkg)
        try { while (clock.elapsedNow().inWholeMilliseconds < ms && tapped.size < WATCH_TAPS) {
            val scan = port.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: break
            recall.seen(scan)
            if (scan.packageName != null && scan.packageName != pkg) break
            val node = SplashAd.pick(scan, pkg)
            if (node == null) { wake.next(WATCH_POLL_MS); continue }
            val t = SplashAd.Target(node.centerX, node.centerY, node.text.ifBlank { node.id.orEmpty() }, "watch")
            // 第一次走无障碍点击,同一处第二次改用真手势
            val hit = if (tapped.none { it.x == t.x && it.y == t.y }) {
                port.clickSkip(node.key) || port.tap(t.x, t.y)
            } else port.tap(t.x, t.y)
            if (!hit) { wake.next(WATCH_POLL_MS); continue }
            recall.tapped(node)
            tapped += t
            onTap(t)
            port.settle(TAP_SETTLE_MS)
        } } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // 后台盯着时出的错没有调用方接:和换了 App 一样停下,不往作用域外抛
        } finally { wake.close() }
    }

    suspend fun run(screen: ScreenPort, pkg: String, log: ((String) -> Unit)? = null): Result {
        // 旁边的识字不跟着这次调用等:取消了也得等它读完,不能让收尾被它拖住
        val side = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
        try {
            return skip(screen, pkg, side, log)
        } finally {
            side.cancel()
        }
    }

    private suspend fun skip(screen: ScreenPort, pkg: String, side: CoroutineScope, log: ((String) -> Unit)?): Result {
        val tapped = mutableListOf<SplashAd.Target>()
        val clock = kotlin.time.TimeSource.Monotonic.markNow()
        fun now() = clock.elapsedNow().inWholeMilliseconds
        // 上一轮数到的整页控件数;还没数过为 -1
        var n = -1
        var ocr: Deferred<List<VisibleTextLine>?>? = null
        var ocrLeft = MAX_OCR
        var waitUntil = APPEAR_MS
        var sparseSince: Long? = null
        var round = 0
        var loadedAt: Long? = null
        val wake = Waker(side, screen.uiChanges())
        val recall = Recall(screen.splashMemory, pkg)
        while (tapped.size < MAX_TAPS && now() < MAX_MS && now() < waitUntil) {
            val at = now()
            val scan = screen.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: return Result(tapped)
            recall.seen(scan)
            log?.invoke("t=$at scanMs=${now() - at} pkg=${scan.packageName} n=$n ids=${recall.ids().size} hits=${scan.nodes.map { it.text + "#" + it.id?.substringAfterLast('/') }}")
            val sameApp = scan.packageName == null || scan.packageName == pkg
            // 点过之后跳去了别的 App(广告落地页),不再看
            if (!sameApp && tapped.isNotEmpty()) break
            val node = SplashAd.pick(scan, pkg)
            var target = node?.let { SplashAd.Target(it.centerX, it.centerY, it.text.ifBlank { it.id.orEmpty() }, "a11y") }
            if (target == null) {
                // 没命中才数整页控件(查完再数,不和查找抢 App 的主线程),数满就是正常页面了。开屏页的树小,一下就数完;
                // 数得慢说明页面大,也当正常页面(不等它数完,让它在旁边自己结束)
                if (loadedAt == null) {
                    val counting = side.async { screen.pageContent(LOADED_ELEMENTS) }
                    n = withTimeoutOrNull(COUNT_BUDGET_MS) { counting.await() ?: -1 } ?: LOADED_ELEMENTS.also { log?.invoke("count slow at ${now()}") }
                    // 正常页面出来了:再用便宜的查找看一小会儿,有的广告紧接着盖在首页上
                    if (sameApp && n >= LOADED_ELEMENTS) loadedAt = now()
                }
                if (loadedAt != null && now() - loadedAt >= LINGER_MS) break
                // 窗口读得到、却几乎没东西(广告画在画布或网页里,控件树读不出):旁边识一次字。窗口还读不到时多半是白屏,不识
                sparseSince = if (scan.packageName == pkg && n in 0..SplashAd.OCR_PAGE_ELEMENTS) sparseSince ?: at else null
                val pending = ocr
                if (pending != null && pending.isCompleted) {
                    ocr = null
                    target = pending.await()?.let { SplashAd.findInText(it, scan.width, scan.height) }
                    log?.invoke("ocr done at ${now()} -> $target")
                } else if (pending == null && ocrLeft > 0 && sparseSince != null && at - sparseSince >= OCR_AFTER_SPARSE_MS) {
                    ocrLeft--
                    sparseSince = null
                    log?.invoke("ocr at $at")
                    // 识字要等画面静下来,开屏在动时能等几十秒:到点就放弃;出错也当没认到(取消和应用访问拒绝照旧往外抛)
                    ocr = side.async { withTimeoutOrNull(OCR_TIMEOUT_MS) { screenAttempt { screen.readVisibleText() } } }
                }
                if (target == null) { wake.next(POLL_MS); continue }
            }
            val t = target ?: continue
            val before = tapped.count { it.x == t.x && it.y == t.y }
            // 同一处点了两次没反应(按钮不认点击,只能等倒计时),不再点
            if (before >= 2) break
            // 第一次走无障碍点击(最快),同一处第二次改用真手势
            if (node != null && before == 0) {
                if (!screen.clickSkip(node.key)) screen.tapSkip(t.x, t.y)
            } else screen.tapSkip(t.x, t.y)
            recall.tapped(node)
            tapped += t
            log?.invoke("tap $t at ${now()}")
            ocr?.cancel()
            ocr = null
            n = -1
            loadedAt = null
            screen.awaitChange(TAP_SETTLE_MS)
            waitUntil = now() + AFTER_TAP_MS
            sparseSince = null
        }
        return Result(tapped)
    }
}
