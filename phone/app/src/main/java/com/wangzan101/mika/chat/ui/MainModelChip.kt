package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.clickable
import com.wangzan101.mika.ui.components.MikaSheet
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** 这个对话单独选了模型(或选的已失效、回退了)时,输入框里「＋」旁边的小标签:点了重选,× 回到默认。用默认模型时不出现。 */
@Composable
fun MainModelChip(ui: MainModelUi, onClick: () -> Unit, onReset: () -> Unit, modifier: Modifier = Modifier) {
    if (!ui.available || (ui.override == null && !ui.fallback)) return
    val label = ui.label ?: return
    val c = MikaTheme.colors
    val tint = if (ui.fallback) c.warn else c.ink2
    Row(
        modifier.heightIn(min = 32.dp).clip(CircleShape).background(c.neutralSoft)
            .clickable(onClickLabel = stringResource(R.string.chat_model_switch), onClick = onClick)
            .padding(start = 9.dp).testTag("main-model-chip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(MikaIcons.Spark, null, Modifier.size(13.dp), tint = tint)
        Text(label, Modifier.widthIn(max = 120.dp), style = MikaType.Hint, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.size(28.dp).clip(CircleShape).clickable(onClickLabel = stringResource(R.string.chat_model_reset), onClick = onReset)
                .testTag("main-model-chip-reset"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MikaIcons.Close, stringResource(R.string.chat_model_reset), Modifier.size(12.dp), tint = c.ink3)
        }
    }
}

/** 本对话的主模型选择；失效选择留在对话文件里，但这里只列当前能解析的项。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainModelSheet(
    ui: MainModelUi,
    onPick: (ModelChoice?) -> Unit,
    onMore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MikaTheme.colors
    MikaSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("main-model-sheet")) {
            Text(stringResource(R.string.chat_model_sheet_title), Modifier.padding(horizontal = 16.dp), style = MikaType.BodyStrong, color = c.ink)
            Text(stringResource(R.string.chat_model_sheet_note), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MikaType.Caption, color = c.ink3)
            if (ui.fallback) {
                Text(stringResource(R.string.chat_model_unavailable), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MikaType.Caption, color = c.warn)
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                item(key = "follow") {
                    RadioRow(
                        title = stringResource(R.string.chat_model_chip_follow),
                        subtitle = ui.globalLabel?.let { stringResource(R.string.chat_model_follow_note, it) }
                            ?: stringResource(R.string.chat_model_follow_none),
                        selected = ui.override == null,
                        first = true,
                        onClick = { onPick(null); onDismiss() },
                    )
                }
                items(ui.options, key = { it.choice.toString() }) { option ->
                    RadioRow(
                        title = option.title,
                        subtitle = listOfNotNull(
                            option.subtitle,
                            if (option.group) stringResource(R.string.chat_model_group_members, option.memberCount) else null,
                        ).joinToString(" · ").ifEmpty { null },
                        selected = option.choice == ui.override,
                        onClick = { onPick(option.choice); onDismiss() },
                    )
                }
                item(key = "more") {
                    RadioRow(title = stringResource(R.string.chat_model_more), selected = false, onClick = { onMore(); onDismiss() })
                }
            }
        }
    }
}
