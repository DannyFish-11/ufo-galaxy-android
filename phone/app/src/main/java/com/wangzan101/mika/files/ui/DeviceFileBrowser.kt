package com.wangzan101.mika.files.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.chat.ui.AttachTray
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.core.workspace.DeviceFileEntry
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.cap.devicefiles.DeviceFilesPort
import com.wangzan101.mika.core.cap.sandbox.FolderFiles
import com.wangzan101.mika.settings.DeviceDirectoryStore
import com.wangzan101.mika.task.AndroidDeviceFiles
import com.wangzan101.mika.task.DeviceImportRecord
import com.wangzan101.mika.task.DeviceImportStore
import com.wangzan101.mika.ui.components.ActivitySizedDialog
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.DirectionalIcon
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.ErrorNote
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.LoadingNote
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.NoticeBanner
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.PlainListTheme
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.text.DateFormat
import java.util.Date

internal data class DeviceBreadcrumb(val name: String, val path: String)

private data class BrowserLocation(val crumbs: List<DeviceBreadcrumb> = emptyList(), val search: String? = null) {
    val path get() = crumbs.lastOrNull()?.path
    val atRoot get() = crumbs.isEmpty() && search == null
}

private data class FolderSearch(val location: BrowserLocation, val openedPath: String)

private fun String.rootPath(): String = "/folders/" + substringAfter("/folders/").substringBefore('/')

internal fun crumbsIntoDirectory(
    currentCrumbs: List<DeviceBreadcrumb>,
    currentPath: String?,
    entry: DeviceFileEntry,
): List<DeviceBreadcrumb> {
    if (currentPath == null) return currentCrumbs + DeviceBreadcrumb(entry.name, entry.path)
    val trimmedRoot = currentPath.trimEnd('/')
    if (!entry.path.startsWith("$trimmedRoot/")) return currentCrumbs + DeviceBreadcrumb(entry.name, entry.path)
    val segments = entry.path.removePrefix(trimmedRoot).trimStart('/').split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return currentCrumbs
    var acc = trimmedRoot
    return currentCrumbs + segments.map { seg ->
        acc = "$acc/$seg"
        DeviceBreadcrumb(seg, acc)
    }
}

internal fun relativeSubdir(entryPath: String, rootPath: String?): String? {
    if (rootPath == null) return null
    val trimmedRoot = rootPath.trimEnd('/')
    val parent = entryPath.substringBeforeLast('/', "")
    if (parent != trimmedRoot && !parent.startsWith("$trimmedRoot/")) return null
    return parent.removePrefix(trimmedRoot).trimStart('/').takeIf { it.isNotEmpty() }
}

@Composable
internal fun DeviceFileBrowser(vm: ChatViewModel, conversationId: String, attachmentCount: Int, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val directories = remember(context) { DeviceDirectoryStore.get(context) }
    val importStore = remember(context) { DeviceImportStore.get(context) }
    val hub = remember(context) { PhoneServices.of(context).hub }
    val shell by hub.shell.collectAsState()
    val download by remember(directories) {
        directories.changes().map { directories.download().enabled }
    }.collectAsState(initial = directories.download().enabled)
    val files = remember(context) {
        AndroidDeviceFiles(
            hub,
            SandboxDirs(context),
            AndroidSandbox(context, SandboxState.get(context)),
            directories,
            importStore,
            resolveWorkspace = WorkspaceResolver.resolver(context),
            folders = com.wangzan101.mika.cap.sandbox.GrantedFolderFiles(context),
        )
    }
    val records by remember(importStore) {
        importStore.recordsFlow().catch { emit(emptyList()) }
    }.collectAsState(initial = emptyList())
    val workspaceId = remember(context, conversationId) { WorkspaceResolver.resolveFor(context, conversationId).wire }
    DeviceFileBrowserDialog(
        files = files,
        downloadAvailable = shell != null && download,
        selectionLimit = (AttachTray.LIMIT - attachmentCount).coerceAtLeast(0),
        manageFolders = { back -> DeviceDirectoriesScreen(directories, hub, back) },
        records = records.filter { it.workspaceId == workspaceId }.asReversed(),
        onAddSelected = { selectedPaths ->
            vm.importDeviceAttachments(conversationId, selectedPaths, files::importFile)
            onClose()
        },
        onClose = onClose,
    )
}

@Composable
internal fun DeviceFileBrowserDialog(
    files: DeviceFilesPort,
    downloadAvailable: Boolean = false,
    selectionLimit: Int = AttachTray.LIMIT,
    manageFolders: (@Composable (() -> Unit) -> Unit)? = null,
    records: List<DeviceImportRecord> = emptyList(),
    onAddSelected: (List<String>) -> Unit,
    onClose: () -> Unit,
) {
    ActivitySizedDialog(onDismiss = {}, dismissOnClickOutside = false, dismissOnBackPress = false) { safeArea ->
        KeyboardDismissArea {
            DeviceFileBrowserScreen(
                files = files,
                downloadAvailable = downloadAvailable,
                selectionLimit = selectionLimit,
                manageFolders = manageFolders,
                records = records,
                safeAreaModifier = safeArea,
                onAddSelected = onAddSelected,
                onClose = onClose,
            )
        }
    }
}

@Composable
internal fun DeviceFileBrowserScreen(
    files: DeviceFilesPort,
    downloadAvailable: Boolean = false,
    selectionLimit: Int = AttachTray.LIMIT,
    manageFolders: (@Composable (() -> Unit) -> Unit)? = null,
    records: List<DeviceImportRecord> = emptyList(),
    safeAreaModifier: Modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars).imePadding(),
    onAddSelected: (List<String>) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    // Read the same observable location in callbacks, page content and lazy rows.
    var location by remember { mutableStateOf(BrowserLocation()) }
    var entries by remember { mutableStateOf<List<DeviceFileEntry>>(emptyList()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var roots by remember { mutableStateOf<Map<String, DeviceFileEntry>>(emptyMap()) }
    var error by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    var append by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    var showHistory by remember { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var previousSearch by remember { mutableStateOf<FolderSearch?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    val dateFormatter = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val listState = rememberLazyListState()

    fun navigateTo(next: BrowserLocation) {
        focus.clearFocus()
        listState.requestScrollToItem(0)
        if (next.crumbs.none { it.path == previousSearch?.openedPath }) previousSearch = null
        loading = true
        query = next.search.orEmpty()
        location = next
        entries = emptyList()
        cursor = null
        append = false
        notice = null
        request++
    }

    fun clearSearch() {
        query = ""
        if (location.search != null) navigateTo(location.copy(search = null))
    }

    fun triggerSearch() {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty() && !loading) navigateTo(location.copy(search = trimmed))
    }

    fun toggleSelection(file: String) {
        when {
            file in selected -> selected = selected - file
            selected.size < selectionLimit -> selected = selected + file
            else -> Toast.makeText(context, context.getString(R.string.attach_full, AttachTray.LIMIT), Toast.LENGTH_SHORT).show()
        }
    }

    val folderName = stringResource(R.string.device_dirs_folder)
    fun openFolder(entry: DeviceFileEntry) {
        if (location.search != null) previousSearch = FolderSearch(location, entry.path)
        val base = if (location.path == null && location.search != null) {
            val root = entry.path.rootPath()
            listOf(DeviceBreadcrumb(roots[root]?.name ?: folderName, root))
        } else location.crumbs
        navigateTo(BrowserLocation(crumbsIntoDirectory(base, base.lastOrNull()?.path, entry)))
    }

    fun handleBack() {
        val previous = previousSearch
        when {
            managing -> {
                managing = false
                navigateTo(BrowserLocation())
            }
            showHistory -> showHistory = false
            location.search != null || query.isNotEmpty() -> clearSearch()
            previous != null && location.path == previous.openedPath -> navigateTo(previous.location)
            location.crumbs.isNotEmpty() -> navigateTo(BrowserLocation(location.crumbs.dropLast(1)))
            else -> onClose()
        }
    }

    // Keep the dialog's back callback installed while management or history is visible.
    BackHandler(onBack = ::handleBack)

    LaunchedEffect(downloadAvailable) {
        if (!downloadAvailable) {
            selected = selected.filterNot { it.startsWith("${FolderFiles.DOWNLOAD}/") }.toSet()
            if (location.path == FolderFiles.DOWNLOAD) navigateTo(BrowserLocation())
        }
        if (location.path == null) append = false
    }
    if (managing && manageFolders != null) {
        PlainListTheme {
            PageBackground {
                Box(Modifier.fillMaxSize().then(safeAreaModifier).consumeWindowInsets(WindowInsets.systemBars)) {
                    manageFolders(::handleBack)
                }
            }
        }
        return
    }
    LaunchedEffect(location, request, location.path == null && downloadAvailable) {
        loading = true
        error = false
        notice = null
        try {
            val path = location.path
            val search = location.search
            if (search != null) {
                val result = files.search(
                    DeviceFileSearchQuery(
                        path = path,
                        name = search,
                        extension = null,
                        modifiedAfter = null,
                        modifiedBefore = null,
                        maxDepth = 5,
                        maxEntries = 5000,
                        timeoutMs = 5000,
                        includeDirectories = true,
                    ),
                )
                entries = result.entries
                cursor = null
                error = result.failed.isNotEmpty() && result.searched.isEmpty()
                notice = when {
                    error -> null
                    result.skipped.containsValue("explicit_selection_required") -> R.string.device_browser_truncated
                    result.truncated || result.skipped.isNotEmpty() || result.failed.isNotEmpty() -> R.string.device_browser_partial
                    else -> null
                }
            } else {
                val page = files.list(path, if (append) cursor else null, 128)
                entries = if (append) (entries + page.entries).distinctBy { it.path } else page.entries
                if (path == null) {
                    roots = entries.associateBy { it.path }
                    if (page.nextCursor == null) {
                        selected = selected.filterTo(linkedSetOf()) { it.rootPath() in roots }
                    }
                }
                cursor = page.nextCursor
                if (page.truncated && cursor == null) notice = R.string.device_browser_partial
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
        loading = false
    }

    PageBackground {
        Column(
            Modifier.fillMaxSize().then(safeAreaModifier).consumeWindowInsets(WindowInsets.systemBars)
                .testTag("device-browser-dialog"),
        ) {
            TopBar(
                stringResource(if (showHistory) R.string.device_browser_history else R.string.device_browser_title),
                MikaIcons.Back, ::handleBack, stringResource(R.string.back),
                right = {
                    BarIconButton(
                        if (showHistory) MikaIcons.Folder else MikaIcons.Clock,
                        stringResource(if (showHistory) R.string.device_browser_show_files else R.string.device_browser_history),
                        onClick = { showHistory = !showHistory },
                        modifier = Modifier.testTag("device-browser-history-toggle"),
                    )
                },
            )
            if (showHistory) {
                DeviceImportHistoryBody(
                    records = records,
                    dateFormatter = dateFormatter,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                val noFolders = location.atRoot && !loading && !error && entries.isEmpty() && cursor == null
                if (location.crumbs.isNotEmpty()) {
                    DeviceBreadcrumbBar(
                        crumbs = location.crumbs,
                        onSelectRoot = { navigateTo(BrowserLocation()) },
                        onSelectIndex = { navigateTo(BrowserLocation(location.crumbs.take(it + 1))) },
                    )
                }
                if (!noFolders && (!location.atRoot || roots.isNotEmpty())) {
                    DeviceSearchBar(
                        query = query,
                        activeQuery = location.search,
                        loading = loading,
                        onQueryChange = { if (it.isEmpty()) clearSearch() else query = it.take(255) },
                        onSearch = ::triggerSearch,
                        onClear = ::clearSearch,
                    )
                }
                if (location.atRoot && !noFolders && (!loading || entries.isNotEmpty())) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.device_browser_roots), Modifier.weight(1f),
                            style = MikaType.Label, color = MikaTheme.colors.ink3,
                        )
                        if (manageFolders != null) {
                            TextButton(onClick = { managing = true }) {
                                Text(stringResource(R.string.device_browser_manage), style = MikaType.Label)
                            }
                        }
                    }
                }
                notice?.let {
                    NoticeBanner(stringResource(it), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), TileTone.Warn)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        error && entries.isEmpty() -> ErrorNote(
                            stringResource(R.string.device_browser_retry),
                            Modifier.testTag("device-browser-retry"),
                            onRetry = { request++ },
                        )
                        loading && entries.isEmpty() -> LoadingNote(stringResource(R.string.file_library_loading))
                        noFolders -> {
                            Column(
                                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                FolderTile()
                                EmptyNote(stringResource(R.string.device_browser_no_folders))
                                if (manageFolders != null) {
                                    MikaButton(
                                        stringResource(R.string.device_browser_manage),
                                        onClick = { managing = true }, size = ButtonSize.Medium,
                                    )
                                }
                            }
                        }
                        entries.isEmpty() && cursor == null -> EmptyNote(
                            stringResource(if (location.search != null) R.string.file_library_empty else R.string.device_browser_empty),
                        )
                        else -> {
                            LazyColumn(
                                Modifier.fillMaxSize().testTag("device-browser-list"),
                                state = listState,
                                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
                            ) {
                                itemsIndexed(entries, key = { _, item -> item.path }) { index, entry ->
                                    val isSelected = !entry.isDirectory && entry.path in selected
                                    val subtitle = if (location.atRoot) entry.description else {
                                        val size = entry.size?.takeUnless { entry.isDirectory }?.let { ChatViewModel.sizeLabel(it) }
                                        val time = entry.modifiedAt?.let { dateFormatter.format(Date(it)) }
                                        listOfNotNull(size, time).joinToString(" · ")
                                    }
                                    val rootPath = entry.path.rootPath()
                                    val root = roots[rootPath]
                                    val locationHint = when {
                                        location.atRoot && entry.path == FolderFiles.DOWNLOAD -> stringResource(R.string.device_browser_download)
                                        location.atRoot -> entry.displayLocation?.let { folderLabel(it, entry.name) }
                                        location.search == null -> null
                                        location.path != null -> relativeSubdir(entry.path, location.path)
                                        else -> listOfNotNull(
                                            root?.displayLocation?.let { folderLabel(it) } ?: root?.name ?: folderName,
                                            relativeSubdir(entry.path, rootPath),
                                        ).joinToString(" / ")
                                    }
                                    DeviceEntryRow(
                                        entry = entry,
                                        subtitle = subtitle,
                                        locationHint = locationHint,
                                        selected = isSelected,
                                        enabled = !loading,
                                        divider = index > 0,
                                        onClick = {
                                            if (entry.isDirectory) openFolder(entry) else toggleSelection(entry.path)
                                        },
                                    )
                                }
                                if (error) {
                                    item {
                                        ErrorNote(stringResource(R.string.device_browser_retry), onRetry = { request++ })
                                    }
                                } else if (loading) {
                                    item { LoadingNote() }
                                } else if (cursor != null) {
                                    item {
                                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                            MikaButton(
                                                text = stringResource(R.string.device_browser_more),
                                                onClick = { loading = true; append = true; request++ },
                                                kind = ButtonKind.Tonal,
                                                size = ButtonSize.Medium,
                                                modifier = Modifier.testTag("device-browser-more"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!noFolders) DeviceBrowserBottomBar(
                    selectedCount = selected.size,
                    canAdd = !loading && selected.size in 1..selectionLimit,
                    onCancel = onClose,
                    onAdd = { onAddSelected(selected.toList()) },
                )
            }
        }
    }
}

@Composable
private fun DeviceBreadcrumbBar(
    crumbs: List<DeviceBreadcrumb>,
    onSelectRoot: () -> Unit,
    onSelectIndex: (Int) -> Unit,
) {
    val scrollState = rememberScrollState()
    val reduceMotion = MikaTheme.reduceMotion
    LaunchedEffect(crumbs, scrollState.maxValue) {
        if (reduceMotion) scrollState.scrollTo(scrollState.maxValue) else scrollState.animateScrollTo(scrollState.maxValue)
    }
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 8.dp)
            .testTag("device-browser-breadcrumbs"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BreadcrumbChip(
            label = stringResource(R.string.device_browser_roots),
            current = false,
            onClick = onSelectRoot,
        )
        crumbs.forEachIndexed { index, crumb ->
            BreadcrumbSeparator()
            val isCurrent = index == crumbs.lastIndex
            BreadcrumbChip(
                label = crumb.name,
                current = isCurrent,
                onClick = { onSelectIndex(index) },
            )
        }
    }
}

@Composable
private fun BreadcrumbChip(
    label: String,
    current: Boolean,
    onClick: () -> Unit,
) {
    val c = MikaTheme.colors
    Text(
        label,
        Modifier.clip(MikaShapes.Tile)
            .then(if (current) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .padding(horizontal = 8.dp, vertical = 11.dp),
        style = if (current) MikaType.Label else MikaType.Caption,
        color = if (current) c.ink else c.ink3,
        maxLines = 1,
    )
}

@Composable
private fun BreadcrumbSeparator() {
    DirectionalIcon(
        MikaIcons.Chevron,
        null,
        Modifier.size(12.dp).padding(horizontal = 1.dp),
        tint = MikaTheme.colors.ink3,
    )
}

@Composable
private fun DeviceSearchBar(
    query: String,
    activeQuery: String?,
    loading: Boolean,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f)) {
            SearchField(
                query, onQueryChange, stringResource(R.string.device_browser_search),
                modifier = Modifier.testTag("device-browser-search"),
                onSubmit = onSearch, onClear = onClear, clearTag = "device-browser-search-clear",
            )
        }
        if (query.isNotBlank() && query.trim() != activeQuery) {
            MikaButton(
                stringResource(R.string.device_browser_search), onSearch,
                modifier = Modifier.testTag("device-browser-search-submit"),
                size = ButtonSize.Small, enabled = !loading,
            )
        }
    }
}

@Composable
private fun DeviceEntryRow(
    entry: DeviceFileEntry,
    subtitle: String?,
    locationHint: String?,
    selected: Boolean,
    enabled: Boolean,
    divider: Boolean,
    onClick: () -> Unit,
) {
    val c = MikaTheme.colors
    val shape = MikaShapes.Chip
    Column(Modifier.fillMaxWidth()) {
        if (divider && !selected) {
            Box(Modifier.fillMaxWidth().padding(start = 70.dp, end = 4.dp).height(0.5.dp).background(c.hair))
        }
        Row(
            Modifier.fillMaxWidth().clip(shape)
                .then(if (selected) Modifier.background(c.accentSoft) else Modifier)
                .then(
                    if (entry.isDirectory) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                    else Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() }),
                )
                .testTag("device-browser-row")
                .padding(start = 10.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (entry.isDirectory) {
                FolderTile(download = entry.path == FolderFiles.DOWNLOAD)
            } else {
                FileTypeTile(entry.name)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
                Text(
                    entry.name,
                    style = MikaType.BodyStrong, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        Modifier.padding(top = 3.dp),
                        style = MikaType.Hint, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!locationHint.isNullOrEmpty()) {
                    Text(
                        locationHint,
                        Modifier.padding(top = 2.dp),
                        style = MikaType.Hint, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (entry.isDirectory) {
                Box(Modifier.width(40.dp).height(48.dp), contentAlignment = Alignment.Center) {
                    RowChevron()
                }
            } else {
                Box(Modifier.size(width = 48.dp, height = 48.dp), contentAlignment = Alignment.Center) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = null,
                        enabled = enabled,
                        modifier = Modifier.size(23.dp).testTag("device-browser-check"),
                        colors = CheckboxDefaults.colors(
                            checkedColor = c.accent,
                            uncheckedColor = c.ink3,
                            checkmarkColor = c.onAccent,
                            disabledCheckedColor = c.accent.copy(alpha = 0.4f),
                            disabledUncheckedColor = c.ink3.copy(alpha = 0.4f),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderTile(download: Boolean = false) {
    val c = MikaTheme.colors
    Box(
        Modifier.size(width = 48.dp, height = 54.dp).clip(MikaShapes.Chip).background(c.fill),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (download) MikaIcons.Download else MikaIcons.Folder, null, Modifier.size(24.dp), tint = c.ink2)
    }
}

@Composable
private fun DeviceImportHistoryBody(
    records: List<DeviceImportRecord>,
    dateFormatter: DateFormat,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    Column(modifier) {
        if (records.isEmpty()) {
            EmptyNote(stringResource(R.string.device_browser_no_history))
        } else {
            Text(
                stringResource(R.string.device_browser_history_hint),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                style = MikaType.Caption, color = c.ink3,
            )
            Hairline(0.dp)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag("device-browser-history-list"),
                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 12.dp),
            ) {
                itemsIndexed(records, key = { _, record -> record.id }) { index, record ->
                    val name = record.workspacePath.substringAfterLast('/')
                    val meta = listOf(
                        ChatViewModel.sizeLabel(record.size),
                        dateFormatter.format(Date(record.importedAt)),
                    ).joinToString(" · ")
                    Column(Modifier.fillMaxWidth()) {
                        if (index > 0) {
                            Box(Modifier.fillMaxWidth().padding(start = 70.dp, end = 4.dp).height(0.5.dp).background(c.hair))
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FileTypeTile(name)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(name, style = MikaType.BodyStrong, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(meta, Modifier.padding(top = 3.dp), style = MikaType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceBrowserBottomBar(
    selectedCount: Int,
    canAdd: Boolean,
    onCancel: () -> Unit,
    onAdd: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Hairline(0.dp)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MikaButton(
                stringResource(R.string.device_browser_cancel), onCancel,
                Modifier.testTag("device-browser-cancel"), kind = ButtonKind.Tonal,
            )
            MikaButton(
                if (selectedCount > 0) stringResource(R.string.device_browser_add, selectedCount)
                else stringResource(R.string.file_library_add),
                onAdd, Modifier.weight(1f).testTag("device-browser-add"),
                kind = if (selectedCount > 0) ButtonKind.Primary else ButtonKind.Tonal,
                enabled = canAdd,
                maxLines = 2,
            )
        }
    }
}
