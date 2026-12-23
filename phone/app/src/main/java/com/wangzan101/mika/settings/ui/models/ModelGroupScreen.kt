package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.GroupLimits
import com.wangzan101.mika.core.model.GroupMember
import com.wangzan101.mika.core.model.GroupStrategy
import com.wangzan101.mika.core.model.ModelGroup
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.settings.ModelContextSettings
import com.wangzan101.mika.settings.ModelOption
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.LocalPlainList
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.launch
import java.util.UUID

/** 组成员列表要跟着编辑页一起扛过进程重建:每项压成一行,恢复时还原。 */
private val GroupMembersSaver = listSaver<List<GroupMember>, String>(
    save = { members ->
        members.map { m ->
            listOf(
                m.configId, m.priority.toString(), m.weight.toString(), m.enabled.toString(),
                m.reasoningEffort.orEmpty(), m.costRank?.toString().orEmpty(),
            ).joinToString("\u001f")
        }
    },
    restore = { rows ->
        rows.mapNotNull { row ->
            val p = row.split('\u001f')
            if (p.size < 6 || p[0].isEmpty()) null else GroupMember(
                configId = p[0],
                priority = p[1].toIntOrNull() ?: 0,
                weight = (p[2].toIntOrNull() ?: 1).coerceIn(1, 100),
                enabled = p[3].toBooleanStrictOrNull() ?: true,
                reasoningEffort = p[4].ifBlank { null },
                costRank = p[5].toIntOrNull(),
            )
        }
    },
)

/** 模型组列表:名称、成员数、用于哪些用途。点一行编辑。 */
@Composable
fun ModelGroupsScreen(
    ui: ModelSetupUi, onBack: () -> Unit, onNew: () -> Unit, onEdit: (String) -> Unit,
) {
    val c = MikaTheme.colors
    Page(ModelsCopy.GROUPS, onBack) {
        PageIntro(ModelsCopy.groupLead)
        if (ui.groups.isEmpty()) {
            GroupCard(note = ModelsCopy.groupFooter) {
                EmptyNote(ModelsCopy.groupEmpty, Modifier.testTag("groups-empty"))
                Hairline(start = 16.dp)
                ListRow(
                    MikaIcons.Plus, ModelsCopy.NEW_GROUP, first = true,
                    titleColor = c.ink, tone = TileTone.Accent,
                    modifier = Modifier.testTag("groups-new"), onClick = onNew,
                )
            }
        } else {
            GroupCard {
                ui.groups.forEachIndexed { i, g ->
                    val roles = remember(g.id, ui.roles) { ModelsCopy.groupRoles(ui.roles, g.id) }
                    ListRow(
                        icon = null,
                        title = g.name,
                        subtitle = roles.ifEmpty { null },
                        first = i == 0,
                        titleMaxLines = 1,
                        modifier = Modifier.testTag("group-row-${g.id}"),
                        onClick = { onEdit(g.id) },
                    ) {
                        RowValue(ModelsCopy.groupCount(g.enabledMembers.size))
                        RowChevron()
                    }
                }
            }
            GroupCard(note = ModelsCopy.groupFooter) {
                ListRow(
                    MikaIcons.Plus, ModelsCopy.NEW_GROUP, first = true,
                    titleColor = c.ink, tone = TileTone.Accent,
                    modifier = Modifier.testTag("groups-new"), onClick = onNew,
                )
            }
        }
    }
}

/**
 * 组编辑页。[groupId] 为 null 是新建。保存失败(成员配置没了、主模型组不满足全员支持工具)时留在页上说明;
 * 删除是另一个确认按钮,删完返回列表。
 */
@Composable
fun ModelGroupEditorScreen(
    ui: ModelSetupUi, groupId: String?, onBack: () -> Unit,
    onSave: suspend (ModelGroup) -> Boolean,
    onDelete: suspend (String) -> Unit,
    ensureConfig: suspend (String, String) -> String?,
    onSetContext: (String, ModelContextSettings) -> Boolean = { _, _ -> false },
) {
    val c = MikaTheme.colors
    val scope = rememberCoroutineScope()
    val existing = remember(groupId, ui.groups) { groupId?.let { id -> ui.groups.firstOrNull { it.id == id } } }
    var name by rememberSaveable(groupId) { mutableStateOf(existing?.name.orEmpty()) }
    var strategy by rememberSaveable(groupId) { mutableStateOf((existing?.strategy ?: GroupStrategy.Failover).wire) }
    var sticky by rememberSaveable(groupId) { mutableStateOf(existing?.sticky ?: true) }
    var members by rememberSaveable(groupId, stateSaver = GroupMembersSaver) { mutableStateOf(existing?.members ?: emptyList()) }
    var adding by remember { mutableStateOf(false) }
    var contextFor by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val group = ModelGroup(
        id = existing?.id ?: "",
        name = name.trim(),
        strategy = GroupStrategy.of(strategy),
        members = members.mapIndexed { i, m -> m.copy(priority = i) },
        sticky = sticky,
        // 编辑页还没有这两项的控件;保存时保留已存的值,不要静默重置
        raceReadOnly = existing?.raceReadOnly ?: false,
        limits = existing?.limits ?: GroupLimits(),
    )
    val validMain = ui.usable(group, ModelRole.Main)
    val validVision = ui.usable(group, ModelRole.Vision)
    // 已经用做主模型的组不能失去工具支持;看图/轻量组不受这条限制
    val usedForMain = existing != null && ui.roles.resolveGroup(ModelRole.Main) == existing.id
    val canSave = name.isNotBlank() && members.isNotEmpty() && !saving && (!usedForMain || validMain)

    Page(if (existing == null) ModelsCopy.NEW_GROUP else ModelsCopy.editGroup(name.ifBlank { existing.name }), onBack) {
        GroupCard {
            InputRow(
                label = ModelsCopy.GROUP_NAME,
                value = name,
                onChange = { name = it; error = null },
                placeholder = ModelsCopy.GROUP_NAME_HINT,
                first = true,
                modifier = Modifier.testTag("group-name"),
                onClear = { name = ""; error = null },
                clearDescription = stringResource(R.string.clear),
                clearModifier = Modifier.testTag("group-name-clear"),
            )
        }
        GroupLabel(ModelsCopy.GROUP_STRATEGY)
        GroupCard {
            // 费用档位还没有编辑界面,v1 先不露出 cost-first;文件和核心已经能读
            GroupStrategy.entries.filter { it != GroupStrategy.CostFirst }.forEachIndexed { i, s ->
                RadioRow(ModelsCopy.strategyTitle(s), selected = strategy == s.wire, onClick = { strategy = s.wire }, first = i == 0, subtitle = ModelsCopy.strategyNote(s))
            }
        }
        GroupCard(note = ModelsCopy.GROUP_STICKY_NOTE) {
            ListRow(null, ModelsCopy.GROUP_STICKY, first = true) {
                MikaSwitch(sticky, { sticky = it })
            }
        }

        GroupLabel(ModelsCopy.GROUP_MEMBERS)
        GroupCard(note = ModelsCopy.GROUP_PRIVACY) {
            if (members.isEmpty()) {
                EmptyNote(ModelsCopy.GROUP_NO_MEMBERS, Modifier.testTag("group-members-empty"))
            } else {
                members.forEachIndexed { i, m ->
                    val cfg = ui.configOf(m.configId)
                    val p = cfg?.let { ui.providerOf(it) }
                    GroupMemberRow(
                        index = i,
                        total = members.size,
                        member = m,
                        modelName = cfg?.model ?: m.configId,
                        providerName = p?.let(ModelsCopy::providerName),
                        canEditContext = cfg != null,
                        onToggle = { on -> members = members.toMutableList().also { it[i] = m.copy(enabled = on) } },
                        onMoveUp = { members = members.swapped(i, i - 1) },
                        onMoveDown = { members = members.swapped(i, i + 1) },
                        onContext = { contextFor = m.configId },
                        onRemove = { members = members.filterIndexed { j, _ -> j != i } },
                    )
                }
            }
            Hairline(start = 16.dp)
            ListRow(
                MikaIcons.Plus, ModelsCopy.GROUP_ADD_MEMBER, first = true,
                titleColor = c.ink, tone = TileTone.Accent,
                modifier = Modifier.testTag("group-add-member"), onClick = { adding = true },
            )
        }
        if (!validMain && members.isNotEmpty()) FooterNote(ModelsCopy.GROUP_MAIN_NEEDS_TOOLS, color = c.bad)
        if (!validVision && members.isNotEmpty()) FooterNote(ModelsCopy.GROUP_VISION_NEEDS_EYES, color = c.warn)
        error?.let { FooterNote(it, Modifier.testTag("group-error"), color = c.bad) }

        MikaButton(
            ModelsCopy.SAVE, {
                saving = true
                error = null
                scope.launch {
                    val id = existing?.id ?: UUID.randomUUID().toString()
                    val ok = onSave(group.copy(id = id))
                    saving = false
                    if (ok) onBack() else error = ModelsCopy.GROUP_SAVE_FAILED
                }
            },
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp).testTag("group-save"),
            kind = ButtonKind.Primary, size = ButtonSize.Medium, enabled = canSave,
        )
        if (existing != null) {
            GroupCard {
                ListRow(
                    MikaIcons.Trash, ModelsCopy.GROUP_DELETE,
                    titleColor = c.bad, tone = TileTone.Bad, first = true,
                    modifier = Modifier.testTag("group-delete"), onClick = { confirmDelete = true },
                )
            }
        }
    }

    if (adding) {
        AddMemberDialog(
            ui = ui, existing = members,
            onDismiss = { adding = false },
            onAdd = { providerId, model ->
                scope.launch {
                    val id = ensureConfig(providerId, model)
                    if (id == null) error = ModelsCopy.GROUP_SAVE_FAILED
                    else if (members.none { it.configId == id }) members = members + GroupMember(id, priority = members.size)
                    adding = false
                }
            },
        )
    }
    contextFor?.let { id ->
        ui.configOf(id)?.let { cfg ->
            val saved = ui.providerOf(cfg)?.contextSettings?.get(cfg.model) ?: ModelContextSettings()
            ModelContextDialog(cfg, saved, "group-context", { settings -> onSetContext(cfg.id, settings) }) { contextFor = null }
        }
    }
    if (confirmDelete && existing != null) {
        MikaDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(ModelsCopy.groupDeleteTitle(existing.name)) },
            text = { Text(ModelsCopy.GROUP_DELETE_BODY) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch { onDelete(existing.id); onBack() }
                    },
                    modifier = Modifier.testTag("group-confirm-delete"),
                ) { Text(ModelsCopy.DELETE_CONFIRM, color = c.bad) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(ModelsCopy.CANCEL) } },
        )
    }
}

@Composable
private fun GroupMemberRow(
    index: Int,
    total: Int,
    member: GroupMember,
    modelName: String,
    providerName: String?,
    canEditContext: Boolean,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onContext: () -> Unit,
    onRemove: () -> Unit,
) {
    val c = MikaTheme.colors
    val moveUpLabel = ModelsCopy.GROUP_UP
    val moveDownLabel = ModelsCopy.GROUP_DOWN
    val contextLabel = ModelsCopy.GROUP_CONTEXT
    val removeLabel = ModelsCopy.GROUP_REMOVE
    val priorityLabel = ModelsCopy.groupPriority(index + 1)

    Column(
        Modifier
            .fillMaxWidth()
            .testTag("group-member-$index")
            .semantics {
                customActions = buildList {
                    if (index > 0) add(CustomAccessibilityAction(moveUpLabel) { onMoveUp(); true })
                    if (index < total - 1) add(CustomAccessibilityAction(moveDownLabel) { onMoveDown(); true })
                    if (canEditContext) add(CustomAccessibilityAction(contextLabel) { onContext(); true })
                    add(CustomAccessibilityAction(removeLabel) { onRemove(); true })
                }
            },
    ) {
        if (index > 0) Hairline(start = 16.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .background(c.fill, MikaShapes.Tile)
                    .semantics { contentDescription = priorityLabel },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${index + 1}",
                    style = MikaType.Caption.copy(fontWeight = FontWeight.SemiBold),
                    color = if (member.enabled) c.ink2 else c.ink3,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    modelName,
                    style = ModelIdStyle,
                    color = if (member.enabled) c.ink else c.ink3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!providerName.isNullOrEmpty()) {
                    Text(
                        providerName,
                        Modifier.padding(top = 2.dp),
                        style = MikaType.Caption,
                        color = c.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MikaSwitch(member.enabled, onToggle, Modifier.testTag("group-member-toggle-$index"))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 56.dp, end = 6.dp, top = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (canEditContext) {
                    MikaButton(contextLabel, onContext, Modifier.testTag("group-context-$index"),
                        kind = ButtonKind.Tonal, size = ButtonSize.Small)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (total > 1) {
                    BarIconButton(MikaIcons.Up, moveUpLabel, onMoveUp, enabled = index > 0,
                        modifier = Modifier.testTag("group-up-$index"), tint = c.ink2, iconSize = MikaSize.SmallIcon)
                    BarIconButton(MikaIcons.Down, moveDownLabel, onMoveDown, enabled = index < total - 1,
                        modifier = Modifier.testTag("group-down-$index"), tint = c.ink2, iconSize = MikaSize.SmallIcon)
                    Box(Modifier.padding(horizontal = 4.dp).width(0.5.dp).height(16.dp).background(c.hair))
                }
                BarIconButton(MikaIcons.Trash, removeLabel, onRemove,
                    modifier = Modifier.testTag("group-remove-$index"), tint = c.bad, iconSize = MikaSize.SmallIcon)
            }
        }
    }
}

internal fun List<GroupMember>.swapped(i: Int, j: Int): List<GroupMember> {
    if (i !in indices || j !in indices) return this
    return toMutableList().also { it[i] = this[j]; it[j] = this[i] }
}

internal fun availableGroupMemberOptions(
    ui: ModelSetupUi,
    existing: List<GroupMember>,
    query: String = "",
): List<Pair<Provider, List<ModelOption>>> {
    val q = query.trim()
    return ui.providers.mapNotNull { p ->
        val pName = ModelsCopy.providerName(p)
        val providerMatches = q.isNotEmpty() && pName.contains(q, ignoreCase = true)
        val opts = ui.options(p).filter { o ->
            val used = existing.any { m -> ui.configOf(m.configId)?.let { it.providerId == p.id && it.model == o.id } == true }
            !used && (q.isEmpty() || providerMatches || o.id.contains(q, ignoreCase = true))
        }
        if (opts.isEmpty()) null else p to opts
    }
}

private const val ADD_MEMBER_FILTER_FROM = 8

/** 添加成员:列出还没进组的可用模型,按服务商分块展示;超过一定数量时可搜索。 */
@Composable
private fun AddMemberDialog(
    ui: ModelSetupUi, existing: List<GroupMember>, onDismiss: () -> Unit, onAdd: (String, String) -> Unit,
) {
    val c = MikaTheme.colors
    val available = remember(ui.providers, ui.configs, existing) { availableGroupMemberOptions(ui, existing) }
    val hasListedModels = remember(ui.providers, ui.configs) { ui.providers.any { ui.options(it).isNotEmpty() } }
    val showFilter = available.sumOf { it.second.size } > ADD_MEMBER_FILTER_FROM
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = remember(available, filter, ui.providers, ui.configs, existing) {
        if (filter.isBlank()) available else availableGroupMemberOptions(ui, existing, filter)
    }

    MikaDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.imePadding(),
        title = { Text(ModelsCopy.GROUP_ADD_MEMBER) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showFilter) {
                    // 列表在 MikaDialog 的 surface 上,需要回退到 fill 才看得出搜索框轮廓
                    CompositionLocalProvider(LocalPlainList provides false) {
                        SearchField(
                            filter, { filter = it }, ModelsCopy.FILTER_HINT,
                            Modifier.testTag("group-member-filter"),
                            onClear = { filter = "" }, clearTag = "group-member-filter-clear",
                        )
                    }
                }
                when {
                    available.isEmpty() && (ui.providers.isEmpty() || !hasListedModels) -> EmptyNote(ModelsCopy.ROLE_EMPTY)
                    available.isEmpty() -> EmptyNote(ModelsCopy.GROUP_ALL_MEMBERS_ADDED, Modifier.testTag("group-member-all-added"))
                    shown.isEmpty() -> EmptyNote(ModelsCopy.NO_MATCH, Modifier.testTag("group-member-no-match"))
                    else -> Column(
                        Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        shown.forEach { (p, opts) ->
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    ModelsCopy.providerName(p),
                                    Modifier.padding(start = 4.dp, bottom = 6.dp),
                                    style = MikaType.Label,
                                    color = c.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Column(Modifier.fillMaxWidth().clip(MikaShapes.Button).background(c.fill)) {
                                    opts.forEachIndexed { idx, o ->
                                        if (idx > 0) Hairline(start = 14.dp)
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable { onAdd(p.id, o.id) }
                                                .testTag("group-add-option-${p.id}-${o.id}")
                                                .heightIn(min = 48.dp)
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    o.id,
                                                    style = ModelIdStyle,
                                                    color = c.ink,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Box(Modifier.padding(top = 4.dp)) {
                                                    Tags(o, accent = false)
                                                }
                                            }
                                            Icon(
                                                MikaIcons.Plus,
                                                contentDescription = ModelsCopy.ADD,
                                                modifier = Modifier.size(16.dp),
                                                tint = c.accent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(ModelsCopy.CANCEL) } },
    )
}
