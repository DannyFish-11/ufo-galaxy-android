package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.FeedDecl
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.core.miniapp.Feeds
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.NoticeHit
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.modelFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 通知数据来源的分发（设计稿 §9.2）：通知监听收到一条，交到这里，在后台一条一条地办——
 * 按包名和正则挑出开着的通知类数据来源 → 取参数（命名组；写了 ai、还有列没取到时用轻量模型抽一次，选填的也补）→ 经 then 动作写入，
 * 来源记 `feed:<数据来源 id>`，不许 ask_mika。
 *
 * - [apps]：(小应用 id, 当前清单, 登记)；退出了、没有开着的通知类数据来源时给空。只看 [FeedState.enabled] 的数据来源。
 * - 同一条通知（同一个 key 加同样的正文）只办一次；记最近 [SEEN_MAX] 条，只在内存里。
 * - 通知正文是别的 App 写的：先截到 [MAX_TEXT] 个字；正则按条限时 [matchBudgetMs]（清单里的正则可能灾难性回溯，见 [match]），
 *   超时当没命中；问模型限时 [extractTimeoutMs]，超时、没回、回的不是 JSON 都当没取到：必填的不全这一条不写，齐了照写。
 *
 * [onPosted] 只把通知放进队列就返回，不挡通知监听的线程；队满时丢最早的（一下子来太多时宁可漏几条，不攒内存）。
 */
class NoticeFeedDispatcher(
    private val apps: () -> List<Triple<String, MiniAppManifest, MiniAppEntry>>,
    private val port: LocalMiniAppPort,
    private val extract: suspend (String) -> String?,
    private val scope: CoroutineScope,
    /** Mika 自己的包名：自己发的通知不算。 */
    private val ownPackage: String? = null,
    private val log: (String) -> Unit = {},
    private val matchBudgetMs: Long = MATCH_BUDGET_MS,
    private val extractTimeoutMs: Long = EXTRACT_TIMEOUT_MS,
    /** 要人看见的（正则被停用）；默认同 [log]。 */
    private val warn: (String) -> Unit = log,
    /** 跑正则的线程池；测试换成能等它跑完的。 */
    private val matchers: Executor = MATCHERS,
) {
    private class Pending(val pkg: String, val key: String, val text: () -> String?)

    private val queue = Channel<Pending>(QUEUE_MAX, BufferOverflow.DROP_OLDEST)

    /** 办过的通知（key + 正文摘要），按先后；只在 [queue] 的那一个协程里读写。 */
    private val seen = LinkedHashSet<String>()

    /**
     * 以下三样按（小应用 id、数据来源 id、正则）记，只在队列协程里读写：
     * [stray] 超时被扔下、可能还在跑的那次匹配；[overruns] 接连超时的次数（按时跑完一次清零）；
     * [tooSlow] 接连超时 [OVERRUNS_MAX] 次的，这个进程里不再匹配。
     */
    private val stray = HashMap<String, FutureTask<*>>()
    private val overruns = HashMap<String, Int>()
    private val tooSlow = HashSet<String>()

    init {
        scope.launch {
            for (p in queue) {
                try {
                    handle(p)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 一条办坏了不挡后面的
                    log("notice feed failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** 一条通知：[text] 是标题加换行加正文。 */
    fun onPosted(pkg: String, key: String, text: String) = enqueue(Pending(pkg, key) { text })

    private fun enqueue(p: Pending) {
        if (p.pkg == ownPackage) return
        queue.trySend(p)
    }

    private suspend fun handle(p: Pending) {
        val text = p.text()?.take(MAX_TEXT)?.takeIf { it.isNotBlank() } ?: return
        val mark = p.key + "\u0000" + sha1(text)
        if (mark in seen) return
        var hit = false
        for ((id, manifest, entry) in apps()) {
            val feeds = manifest.feeds.mapNotNull { f ->
                entry.feeds[f.id]?.takeIf { it.enabled && f.on.notification != null }?.let { f to it }
            }
            for (pair in feeds) {
                val h = match(id, pair, p.pkg, text, manifest) ?: continue
                val (feed, state) = pair
                // 前一个来源可能等过模型，发这次通知正文前先确认这个来源还是原配置。
                if (apps().none { (appId, current, enabled) ->
                        appId == id && enabled.version == entry.version && enabled.feeds[feed.id] == state && feed in current.feeds
                    }
                ) continue
                hit = true
                val full = complete(h, manifest, text) ?: continue
                val result = port.runNoticeFeed(id, entry.version, state, full)
                if (result is ActionResult.Rejected) log("notice feed ${feed.id} of $id rejected: ${result.code}")
            }
        }
        // 没有一条数据来源命中的不记，免得占位
        if (hit) remember(mark)
    }

    /**
     * 一条数据来源对这条通知：正则在 [MATCHERS] 的线程上跑，从那条线程开跑算起最多等 [matchBudgetMs]；超时当没命中。
     * 安卓的正则在原生代码里跑，打断不了，超时的那次只能扔下不等，所以：
     * - 同一个正则上回扔下的那次还在跑，这回就不再开一条（每个正则最多一条扔下没跑完的线程），当没命中；
     * - 接连超时 [OVERRUNS_MAX] 次才在这个进程里停用它（报 warn），偶尔一次慢（手机忙、通知特别长）不算；按时跑完一次就清零。
     * 改了正则（存了新版本）的另起一份记录，照常匹配。
     */
    private fun match(appId: String, pair: Pair<FeedDecl, FeedState>, pkg: String, text: String, manifest: MiniAppManifest): NoticeHit? {
        val name = "notice feed ${pair.first.id} of $appId"
        val slow = appId + "\u0000" + pair.first.id + "\u0000" + pair.first.on.notification?.match
        if (slow in tooSlow) return null
        stray[slow]?.let { prev ->
            if (!prev.isDone) {
                log("$name: last match still running, skipped")
                return null
            }
            stray.remove(slow)
        }
        val started = CountDownLatch(1)
        val task = FutureTask {
            started.countDown()
            Feeds.matchNotice(listOf(pair), pkg, text, manifest).firstOrNull()
        }
        matchers.execute(task)
        return try {
            // 线程起来之前的排队不算进时限
            started.await(START_WAIT_MS, TimeUnit.MILLISECONDS)
            task.get(matchBudgetMs, TimeUnit.MILLISECONDS).also { overruns.remove(slow) }
        } catch (_: TimeoutException) {
            // 不 cancel：cancel 了 isDone 就成真，看不出那条线程还在不在跑（反正也打断不了原生的正则）
            stray[slow] = task
            val n = (overruns[slow] ?: 0) + 1
            if (n >= OVERRUNS_MAX) {
                overruns.remove(slow)
                tooSlow += slow
                warn("$name: match ran over $matchBudgetMs ms $n times in a row, not used again")
            } else {
                overruns[slow] = n
                log("$name: match ran over $matchBudgetMs ms ($n)")
            }
            null
        } catch (e: ExecutionException) {
            log("$name: match failed: ${e.cause?.javaClass?.simpleName}")
            null
        }
    }

    /**
     * 要写的参数：写了 ai、还有列没取到（必填、选填都算，[NoticeHit.missing]）时问模型补一次；没写 ai 的不问。
     * 必填的不全为 null（这一条不写）；必填齐了、只是选填的没补上（模型没回、回的不是 JSON）照样写，选填的空着。
     */
    private suspend fun complete(hit: NoticeHit, manifest: MiniAppManifest, text: String): NoticeHit? {
        val asIs = hit.takeIf { it.complete }
        if (!hit.feed.ai || (hit.complete && hit.missing.isEmpty())) return asIs
        val action = manifest.actions[hit.feed.then] ?: return asIs
        val prompt = Feeds.extractPrompt(action, manifest, text)
        val reply = withTimeoutOrNull(extractTimeoutMs) { extract(prompt) } ?: run {
            log("notice feed ${hit.feed.id}: no extraction")
            return asIs
        }
        val extracted = Feeds.parseExtract(reply) ?: return asIs
        return Feeds.fillExtracted(hit, extracted, manifest).takeIf { it.complete }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun remember(mark: String) {
        seen.remove(mark)
        seen.add(mark)
        while (seen.size > SEEN_MAX) seen.remove(seen.first())
    }

    companion object {
        /** 通知正文最多看这么多字。 */
        const val MAX_TEXT = 2_000
        /** 一条数据来源的正则对一条通知最多跑多久（从跑正则的线程起来算）。正常的正则对两千字是毫秒级，放宽些免得手机忙时误伤。 */
        const val MATCH_BUDGET_MS = 1_000L
        /** 接连超时这么多次才停用一个正则。 */
        const val OVERRUNS_MAX = 3
        /** 等跑正则的线程起来最多等多久；过了就连同排队一起算进时限。 */
        private const val START_WAIT_MS = 5_000L
        /** 问轻量模型补参数最多等多久。 */
        const val EXTRACT_TIMEOUT_MS = 30_000L
        /** 记住办过的通知条数。 */
        const val SEEN_MAX = 500
        /** 排队等着办的通知最多这么多条。 */
        private const val QUEUE_MAX = 64
        private const val TAG = "MiniAppNotice"

        /**
         * 跑正则的线程：要多少开多少、闲了回收；守护线程，超时被扔下的那条不拦着进程退出。
         * 普通优先级：最低优先级在手机忙时排不上，正常的正则也会被算成超时。
         */
        private val MATCHERS = ThreadPoolExecutor(0, Int.MAX_VALUE, 30L, TimeUnit.SECONDS, SynchronousQueue()) { r ->
            Thread(r, "miniapp-notice-match").apply {
                isDaemon = true
            }
        }

        @Volatile private var instance: NoticeFeedDispatcher? = null

        /**
         * 进程里的那一个。建它不读盘（小应用运行时的构造只是摆好对象），读登记、清单、问模型都在后台办的时候才做。
         * 总开关关着、没有开着的通知类数据来源时 [apps] 给空（设计稿：关掉时通知分发不写）；
         * 只列有开着的数据来源的小应用，别的不读清单。
         */
        fun get(context: Context): NoticeFeedDispatcher = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                NoticeFeedDispatcher(
                    apps = { feedApps(app) },
                    port = MiniApps.get(app).port,
                    extract = { prompt -> extractWithLightModel(app, prompt) },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    ownPackage = app.packageName,
                    log = { Log.i(TAG, it) },
                    warn = { MikaLog.w(TAG, it) },
                )
            }.also { instance = it }
        }

        /**
         * 通知监听转来的一条：自己的通知不看；标题、正文到后台再读。在监听的线程上调，这里只入队，什么错都不往外抛。
         */
        fun post(context: Context, sbn: StatusBarNotification) {
            val pkg = sbn.packageName ?: return
            if (pkg == context.packageName) return
            val extras = sbn.notification?.extras
            get(context).enqueue(Pending(pkg, sbn.key ?: return) { noticeText(extras) })
        }

        /** 标题 + 换行 + 正文（长文优先）；都没有为 null。 */
        internal fun noticeText(title: CharSequence?, big: CharSequence?, text: CharSequence?): String? {
            val body = big?.takeIf { it.isNotBlank() } ?: text
            return listOfNotNull(title, body).map { it.toString().trim() }.filter { it.isNotEmpty() }
                .joinToString("\n").takeIf { it.isNotEmpty() }
        }

        private fun noticeText(extras: Bundle?): String? = extras?.let {
            noticeText(
                it.getCharSequence(Notification.EXTRA_TITLE),
                it.getCharSequence(Notification.EXTRA_BIG_TEXT),
                it.getCharSequence(Notification.EXTRA_TEXT),
            )
        }

        private fun feedApps(app: Context): List<Triple<String, MiniAppManifest, MiniAppEntry>> =
            feedApps({ NoticeFeedListener.keepBound(app) }, { MiniApps.get(app).store.list() }, { MiniApps.get(app).store.manifest(it) })

        /**
         * 通知分发要看的小应用：[on]（没退出、有开着的通知类数据来源）不成立就给空，也不读登记；
         * 否则列出有开着的数据来源的小应用和清单。
         */
        internal fun feedApps(on: () -> Boolean, entries: () -> List<MiniAppEntry>,
            manifest: (String) -> MiniAppManifest): List<Triple<String, MiniAppManifest, MiniAppEntry>> {
            // 先看记在内存里的「有没有开着的通知类数据来源」（含退出）：没有就不为每条通知读一遍登记
            if (!on()) return emptyList()
            return entries().filter { e -> e.feeds.values.any { it.enabled } }.mapNotNull { e ->
                // 一个小应用的清单读不出来不挡别的
                runCatching { Triple(e.id, manifest(e.id), e) }.getOrNull()
            }
        }

        /** 用轻量模型（没配用主模型）抽一次；提示里已经把通知包好了，整段当一条消息发。没配模型为 null。 */
        private suspend fun extractWithLightModel(app: Context, prompt: String): String? {
            val providers = ProviderStore.get(app)
            val model = providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: return null
            val reply = model.complete("", listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Mika)), emptyList())
            return reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        }
    }
}
