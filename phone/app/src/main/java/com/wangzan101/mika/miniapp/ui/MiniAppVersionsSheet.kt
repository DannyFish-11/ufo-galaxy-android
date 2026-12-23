package com.wangzan101.mika.miniapp.ui

import com.wangzan101.mika.diag.MikaLog
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.RollbackResult
import com.wangzan101.mika.core.miniapp.VersionInfo
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** 面板里要的：全部版本（新的在前）和当前是第几版。 */
private class VersionsView(val versions: List<VersionInfo>, val current: Int)

/** 「用这一版」要先问一句：恢复 [atMs] 时的快照，之后记的 [newerRows] 条会丢。 */
private class SnapshotAsk(val version: Int, val atMs: Long, val newerRows: Int)

/**
 * 「版本」面板（设计稿 §11.4）：每一版一行，时间和变更说明；当前那一版标「当前」，别的给「用这一版」。
 * 那一版的表结构是现在的子集就直接回；不是子集要恢复快照，先弹确认写明会丢多少条，用户同意了才用快照。
 * 回退和保存排队，回到别的版本后数据来源按那一版重排（[MiniApps.rollback]）。都在后台办，办的时候按钮点不了。
 */
@Composable
fun MiniAppVersionsSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    val view by produceState<VersionsView?>(null, reload) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val entry = mini.store.entry(appId) ?: return@runCatching null
                VersionsView(mini.store.versions(appId).sortedByDescending { it.version }, entry.version)
            }.getOrNull()
        }
    }
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<SnapshotAsk?>(null) }

    fun use(version: Int, useSnapshot: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            // 数据来源的重排在 MiniApps.rollback 里、失败单独记日志：回退成了就报成了
            val result = withContext(Dispatchers.IO) {
                runCatching { mini.rollback(appId, version, useSnapshot) }
                    .onFailure { if (it is CancellationException) throw it; MikaLog.w(TAG, "rollback $appId to $version", it) }.getOrNull()
            }
            busy = false
            when (result) {
                RollbackResult.Done -> Toast.makeText(context, context.getString(R.string.miniapp_version_done, version), Toast.LENGTH_SHORT).show()
                is RollbackResult.NeedsSnapshot -> ask = SnapshotAsk(version, result.atMs, result.newerRows)
                RollbackResult.NoSnapshot -> Toast.makeText(context, R.string.miniapp_version_no_snapshot, Toast.LENGTH_LONG).show()
                null -> Toast.makeText(context, R.string.miniapp_version_failed, Toast.LENGTH_SHORT).show()
            }
            reload++
        }
    }

    MiniAppSheet(stringResource(R.string.miniapp_menu_versions), "miniapp-versions", onDismiss) {
        val v = view ?: return@MiniAppSheet
        v.versions.forEachIndexed { i, info ->
            ListRow(
                null, stringResource(R.string.miniapp_version_n, info.version),
                subtitle = listOf(shortTime(info.atMs), info.note.trim()).filter { it.isNotEmpty() }.joinToString("\n"),
                first = i == 0, modifier = Modifier.testTag("miniapp-version-${info.version}"),
            ) {
                if (info.version == v.current) RowValue(stringResource(R.string.miniapp_version_current))
                else MikaButton(
                    stringResource(R.string.miniapp_version_use), { use(info.version, useSnapshot = false) },
                    Modifier.testTag("miniapp-version-use-${info.version}"), kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy,
                )
            }
        }
    }

    ask?.let { a ->
        MikaDialog(
            onDismissRequest = { ask = null },
            modifier = Modifier.testTag("miniapp-version-restore"),
            title = { Text(stringResource(R.string.miniapp_version_restore_title)) },
            text = { Text(stringResource(R.string.miniapp_version_restore_body, shortTime(a.atMs), a.newerRows)) },
            confirmButton = {
                TextButton({ ask = null; use(a.version, useSnapshot = true) }, Modifier.testTag("miniapp-version-restore-yes")) {
                    Text(stringResource(R.string.miniapp_version_restore_confirm), color = MikaTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ ask = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private const val TAG = "MiniAppVersions"

/** 时间按界面语言的短格式（日期和钟点）。 */
internal fun shortTime(ms: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(uiLocale())
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))
