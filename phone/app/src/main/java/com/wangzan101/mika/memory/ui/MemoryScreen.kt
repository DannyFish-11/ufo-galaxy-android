package com.wangzan101.mika.memory.ui

import androidx.compose.ui.platform.LocalContext
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaNoticeDialog
import com.wangzan101.mika.ui.components.MikaTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.learn.knowledge.GuideCatalog
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.mika.skills.ui.SkillImportRequest
import com.wangzan101.mika.skills.ui.SkillImportScreen
import com.wangzan101.mika.skills.ui.SkillsSection


/** 记忆页按类别分组的顺序和小标题:关于你、偏好。做法是「怎么做一件事」,在技能页。 */
// 做法(用户要求「以后都这样做」)也是记忆,放在偏好下面
private val MEMORY_KINDS get() = listOf(MemoryKind.fact to tr(R.string.memory_about_you), MemoryKind.preference to tr(R.string.memory_preferences),
    MemoryKind.procedure to tr(R.string.memory_procedures))


/** 记忆页、技能页的 VM 只在这里构造(两页共用)。记忆和个人技能的首次加载会读盘解密。 */
@Composable
internal fun rememberMemoryViewModel(runtime: MemoryRuntime): State<MemoryViewModel?> {
    val scope = rememberCoroutineScope()
    val app = LocalContext.current.applicationContext as MikaApp
    return produceState<MemoryViewModel?>(null, runtime) {
        value = withContext(Dispatchers.IO) {
            val bundled = GuideCatalog.loadBundled()
            MemoryViewModel(
                runtime.store(), runtime.skills(), scope, runtime.file().brokenNotice,
                onForgotten = { id -> runtime.scope.launch(Dispatchers.IO) { runtime.stripMemory(setOf(id)) } },
                runnableScripts = bundled.runnableScripts(),
                builtinSkillNames = bundled.items.map { it.name }.toSet(),
                onSkillRetired = { app.teach.forget(it) },
            )
        }
    }
}

/** 设置里的两页:记忆(Mika 知道你什么)、技能(Mika 会做什么)。同一个 VM,各看各的部分。 */
enum class MemoryPart { Memory, Skills }

/** 记忆页或技能页。 */
@Composable
fun MemoryDataScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    part: MemoryPart = MemoryPart.Memory,
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    when (part) {
        MemoryPart.Memory -> MemoryScreen(vm, onBack)
        MemoryPart.Skills -> SkillsScreen(vm, onBack, importRequest = importRequest, onTeach = onTeach)
    }
}

/**
 * 设置 › 数据与隐私 › 记忆:Mika 记住的你。关于你、偏好、做法,最后一行手写一条;点一条改一改、置顶、删除。
 * 没有开关、没有全部清除;办过的任务是 Mika 自己查的,不在这里列。
 */
@Composable
fun MemoryScreen(vm: MemoryViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    SubPage(
        stringResource(R.string.memory_memory), onBack,
        right = { BarIconButton(MikaIcons.Search, stringResource(R.string.search), { searching = !searching; if (!searching) vm.search("") }) },
    ) {
        ui.brokenNotice?.let {
            GroupCard { Text(stringResource(R.string.memory_unreadable), Modifier.padding(16.dp), style = MikaType.Caption, color = MikaTheme.colors.warn) }
        }
        if (searching || ui.query.isNotEmpty()) {
            SearchField(ui.query, vm::search, stringResource(R.string.search), Modifier.testTag("memory-search"))
        }
        MemoryEntries(vm, ui, MEMORY_KINDS)
    }
    MemoryMessage(vm, ui.message)
}

/**
 * 设置 › 技能:Mika 会做什么。只有我的技能(最后一行导入技能);Mika 自己起草的技能直接进来试用。
 * 做法在记忆页;App 知识和操作路线是 Mika 自己的经验,自己记、自己用,不在这里出现。
 */
@Composable
fun SkillsScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    /** 系统分享来的技能文件:进来就打开导入页预览它。 */
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    var importing by rememberSaveable(importRequest) { mutableStateOf(importRequest != null) }
    // 导入页开着时返回键先回到技能页(导入页里还有自己的预览层,它自己接返回键)
    BackHandler { if (importing) importing = false else onBack() }
    if (importing) {
        SkillImportScreen(vm, onBack = { importing = false }, request = importRequest)
        return
    }
    val ui by vm.ui.collectAsState()
    SubPage(stringResource(R.string.memory_skills), onBack) {
        SkillsSection(vm, ui.skills, onImport = { importing = true }, onTeach = onTeach)
    }
    MemoryMessage(vm, ui.message)
}

@Composable
internal fun MemoryEntries(
    vm: MemoryViewModel, ui: MemoryUi, kinds: List<Pair<MemoryKind, String>>, allowAdd: Boolean = true, showEmpty: Boolean = true,
) {
    var editing by remember { mutableStateOf<Row?>(null) }
    var acting by remember { mutableStateOf<Row?>(null) }
    var adding by remember { mutableStateOf(false) }

    val shown = ui.rows.filter { r -> kinds.any { it.first == r.kind } }
    if (allowAdd) {
        // 空组名会留一大段空白,这里只隔一张卡片的距离
        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(MikaIcons.Plus, stringResource(R.string.memory_add), first = true, titleColor = MikaTheme.colors.ink, tone = TileTone.Accent, onClick = { adding = true })
        }
    }
    if (showEmpty && shown.isEmpty()) {
        GroupLabel("")
        EmptyNote(if (ui.query.isBlank()) stringResource(R.string.memory_empty) else stringResource(R.string.not_found))
    }
    kinds.forEach { (kind, label) ->
        val rows = shown.filter { it.kind == kind }
        if (rows.isNotEmpty()) {
            GroupLabel(label)
            GroupCard {
                rows.forEachIndexed { i, r ->
                    MemoryRow(r, first = i == 0, onClick = { acting = r })
                }
            }
        }
    }

    acting?.let { r ->
        ActionSheet(
            r.content,
            listOf(
                SheetAction(stringResource(R.string.edit_it)) { editing = r },
                SheetAction(if (r.pinned) stringResource(R.string.unpin) else stringResource(R.string.pin)) { vm.setPinned(r.id, !r.pinned) },
                SheetAction(stringResource(R.string.confirm_delete), destructive = true) { vm.delete(r.id) },
            ),
            onDismiss = { acting = null },
        )
    }
    editing?.let { r ->
        // 检索词不给用户填:改一改时原有的照旧留着
        EditDialog(stringResource(R.string.edit_it), r.content, onDismiss = { editing = null }) { content, kind -> vm.save(r.id, kind, content, r.keywords) }
    }
    if (adding) {
        EditDialog(stringResource(R.string.memory_add), "", onDismiss = { adding = false }, kinds = kinds) { content, kind -> vm.save(null, kind, content, emptyList()) }
    }
}

@Composable
internal fun MemoryMessage(vm: MemoryViewModel, message: String?) {
    message?.let { m ->
        MikaNoticeDialog(m, onDismiss = vm::dismissMessage)
    }
}

@Composable
private fun MemoryRow(r: Row, first: Boolean, onClick: (() -> Unit)?) {
    val subtitle = listOfNotNull(
        (if (r.pinned) stringResource(R.string.memory_pinned_prefix) else "") + r.source,
        r.replaces?.let { stringResource(R.string.memory_was, it) },
    ).joinToString("\n")
    androidx.compose.foundation.layout.Box(Modifier.testTag("memory-row")) {
        ListRow(null, r.content, subtitle, first = first, onClick = onClick)
    }
}

@Composable
internal fun Link(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp), style = MikaType.Hint, fontWeight = FontWeight.Medium, color = MikaTheme.colors.ink)
}

/**
 * 新增/改一条记忆。[onSave] 存得进去返回 null(框关掉),存不进去返回原因:原因显示在框里,打的字和检索词都留着,改完再存。
 * 内容一超长就在输入框下面报字数,不用等到点保存才知道要删多少。
 */
@Composable
private fun EditDialog(
    title: String, content: String, onDismiss: () -> Unit,
    /** 手写新增时可选的类别;只有一种或没给时不显示选择。 */
    kinds: List<Pair<MemoryKind, String>> = emptyList(), onSave: (String, MemoryKind) -> String?,
) {
    var kind by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf(content) }
    var problem by remember { mutableStateOf<String?>(null) }
    val length = MemoryStore.storedLength(text)
    val overLength = length > MemoryStore.MAX_CONTENT
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            KeyboardDismissArea { Column {
                if (kinds.size > 1) SegmentedControl(kinds.map { it.second }, kind, { kind = it }, Modifier.padding(bottom = 8.dp), tags = kinds.map { "memory-kind-${it.first.name}" })
                MikaTextField(
                    text, { text = it; problem = null }, Modifier.fillMaxWidth().keepsKeyboard().testTag("memory-content"),
                    label = { Text(stringResource(R.string.memory_content)) },
                    isError = overLength,
                    supportingText = {
                        Text(stringResource(R.string.memory_length, length, MemoryStore.MAX_CONTENT), Modifier.testTag("memory-length"))
                    },
                )
                problem?.let { Text(it, Modifier.padding(top = 6.dp).testTag("memory-problem"), style = MikaType.Hint, color = MikaTheme.colors.bad) }
            } }
        },
        confirmButton = {
            TextButton({
                val reason = onSave(text, kinds.getOrNull(kind)?.first ?: MemoryKind.fact)
                problem = reason
                // 存进去了才关框;存不进去框留着,原因写在框里,打的字不动
                if (reason == null) onDismiss()
            }, Modifier.testTag("memory-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
