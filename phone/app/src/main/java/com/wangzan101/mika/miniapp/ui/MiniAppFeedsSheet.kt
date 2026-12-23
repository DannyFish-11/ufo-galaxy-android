package com.wangzan101.mika.miniapp.ui

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.FeedDecl
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.miniapp.MiniAppFeeds
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.proactive.ListenerComponent
import com.wangzan101.mika.proactive.NoticeListenerService
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle

/** 一条数据来源行尾放什么：开关，或者（通知类、关着、没有通知使用权时）「去开通知使用权」。 */
enum class FeedControl { Switch, GrantAccess }

/** 没有通知使用权时开不了通知类数据来源，按钮换成去开使用权；已经开着的照样给开关，能关掉。 */
internal fun feedControl(notification: Boolean, enabled: Boolean, authorized: Boolean): FeedControl =
    if (notification && !enabled && !authorized) FeedControl.GrantAccess else FeedControl.Switch

/** 通知类数据来源此刻认哪些应用：用户绑定的优先，没绑时用清单写的（和通知分发的规则一样）；空表示所有应用。别的种类为空。 */
internal fun shownApps(state: FeedState?, feed: FeedDecl): List<String> {
    val on = feed.on.notification ?: return emptyList()
    return state?.apps.orEmpty().ifEmpty { on.apps }
}

/** 面板里要的：当前版本的数据来源、各自的开关状态、通知使用权、用到的应用名字。 */
private class FeedsView(val feeds: List<FeedDecl>, val states: Map<String, FeedState>, val authorized: Boolean, val labels: Map<String, String>)

/**
 * 「数据来源」面板（设计稿 §9）：每条一行，标题、种类和什么时候、开关。通知类点这一行选记哪些应用的通知；
 * 没有通知使用权时开不了，行尾换成「去开通知使用权」（回到页面时重新看一次）。开关在后台办（排计划、改登记），办的时候都点不了。
 */
@Composable
fun MiniAppFeedsSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val view by produceState<FeedsView?>(null, reload, resumes) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val feeds = mini.store.manifest(appId).feeds
                val states = mini.store.entry(appId)?.feeds.orEmpty()
                val pkgs = feeds.flatMap { shownApps(states[it.id], it) }.distinct()
                val authorized = listenerAccess(context)
                FeedsView(feeds, states, authorized, pkgs.associateWith { ConfirmationNotifier.appLabel(context, it) })
            }.getOrNull()
        }
    }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<FeedDecl?>(null) }

    /** 开关、换应用都在后台办；办完重读。 */
    fun change(block: () -> Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(block).getOrDefault(false) }
            if (!ok) Toast.makeText(context, R.string.miniapp_feed_enable_failed, Toast.LENGTH_SHORT).show()
            busy = false
            reload++
        }
    }

    MiniAppSheet(stringResource(R.string.miniapp_menu_feeds), "miniapp-feeds", onDismiss) {
        val v = view ?: return@MiniAppSheet
        if (v.feeds.isEmpty()) {
            EmptyNote(stringResource(R.string.miniapp_feeds_empty))
            return@MiniAppSheet
        }
        v.feeds.forEachIndexed { i, f ->
            val state = v.states[f.id]
            val enabled = state?.enabled == true
            val notification = f.on.notification != null
            val apps = shownApps(state, f)
            val c = MikaTheme.colors
            val (detail, detailColor) = when {
                notification && enabled && !v.authorized -> stringResource(R.string.miniapp_feed_no_access) to c.warn
                notification -> stringResource(R.string.miniapp_feed_pick_apps) to c.accent
                else -> null to c.ink3
            }
            ListRow(
                null, f.title, subtitle = describe(f, apps.map { v.labels[it] ?: it }), first = i == 0,
                detail = detail, detailColor = detailColor,
                onClick = if (notification && !busy) ({ picking = f }) else null,
                modifier = Modifier.testTag("miniapp-feed-${f.id}"),
            ) {
                when (feedControl(notification, enabled, v.authorized)) {
                    FeedControl.Switch -> MikaSwitch(
                        enabled,
                        { on ->
                            change {
                                if (on) MiniAppFeeds.enable(context, appId, f.id, state?.apps.orEmpty()).isSuccess
                                else true.also { MiniAppFeeds.disable(context, appId, f.id) }
                            }
                        },
                        Modifier.testTag("miniapp-feed-switch-${f.id}"),
                        enabled = !busy,
                    )
                    FeedControl.GrantAccess -> MikaButton(
                        stringResource(R.string.miniapp_feed_grant), { openListenerSettings(context) },
                        Modifier.testTag("miniapp-feed-grant-${f.id}"), kind = ButtonKind.Tonal, size = ButtonSize.Small,
                    )
                }
            }
        }
    }

    picking?.let { f ->
        val state = view?.states?.get(f.id)
        AppPickerSheet(
            chosen = shownApps(state, f),
            onDismiss = { picking = null },
            onDone = { apps ->
                picking = null
                change {
                    // 开着时重开一次（通知类只改登记）；关着时只记下来，下次开时用
                    if (state?.enabled == true) MiniAppFeeds.enable(context, appId, f.id, apps).isSuccess
                    else true.also {
                        mini.store.update(appId) { e -> e.copy(feeds = e.feeds + (f.id to (e.feeds[f.id] ?: FeedState()).copy(apps = apps))) }
                    }
                }
            },
        )
    }
}

/** 种类和什么时候：「定时 · 每天 09:00」「网页条件 · 每 60 分钟检查一次」「通知 · 来自 微信」。 */
@Composable
internal fun describe(f: FeedDecl, appLabels: List<String>): String {
    val kind: String
    val detail: String
    val schedule = f.on.schedule
    val web = f.on.webCheck
    when {
        schedule != null -> {
            kind = stringResource(R.string.miniapp_feed_kind_schedule)
            detail = when {
                schedule.dailyAt.isEmpty() -> stringResource(R.string.miniapp_feed_every, schedule.everyMinutes ?: 0)
                schedule.weekdays.isEmpty() -> stringResource(R.string.miniapp_feed_daily, schedule.dailyAt.joinToString(", "))
                else -> stringResource(R.string.miniapp_feed_weekly, days(schedule.weekdays), schedule.dailyAt.joinToString(", "))
            }
        }
        web != null -> {
            kind = stringResource(R.string.miniapp_feed_kind_web)
            detail = stringResource(R.string.miniapp_feed_web_every, web.everyMinutes)
        }
        else -> {
            kind = stringResource(R.string.miniapp_feed_kind_notification)
            detail = if (appLabels.isEmpty()) stringResource(R.string.miniapp_feed_apps_all)
            else stringResource(R.string.miniapp_feed_apps, appLabels.joinToString(", "))
        }
    }
    return "$kind · $detail"
}

/** 星期几（1..7 为周一到周日）按界面语言的简称。 */
private fun days(weekdays: List<Int>): String = weekdays.filter { it in 1..7 }.distinct().sorted()
    .joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, uiLocale()) }

/**
 * Mika 有没有通知使用权。直接问通知服务（和 ProactiveRuntime.authorized 同一个判断），
 * 不经 `MikaApp.proactive`：那会把主动能力的运行时建起来，只是看一眼面板不该有这个副作用。
 */
private fun listenerAccess(context: Context): Boolean = runCatching {
    context.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(context, NoticeListenerService::class.java))
}.getOrDefault(false)

/**
 * 去系统的通知使用权页。先启用监听组件：它默认是停用的，主动能力没开过时那一页里没有 Mika。启用只是一次组件状态的改动，
 * 不读盘，在点按钮的线程上做。
 */
private fun openListenerSettings(context: Context) {
    ListenerComponent.enable(context)
    runCatching {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** 选应用面板里的一项。 */
private class PickApp(val pkg: String, val label: String)

/**
 * 选记哪些应用的通知：手机上能打开的应用（加上已经选了的），按名字排，可搜索，点一下勾上或去掉；
 * 「所有应用」清掉选择（清单写了应用时回到清单写的）。点「完成」才生效。应用列表在后台读。
 */
@Composable
private fun AppPickerSheet(chosen: List<String>, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(chosen) }
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<PickApp>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { launcherApps(context, chosen) }.getOrDefault(emptyList()) }
    }
    MiniAppSheet(stringResource(R.string.miniapp_feed_apps_title), "miniapp-feed-apps", onDismiss) {
        val c = MikaTheme.colors
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            SearchField(query, { query = it }, stringResource(R.string.search), onClear = { query = "" })
        }
        ListRow(
            null, stringResource(R.string.miniapp_feed_apps_any), first = true,
            onClick = { picked = emptyList() }, modifier = Modifier.testTag("miniapp-feed-apps-any"),
        ) {
            if (picked.isEmpty()) Icon(MikaIcons.Check, null, Modifier.size(20.dp), tint = c.accent)
        }
        val q = query.trim()
        apps.orEmpty().filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }.forEach { a ->
            val on = a.pkg in picked
            ListRow(
                null, a.label, subtitle = a.pkg,
                onClick = { picked = if (on) picked - a.pkg else picked + a.pkg },
                modifier = Modifier.testTag("miniapp-feed-app-${a.pkg}"),
            ) {
                if (on) Icon(MikaIcons.Check, null, Modifier.size(20.dp), tint = c.accent)
            }
        }
        Box(Modifier.fillMaxWidth().padding(16.dp)) {
            MikaButton(stringResource(R.string.done), { onDone(picked) }, Modifier.fillMaxWidth().testTag("miniapp-feed-apps-done"))
        }
    }
}

/** 桌面上能打开的应用（不含 Mika 自己）加上 [chosen] 里的，按名字排。 */
private fun launcherApps(context: Context, chosen: List<String>): List<PickApp> {
    val pm = context.packageManager
    val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }
    return (launchable + chosen).distinct().filter { it != context.packageName }
        .map { PickApp(it, ConfirmationNotifier.appLabel(context, it)) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}
