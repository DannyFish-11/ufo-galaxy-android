package com.wangzan101.mika.chat.ui


import androidx.compose.foundation.layout.Spacer
import com.wangzan101.mika.ui.components.SquircleShape
import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import com.wangzan101.mika.chat.DeleteBatch
import com.wangzan101.mika.chat.Project
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.chat.ConversationSearch
import com.wangzan101.mika.settings.Prerequisites
import androidx.compose.ui.geometry.Rect
import com.wangzan101.mika.ui.components.MikaLogo
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.WordmarkWeight

/**
 * 侧栏:从起始边随聊天卡片一起滑出。顶部左边是标志,右边是设置(要处理的问题或有新版时带小红点);
 * 下面是功能列表(长按拖动排序,「更多」那一行是分界线),再下面是进行中、项目、置顶和最近的对话;
 * 最底下悬着搜索框和新对话两块玻璃,对话从它们下面滚过。点搜索框进入搜索:功能列表收起,只列结果,搜索栏跟着键盘上移。
 * 打开和关上由外面的抽屉管,这里只摆内容,点了什么交给回调。
 */
@Composable
fun ChatDrawer(
    check: Prerequisites.Check,
    sections: DrawerSections,
    /** 搜索框里的字;非空时侧栏进入搜索结果,入口区让位给结果。 */
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    /** 当前查询的结果;还没搜完时 [DrawerSearch.searching] 为真。 */
    search: DrawerSearch? = null,
    /** 有搜索索引就显示搜索框;没有对话也一直显示。 */
    canSearch: Boolean = false,
    /** 搜索结果的归档筛选:全部 / 只看未归档 / 只看已归档。 */
    searchFilter: SearchArchiveFilter = SearchArchiveFilter.All,
    onSearchFilterChange: (SearchArchiveFilter) -> Unit = {},
    onNew: () -> Unit,
    /** 功能列表里各功能点了做什么。 */
    onPlans: () -> Unit = {},
    onMiniApps: () -> Unit = {},
    onFiles: () -> Unit = {},
    onSavedTasks: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    /** 让 AI 用 Mika、消息渠道:和设置里进去的是同一页。 */
    onConnectAi: () -> Unit = {},
    onChannels: () -> Unit = {},
    onSettings: () -> Unit,
    onOpen: (DrawerConversation) -> Unit,
    onAbout: () -> Unit = {},
    /** 有新版:设置左边出「更新」按钮,点开新版说明。 */
    onUpdate: (() -> Unit)? = null,
    /** 长按一条存过的对话:在它原地弹出操作菜单(置顶、改名、删除);带上那一行在窗口里的位置和大小。 */
    onActions: (DrawerConversation, Rect) -> Unit = { _, _ -> },
    /** 多选模式:每行左边出现勾选框,点一行是勾选;底部换成「已选 N 条 / 全选 / 删除」。 */
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onExitSelect: () -> Unit = {},
    onToggleSelect: (DrawerConversation) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    /** 批量取消归档。 */
    onUnarchiveSelected: () -> Unit = {},
    /** 批量归档。 */
    onArchiveSelected: () -> Unit = {},
    /** 批量删除的进度和结果;在底部显示,删完过几秒由外面清掉。 */
    deleteBatch: DeleteBatch? = null,
    /** 批量归档的结果;在底部显示,过几秒由外面清掉。 */
    archiveBatch: ArchiveBatch? = null,
    /** 刚归档的那一条;底部显示「撤销」,过几秒由外面清掉。 */
    archiveUndo: ArchiveUndo? = null,
    onUndoArchive: () -> Unit = {},
    /** 归档视图里列出的对话;按归档时间倒序。 */
    archived: List<DrawerConversation> = emptyList(),
    /** 正在看归档视图:列表换成归档对话,搜索框和导航入口收起。 */
    archivedView: Boolean = false,
    onOpenArchive: () -> Unit = {},
    onExitArchive: () -> Unit = {},
    showProjectsSection: Boolean = false,
    collapsedProjects: Set<String> = emptySet(),
    onToggleProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
    onNewInProject: (String) -> Unit = {},
    onProjectActions: (Project, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    containerColor: Color = MikaTheme.colors.bg,
    permanent: Boolean = false,
    open: Boolean = true,
    onShowScreen: (() -> Unit)? = null,
) {
    val c = MikaTheme.colors
    val searchActive = canSearch && !archivedView && query.isNotBlank()
    val searchResults = search.takeIf { searchActive }
    val selectableIds = remember(sections, archived, archivedView, searchResults) {
        drawerSelectableIds(sections, archived, archivedView, searchResults)
    }
    val selectedCount = selected.count { it in selectableIds }
    val allSelected = selectableIds.isNotEmpty() && selectedCount == selectableIds.size
    // 点进搜索框就进入搜索:功能列表收起,底栏换成浅灰搜索框加「取消」;有字时列表换成结果(从搜索进多选时结果留着)
    var searchFocused by remember { mutableStateOf(false) }
    val searchMode = canSearch && !selecting && !archivedView && (searchFocused || query.isNotBlank())
    val focusManager = LocalFocusManager.current
    val haze = remember { HazeState() }
    val barShown = !selecting && !archivedView
    Column(
        modifier.fillMaxHeight().then(if (permanent) Modifier else Modifier.widthIn(max = DrawerWidth)).fillMaxWidth()
            .background(containerColor)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars))
            .testTag("drawer"),
    ) {
        // 刊头:logo 和「Mika」是要看的,不加底,下面留空和功能列表分开;设置是要按的,做成玻璃圆,在底部「新对话」正上方
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(start = DrawerEdge, end = DrawerRowOuter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MikaLogo(28.dp, shape = SquircleShape)
            Spacer(Modifier.width(10.dp))
            // 系统字、中等字重:「Mika」只是署名,不抢下面的功能
            Text("Galaxy", style = MikaType.Title.copy(fontSize = 20.sp, fontWeight = WordmarkWeight), color = c.ink)
            Spacer(Modifier.weight(1f))
            // 多选从长按菜单进;进去以后这里换成「取消」,返回键同样能退出
            if (selecting) HeaderAction(stringResource(R.string.cancel), "drawer-select-cancel", c.ink2, onExitSelect)
            else {
                onUpdate?.let { UpdateButton(haze, it); Spacer(Modifier.width(10.dp)) }
                NewChatButton(haze, onClick = onNew)
            }
        }
        Spacer(Modifier.height(10.dp))
        // 用户自己的东西和常用功能;设置里只放配置
        val entries = listOf(
            // 在手机外面找 Mika:别的 AI 来用它、从聊天软件发任务;地球留给浏览器,这里用链接和对话气泡
            DrawerEntry("connect", MikaIcons.Link, stringResource(R.string.mcp_title), "drawer-connect-ai", onConnectAi),
            DrawerEntry("channels", MikaIcons.Chats, stringResource(R.string.messaging_channels_title), "drawer-channels", onChannels),
            DrawerEntry("saved", MikaIcons.Star, stringResource(R.string.recommendations_title), "drawer-saved-tasks", onSavedTasks),
            DrawerEntry("plans", MikaIcons.Clock, stringResource(R.string.drawer_plans), "drawer-plans", onPlans),
            // 文件夹留给项目,文件库用文档图标
            DrawerEntry("files", MikaIcons.Doc, stringResource(R.string.file_library_title), "drawer-files", onFiles),
            DrawerEntry("browser", MikaIcons.Globe, stringResource(R.string.drawer_browser), "drawer-browser", onBrowser),
            DrawerEntry("mini", MikaIcons.Cube, stringResource(R.string.miniapp_flag_title), "drawer-miniapps", onMiniApps),
            DrawerEntry("calls", MikaIcons.Handset, stringResource(R.string.drawer_calls), "drawer-calls", onCalls),
            DrawerEntry("teach", MikaIcons.Hand, stringResource(R.string.teach_title), "drawer-teach", onTeach),
            // 项目是进阶用法:还没有项目时新建入口排在这里(默认收在「更多」里);建了项目以后下面有「项目」段,标题旁的「+」就是入口,这里不再重复
            DrawerEntry("project", MikaIcons.FolderPlus, stringResource(R.string.drawer_new_project), "drawer-new-project", onNewProject),
        ).filter { it.key != "project" || !showProjectsSection }
        // 搜索时搜索框下面按归档状态筛;归档视图里没有搜索,自然也没有这一行
        if (searchActive && !selecting) SearchArchiveFilterRow(searchFilter, onSearchFilterChange)
        // 普通列表的滚动位置在抽屉收起和切入搜索/归档期间保留;收起时不挂载 LazyColumn,避免空列表把位置夹回顶部
        val normalList = rememberLazyListState()
        val normalFirst = drawerNormalFirstKey(sections, showProjectsSection, hasArchiveEntry = !selecting && archived.isNotEmpty())
        var lastNormalFirst by remember { mutableStateOf<String?>(null) }
        val mode = when {
            searchActive -> DrawerListMode.Search
            archivedView -> DrawerListMode.Archive
            else -> DrawerListMode.Normal
        }
        val terms = remember(query) { ConversationSearch.termsOf(query) }
        // 归档视图按本周 / 本月 / 更早分组;分组也跟着列表走
        val archiveGrouping = remember(archived) { archiveGroups(archived, System.currentTimeMillis()) }
        Box(Modifier.fillMaxWidth().weight(1f).imePadding()) {
        if (open) {
            key(mode) {
                val list = when (mode) {
                    DrawerListMode.Normal -> normalList
                    DrawerListMode.Search, DrawerListMode.Archive -> rememberLazyListState()
                }
                if (mode == DrawerListMode.Normal) {
                    LaunchedEffect(normalFirst) {
                        val firstVisibleKey = normalList.layoutInfo.visibleItemsInfo.firstOrNull()?.key
                        if (shouldResetDrawerScrollToTop(lastNormalFirst, normalFirst, firstVisibleKey, normalList.firstVisibleItemScrollOffset)) {
                            normalList.requestScrollToItem(0)
                        }
                        lastNormalFirst = normalFirst
                    }
                } else if (mode == DrawerListMode.Search) {
                    LaunchedEffect(query, searchFilter) {
                        list.requestScrollToItem(0)
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize().hazeSource(haze), state = list,
                    // 底下留出玻璃底栏的高度,最后一条也能滚上来露出
                    contentPadding = PaddingValues(bottom = if (barShown) 84.dp else 12.dp),
                ) {
                    if (searchActive) {
                        item("h-search") { SectionLabel(stringResource(R.string.drawer_search_results)) }
                        // 扫正文期间一直提示;标题命中已经列出来时也提示,表示结果还会补全
                        if (search?.searching != false) item("searching") { SearchHint(stringResource(R.string.drawer_searching)) }
                        items(search?.hits.orEmpty(), key = { "s-${it.id}" }) {
                            // 「只看已归档」时每一行都是归档的,不用再标;其余筛选用归档小图标把收起来的对话标出来
                            ConversationEntry(
                                it, onOpen, onActions, terms,
                                selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                showArchivedMark = searchFilter != SearchArchiveFilter.Archived, showProjectMark = true,
                            )
                        }
                        if (search != null && !search.searching && search.hits.isEmpty()) {
                            item("search-empty") { SearchEmpty(query) }
                        }
                        if (search?.truncated == true) {
                            item("search-more") { SearchHint(stringResource(R.string.drawer_search_truncated, ConversationSearch.MAX_HITS)) }
                        }
                    } else if (archivedView) {
                        item("h-archive") { ArchiveHeader(archived.size, onExitArchive) }
                        if (archived.isEmpty()) item("archive-empty") { ArchiveEmpty() }
                        archiveGrouping.forEach { group ->
                            item("h-archive-${group.period.name}") { SectionLabel(archivePeriodLabel(group.period)) }
                            items(group.rows, key = { "a-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, showArchivedMark = false, showProjectMark = true,
                                    selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    } else {
                        // 功能列表一直占着第一项,搜索、多选时只是不画:整项拿掉再放回会让列表按下一项定位,回来时功能列表被滚到上面看不见
                        item("nav") {
                            if (!searchMode && !selecting) {
                                Column {
                                    DrawerNavList(entries, Modifier.padding(top = 2.dp, bottom = 4.dp))
                                    if (permanent) onShowScreen?.let {
                                        Column(Modifier.padding(horizontal = 12.dp)) { NavEntry(MikaIcons.Screens, stringResource(R.string.screens_preview), onClick = it) }
                                    }
                                }
                            }
                        }
                        if (sections.running.isNotEmpty()) {
                            item("h-running") { SectionLabel(stringResource(R.string.drawer_running)) }
                            items(sections.running, key = { "r-${it.id}" }) {
                                ConversationEntry(it, onOpen, onActions, selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect, showProjectMark = true)
                            }
                        }
                        if (showProjectsSection) {
                            item("h-projects") { ProjectsHeader(onNewProject = onNewProject) }
                            sections.projects.forEach { group ->
                                val collapsed = group.project.id in collapsedProjects
                                item("proj-h-${group.project.id}") {
                                    ProjectGroupHeader(
                                        project = group.project,
                                        count = group.rows.size,
                                        collapsed = collapsed,
                                        onToggle = { onToggleProject(group.project.id) },
                                        onNewChat = { onNewInProject(group.project.id) },
                                        onActions = { bounds -> onProjectActions(group.project, bounds) },
                                    )
                                }
                                if (!collapsed) {
                                    if (group.rows.isEmpty()) {
                                        item("proj-empty-${group.project.id}") {
                                            Text(
                                                stringResource(R.string.drawer_project_empty),
                                                Modifier.padding(start = ProjectContentStart, end = 20.dp, top = 2.dp, bottom = 6.dp),
                                                style = MikaType.Hint, color = c.ink3,
                                            )
                                        }
                                    } else {
                                        items(group.rows, key = { "proj-${group.project.id}-${it.id}" }) {
                                            ConversationEntry(
                                                it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                                onToggleSelect = onToggleSelect, indent = ProjectRowIndent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (sections.pinned.isNotEmpty()) {
                            item("h-pinned") { SectionLabel(stringResource(R.string.drawer_pinned)) }
                            items(sections.pinned, key = { "p-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                        if (sections.recent.isNotEmpty()) {
                            item("h-recent") { SectionLabel(stringResource(R.string.drawer_recent)) }
                            items(sections.recent, key = { "c-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    }
                    if (!searchActive && !selecting && !archivedView && archived.isNotEmpty()) {
                        item("archive-entry") { ArchiveEntry(archived.size, onOpenArchive) }
                    }
                    item(DRAWER_END_KEY) { Box(Modifier.height(1.dp)) }
                }
            }
        }
        if (barShown) {
            // 屏幕最底下一层淡淡的渐变,对话滑到玻璃附近慢慢变淡,不是一刀切断
            if (!searchMode) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(72.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, c.bg.copy(alpha = 0.75f)))),
                )
            }
            DrawerBottomBar(
                haze, searching = searchMode, canSearch = canSearch,
                query = query, onQueryChange = onQueryChange,
                onFocusChange = { searchFocused = it },
                onCancel = {
                    onQueryChange("")
                    focusManager.clearFocus()
                },
                settingsDot = !readiness(check).second,
                onSettings = onSettings,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        }
        // 批量删除的进度 / 结果在底部停留几秒
        deleteBatch?.let { DeleteStatusBar(it) }
        archiveBatch?.let { ArchiveStatusBar(it) }
        if (!selecting) archiveUndo?.let { ArchiveUndoBar(it, onUndoArchive) }
        if (selecting) {
            val archivedSelection = if (searchResults == null) archivedView else searchResults.selectedArchiveState(selected, searchFilter)
            SelectBar(selectedCount, allSelected, onSelectAll, archivedSelection, onArchiveSelected, onUnarchiveSelected, onDeleteSelected)
        }
    }
}

private enum class DrawerListMode { Normal, Search, Archive }
