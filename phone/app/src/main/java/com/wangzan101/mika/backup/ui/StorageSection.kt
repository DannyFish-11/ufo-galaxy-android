package com.wangzan101.mika.backup.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.backup.StorageEntry
import com.wangzan101.mika.backup.StorageItem
import com.wangzan101.mika.backup.StorageUsage
import com.wangzan101.mika.browser.UserBrowser
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxUsageReader
import com.wangzan101.mika.cap.sandbox.WorkspaceConversation
import com.wangzan101.mika.cap.sandbox.WorkspaceProject
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.settings.ui.SandboxCopy
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.record.DetailedTraces
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 存储占用:按目录求和,进页面时在 IO 线程量一遍。已有清理动作的项(对话工作区、运行截图、网页数据)
 * 可以直接清,清完重新量;其余只显示大小。
 */
@Composable
fun StorageSection() {
    val context = LocalContext.current
    val app = context.applicationContext as MikaApp
    val scope = rememberCoroutineScope()
    val workspaces = remember {
        SandboxUsageReader(
            SandboxDirs(context),
            { app.conversations.list(includeArchived = true).map { WorkspaceConversation(it.id, it.title, it.projectId) } },
            { app.taskState.activeConversations.value },
            { app.projects.projects.value.map { WorkspaceProject(it.id, it.name) } },
            WorkspaceResolver.resolver(context),
        )
    }
    var entries by remember { mutableStateOf<List<StorageEntry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<StorageItem?>(null) }
    LaunchedEffect(reload) {
        entries = withContext(Dispatchers.IO) { StorageUsage.measure(StorageUsage.dirs(context), StorageUsage.roots(context)) }
    }

    fun clear(item: StorageItem) {
        scope.launch {
            entries = null
            runCatching {
                when (item) {
                    StorageItem.WORKSPACES -> workspaces.clearAll()
                    StorageItem.RUNS -> withContext(Dispatchers.IO) { (context.applicationContext as com.wangzan101.mika.MikaApp).runRecords.clearScreens() }
                    StorageItem.WEBVIEW -> UserBrowser.of(context).clearBrowsingData(history = false, siteData = true, cache = true)
                    else -> Unit
                }
            }
            reload++
        }
    }

    GroupLabel(stringResource(R.string.storage_label))
    val list = entries
    // 合计是全部占用;列出来的只是有内容、看得懂的几项(见 StorageUsage.shown)
    GroupCard(note = list?.let { stringResource(R.string.storage_total, SandboxCopy.size(it.sumOf { e -> e.bytes })) }) {
        if (list == null) {
            ListRow(null, stringResource(R.string.storage_measuring), first = true) { }
        } else {
            StorageUsage.shown(list, showTraces = DetailedTraces.supportedBuild).forEachIndexed { i, e ->
                val action = clearAction(e.item)
                ListRow(null, stringResource(titleOf(e.item)), first = i == 0) {
                    // 大小写在右边,和别的设置页一样;能清的在大小后面跟一个按钮
                    RowValue(SandboxCopy.size(e.bytes))
                    if (action != null) {
                        TextButton({ confirm = e.item }) { Text(stringResource(action), style = MikaType.Caption, color = MikaTheme.colors.ink) }
                    }
                }
            }
        }
    }

    confirm?.let { item ->
        val (title, body) = confirmCopy(item)
        MikaDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton({ confirm = null; clear(item) }) { Text(stringResource(R.string.sandbox_usage_clear), color = MikaTheme.colors.bad) }
            },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun titleOf(item: StorageItem): Int = when (item) {
    StorageItem.CONVERSATIONS -> R.string.storage_conversations
    StorageItem.RUNS -> R.string.storage_runs
    StorageItem.WORKSPACES -> R.string.storage_workspaces
    StorageItem.SANDBOX -> R.string.storage_sandbox
    StorageItem.VOICE_PACKS -> R.string.storage_voice_packs
    StorageItem.MINI_APPS -> R.string.storage_mini_apps
    StorageItem.WEBVIEW -> R.string.storage_webview
    StorageItem.TRACES -> R.string.storage_traces
    StorageItem.CACHE, StorageItem.OTHER -> R.string.storage_other
}

/** 有现成清理动作的项给按钮文字;没有的返回 null,只显示大小。 */
private fun clearAction(item: StorageItem): Int? = when (item) {
    StorageItem.WORKSPACES, StorageItem.WEBVIEW -> R.string.sandbox_usage_clear
    StorageItem.RUNS -> R.string.storage_clear_screens
    else -> null
}

private fun confirmCopy(item: StorageItem): Pair<Int, Int> = when (item) {
    StorageItem.WORKSPACES -> R.string.sandbox_usage_clear_all_title to R.string.sandbox_usage_clear_all_body
    StorageItem.RUNS -> R.string.storage_clear_screens_title to R.string.storage_clear_screens_body
    else -> R.string.storage_clear_web_title to R.string.storage_clear_web_body
}
