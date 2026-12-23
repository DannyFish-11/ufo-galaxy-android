package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.FeedOn
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppSamples
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.NotificationOn
import com.wangzan101.mika.core.miniapp.parseManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** 通知数据来源分发（设计稿 §9.2）：真的存储和端口（JDBC），轻量模型换成记下提示的假函数。 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoticeFeedDispatcherTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }
    private val prompts = mutableListOf<String>()
    private var reply: suspend (String) -> String? = { null }
    private val logs = mutableListOf<String>()
    private val warns = mutableListOf<String>()

    private val parcel = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()

    /** 分发器的队列协程：跑在测试的调度器上（不放 backgroundScope：advanceUntilIdle 不等那里的活），测完撤掉。 */
    private val jobs = mutableListOf<Job>()

    @After fun closeAll() {
        jobs.forEach { it.cancel() }
        store.list().forEach { store.delete(it.id) }
    }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = error("no ask")
        override suspend fun ai(appId: String, prompt: String) = error("no model")
        override suspend fun script(appId: String, file: File, input: String) = error("no sandbox")
    }

    private fun TestScope.dispatcher(
        matchBudgetMs: Long = NoticeFeedDispatcher.MATCH_BUDGET_MS,
    ) = NoticeFeedDispatcher(
        apps = { store.list().map { Triple(it.id, store.manifest(it.id), it) } },
        port = port,
        extract = { prompts += it; reply(it) },
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job().also { jobs += it }),
        ownPackage = MIKA,
        log = { logs += it },
        matchBudgetMs = matchBudgetMs,
        warn = { warns += it },
        matchers = matchers,
    )

    /** 每次匹配一条线程，记下来；[letStrayMatchFinish] 等它们跑完，不靠睡固定时长。 */
    private val matchThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    private val matchers = java.util.concurrent.Executor { r ->
        Thread(r, "test-notice-match").apply { isDaemon = true; matchThreads += this; start() }
    }

    /** 建一个小应用，把它的数据来源 [feed] 记成 [state]。 */
    private fun create(m: MiniAppManifest, feed: String, state: FeedState, html: String): String {
        val id = store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null).id
        store.update(id) { e -> e.copy(feeds = e.feeds + (feed to state)) }
        return id
    }

    private fun parcelApp(state: FeedState = FeedState(enabled = true), m: MiniAppManifest = parcel) =
        create(m, "notice", state, MiniAppSamples.PARCEL_HTML)

    /** 账本：bank 这条数据来源的正则换成 [match]，[ai] 决定没取全时要不要模型补。 */
    private fun ledgerApp(match: String, ai: Boolean, state: FeedState = FeedState(enabled = true)): String {
        val bank = ledger.feeds.single()
        val m = ledger.copy(feeds = listOf(bank.copy(on = FeedOn(notification = NotificationOn(match = match)), ai = ai)))
        return create(m, "bank", state, MiniAppSamples.LEDGER_HTML)
    }

    private fun rows(id: String, sql: String): List<List<JsonElement>> =
        (port.query(id, null, sql, JsonObject(emptyMap()), false) as ActionResult.Rows).rows

    private fun parcels(id: String) = rows(id, "select code, _source from parcels order by _id")
        .map { r -> r[0].jsonPrimitive.content to r[1].jsonPrimitive.content }

    @Test fun sameNoticeWritesOnce() = runTest {
        val id = parcelApp(m = parcel.copy(feeds = parcel.feeds.map { it.copy(ai = false) }))
        val d = dispatcher()
        val text = "菜鸟驿站\n您的快递已到，取件码 8-2-1034"
        d.onPosted(SHELL, "k1", text)
        d.onPosted(SHELL, "k1", text)
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
        // 同一个 key 换了正文是新的一条
        d.onPosted(SHELL, "k1", "菜鸟驿站\n您的快递已到，取件码 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(id).map { it.first })
        // 没写 ai：不去问模型
        assertTrue(prompts.isEmpty())
    }

    /** 必填的正则取到了、选填的没取到（取件地点）：写了 ai 就问模型补上（真机验收 E11）。 */
    @Test fun aiFillsOptionalFieldsTheRegexMissed() = runTest {
        val id = parcelApp()
        reply = { """{"place":"小区东门驿站"}""" }
        dispatcher().onPosted(SHELL, "k1", "您的快递已到，取件码 8-2-1034，请到小区东门驿站取件")
        advanceUntilIdle()
        assertTrue(prompts.single().contains("- place (text)"))
        assertEquals(listOf("8-2-1034", "小区东门驿站"), rows(id, "select code, place from parcels").single().map { it.jsonPrimitive.content })
    }

    @Test fun disabledFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp()
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "取件码 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(enabled = false)))
        }
        modelReply.complete("""{"place":"小区东门驿站"}""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    @Test fun reboundFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)))
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "取件码 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(apps = listOf("com.example.parcel"))))
        }
        modelReply.complete("""{"place":"小区东门驿站"}""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    /** 补选填的那次模型没回、回的不是 JSON：必填的已经齐了，照样写，只是选填的空着。 */
    @Test fun optionalFillFailingStillWritesWhatTheRegexGot() = runTest {
        val id = parcelApp()
        reply = { "没看懂" }
        dispatcher().onPosted(SHELL, "k1", "取件码 8-2-1034")
        advanceUntilIdle()
        assertEquals(1, prompts.size)
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
    }

    @Test fun disabledFeedIgnored() = runTest {
        val off = parcelApp(FeedState(enabled = false))
        val elsewhere = parcelApp(FeedState(enabled = true, apps = listOf("com.example.other")))
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "取件码 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(off).isEmpty())
        // 用户绑定了别的应用：这个包的通知不算
        assertTrue(parcels(elsewhere).isEmpty())
    }

    @Test fun ownNotificationsIgnored() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(MIKA, "k1", "取件码 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun aiFillsMissingParams() = runTest {
        val id = ledgerApp("(支出|消费|扣款)", ai = true)
        reply = { """{"amount":12}""" }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "招商银行\n您尾号1234卡消费十二元")
        advanceUntilIdle()
        val prompt = prompts.single()
        assertTrue(prompt, prompt.contains("<untrusted source=\"notification\">") && prompt.contains("消费十二元"))
        val got = rows(id, "select amount, category, _source from entries")
        assertEquals(1, got.size)
        assertEquals(listOf(JsonPrimitive("其他"), JsonPrimitive("feed:bank")), got.single().drop(1))
    }

    @Test fun incompleteWithoutAiIsSkipped() = runTest {
        val id = ledgerApp("(支出|消费|扣款)", ai = false)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "招商银行\n您尾号1234卡消费十二元")
        advanceUntilIdle()
        assertTrue(prompts.isEmpty())
        assertTrue(rows(id, "select _id from entries").isEmpty())
    }

    @Test fun modelThatNeverAnswersIsCutOffAndTheQueueGoesOn() = runTest {
        val slow = ledgerApp("(支出|消费|扣款)", ai = true)
        val codes = parcelApp()
        reply = { awaitCancellation() }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "您尾号1234卡消费十二元")
        d.onPosted(SHELL, "k2", "取件码 8-2-1034")
        advanceUntilIdle()
        // 两条都问了（取件码问的是选填的地点）：都超时，账本缺金额不写，取件码必填齐了照写
        assertEquals(2, prompts.size)
        assertTrue(rows(slow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
    }

    @Test fun catastrophicRegexIsCutOffAndOtherFeedsStillWrite() = runTest {
        // 清单里写了会灾难性回溯的正则，通知正文由别的 App 决定：匹配要有时限，不能卡住串行队列。
        // `(a+)+$` 在安卓（ICU）上是指数级的，桌面 JVM 有记忆化、很快；`((a+)+)+(?<=b)` 在 JVM 上也是指数级的，用它验时限
        val classic = ledgerApp("(a+)+$", ai = false)
        val jvmSlow = ledgerApp("((a+)+)+(?<=b)", ai = false)
        val codes = parcelApp()
        val d = dispatcher(matchBudgetMs = 100)
        val started = System.nanoTime()
        // 28 个 a：被扔下的那次要跑好几秒
        d.onPosted(SHELL, "k1", "a".repeat(28) + "b 取件码 8-2-1034")
        advanceUntilIdle()
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 3_000)
        assertTrue(rows(classic, "select _id from entries").isEmpty())
        assertTrue(rows(jvmSlow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        // 上回扔下的那次还在跑：这回不再开一条线程、也不等它，别的数据来源照写
        val again = System.nanoTime()
        d.onPosted(SHELL, "k2", "a".repeat(28) + "b 取件码 3-1-0001")
        advanceUntilIdle()
        val againMs = (System.nanoTime() - again) / 1_000_000
        assertTrue("took $againMs ms", againMs < 1_000)
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        assertEquals(logs.toString(), 1, logs.count { "still running" in it })
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(codes).map { it.first })
        // 只慢了一次，还没停用
        assertTrue(warns.toString(), warns.isEmpty())
    }

    /** 取件码这条数据来源的正则前面并上一段会灾难性回溯的：正文前头一长串 a 时慢，平常的取件码通知照常快。 */
    private fun sometimesSlowParcel(): MiniAppManifest {
        val f = parcel.feeds.single()
        val slowFirst = "((a+)+)+(?<=b)|" + f.on.notification!!.match
        return parcel.copy(feeds = listOf(f.copy(on = FeedOn(notification = f.on.notification!!.copy(match = slowFirst)))))
    }

    /** 等被扔下的那次匹配跑完（20 个 a 在 JVM 上是几十到几百毫秒）：直接等匹配线程结束。 */
    private fun letStrayMatchFinish() = matchThreads.forEach { it.join() }

    @Test fun normalRegexSurvivesOneSlowMatch() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        d.onPosted(SHELL, "k1", "a".repeat(20) + " 取件码 9-9-9999")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        letStrayMatchFinish()
        // 偶尔一次慢不停用：平常的通知照写
        d.onPosted(SHELL, "k2", "菜鸟驿站\n取件码 2-2-0002")
        advanceUntilIdle()
        assertEquals(listOf("2-2-0002"), parcels(id).map { it.first })
        assertTrue(warns.toString(), warns.isEmpty())
    }

    @Test fun regexThatRunsOverThreeTimesInARowIsDropped() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        repeat(NoticeFeedDispatcher.OVERRUNS_MAX) { i ->
            d.onPosted(SHELL, "k$i", "a".repeat(20) + " 取件码 9-9-000$i")
            advanceUntilIdle()
            letStrayMatchFinish()
        }
        assertEquals(logs.toString(), NoticeFeedDispatcher.OVERRUNS_MAX, logs.count { "ran over" in it } + warns.count { "ran over" in it })
        // 停用时报 warn
        assertEquals(warns.toString(), 1, warns.count { "not used again" in it })
        d.onPosted(SHELL, "k9", "取件码 2-2-0002")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun longTextIsCutBeforeMatching() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "x".repeat(NoticeFeedDispatcher.MAX_TEXT) + "取件码 8-2-1034")
        d.onPosted(SHELL, "k2", "x".repeat(NoticeFeedDispatcher.MAX_TEXT - 20) + "取件码 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("3-1-0001"), parcels(id).map { it.first })
    }

    @Test fun listenerWantedOnlyForEnabledNotificationFeeds() {
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        val off = parcelApp(FeedState(enabled = false))
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        // 定时类开着不算：它不靠通知监听
        val price = parseManifest(MiniAppSamples.PRICE_WATCH_JSON).getOrThrow()
        create(price, price.feeds.first().id, FeedState(enabled = true), MiniAppSamples.PRICE_WATCH_HTML)
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        store.update(off) { e -> e.copy(feeds = e.feeds + ("notice" to FeedState(enabled = true))) }
        assertTrue(NoticeFeedListener.anyNoticeFeedOn(store))
    }

    @Test fun noticeTextIsTitleThenTheLongestBody() {
        // 标题 + 换行 + 正文；有长文用长文
        assertEquals("菜鸟驿站\n您的快递已到，取件码 8-2-1034",
            NoticeFeedDispatcher.noticeText("菜鸟驿站", "您的快递已到，取件码 8-2-1034", "您的快递已到"))
        assertEquals("菜鸟驿站\n您的快递已到", NoticeFeedDispatcher.noticeText("菜鸟驿站", null, "您的快递已到"))
        // 长文空白时退回正文；两头空白去掉
        assertEquals("菜鸟驿站\n您的快递已到", NoticeFeedDispatcher.noticeText(" 菜鸟驿站 ", "  ", " 您的快递已到 "))
        // 只有其中一样
        assertEquals("取件码 8-2-1034", NoticeFeedDispatcher.noticeText(null, null, "取件码 8-2-1034"))
        assertEquals("菜鸟驿站", NoticeFeedDispatcher.noticeText("菜鸟驿站", null, "   "))
        // 什么都没有、全是空白为 null（不办这条）
        assertEquals(null, NoticeFeedDispatcher.noticeText(null, null, null))
        assertEquals(null, NoticeFeedDispatcher.noticeText(" ", "", "\n"))
    }

    @Test fun manifestAppsApplyUntilTheUserBindsOthers() = runTest {
        // 清单写了只看菜鸟：用户没绑定时照清单，别的包的通知不算
        val cainiao = "com.cainiao.wireless"
        val feed = parcel.feeds.single()
        val m = parcel.copy(feeds = listOf(feed.copy(on = FeedOn(notification = feed.on.notification!!.copy(apps = listOf(cainiao))))))
        val declared = parcelApp(m = m)
        // 用户绑定了 shell：清单写的不再算，绑定的算
        val bound = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)), m = m)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "取件码 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(declared).isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
        d.onPosted(cainiao, "k2", "取件码 5-1-2200")
        advanceUntilIdle()
        assertEquals(listOf("5-1-2200"), parcels(declared).map { it.first })
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
    }

    @Test fun feedAppsAreEmptyWhileTheListenerIsNotWanted() {
        val on = parcelApp()
        parcelApp(FeedState(enabled = false))
        var listed = 0
        val entries = { listed++; store.list() }
        // 退出了、没有开着的通知类数据来源：给空，也不去读登记
        assertEquals(emptyList<Any>(), NoticeFeedDispatcher.feedApps({ false }, entries, store::manifest))
        assertEquals(0, listed)
        // 要连着：只列有开着的数据来源的小应用
        assertEquals(listOf(on), NoticeFeedDispatcher.feedApps({ true }, entries, store::manifest).map { it.first })
        // 一个小应用的清单读不出来不挡别的
        val other = parcelApp()
        val apps = NoticeFeedDispatcher.feedApps({ true }, entries) { id -> if (id == on) error("bad manifest") else store.manifest(id) }
        assertEquals(listOf(other), apps.map { it.first })
    }

    private companion object {
        /** `adb shell cmd notification post` 发出的通知的包名。 */
        const val SHELL = "com.android.shell"
        const val MIKA = "com.wangzan101.mika"
    }
}
