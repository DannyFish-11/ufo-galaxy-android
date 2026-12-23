package com.wangzan101.mika.calls.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.mika.R
import com.wangzan101.mika.calls.persona.CallPersonaConfig
import com.wangzan101.mika.calls.persona.CallPersonaStore
import com.wangzan101.mika.calls.persona.OwnerItem
import com.wangzan101.mika.calls.persona.PersonaCard
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.NoticeBanner
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 通话人设:总开关和两个说话方式开关、怎么称呼你、人设卡(选一张在用)、机主资料(逐项开关)。
 * 人设和资料只用于中文电话;卡和资料项的内容是给模型的中文提示词材料,界面文字走字符串资源。
 */

/** AI 电话接听页入口行的摘要:没用人设时写「不用人设」,用着时写在用的卡名。 */
@Composable
internal fun personaSummary(cfg: CallPersonaConfig): String =
    if (cfg.enabled) cfg.card.name else stringResource(R.string.call_persona_none)

@Composable
internal fun CallPersonaScreen(store: CallPersonaStore, onBack: () -> Unit) {
    val cfg by store.state.collectAsState()
    val loadFailed by store.loadFailed.collectAsState()
    val scope = rememberCoroutineScope()
    var editingCard by remember { mutableStateOf<PersonaCard?>(null) }
    var cardActions by remember { mutableStateOf<PersonaCard?>(null) }
    var editingOwner by remember { mutableStateOf<Pair<Int?, OwnerItem>?>(null) }
    var editingName by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val failedLabel = stringResource(R.string.call_persona_save_failed)
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    BackHandler {
        when {
            saving -> Unit
            editingCard != null -> editingCard = null
            editingOwner != null -> editingOwner = null
            editingName -> editingName = false
            else -> onBack()
        }
    }

    /** 存一次;成功时 [done] 关掉对应的弹窗,失败时页面上提示。 */
    fun run(done: () -> Unit = {}, action: () -> Unit) {
        saving = true
        error = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(action).isSuccess }
            saving = false
            if (ok) done() else error = failedLabel
        }
    }
    val editable = !loadFailed && !saving

    PageScaffold(stringResource(R.string.call_persona_title), onBack, Modifier.testTag("call-persona").imePadding()) {
        PageIntro(stringResource(R.string.call_persona_intro))
        if (loadFailed) NoticeBanner(stringResource(R.string.call_persona_load_failed), Modifier.padding(bottom = 12.dp))
        if (editingCard == null && editingOwner == null && !editingName) {
            error?.let { NoticeBanner(it, Modifier.padding(bottom = 12.dp)) }
        }

        GroupCard {
            ListRow(MikaIcons.Person, stringResource(R.string.call_persona_owner_name), first = true,
                detail = cfg.ownerName.ifBlank { stringResource(R.string.call_persona_owner_name_empty) },
                onClick = if (editable) ({ error = null; editingName = true }) else null,
                modifier = Modifier.testTag("call-persona-owner-name")) { RowChevron() }
        }

        // 选一张就是用它;第一张「不用人设」就是不按人设说话。改、删卡在每行右边
        GroupLabel(stringResource(R.string.call_persona_cards))
        GroupCard(Modifier.testTag("call-persona-cards"), note = stringResource(R.string.call_persona_honest)) {
            RadioRow(stringResource(R.string.call_persona_none), selected = !cfg.enabled, first = true, enabled = editable,
                subtitle = stringResource(R.string.call_persona_none_sub),
                onClick = { if (cfg.enabled) run { store.update { it.copy(enabled = false) } } },
                modifier = Modifier.testTag("call-persona-none"))
            cfg.personas.forEach { card ->
                key(card.id) {
                    val who = card.who.replace('\n', ' ').let { if (it.length > 32) it.take(32) + "…" else it }
                    RadioRow(card.name, selected = cfg.enabled && card.id == cfg.card.id, enabled = editable, subtitle = who,
                        onClick = { run { store.update { it.copy(enabled = true, activeId = card.id) } } },
                        modifier = Modifier.testTag("call-persona-card-${card.id}")) {
                        IconButton(onClick = { error = null; cardActions = card }, enabled = editable,
                            modifier = Modifier.testTag("call-persona-card-edit-${card.id}")) {
                            Icon(MikaIcons.Edit, stringResource(R.string.call_persona_card_edit), tint = MikaTheme.colors.ink3)
                        }
                    }
                }
            }
        }
        MikaButton(stringResource(R.string.call_persona_card_add),
            { error = null; editingCard = PersonaCard("", "", "") },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-persona-card-add"),
            enabled = editable && cfg.personas.size < CallPersonaStore.MAX_CARDS)

        GroupLabel(stringResource(R.string.call_persona_profile))
        GroupCard(Modifier.testTag("call-persona-profile"), note = stringResource(R.string.call_persona_profile_note)) {
            cfg.owner.forEachIndexed { i, item ->
                ListRow(null, item.key, item.value.ifBlank { stringResource(R.string.call_persona_profile_empty) }, first = i == 0,
                    titleMaxLines = 1, onClick = if (editable) ({ error = null; editingOwner = i to item }) else null,
                    modifier = Modifier.testTag("call-persona-profile-$i")) {
                    MikaSwitch(item.on, { on -> run { store.saveOwner(i, item.copy(on = on)) } }, enabled = editable)
                }
            }
        }
        MikaButton(stringResource(R.string.call_persona_profile_add),
            { error = null; editingOwner = null to OwnerItem("", "", true) },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-persona-profile-add"),
            enabled = editable && cfg.owner.size < CallPersonaStore.MAX_OWNER_ITEMS)
    }

    cardActions?.let { card ->
        val actions = buildList {
            add(SheetAction(stringResource(R.string.call_persona_card_edit), MikaIcons.Edit) { cardActions = null; editingCard = card })
            if (cfg.personas.size > 1) add(SheetAction(stringResource(R.string.call_persona_card_delete), MikaIcons.Trash, destructive = true) {
                cardActions = null
                run { store.deleteCard(card.id) }
            })
        }
        ActionSheet(card.name, actions, onDismiss = { cardActions = null })
    }
    editingCard?.let { card ->
        CardEditor(card, saving, error, onChange = { error = null }, onDismiss = { if (!saving) editingCard = null },
            onSave = { edited -> run({ editingCard = null }) { store.saveCard(edited) } })
    }
    editingOwner?.let { (index, item) ->
        OwnerEditor(item, isNew = index == null, saving, error, onChange = { error = null },
            onDismiss = { if (!saving) editingOwner = null },
            onSave = { edited -> run({ editingOwner = null }) { store.saveOwner(index, edited) } },
            onDelete = index?.let { i -> { run({ editingOwner = null }) { store.deleteOwner(i) } } })
    }
    if (editingName) {
        OwnerNameEditor(cfg.ownerName, saving, error, onChange = { error = null }, onDismiss = { if (!saving) editingName = false },
            onSave = { name -> run({ editingName = false }) { store.update { it.copy(ownerName = name) } } })
    }
}

@Composable
private fun CardEditor(
    card: PersonaCard, saving: Boolean, saveError: String?, onChange: () -> Unit, onDismiss: () -> Unit, onSave: (PersonaCard) -> Unit,
) {
    val c = MikaTheme.colors
    var name by remember(card) { mutableStateOf(card.name) }
    var who by remember(card) { mutableStateOf(card.who) }
    var examples by remember(card) { mutableStateOf(card.examples) }
    var hear by remember(card) { mutableStateOf(card.hear) }
    var wait by remember(card) { mutableStateOf(card.wait) }
    var whoami by remember(card) { mutableStateOf(card.whoami) }
    var thinking by remember(card) { mutableStateOf(card.thinking) }
    var okay by remember(card) { mutableStateOf(card.okay) }
    MikaDialog(onDismissRequest = onDismiss, Modifier.imePadding().testTag("call-persona-card-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(stringResource(if (card.id.isBlank()) R.string.call_persona_card_add else R.string.call_persona_card_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.call_persona_card_note), style = MikaType.Hint, color = c.ink3)
                @Composable fun field(value: String, set: (String) -> Unit, label: Int, max: Int, tag: String, lines: Int = 1) =
                    MikaTextField(value, { set(it.take(max)); onChange() }, Modifier.testTag("call-persona-card-$tag"),
                        enabled = !saving, label = { Text(stringResource(label)) },
                        singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines + 4)
                field(name, { name = it }, R.string.call_persona_card_name, CallPersonaStore.MAX_NAME_CHARS, "name")
                field(who, { who = it }, R.string.call_persona_card_who, CallPersonaStore.MAX_WHO_CHARS, "who", lines = 3)
                field(examples, { examples = it }, R.string.call_persona_card_examples, CallPersonaStore.MAX_EXAMPLES_CHARS, "examples", lines = 4)
                Text(stringResource(R.string.call_persona_card_lines), style = MikaType.Label, color = c.ink2)
                field(hear, { hear = it }, R.string.call_persona_card_hear, CallPersonaStore.MAX_LINE_CHARS, "hear")
                field(wait, { wait = it }, R.string.call_persona_card_wait, CallPersonaStore.MAX_LINE_CHARS, "wait")
                field(whoami, { whoami = it }, R.string.call_persona_card_whoami, CallPersonaStore.MAX_LINE_CHARS, "whoami")
                field(thinking, { thinking = it }, R.string.call_persona_card_thinking, CallPersonaStore.MAX_LINE_CHARS, "thinking")
                field(okay, { okay = it }, R.string.call_persona_card_okay, CallPersonaStore.MAX_LINE_CHARS, "okay")
                saveError?.let { Text(it, style = MikaType.Hint, color = c.bad) }
            }
        },
        confirmButton = {
            TextButton({ onSave(card.copy(name = name, who = who, examples = examples, hear = hear, wait = wait,
                whoami = whoami, thinking = thinking, okay = okay)) },
                Modifier.testTag("call-persona-card-save"), enabled = !saving && name.isNotBlank() && who.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun OwnerEditor(
    item: OwnerItem, isNew: Boolean, saving: Boolean, saveError: String?, onChange: () -> Unit,
    onDismiss: () -> Unit, onSave: (OwnerItem) -> Unit, onDelete: (() -> Unit)?,
) {
    val c = MikaTheme.colors
    var key by remember(item) { mutableStateOf(item.key) }
    var value by remember(item) { mutableStateOf(item.value) }
    MikaDialog(onDismissRequest = onDismiss, Modifier.imePadding().testTag("call-persona-profile-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(stringResource(if (isNew) R.string.call_persona_profile_add else R.string.call_persona_profile_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MikaTextField(key, { key = it.take(CallPersonaStore.MAX_KEY_CHARS); onChange() }, Modifier.testTag("call-persona-profile-key"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_persona_profile_key)) }, singleLine = true)
                MikaTextField(value, { value = it.take(CallPersonaStore.MAX_VALUE_CHARS); onChange() },
                    Modifier.testTag("call-persona-profile-value"), enabled = !saving,
                    label = { Text(stringResource(R.string.call_persona_profile_value)) }, minLines = 1, maxLines = 4)
                saveError?.let { Text(it, style = MikaType.Hint, color = c.bad) }
                if (onDelete != null) TextButton(onDelete, Modifier.testTag("call-persona-profile-delete"), enabled = !saving) {
                    Text(stringResource(R.string.call_persona_profile_delete), color = c.bad)
                }
            }
        },
        confirmButton = {
            TextButton({ onSave(item.copy(key = key, value = value)) }, Modifier.testTag("call-persona-profile-save"),
                enabled = !saving && key.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun OwnerNameEditor(
    current: String, saving: Boolean, saveError: String?, onChange: () -> Unit, onDismiss: () -> Unit, onSave: (String) -> Unit,
) {
    val c = MikaTheme.colors
    var name by remember(current) { mutableStateOf(current) }
    MikaDialog(onDismissRequest = onDismiss, Modifier.imePadding().testTag("call-persona-owner-name-editor"),
        title = { Text(stringResource(R.string.call_persona_owner_name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.call_persona_owner_name_note), style = MikaType.Hint, color = c.ink3)
                MikaTextField(name, { name = it.take(CallPersonaStore.MAX_NAME_CHARS); onChange() },
                    Modifier.testTag("call-persona-owner-name-field"), enabled = !saving, singleLine = true)
                saveError?.let { Text(it, style = MikaType.Hint, color = c.bad) }
            }
        },
        confirmButton = {
            TextButton({ onSave(name) }, Modifier.testTag("call-persona-owner-name-save"), enabled = !saving) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) } },
    )
}
