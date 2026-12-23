package com.wangzan101.mika.files.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.shell.HelperHub
import com.wangzan101.mika.cap.sandbox.GrantedFolderFiles
import com.wangzan101.mika.core.cap.sandbox.FolderFiles
import com.wangzan101.mika.settings.DeviceDirectoryStore
import com.wangzan101.mika.settings.DeviceDirectoryStore.WriteAccess
import com.wangzan101.mika.ui.components.*
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** OpenDocumentTree drops result flags. Only persist what both the user and the provider allowed. */
internal class FolderGrantPicker(write: Boolean) : ActivityResultContract<Unit, Pair<Uri, Int>?>() {
    private val modes = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    override fun createIntent(context: Context, input: Unit) = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .addFlags(modes or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
    override fun parseResult(resultCode: Int, intent: Intent?): Pair<Uri, Int>? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        return intent.data?.let { it to (intent.flags and modes) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDirectoriesScreen(store: DeviceDirectoryStore, hub: HelperHub, onBack: () -> Unit) {
    val context = LocalContext.current
    val folders = remember(context, store) { GrantedFolderFiles(context.applicationContext, store) }
    val scope = rememberCoroutineScope()
    val lock = remember { Mutex() }
    val shell by hub.shell.collectAsState()
    var loaded by remember { mutableStateOf<List<GrantedFolderFiles.Grant>?>(null) }
    val grants = loaded.orEmpty()
    var download by remember { mutableStateOf(store.download().enabled) }
    var descriptions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Int?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<GrantedFolderFiles.Grant?>(null) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }

    fun refresh(reloadGrants: Boolean = true, action: (() -> Unit)? = null) {
        scope.launch {
            lock.withLock {
                busy = true
                try {
                    if (action != null) {
                        error = null
                        withContext(Dispatchers.IO) { action() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalStateException) {
                    error = R.string.device_dirs_write_failed
                } catch (_: Exception) {
                    error = R.string.folder_grant_error
                }
                // Refresh even if a save failed: the provider or the effective write policy may have changed.
                try {
                    if (reloadGrants) loaded = withContext(Dispatchers.IO) { folders.grants() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    loaded = null
                    error = R.string.folder_grant_error
                } finally {
                    if (error != null) selected = null
                    busy = false
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(remember { FolderGrantPicker(write = true) }) { result ->
        val oldPath = replacing
        replacing = null
        if (result != null) refresh { folders.authorize(result.first, result.second, replacing = oldPath) }
    }
    fun pick(path: String? = null) {
        replacing = path
        try { picker.launch(Unit) } catch (_: ActivityNotFoundException) { error = R.string.folder_grant_error }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    LaunchedEffect(grants) {
        store.changes().collect {
            download = store.download().enabled
            descriptions = (grants.map { it.path } + FolderFiles.DOWNLOAD).associateWith(store::description)
        }
    }
    val c = MikaTheme.colors
    PageScaffold(stringResource(R.string.device_dirs_title), onBack) {
        error?.let { NoticeBanner(stringResource(it), Modifier.padding(bottom = 8.dp)) }
        GroupLabel(stringResource(R.string.device_dirs_group))
        GroupCard(note = stringResource(R.string.device_dirs_footer)) {
            if (busy && loaded == null) LoadingNote()
            grants.forEachIndexed { index, grant ->
                val status = when {
                    !grant.available -> R.string.device_dirs_unreadable
                    grant.writable -> R.string.folder_grant_writable
                    else -> R.string.device_dirs_available
                }
                ListRow(
                    MikaIcons.Folder, grant.name, folderLabel(grant.displayLocation, grant.name),
                    first = index == 0, titleMaxLines = 2,
                    detail = descriptions[grant.path]?.preview(),
                    onClick = if (busy) null else ({ selected = grant.path }),
                ) {
                    RowValue(stringResource(status), if (grant.available) ValueTone.Plain else ValueTone.Bad)
                    RowChevron()
                }
            }
            ListRow(
                MikaIcons.Plus, stringResource(R.string.device_dirs_add), first = grants.isEmpty(),
                tone = TileTone.Accent, titleColor = if (busy) c.ink3 else c.ink,
                onClick = if (busy) null else ({ pick() }),
            )
        }
        GroupLabel(stringResource(R.string.selfcheck_check_helper))
        GroupCard(note = stringResource(R.string.device_dirs_download_note)) {
            val change: (Boolean) -> Unit = { enabled ->
                refresh(reloadGrants = false) {
                    store.setDownload(enabled)
                    hub.syncDownload()
                }
            }
            val label = stringResource(R.string.device_dirs_download)
            ListRow(
                MikaIcons.Download, label, first = true,
                detail = if (download && shell == null) stringResource(R.string.device_dirs_disconnected) else null,
                detailColor = c.warn, onClick = if (busy) null else ({ change(!download) }),
            ) {
                MikaSwitch(download, change, Modifier.semantics { contentDescription = label }, enabled = !busy)
            }
            if (download) {
                ListRow(
                    MikaIcons.Edit, stringResource(R.string.device_dirs_description),
                    descriptions[FolderFiles.DOWNLOAD]?.preview(),
                    onClick = if (busy) null else ({ editing = FolderFiles.DOWNLOAD }),
                ) { RowChevron() }
            }
        }
    }
    grants.find { it.path == selected }?.let { grant ->
        MikaSheet(onDismissRequest = { selected = null }) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                Text(grant.name, Modifier.padding(horizontal = 16.dp), style = MikaType.BodyStrong, color = c.ink,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(folderLabel(grant.displayLocation, grant.name), Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
                    style = MikaType.Caption, color = c.ink3)
                if (grant.available) {
                    val label = stringResource(R.string.device_dirs_allow_write)
                    val supported = grant.access != WriteAccess.ProviderReadOnly
                    val change: (Boolean) -> Unit = { enabled -> refresh { folders.setWriteEnabled(grant.path, enabled) } }
                    ListRow(
                        MikaIcons.Shield, label, first = true,
                        subtitle = if (supported) null else stringResource(R.string.device_dirs_provider_read_only),
                        onClick = if (supported && !busy) ({ change(!grant.writable) }) else null,
                    ) {
                        MikaSwitch(grant.writable, change, Modifier.semantics { contentDescription = label }, enabled = supported && !busy)
                    }
                }
                ListRow(MikaIcons.Edit, stringResource(R.string.device_dirs_description), first = !grant.available, onClick = {
                    selected = null
                    editing = grant.path
                })
                ListRow(MikaIcons.Folder, stringResource(R.string.device_dirs_repick), onClick = {
                    selected = null
                    pick(grant.path)
                })
                ListRow(MikaIcons.Trash, stringResource(R.string.device_dirs_remove), titleColor = c.bad, onClick = {
                    selected = null
                    removing = grant
                })
            }
        }
    }
    removing?.let { grant ->
        MikaDialog(
            onDismissRequest = { removing = null },
            title = { Text(grant.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Text(folderLabel(grant.displayLocation), Modifier.padding(bottom = 12.dp), style = MikaType.Caption, color = c.ink3)
                    Text(stringResource(R.string.device_dirs_remove_hint))
                }
            },
            confirmButton = {
                TextButton({
                    removing = null
                    refresh { folders.revoke(grant.uri) }
                }) { Text(stringResource(R.string.device_dirs_remove), color = c.bad) }
            },
            dismissButton = { TextButton({ removing = null }) { Text(stringResource(R.string.device_dirs_cancel)) } },
        )
    }
    val path = editing ?: return
    val grant = grants.find { it.path == path }
    if (grant == null && !(path == FolderFiles.DOWNLOAD && download)) {
        if (loaded != null) LaunchedEffect(path) { editing = null }
        return
    }
    var description by rememberSaveable(path) { mutableStateOf(store.description(path)) }
    MikaDialog(
        onDismissRequest = { editing = null },
        title = { Text(grant?.name ?: "Download", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            KeyboardDismissArea {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    grant?.let {
                        Text(folderLabel(it.displayLocation, it.name), Modifier.padding(bottom = 12.dp), style = MikaType.Caption, color = c.ink3)
                    }
                    MikaTextField(
                        description, { description = it.take(500) }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.device_dirs_description)) },
                        supportingText = { Text("${description.length} / 500") },
                        minLines = 2, maxLines = 5,
                    )
                }
            }
        },
        confirmButton = {
            TextButton({
                editing = null
                refresh(reloadGrants = false) { store.updateDescription(path, description) }
            }, enabled = !busy) { Text(stringResource(R.string.device_dirs_save)) }
        },
        dismissButton = { TextButton({ editing = null }) { Text(stringResource(R.string.device_dirs_cancel)) } },
    )
}

private fun String.preview(): String = lineSequence().joinToString(" ").let {
    if (it.length > 48) it.take(48) + "…" else it
}

@Composable
internal fun folderLabel(location: String, name: String? = null): String {
    if (" / " in location) {
        val volume = location.substringBefore(" / ")
        val storage = if (volume == "primary") stringResource(R.string.device_dirs_internal) else volume
        val path = location.substringAfter(" / ")
        val parent = when (name) {
            null -> path
            path -> ""
            else -> path.removeSuffix("/$name")
        }
        return if (parent.isBlank()) storage else "$storage / $parent"
    }
    if (" · " !in location) return location
    // An opaque document ID has no path. Show the provider's name and keep its short disambiguator.
    val authority = location.substringBefore(" · ")
    val pm = LocalContext.current.packageManager
    val provider by produceState(authority, authority) {
        value = withContext(Dispatchers.IO) {
            runCatching { pm.resolveContentProvider(authority, 0)?.loadLabel(pm)?.toString() }.getOrNull() ?: authority
        }
    }
    return "$provider · ${location.substringAfter(" · ")}"
}
