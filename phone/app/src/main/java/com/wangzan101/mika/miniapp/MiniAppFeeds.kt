package com.wangzan101.mika.miniapp

import android.content.Context
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.core.miniapp.Feeds
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.task.TriggerRuntime
import java.time.ZoneId
import java.util.UUID

/**
 * 开关小应用的数据来源（设计稿 §9.1）。定时、网页条件的开启 = 排一条普通计划（[Feeds.trigger]），计划编号记进 [FeedState]；
 * 关掉、删掉小应用时撤掉对应计划。通知类只改 [FeedState]，分发在通知那边（[NoticeFeedDispatcher]），这里不排任何东西；
 * 每次开关之后经 [NoticeFeedListener.sync] 对齐通知监听（有开着的通知类时启用组件、请系统绑上）。
 * 一次开关是先后几步（排计划、改登记、撤旧计划），整个对象串行。
 */
object MiniAppFeeds {
    /** 开启 [appId] 的数据来源 [feedId]；[apps] 是通知类绑定的应用包名（别的种类照存，不用）。 */
    @Synchronized fun enable(context: Context, appId: String, feedId: String, apps: List<String>): Result<Unit> =
        try { switch(context).enable(appId, feedId, apps) } finally { NoticeFeedListener.sync(context) }

    /** 关掉一条数据来源：撤掉它的计划，绑定的应用留着，下次开还在。 */
    @Synchronized fun disable(context: Context, appId: String, feedId: String) =
        try { switch(context).disable(appId, feedId) } finally { NoticeFeedListener.sync(context) }

    /** 删除小应用时（Task 23）：撤掉它全部的计划，包括登记里已经找不到的。 */
    @Synchronized fun removeAll(context: Context, appId: String) =
        try { switch(context).removeAll(appId) } finally { NoticeFeedListener.sync(context) }

    /**
     * 当前版本换了之后（存了新版本，设计稿 §11.3；回退成功，§11.4；都经 [MiniApps] 的保存回调）：
     * 开着的数据来源按当前版本重排，当前版本没有的关掉；返回没能重开的数据来源 id。
     */
    @Synchronized fun resync(context: Context, appId: String): List<String> =
        try { switch(context).resync(appId) } finally { NoticeFeedListener.sync(context) }

    private fun switch(context: Context): FeedSwitch {
        val app = context.applicationContext
        val mini = MiniApps.get(app)
        return FeedSwitch(
            mini.store,
            conversationFor = mini::conversationFor,
            schedule = { TriggerRuntime.schedule(app, it) },
            unschedule = { TriggerRuntime.remove(app, it) },
            planned = { TriggerRuntime.list(app) },
            zone = ZoneId.systemDefault(),
            newId = { "feed-" + UUID.randomUUID() },
        )
    }
}

/**
 * [MiniAppFeeds] 的规则本身，不碰安卓：排计划、撤计划、列计划、找绑定对话都由调用方给。
 * [conversationFor] 给出小应用绑定的对话（没有就新建并绑上），数据来源的 Run 写在那里。
 */
internal class FeedSwitch(
    private val store: MiniAppStore,
    private val conversationFor: (String) -> String?,
    private val schedule: (TriggerDefinition) -> Unit,
    private val unschedule: (String) -> Unit,
    private val planned: () -> List<TriggerDefinition>,
    private val zone: ZoneId,
    private val newId: () -> String,
) {
    fun enable(appId: String, feedId: String, apps: List<String>): Result<Unit> = runCatching {
        val entry = store.entry(appId) ?: throw NoSuchElementException("no mini app $appId")
        val feed = store.manifest(appId).feeds.firstOrNull { it.id == feedId }
            ?: throw IllegalArgumentException("mini app $appId has no feed $feedId")
        val old = entry.feeds[feedId] ?: FeedState()
        if (feed.on.notification != null) {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps))) }
            return@runCatching
        }
        val thread = conversationFor(appId) ?: throw NoSuchElementException("no mini app $appId")
        val plan = Feeds.trigger(appId, feed, thread, newId(), store.clock(), zone)
        // 先排上新的再改登记：中途失败时最多多一条计划（删除小应用时按 miniappId 也会扫掉），不会登记了却没排上
        schedule(plan)
        try {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps, triggerId = plan.id))) }
        } catch (e: Exception) {
            runCatching { unschedule(plan.id) }
            throw e
        }
        // 再开一次（改了时间、换了版本）：旧的那条撤掉
        old.triggerId?.takeIf { it != plan.id }?.let(unschedule)
    }

    fun disable(appId: String, feedId: String) {
        val state = store.entry(appId)?.feeds?.get(feedId)
        val ids = setOfNotNull(state?.triggerId) +
            planned().filter { it.miniappId == appId && it.miniappFeed == feedId }.map { it.id }
        ids.forEach(unschedule)
        if (state != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds + (feedId to (e.feeds[feedId] ?: state).copy(enabled = false, triggerId = null)))
        }
    }

    fun removeAll(appId: String) {
        val entry = store.entry(appId)
        val ids = entry?.feeds?.values?.mapNotNull { it.triggerId }.orEmpty().toSet() +
            planned().filter { it.miniappId == appId }.map { it.id }
        ids.forEach(unschedule)
        if (entry != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds.mapValues { (_, s) -> s.copy(enabled = false, triggerId = null) })
        }
    }

    /**
     * 当前版本和计划对齐（存新版本后，设计稿 §11.3；回退后，§11.4「数据来源回到那一版」）：计划里写死了那一版的目标和时间，换了版本要重排。
     * 开着的先关再按当前清单开（种类变了也不留旧计划）；当前清单里没有的只关掉，绑定的应用留着。返回没能重开的 id。
     */
    fun resync(appId: String): List<String> {
        val entry = store.entry(appId) ?: return emptyList()
        val declared = store.manifest(appId).feeds.map { it.id }.toSet()
        return entry.feeds.filterValues { it.enabled }.mapNotNull { (feedId, state) ->
            disable(appId, feedId)
            if (feedId !in declared) return@mapNotNull null
            feedId.takeIf { enable(appId, feedId, state.apps).isFailure }
        }
    }

    /** 小应用在这期间被删了就算了：计划已经撤掉。 */
    private fun updateIfPresent(appId: String, f: (com.wangzan101.mika.core.miniapp.MiniAppEntry) -> com.wangzan101.mika.core.miniapp.MiniAppEntry) {
        try {
            store.update(appId, f)
        } catch (_: NoSuchElementException) {
        }
    }
}
