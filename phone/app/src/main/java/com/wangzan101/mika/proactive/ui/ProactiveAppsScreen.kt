package com.wangzan101.mika.proactive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.proactive.LazyPage
import com.wangzan101.mika.proactive.card
import com.wangzan101.mika.ui.components.AppIcon
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * 读取通知 › 读哪些 App:上面搜索,下面「在读」「其他 App」两组,每行 App 图标、名字和圆圈勾选。
 * 分组按进这一页时的名单定:点一行只切换勾选,这一行原地不动(点错了马上点回来),下次进来才重新归组。
 * 「在读」组名右边是「全部取消」,只管眼前这一组(搜索时只管搜出来的);一次取消一整组会删掉从它们学到的东西,先问一句。
 * 「其他 App」不给全选:一下勾上所有 App,所有通知都会发给模型,没人真想这样。
 * [apps] 是可选的 App(包名 → 名字),读出来之前是 null,列表先不画,免得闪一屏包名。
 */
@Composable
internal fun ProactiveAppsScreen(
    apps: List<Pair<String, String>>?,
    allowed: Set<String>,
    /** 打开时自动选的、用户还没改过:「在读」下面说一句。 */
    auto: Boolean,
    /** 名单读不出来 / 改动没存下来:页面最上面说一句。 */
    unreadable: Boolean,
    unsaved: Boolean,
    onReading: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var search by rememberSaveable { mutableStateOf("") }
    // 分组按进来时的名单;之后勾上、取消都不挪位置
    val reading = rememberSaveable { ArrayList(allowed) }.toSet()
    var confirmOff by remember { mutableStateOf<List<String>?>(null) }
    val state = rememberLazyListState()

    val shown = apps.orEmpty().filter { (pkg, name) -> search.isBlank() || name.contains(search, true) || pkg.contains(search, true) }
        .sortedBy { it.second.lowercase() }
    val inReading = shown.filter { it.first in reading }
    val others = shown.filter { it.first !in reading }
    val readingTitle = stringResource(R.string.proactive_apps_reading, inReading.size)
    val othersTitle = stringResource(R.string.proactive_apps_others, others.size)
    val noneLabel = stringResource(R.string.proactive_apps_none)
    val searchHint = stringResource(R.string.proactive_apps_search)
    val unreadableNote = stringResource(R.string.proactive_apps_unreadable)
    val unsavedNote = stringResource(R.string.proactive_apps_unsaved)
    val autoNote = stringResource(R.string.proactive_apps_auto_note)

    LazyPage(stringResource(R.string.proactive_apps_title), onBack, state) {
        item(key = "search", contentType = 3) {
            SearchField(search, { search = it }, searchHint, Modifier.padding(bottom = 4.dp).testTag("proactive-search"))
        }
        if (unreadable) item(key = "unreadable") { FooterNote(unreadableNote) }
        if (unsaved) item(key = "unsaved") { FooterNote(unsavedNote) }
        if (apps == null) return@LazyPage
        section("reading", readingTitle, inReading,
            action = noneLabel.takeIf { inReading.any { it.first in allowed } },
            onAction = { confirmOff = inReading.map { it.first }.filter { it in allowed } },
            allowed = allowed, onReading = onReading,
        )
        if (auto && inReading.isNotEmpty() && search.isBlank()) item(key = "auto") { FooterNote(autoNote) }
        section("others", othersTitle, others, action = null, onAction = {}, allowed = allowed, onReading = onReading)
    }

    confirmOff?.let { pkgs ->
        MikaDialog(
            onDismissRequest = { confirmOff = null },
            title = { Text(pluralStringResource(R.plurals.proactive_apps_none_q, pkgs.size, pkgs.size)) },
            text = { Text(stringResource(R.string.proactive_apps_none_body)) },
            confirmButton = {
                TextButton({ pkgs.forEach { onReading(it, false) }; confirmOff = null }, Modifier.testTag("proactive-apps-none-confirm")) {
                    Text(stringResource(R.string.proactive_apps_none), color = MikaTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ confirmOff = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** 一组:组名(右边是这一组的操作)和一张卡里的各个 App;一个都没有就整组不显示。 */
private fun androidx.compose.foundation.lazy.LazyListScope.section(
    id: String, title: String, rows: List<Pair<String, String>>,
    action: String?, onAction: () -> Unit,
    allowed: Set<String>, onReading: (String, Boolean) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "label:$id", contentType = 2) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).padding(vertical = 8.dp), style = MikaType.Label, color = MikaTheme.colors.ink3)
            if (action != null) {
                Text(
                    action,
                    Modifier.clickable(role = Role.Button, onClick = onAction).padding(horizontal = 4.dp, vertical = 8.dp).testTag("proactive-apps-$id-action"),
                    style = MikaType.Label, color = MikaTheme.colors.ink,
                )
            }
        }
    }
    card(id) {
        rows.forEach { (pkg, name) ->
            row(pkg) { first -> AppPickRow(pkg, name, pkg in allowed, first) { onReading(pkg, it) } }
        }
    }
}

/** 一个 App:图标、名字、圆圈勾选;整行点一下切换。 */
@Composable
private fun AppPickRow(pkg: String, name: String, on: Boolean, first: Boolean, onChange: (Boolean) -> Unit) {
    val c = MikaTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(role = Role.Checkbox) { onChange(!on) }
            .semantics { selected = on }
            .heightIn(min = MikaSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("proactive-app-$pkg"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(14.dp))
        Text(name, Modifier.weight(1f).padding(vertical = 11.dp), style = MikaType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        CheckCircle(on)
    }
}

/** 多选的圆圈:选中是实心黑底白勾,没选是空心圈。 */
@Composable
private fun CheckCircle(on: Boolean) {
    val c = MikaTheme.colors
    if (on) {
        Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
            Icon(MikaIcons.Check, null, Modifier.size(15.dp), tint = c.surface)
        }
    } else {
        Box(Modifier.size(24.dp).border(1.8.dp, c.ink3.copy(alpha = 0.5f), CircleShape))
    }
}
