package com.wangzan101.mika.settings.ui.models

import android.text.format.Formatter
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.about.DownloadPhase
import com.wangzan101.mika.download.DownloadProgress
import com.wangzan101.mika.ondevice.OnDeviceFiles
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme

/** 模型页上手机自己的模型那一行:点一下下载、取消或删除。装好之后什么时候用由断没断网决定,没有开关。 */
@Composable
internal fun OnDeviceSection(files: OnDeviceFiles) {
    if (!files.supported) return
    val context = LocalContext.current
    val installed by files.installed.collectAsState()
    val progress by files.progress.collectAsState(DownloadProgress(DownloadPhase.Idle, 0, -1))
    var asking by remember { mutableStateOf<Ask?>(null) }
    var noSpace by remember { mutableStateOf(false) }
    val size = Formatter.formatShortFileSize(context, OnDeviceFiles.TOTAL_BYTES)
    val downloading = !installed && progress.phase == DownloadPhase.Downloading

    fun start(confirmed: Boolean) {
        noSpace = false
        when (files.start(confirmed)) {
            OnDeviceFiles.Start.Started -> Unit
            OnDeviceFiles.Start.NoSpace -> noSpace = true
            OnDeviceFiles.Start.Metered -> asking = Ask.Metered
        }
    }

    GroupCard {
        ListRow(
            MikaIcons.Spark, stringResource(R.string.ondevice_title), first = true, modifier = Modifier.testTag("ondevice-model"),
            subtitle = when {
                installed -> stringResource(R.string.ondevice_ready)
                noSpace -> stringResource(R.string.ondevice_no_space, size)
                downloading -> stringResource(R.string.ondevice_about, size)
                progress.phase == DownloadPhase.Failed -> stringResource(R.string.ondevice_failed)
                else -> stringResource(R.string.ondevice_about, size)
            },
            onClick = {
                when {
                    installed -> asking = Ask.Delete
                    downloading -> files.cancel()
                    else -> start(false)
                }
            },
        ) {
            RowValue(when {
                installed -> stringResource(R.string.voice_pack_delete)
                downloading -> stringResource(R.string.voice_pack_cancel_percent, (progress.doneBytes * 100 / progress.totalBytes).toInt().coerceIn(0, 99))
                progress.phase == DownloadPhase.Failed -> stringResource(R.string.voice_pack_retry)
                else -> stringResource(R.string.voice_pack_download)
            })
        }
    }

    asking?.let { ask ->
        val delete = ask == Ask.Delete
        MikaDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(if (delete) R.string.ondevice_delete_title else R.string.voice_pack_metered_title)) },
            text = { Text(stringResource(if (delete) R.string.ondevice_delete_body else R.string.ondevice_metered_body, size)) },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = { asking = null; if (delete) files.delete() else start(true) },
                    modifier = Modifier.testTag("ondevice-confirm"),
                ) {
                    if (delete) Text(stringResource(R.string.voice_pack_delete), color = MikaTheme.colors.bad)
                    else Text(stringResource(R.string.voice_pack_metered_confirm))
                }
            },
        )
    }
}

private enum class Ask { Metered, Delete }
