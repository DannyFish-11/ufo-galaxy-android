package com.wangzan101.mika.settings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import com.wangzan101.mika.ui.components.AppIcon
import com.wangzan101.mika.ui.theme.MikaSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.SelfInputWindow
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.core.device.access.*
import com.wangzan101.mika.settings.AppAccessStore
import com.wangzan101.mika.ui.components.*
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 要显示给用户的失败:界面语言的一句话,后面可以带上原始说明方便排查。 */
private class Failure(val message: Int, val detail: String? = null)

internal enum class AppAccessListMode { Loading, EmptySearch, EmptyApps, Content }

/** 列表分两组:禁用了的排在最上面(有才出现),其余是全部 App;搜索按名字和包名找,两组都筛。 */
internal data class AppAccessSections(val blocked: List<Pair<String, String>>, val allowed: List<Pair<String, String>>) {
    val isEmpty: Boolean get() = blocked.isEmpty() && allowed.isEmpty()
}

internal fun appAccessSections(apps: List<Pair<String, String>>, blocked: Set<String>, query: String): AppAccessSections {
    val needle = query.trim()
    val visible = apps.filter { (pkg, label) ->
        needle.isEmpty() || pkg.contains(needle, ignoreCase = true) || label.contains(needle, ignoreCase = true)
    }
    val (off, on) = visible.partition { it.first in blocked }
    return AppAccessSections(off, on)
}

internal fun resolveAppAccessListMode(
    loaded: Boolean,
    hasApps: Boolean,
    hasVisible: Boolean,
    query: String,
    hasFailure: Boolean,
): AppAccessListMode? = when {
    !loaded -> AppAccessListMode.Loading
    hasVisible -> AppAccessListMode.Content
    query.isNotBlank() -> AppAccessListMode.EmptySearch
    !hasApps && !hasFailure -> AppAccessListMode.EmptyApps
    else -> null
}

internal fun formatFailureMessage(base: String, detail: String?): String =
    detail?.takeIf { it.isNotBlank() }?.let { "$base — $it" } ?: base

/**
 * 设置 › 应用访问:选择 Mika 能打开和操作的 App,默认全部允许。一页只做这一件事:
 * 搜索、禁用了的排最上面一组、其余全部 App,每个一个开关,点整行也切换。
 * 打开页面只读本机能启动的 App,不发给任何模型。
 * 只在特殊情况出现:被禁用的 App 你主动截屏时选过「允许仅分享屏幕」,那一行下面能撤销;设置文件读不出来时给重置。
 */
@Composable
fun AppAccessScreen(
    onBack: () -> Unit,
    store: AppAccessStore? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as MikaApp
    val accessStore = store ?: app.appAccess
    val state by accessStore.state.collectAsState()
    val c = MikaTheme.colors
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<Failure?>(null) }
    DisposableEffect(accessStore) { val protection = accessStore.protectUi(); onDispose { protection.close() } }

    fun save(action: () -> Unit) {
        if (SelfInputWindow.main.blocksConfirmation()) return
        runCatching(action)
            .onSuccess { failure = null }
            .onFailure { failure = Failure(R.string.appaccess_error_save, it.message) }
    }
    LaunchedEffect(Unit) {
        try {
            apps = withContext(Dispatchers.IO) { launchableApps(app.packageManager, app.packageName) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = Failure(R.string.appaccess_error_load, e.message)
        } finally {
            loaded = true
        }
    }

    PageScaffold(stringResource(R.string.appaccess_title), onBack, modifier = Modifier.imePadding()) {
        PageIntro(stringResource(R.string.appaccess_intro))
        failure?.let { f ->
            NoticeBanner(
                formatFailureMessage(stringResource(f.message), f.detail),
                Modifier.padding(bottom = 12.dp).testTag("appaccess-error"),
            )
        }
        if (!state.available) {
            StateCard(
                icon = MikaIcons.Exclaim,
                title = stringResource(R.string.appaccess_unavailable_title),
                subtitle = stringResource(R.string.appaccess_unavailable),
                tone = TileTone.Bad,
                modifier = Modifier.testTag("appaccess-unavailable"),
            )
            GroupCard {
                ListRow(
                    icon = MikaIcons.Refresh,
                    title = stringResource(R.string.appaccess_reset),
                    first = true,
                    titleColor = c.bad,
                    tone = TileTone.Bad,
                    onClick = { save { accessStore.reset() } },
                    modifier = Modifier.testTag("appaccess-reset"),
                )
            }
            return@PageScaffold
        }
        Box(Modifier.padding(bottom = 12.dp)) {
            SearchField(
                value = search,
                onValueChange = { search = it },
                placeholder = stringResource(R.string.appaccess_search),
                modifier = Modifier.testTag("appaccess-search"),
                onClear = { search = "" },
                clearTag = "appaccess-search-clear",
            )
        }
        val sections = remember(apps, state.blocked, search) { appAccessSections(apps, state.blocked, search) }
        when (resolveAppAccessListMode(loaded, apps.isNotEmpty(), !sections.isEmpty, search, failure != null)) {
            AppAccessListMode.Loading -> LoadingNote(stringResource(R.string.appaccess_loading), Modifier.testTag("appaccess-loading"))
            AppAccessListMode.EmptySearch -> {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp)
                        .testTag("appaccess-empty-search"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.appaccess_empty_search), style = MikaType.Body, color = c.ink3, textAlign = TextAlign.Center)
                    MikaButton(
                        text = stringResource(R.string.appaccess_clear_search),
                        onClick = { search = "" },
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("appaccess-empty-clear-search"),
                    )
                }
            }
            AppAccessListMode.EmptyApps -> EmptyNote(stringResource(R.string.appaccess_empty_apps), Modifier.testTag("appaccess-empty-apps"))
            AppAccessListMode.Content -> {
                listOf(
                    R.string.appaccess_blocked to sections.blocked,
                    R.string.appaccess_all_apps to sections.allowed,
                ).filter { it.second.isNotEmpty() }.forEach { (title, rows) ->
                    GroupLabel("${stringResource(title)} · ${rows.size}")
                    GroupCard {
                        rows.forEachIndexed { index, (pkg, label) ->
                            val blocked = pkg in state.blocked
                            AppAccessRow(pkg, label, first = index == 0, onClick = { save { accessStore.setBlocked(pkg, !blocked) } }) {
                                MikaSwitch(
                                    checked = !blocked,
                                    onCheckedChange = { allowed -> save { accessStore.setBlocked(pkg, !allowed) } },
                                    modifier = Modifier.testTag("appaccess-switch-$pkg"),
                                )
                            }
                            if (pkg in state.shareAllowed) {
                                RowActions {
                                    MikaButton(
                                        text = stringResource(R.string.appaccess_revoke_share, label),
                                        onClick = { save { accessStore.setShareAllowed(pkg, false) } },
                                        kind = ButtonKind.Tonal,
                                        size = ButtonSize.Small,
                                        maxLines = 2,
                                        modifier = Modifier.testTag("appaccess-revoke-share-$pkg"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            null -> Unit
        }
    }
}

/** 应用访问里的一个 App:左边是 App 自己的图标,右边是开关;点整行和点开关一样切换。 */
@Composable
private fun AppAccessRow(pkg: String, label: String, first: Boolean, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val c = MikaTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(onClick = onClick)
            .heightIn(min = MikaSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("appaccess-row-$pkg"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(label, style = MikaType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}
