package com.wangzan101.mika.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.proactive.LazyPage
import com.wangzan101.mika.proactive.card
import com.wangzan101.mika.proactive.label
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.ui.components.AppIcon
import com.wangzan101.mika.ui.components.LoadingNote
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/** 列表里的一个 App;[pace] 为 null 是跟随全局。 */
internal data class AppPaceItem(
    val packageName: String,
    val label: String,
    val pace: OperatingPace?,
)

/**
 * 手机上装着的 App 分两组:进页面时已单独设置过的([pinned])在上,其余在下,都按名字排;
 * [query] 按名字或包名筛。没装的 App 即使在覆盖表里也不列(表里照旧留着,装上后就生效)。
 */
internal fun appPaceGroups(
    installed: List<Pair<String, String>>,
    overrides: Map<String, OperatingPace>,
    pinned: Set<String>,
    query: String,
): Pair<List<AppPaceItem>, List<AppPaceItem>> {
    val needle = query.trim()
    val items = installed
        .filter { (pkg, label) -> needle.isEmpty() || pkg.contains(needle, true) || label.contains(needle, true) }
        .map { (pkg, label) -> AppPaceItem(pkg, label.takeIf { it.isNotBlank() } ?: pkg, overrides[pkg]) }
        .sortedWith(compareBy<AppPaceItem>({ it.label.lowercase(Locale.ROOT) }, { it.label }, { it.packageName }))
    return items.partition { it.packageName in pinned }
}

/**
 * 串行合并落盘:在 IO 线程写回覆盖表,不阻塞主线程;连续快速改动时只保留最新一份,
 * 且页面立刻返回时不会把最后一次保存中途取消。
 */
internal class AppPaceSaver(
    private val persist: (Map<String, OperatingPace>) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val pending = AtomicReference<Map<String, OperatingPace>?>(null)
    private val mutex = Mutex()

    fun enqueue(scope: CoroutineScope, next: Map<String, OperatingPace>) {
        pending.set(next)
        scope.launch(ioDispatcher + NonCancellable) {
            mutex.withLock {
                while (true) {
                    val snapshot = pending.getAndSet(null) ?: break
                    runCatching { persist(snapshot) }
                }
            }
        }
    }
}

/**
 * 设置 › 手机操作 › 操作节奏:上面是所有 App 的全局三档,下面按应用设置:列出手机上装着的 App(图标、名字、档位),点一行选
 * 跟随全局 / 快 / 标准 / 像人。单独设置过的在上面一组;内置 careful App 装了的话第一次打开时已是「像人」
 * (见 [FeatureFlags.appPaceOverrides])。分组按进来时定,改了不当场挪位置。
 */
@Composable
fun AppPaceScreen(
    global: OperatingPace,
    onGlobal: (OperatingPace) -> Unit,
    flags: FeatureFlags,
    onBack: () -> Unit,
    loadApps: (suspend () -> List<Pair<String, String>>)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saver = remember(flags) { AppPaceSaver(persist = flags::setAppPaceOverrides) }
    var overrides by remember { mutableStateOf<Map<String, OperatingPace>?>(null) }
    var pinned by remember { mutableStateOf<Set<String>>(emptySet()) }
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var search by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<AppPaceItem?>(null) }
    val state = rememberLazyListState()

    // 打开页面就并行读一次(没初始化过会把内置 careful App 预置进去);本机应用清单只本地用,不发给任何模型
    LaunchedEffect(flags) {
        val (loadedOverrides, loadedApps) = coroutineScope {
            val overridesDeferred = async(Dispatchers.IO) {
                try {
                    flags.appPaceOverrides()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyMap()
                }
            }
            val appsDeferred = async(Dispatchers.IO) {
                try {
                    if (loadApps != null) loadApps() else launchableApps(context.packageManager, context.packageName)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            overridesDeferred.await() to appsDeferred.await()
        }
        apps = loadedApps
        pinned = loadedOverrides.keys
        overrides = loadedOverrides
    }

    val current = overrides
    val (custom, others) = remember(current, pinned, apps, search) {
        current?.let { appPaceGroups(apps, it, pinned, search) } ?: (emptyList<AppPaceItem>() to emptyList())
    }
    val globalName = paceName(global)
    val followName = stringResource(R.string.settings_pace_follow_global)

    LazyPage(stringResource(R.string.settings_pace), onBack, state) {
        // 上面是所有 App 的全局档,下面按应用单独设;没单独设的跟着全局
        label("global") { stringResource(R.string.settings_pace_all_apps) }
        card("global") {
            OperatingPace.entries.forEach { p ->
                row(p.name) { first ->
                    RadioRow(paceLabel(p), selected = p == global, onClick = { onGlobal(p) }, subtitle = paceDetail(p), first = first,
                        modifier = Modifier.testTag("pace-global-${p.name.lowercase(Locale.ROOT)}"))
                }
            }
        }
        label("per-app") { stringResource(R.string.settings_pace_per_app) }
        item(key = "search", contentType = 3) {
            Column {
            Text(stringResource(R.string.settings_pace_per_app_sub), Modifier.padding(start = 4.dp, bottom = 8.dp), style = MikaType.Caption, color = MikaTheme.colors.ink3)
            SearchField(
                search, { search = it }, stringResource(R.string.settings_pace_per_app_search),
                Modifier.testTag("app-pace-search"),
            )
            Spacer(Modifier.height(12.dp))
            }
        }
        if (current == null) {
            item(key = "loading") { LoadingNote(stringResource(R.string.appaccess_loading), Modifier.testTag("app-pace-loading")) }
            return@LazyPage
        }
        if (custom.isNotEmpty()) {
            label("custom") { "${stringResource(R.string.settings_pace_per_app_custom)} · ${custom.size}" }
            card("custom") { custom.forEach { item -> row(item.packageName) { first -> AppPaceRow(item, item.pace?.let { paceName(it) } ?: followName, first) { editing = item } } } }
        }
        if (others.isNotEmpty()) {
            label("others") { stringResource(R.string.settings_pace_per_app_others, globalName) }
            card("others") { others.forEach { item -> row(item.packageName) { first -> AppPaceRow(item, item.pace?.let { paceName(it) } ?: followName, first) { editing = item } } } }
        }
    }

    editing?.let { item ->
        val now = current.orEmpty()[item.packageName]
        AppPaceEditDialog(
            item = item,
            current = now,
            globalName = globalName,
            onSelect = { pace ->
                val base = overrides.orEmpty()
                val next = if (pace == null) base - item.packageName else base + (item.packageName to pace)
                if (next != base) {
                    overrides = next
                    saver.enqueue(scope, next)
                }
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

/** 一个 App:图标、名字,右边是它的档位;点整行改。 */
@Composable
private fun AppPaceRow(item: AppPaceItem, value: String, first: Boolean, onClick: () -> Unit) {
    val c = MikaTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = MikaSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("app-pace-row-${item.packageName}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(item.packageName)
        Spacer(Modifier.width(14.dp))
        Text(item.label, Modifier.weight(1f).padding(vertical = 11.dp), style = MikaType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        // 名字占满剩下的宽度,档位贴右边(RowValue 自己也带 weight,会和名字平分);和箭头的间距照 ListRow 行尾
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = MikaType.Value, color = c.ink3, maxLines = 1)
            RowChevron()
        }
    }
}

/** 改一个 App 的档位:顶上是它的图标和名字,四选一(跟随全局 / 快 / 标准 / 像人),点了就存。 */
@Composable
private fun AppPaceEditDialog(
    item: AppPaceItem,
    current: OperatingPace?,
    globalName: String,
    onSelect: (OperatingPace?) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MikaTheme.colors
    MikaDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(item.packageName)
                Spacer(Modifier.width(12.dp))
                Text(item.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth().clip(MikaShapes.Button).background(c.fill)) {
                    RadioRow(
                        title = stringResource(R.string.settings_pace_follow_global_now, globalName),
                        selected = current == null,
                        onClick = { onSelect(null) },
                        first = true,
                        modifier = Modifier.testTag("app-pace-option-global"),
                    )
                    OperatingPace.entries.forEach { pace ->
                        RadioRow(
                            title = paceName(pace),
                            selected = pace == current,
                            onClick = { onSelect(pace) },
                            first = false,
                            modifier = Modifier.testTag("app-pace-option-${pace.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("app-pace-edit-cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** 档位的短名字(「快」不带「(默认)」);手机操作页那一行右边和单个 App 的档位都用它。 */
@Composable
internal fun paceName(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast_short
        OperatingPace.STANDARD -> R.string.settings_pace_standard
        OperatingPace.HUMAN -> R.string.settings_pace_human
    },
)

/** 全局档位的名字和说明(「快」带「(默认)」)。 */
@Composable
private fun paceLabel(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast
        OperatingPace.STANDARD -> R.string.settings_pace_standard
        OperatingPace.HUMAN -> R.string.settings_pace_human
    },
)

@Composable
private fun paceDetail(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast_detail
        OperatingPace.STANDARD -> R.string.settings_pace_standard_detail
        OperatingPace.HUMAN -> R.string.settings_pace_human_detail
    },
)
