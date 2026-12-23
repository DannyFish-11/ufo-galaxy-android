package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.clickable
import com.wangzan101.mika.ui.components.MikaSheet
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.frontdesk.DeskTaskView
import dev.chrisbanes.haze.HazeState
import com.wangzan101.mika.ui.components.GlassSurface
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** 聊天页右上角 ⋯:Skydive 实时操控、通话记录、这个对话里的事、自动朗读、通话设置、导出对话(对话里有消息时才有)。新对话在顶栏的笔和侧栏里,这里不重复。 */
@Composable
internal fun ChatMoreMenu(
    haze: HazeState?,
    onRecords: () -> Unit,
    onTasks: () -> Unit,
    onCallSettings: () -> Unit,
    onExport: (() -> Unit)? = null,
    /** 「Skydive 实时操控」:放在最上面;为 null 时不显示。 */
    onSkydive: (() -> Unit)? = null,
    /** 放在顶栏共用的玻璃块里:只画图标,不自带底。 */
    bare: Boolean = false,
    onAutoRead: (() -> Unit)? = null,
) {
    val c = MikaTheme.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.more)
    Box {
        if (bare) {
            TopBarIcon(MikaIcons.More, label, "chat-more") { open = true }
        } else GlassSurface(modifier = Modifier.size(MikaSize.IconButton), haze = haze, shape = CircleShape) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).clickable(onClickLabel = label) { open = true }.testTag("chat-more"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MikaIcons.More, label, Modifier.size(MikaSize.Icon), tint = c.ink)
            }
        }
        // 圆角跟着顶栏那几块按钮走(TopBarShape,14dp),不再用卡片那档 16dp
        DropdownMenu(open, { open = false }, shape = TopBarShape) {
            onSkydive?.let { go -> MenuRow(R.string.skydive_title, MikaIcons.TouchControl, "chat-menu-skydive") { open = false; go() } }
            MenuRow(R.string.voicecall_records, MikaIcons.Clock, "chat-menu-records") { open = false; onRecords() }
            MenuRow(R.string.chat_menu_tasks, MikaIcons.ListChecks, "chat-menu-tasks") { open = false; onTasks() }
            onAutoRead?.let { select ->
                MenuRow(R.string.chat_auto_read, MikaIcons.Sound, "chat-menu-auto-read") { open = false; select() }
            }
            MenuRow(R.string.voicecall_settings, MikaIcons.Wave, "chat-menu-call-settings") { open = false; onCallSettings() }
            onExport?.let { export -> MenuRow(R.string.export_conversation, MikaIcons.Share, "chat-menu-export") { open = false; export() } }
        }
    }
}

/** 顶栏三块玻璃的形状:圆角收一点,不做成胶囊。 */
internal val TopBarShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)

/** 顶栏玻璃块里的一个图标:没有自己的底,按下只有水波。 */
@Composable
internal fun TopBarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    badge: Boolean = false,
    onClick: () -> Unit,
) {
    val c = MikaTheme.colors
    Box(
        Modifier.size(width = 44.dp, height = MikaSize.IconButton + 4.dp).clip(TopBarShape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(MikaSize.Icon), tint = c.ink)
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

@Composable
private fun MenuRow(text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

/** 前台在这个对话里派过的一件事:[goal] 是交给后台的原话,[view] 是它此刻还在前台名单上时的样子。 */
internal data class DeskTaskItem(val taskId: String, val goal: String, val view: DeskTaskView?)

/**
 * 这个对话里前台派过的每件事,新派的在上。派单记在每一轮的 [Exchange.deskTasks] 里
 * (汇报那一轮的第一件是被汇报的那件,不算新派);还在前台名单上的补上它此刻的样子。
 */
internal fun deskTaskItems(exchanges: List<Exchange>, active: List<DeskTaskView>): List<DeskTaskItem> {
    val goals = LinkedHashMap<String, String>()
    exchanges.forEach { ex -> ex.deskCards.forEach { goals.putIfAbsent(it, ex.goal) } }
    active.forEach { goals.putIfAbsent(it.taskId, it.goal.orEmpty()) }
    val views = active.associateBy { it.taskId }
    return goals.map { (id, goal) ->
        val view = views[id]
        DeskTaskItem(id, view?.goal?.takeIf(String::isNotBlank) ?: goal, view)
    }.asReversed()
}

/** 「这个对话里的事」:每件一行(名字、原话、还在办的标阶段);点一行进它的运行记录。[titles] 是各件会话起好的标题。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeskTasksSheet(items: List<DeskTaskItem>, titles: Map<String, String>, onPick: (DeskTaskItem) -> Unit, onDismiss: () -> Unit) {
    val c = MikaTheme.colors
    MikaSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("desk-tasks-sheet")) {
            Text(stringResource(R.string.chat_menu_tasks), Modifier.padding(horizontal = 16.dp), style = MikaType.BodyStrong, color = c.ink)
            if (items.isEmpty()) {
                Text(
                    stringResource(R.string.desk_tasks_empty),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MikaType.Caption, color = c.ink3,
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                itemsIndexed(items, key = { _, it -> it.taskId }) { i, item ->
                    val title = item.view?.title?.takeIf(String::isNotBlank) ?: titles[item.taskId] ?: item.goal
                    val phase = item.view?.let { deskPhaseStyle(it) }
                    ListRow(
                        MikaIcons.ListChecks, title,
                        subtitle = item.goal.takeIf { it.isNotBlank() && it != title },
                        first = i == 0,
                        detail = phase?.label,
                        detailColor = phase?.fg ?: c.ink3,
                        onClick = { onPick(item) },
                        modifier = Modifier.testTag("desk-task-item"),
                    )
                }
            }
        }
    }
}
