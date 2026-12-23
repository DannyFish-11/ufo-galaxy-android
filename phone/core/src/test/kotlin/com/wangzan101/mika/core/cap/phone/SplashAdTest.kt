package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.SkipNode
import com.wangzan101.mika.core.screen.uistate.SkipScan
import com.wangzan101.mika.core.screen.uistate.SplashMemory
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.execute
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashAdTest {
    private val corner = listOf(820, 40, 960, 80)
    private fun node(text: String, b: List<Int> = corner, id: String? = null) = SkipNode(7, text, id, b, 960, 144)
    private class Frame(val scan: SkipScan, val content: Int)
    private fun scan(vararg n: SkipNode, pkg: String? = "com.shop") = SkipScan(pkg, n.toList(), 1080, 2400)
    private fun frame(vararg n: SkipNode, content: Int = 3) = Frame(scan(*n), content)

    @Test fun recognisesCommonSkipLabels() {
        listOf("跳过", "跳过 3", "3s 跳过", "跳过广告 5", "5 | 跳过", "跳过(3)", "Skip", "Skip Ad", "SKIP 5s", "跳過", "关闭广告", "3 关闭")
            .forEach { assertTrue(it, SplashAd.isSkipText(it)) }
        listOf("跳过此步骤并继续阅读文章", "关闭", "立即跳转", "广告", "点击跳转详情页或第三方应用", "跳过片头", "")
            .forEach { assertFalse(it, SplashAd.isSkipText(it)) }
    }

    @Test fun picksSmallSkipButtonOrUnlabelledSkipIdOnTheLaunchedApp() {
        assertEquals("跳过 3", SplashAd.pick(scan(node("点击跳转详情页", listOf(100, 850, 900, 900)), node("跳过 3")), "com.shop")?.text)
        assertEquals("com.shop:id/tt_splash_skip_btn", SplashAd.pick(scan(node("", id = "com.shop:id/tt_splash_skip_btn")), "com.shop")?.id)
        // 别的 App 的窗口、大按钮都不点
        assertNull(SplashAd.pick(scan(node("跳过"), pkg = "com.other"), "com.shop"))
        assertNull(SplashAd.pick(scan(node("跳过", listOf(0, 800, 999, 999))), "com.shop"))
    }

    @Test fun ocrFindsSkipDrawnOutsideTheTree() {
        val t = SplashAd.findInText(listOf(VisibleTextLine("Logo", listOf(300, 400, 700, 500)), VisibleTextLine("跳过 4", corner)), 1080, 2400)!!
        assertEquals("ocr", t.how)
        assertEquals(890 * 1079 / 999, t.x)
    }

    /** 开屏先是 logo,再出广告,点掉之后到首页。[clickWorks] 为 false 时无障碍点击不认,只能手势点。 */
    private class Memory : SplashMemory {
        val saved = mutableMapOf<String, List<String>>()
        override fun ids(pkg: String) = saved[pkg].orEmpty()
        override fun remember(pkg: String, id: String) { saved[pkg] = (listOf(id) + ids(pkg)).distinct() }
    }

    private class SplashScreen(private val frames: MutableList<Frame>, private val ocr: List<VisibleTextLine>? = null, private val clickWorks: Boolean = true,
        override val splashMemory: SplashMemory = SplashMemory.None) :
        ScreenPort by FakeScreen() {
        /** 每轮查找带来的记住的 id。 */
        val asked = mutableListOf<List<String>>()
        val clicks = mutableListOf<Int>()
        val taps = mutableListOf<String>()
        var done = false
        val home = Frame(SkipScan("com.shop", emptyList(), 1080, 2400), 40)
        private var cur = frames.first()
        override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Ok()
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan {
            asked += ids
            cur = if (done) home else if (frames.size > 1) frames.removeAt(0) else frames.first()
            return cur.scan
        }
        override suspend fun pageContent(cap: Int) = cur.content
        override suspend fun clickSkip(key: Int): Boolean { clicks += key; if (clickWorks) done = true; return true }
        override suspend fun readVisibleText() = if (done) null else ocr
        override suspend fun tapXY(x: Int, y: Int): ActionResult { taps += "$x $y"; done = true; return ActionResult.Ok() }
        override suspend fun tapSkip(x: Int, y: Int): Boolean { tapXY(x, y); return true }
    }

    private suspend fun launch(s: ScreenPort) = toolDispatcher(s).execute(Part.ToolCall("l", "phone_launch_app", """{"package":"com.shop"}"""))

    @Test fun launchSkipsTheSplashAdWithAnAccessibilityClick() = runTest {
        val s = SplashScreen(mutableListOf(frame(), frame(), frame(node("跳过 5"))))
        assertEquals(1, launch(s).content["splashAdSkipped"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf(7), s.clicks)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun clickIgnoredFallsBackToAGesture() = runTest {
        val s = SplashScreen(mutableListOf(frame(node("跳过 5"))), clickWorks = false)
        launch(s)
        assertEquals(listOf("960 144"), s.taps)
    }

    @Test fun launchWithoutAdTapsNothing() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 40)))
        assertNull(launch(s).content["splashAdSkipped"])
        assertTrue(s.clicks.isEmpty() && s.taps.isEmpty())
    }

    @Test fun launchUsesOcrWhenTheTreeIsBlind() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 1)), ocr = listOf(VisibleTextLine("跳过", corner)))
        assertEquals(1, launch(s).content["splashAdSkipped"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun launchStillSucceedsWhenReadingTheScreenTextFails() = runTest {
        // 识字出错:App 已经打开了,只是没跳成
        val s = object : ScreenPort by SplashScreen(mutableListOf(frame(content = 1))) {
            override suspend fun readVisibleText(): List<VisibleTextLine>? = throw IllegalStateException("text recognition failed")
        }
        val r = launch(s).content
        assertEquals(r.toString(), "true", r["ok"]?.jsonPrimitive?.content)
        assertNull(r["splashAdSkipped"])
    }

    @Test fun backgroundWatchTapsAnAdThatShowsUpAfterHandover() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 40), frame(content = 40), frame(node("3 跳过"), content = 40)))
        val seen = mutableListOf<SplashAd.Target>()
        SplashAdSkipper.watch(this, s, "com.shop") { seen += it }.join()
        assertEquals(listOf(7), s.clicks)
        assertEquals(1, seen.size)
    }

    @Test fun backgroundWatchRetriesWhenCoordinateTapIsNotSent() = runTest {
        val frames = ArrayDeque(listOf(scan(node("跳过 1")), scan(node("跳过 2"))))
        var tapAttempts = 0
        var settles = 0
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun skipScan(thorough: Boolean, ids: List<String>) = frames.removeFirstOrNull()
            override suspend fun clickSkip(key: Int) = false
            override suspend fun tapSkip(x: Int, y: Int) = ++tapAttempts > 1
            override suspend fun awaitChange(timeoutMs: Long): Boolean { settles++; return true }
        }
        val seen = mutableListOf<SplashAd.Target>()
        SplashAdSkipper.watch(this, screen, "com.shop") { seen += it }.join()
        assertEquals(2, tapAttempts)
        assertEquals(1, settles)
        assertEquals(listOf("跳过 2"), seen.map { it.label })
    }

    @Test fun backgroundWatchEndsQuietlyWhenABlockedAppComesToTheFront() = runTest {
        // 盯着的时候前台换成了用户禁用的 App:端口拒绝,盯的协程不能把异常抛给没人接的作用域
        var probes = 0
        val port = com.wangzan101.mika.core.screen.uistate.AppAccessScreenPort(
            SplashScreen(mutableListOf(frame(content = 40))),
            com.wangzan101.mika.core.device.access.AppAccessPolicy {
                com.wangzan101.mika.core.device.access.AppAccessState(blocked = setOf("com.landing"))
            },
            packages = { listOf(if (++probes > 2) "com.landing" else "com.shop") },
        )
        var uncaught: Throwable? = null
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.test.StandardTestDispatcher(testScheduler) +
                kotlinx.coroutines.CoroutineExceptionHandler { _, e -> uncaught = e },
        )
        SplashAdSkipper.watch(scope, port, "com.shop").join()
        assertTrue(probes > 2)
        assertNull(uncaught)
    }

    @Test fun aSkipButtonThatWorkedIsRememberedAndAskedForFirstNextTime() = runTest {
        val memory = Memory()
        val id = "com.shop:id/tt_splash_skip_btn"
        launch(SplashScreen(mutableListOf(frame(), frame(node("", id = id))), splashMemory = memory))
        assertEquals(listOf(id), memory.ids("com.shop"))
        val next = SplashScreen(mutableListOf(frame(node("", id = id))), splashMemory = memory)
        launch(next)
        assertEquals(listOf(id), next.asked.first())
    }

    @Test fun aTapThatLandsInAnotherAppIsNotRemembered() = runTest {
        val memory = Memory()
        val s = SplashScreen(mutableListOf(frame(node("跳过", id = "com.shop:id/ad_banner"))), splashMemory = memory)
        // 点完到了别的 App(点到的是广告本身)
        launch(object : ScreenPort by s {
            var tapped = false
            override suspend fun clickSkip(key: Int): Boolean { tapped = true; return true }
            override suspend fun skipScan(thorough: Boolean, ids: List<String>) =
                if (tapped) SkipScan("com.landing", emptyList(), 1080, 2400) else s.skipScan(thorough, ids)
        })
        assertTrue(memory.saved.isEmpty())
    }

    @Test fun aUiChangeWakesTheNextLookupEarly() = runTest {
        val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
        val wake = SplashAdSkipper.Waker(backgroundScope, changes)
        val start = testScheduler.currentTime
        backgroundScope.launch { kotlinx.coroutines.delay(60); changes.emit(Unit) }
        wake.next(1_000)
        // 60 毫秒时界面变了就醒,不等满一秒(醒来后可能再补一小段最短间隔)
        assertTrue(testScheduler.currentTime - start <= 60 + SplashAdSkipper.MIN_GAP_MS)
        wake.close()
    }
}
