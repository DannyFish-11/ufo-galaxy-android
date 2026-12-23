package com.wangzan101.mika.miniapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.miniapp.MiniAppActivity
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 列表页顶上的一个动作。这里只放「新建」;「导入」「目录」由 [MiniAppsPage] 加进 [MiniAppsScreen] 的 extraActions。
 */
class MiniAppsAction(val label: String, val icon: ImageVector, val tag: String, val onClick: () -> Unit)

/** 列表页一行几个图标。 */
private const val COLUMNS = 4

/**
 * 全部小应用(设计稿 §8.4):顶上是动作(「新建」= 开一个新对话、输入框预填「帮我做一个小应用：」,再加 [extraActions]),
 * 下面是图标网格,最近用过的在前,点一个打开它的界面。登记在后台读:进来时、回到前台时、小应用的数据变了时重读。
 */
@Composable
fun MiniAppsScreen(onBack: () -> Unit, onNew: () -> Unit, extraActions: List<MiniAppsAction> = emptyList()) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val changes by mini.changes.collectAsState()
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // null:还没读到
    val apps by produceState<List<MiniAppEntry>?>(null, changes, resumes) {
        value = withContext(Dispatchers.IO) { runCatching { recent(mini.store.list()) }.getOrDefault(emptyList()) }
    }
    val actions = listOf(MiniAppsAction(stringResource(R.string.miniapp_new), MikaIcons.Plus, "miniapps-new", onNew)) + extraActions

    PageScaffold(stringResource(R.string.miniapp_flag_title), onBack, modifier = Modifier.testTag("miniapps-page")) {
        // 先摆你的小应用,新建、导入、目录放在下面
        val list = apps
        if (list != null && list.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.chunked(COLUMNS).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { e -> AppTile(e, Modifier.weight(1f)) { MiniAppActivity.open(context, e.id) } }
                        repeat(COLUMNS - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
        GroupCard {
            actions.forEachIndexed { i, a -> ListRow(a.icon, a.label, first = i == 0, onClick = a.onClick, modifier = Modifier.testTag(a.tag)) }
        }
        if (list != null && list.isEmpty()) FooterNote(stringResource(R.string.miniapp_list_empty))
    }
}

/** 网格里的一个:图标在上、名字在下(最多两行)。 */
@Composable
private fun AppTile(e: MiniAppEntry, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(MikaShapes.Chip).clickable(role = Role.Button, onClickLabel = e.name, onClick = onClick)
            .testTag("miniapps-app-${e.id}").padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MiniAppIcon(e.id, e.name, e.version, MiniAppIconSize)
        Text(e.name, style = MikaType.Hint, color = MikaTheme.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp))
    }
}

/** 最近用过的在前(没用过的按建立时间),列表页的顺序。 */
internal fun recent(apps: List<MiniAppEntry>): List<MiniAppEntry> =
    apps.sortedWith(compareByDescending<MiniAppEntry> { it.usedMs }.thenByDescending { it.createdMs })
