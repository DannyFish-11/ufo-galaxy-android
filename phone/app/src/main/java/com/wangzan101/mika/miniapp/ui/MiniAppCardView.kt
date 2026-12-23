package com.wangzan101.mika.miniapp.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.miniapp.MiniAppActivity
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.ui.components.DirectionalIcon
import com.wangzan101.mika.ui.components.cardSurface
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 对话里一轮下面画的一项：存好的小应用一张卡片，写进去的一批一行。 */
internal sealed interface MiniAppChatItem {
    val id: String
    val name: String

    data class Card(override val id: String, override val name: String) : MiniAppChatItem
    data class Wrote(override val id: String, override val name: String, val batch: Long) : MiniAppChatItem
}

/**
 * 一轮里记下的几件事([MiniAppMark])拼成要画的几项,按第一次出现的先后:同一个小应用存了几次只画一张卡片
 * (名字用最后一次存的),写进去的每一批一行,同一批不重复。
 */
internal fun miniAppChatItems(marks: List<MiniAppMark>): List<MiniAppChatItem> {
    val lastName = marks.filter { it.batch == null }.associate { it.id to it.name }
    val seen = HashSet<Pair<String, Long?>>()
    return marks.mapNotNull { m ->
        val batch = m.batch
        if (!seen.add(m.id to batch)) null
        else if (batch == null) MiniAppChatItem.Card(m.id, lastName.getValue(m.id))
        else MiniAppChatItem.Wrote(m.id, m.name, batch)
    }
}

/**
 * 回答下面的小应用卡片(设计稿 §8.4):`miniapp_save` 存好的画成一张卡片(图标、名字,点了打开);`miniapp_run` 写进去的
 * 画成「已记进<名字> · 撤销」一行,点名字打开,点撤销在后台撤掉那一批,撤掉后换成「已撤销」,不能再点。
 */
@Composable
fun MiniAppCards(marks: List<MiniAppMark>) {
    val context = LocalContext.current
    val items = remember(marks) { miniAppChatItems(marks) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            when (item) {
                is MiniAppChatItem.Card -> AppCard(item) { MiniAppActivity.open(context, item.id) }
                is MiniAppChatItem.Wrote -> WroteLine(item)
            }
        }
    }
}

@Composable
private fun AppCard(item: MiniAppChatItem.Card, onOpen: () -> Unit) {
    val c = MikaTheme.colors
    Row(
        Modifier.fillMaxWidth().cardSurface(c, MikaShapes.Card).clip(MikaShapes.Card)
            .clickable(onClickLabel = stringResource(R.string.miniapp_chat_open, item.name), role = Role.Button, onClick = onOpen)
            .testTag("chat-miniapp-${item.id}")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MiniAppIcon(item.id, item.name, version = 0, size = 36.dp)
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MikaType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.miniapp_flag_title), style = MikaType.Hint, color = c.ink3, maxLines = 1)
        }
        DirectionalIcon(MikaIcons.Chevron, null, Modifier.size(16.dp), tint = c.ink3)
    }
}

@Composable
private fun WroteLine(item: MiniAppChatItem.Wrote) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val text = stringResource(R.string.miniapp_chat_wrote, item.name)
    // 撤掉了(这次打开对话里点的)就不再给撤销;重开对话后再点,端口回「已经撤销过」时同样换成「已撤销」
    var undone by rememberSaveable(item.id, item.batch) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().testTag("chat-miniapp-wrote-${item.id}-${item.batch}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text, style = MikaType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).clip(MikaShapes.Micro)
                .clickable(onClickLabel = stringResource(R.string.miniapp_chat_open, item.name), role = Role.Button) {
                    MiniAppActivity.open(context, item.id)
                },
        )
        Text("·", style = MikaType.Hint, color = c.ink3)
        if (undone) {
            Text(stringResource(R.string.miniapp_ui_undone), style = MikaType.Hint, color = c.ink3, modifier = Modifier.testTag("chat-miniapp-undone"))
        } else {
            Text(
                stringResource(R.string.miniapp_chat_undo), style = MikaType.Hint, color = c.accent,
                modifier = Modifier.clip(MikaShapes.Micro).clickable(enabled = !busy, role = Role.Button) {
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            runCatching { MiniApps.get(context).port.undo(item.id, item.batch, "user") }.getOrNull()
                        }
                        busy = false
                        if (undoneBy(r)) undone = true
                        else Toast.makeText(context, R.string.miniapp_chat_undo_failed, Toast.LENGTH_SHORT).show()
                    }
                }.testTag("chat-miniapp-undo").padding(horizontal = 2.dp),
            )
        }
    }
}

/** 撤销的结果算不算「已撤销」:撤掉了,或者之前已经撤过(别处撤的、重开对话后再点的)。 */
internal fun undoneBy(r: ActionResult?): Boolean =
    r is ActionResult.Wrote || (r is ActionResult.Rejected && r.code == "already_undone")
