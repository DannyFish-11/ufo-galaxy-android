package com.wangzan101.mika.calls.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.mika.R
import com.wangzan101.mika.calls.instructions.CallInstruction
import com.wangzan101.mika.calls.instructions.CallInstructionStore
import com.wangzan101.mika.ui.components.*
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date

internal enum class ExpiryPreset(val tag: String) { Forever("forever"), Tonight("today"), TwoHours("two-hours") }

internal fun ExpiryPreset.expiresAt(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long? = when (this) {
    ExpiryPreset.Forever -> null
    ExpiryPreset.Tonight -> Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    ExpiryPreset.TwoHours -> nowMs + 2 * 60 * 60 * 1_000L
}

/** 已存的有效期对应哪个预设;自定义时间(含早先选的「两小时」)不对应任何一个,保存时原样保留。 */
internal fun expiryPresetOf(expiresAtMs: Long?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): ExpiryPreset? =
    listOf(ExpiryPreset.Forever, ExpiryPreset.Tonight).firstOrNull { it.expiresAt(nowMs, zone) == expiresAtMs }

@Composable
internal fun CallInstructionsScreen(store: CallInstructionStore, onBack: () -> Unit) {
    val rules by store.items.collectAsState()
    val storageError by store.error.collectAsState()
    val scope = rememberCoroutineScope()
    val c = MikaTheme.colors
    var draft by remember { mutableStateOf<CallInstruction?>(null) }
    var deleting by remember { mutableStateOf<CallInstruction?>(null) }
    var saving by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val savedLabel = stringResource(R.string.call_instructions_saved)
    val failedLabel = stringResource(R.string.call_instructions_failed)
    val presets = listOf(
        "delivery" to CallInstruction("", stringResource(R.string.call_instructions_delivery),
            stringResource(R.string.call_instructions_delivery_when), stringResource(R.string.call_instructions_delivery_reply)),
        "business" to CallInstruction("", stringResource(R.string.call_instructions_business),
            stringResource(R.string.call_instructions_business_when), stringResource(R.string.call_instructions_business_reply)),
    )

    fun open(row: CallInstruction) { editorError = null; draft = row }
    fun mutate(action: () -> Unit) {
        scope.launch {
            feedback = withContext(Dispatchers.IO) { runCatching { action(); savedLabel }.getOrElse { failedLabel } }
        }
    }
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    BackHandler {
        when {
            deleting != null -> deleting = null
            draft != null -> if (!saving) draft = null
            else -> onBack()
        }
    }

    PageScaffold(stringResource(R.string.call_instructions_title), onBack,
        Modifier.testTag("call-instructions").imePadding()) {
        PageIntro(stringResource(R.string.call_instructions_intro))
        storageError?.let { NoticeBanner(it.display(), Modifier.padding(bottom = 12.dp)) }
        MikaButton(stringResource(R.string.call_instructions_add), { open(CallInstruction("", "", "", "")) },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-instruction-add"))
        if (storageError == null) feedback?.let {
            if (it == failedLabel) NoticeBanner(it, Modifier.padding(bottom = 12.dp))
            else FooterNote(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = c.ok)
        }
        if (rules.isEmpty()) {
            GroupLabel(stringResource(R.string.call_instructions_presets))
            GroupCard(Modifier.testTag("call-instruction-presets"), note = stringResource(R.string.call_instructions_empty)) {
                presets.forEachIndexed { i, (key, preset) ->
                    ListRow(null, preset.title, preset.situation, first = i == 0, onClick = { open(preset) },
                        modifier = Modifier.testTag("call-instruction-preset-$key")) { RowChevron() }
                }
            }
        }
        rules.forEach { rule ->
            key(rule.id) {
                RuleCard(rule, { value -> mutate { store.setEnabled(rule.id, value) } }, { open(rule) }, { deleting = rule })
            }
        }
    }

    draft?.let { row ->
        InstructionEditor(row, saving, editorError, onChange = { editorError = null },
            onDismiss = { if (!saving) draft = null },
            onSave = { edited ->
                saving = true
                editorError = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { store.save(edited) }.isSuccess }
                    saving = false
                    if (ok) { draft = null; feedback = savedLabel } else editorError = failedLabel
                }
            })
    }
    deleting?.let { target ->
        MikaDialog(onDismissRequest = { deleting = null }, Modifier.testTag("call-instruction-delete-dialog"),
            title = { Text(stringResource(R.string.call_instructions_delete)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (target.title.isNotBlank()) Text(target.title, style = MikaType.BodyStrong, color = c.ink)
                    Text(stringResource(R.string.call_instructions_delete_confirm))
                }
            },
            confirmButton = {
                TextButton({ deleting = null; mutate { store.remove(target.id) } }, Modifier.testTag("call-instruction-delete-confirm")) {
                    Text(stringResource(R.string.call_instructions_delete), color = c.bad)
                }
            },
            dismissButton = {
                TextButton({ deleting = null }, Modifier.testTag("call-instruction-delete-cancel")) {
                    Text(stringResource(R.string.call_instructions_cancel))
                }
            })
    }
}

@Composable
private fun RuleCard(rule: CallInstruction, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = MikaTheme.colors
    val expired = rule.expiresAtMs?.let { it <= System.currentTimeMillis() } == true
    val ink = if (rule.enabled && !expired) c.ink else c.ink2
    val action = MikaType.Body.copy(fontWeight = FontWeight.Medium)
    MikaCard(Modifier.padding(bottom = 12.dp).testTag("call-instruction-card-${rule.id}")) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(rule.title, style = MikaType.BodyStrong, color = ink)
                    Text(rule.situation, style = MikaType.Caption, color = c.ink3)
                }
                MikaSwitch(rule.enabled, onToggle,
                    Modifier.testTag("call-instruction-toggle-${rule.id}").semantics { contentDescription = rule.title })
            }
            rule.expiresAtMs?.let { ExpiryLine(it) }
            SelectionContainer {
                Text(rule.response, Modifier.fillMaxWidth().background(c.fill, MikaShapes.Chip)
                    .padding(horizontal = 12.dp, vertical = 10.dp), style = MikaType.Body, color = ink)
            }
        }
        Hairline(start = 0.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onEdit, Modifier.testTag("call-instruction-edit-${rule.id}")) {
                Text(stringResource(R.string.call_instructions_edit), style = action, color = c.ink)
            }
            TextButton(onDelete, Modifier.testTag("call-instruction-delete-${rule.id}")) {
                Text(stringResource(R.string.call_instructions_delete), style = action, color = c.bad)
            }
        }
    }
}

/** 到期时间一行:没到期是时钟图标,到期了换成「已过期」胶囊。规则卡片和编辑弹窗共用。 */
@Composable
private fun ExpiryLine(expiresAtMs: Long, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val locale = LocalConfiguration.current.locales[0]
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (expiresAtMs <= System.currentTimeMillis()) StatusPill(stringResource(R.string.call_instructions_expired), PillTone.Warn)
        else Icon(MikaIcons.Clock, null, Modifier.size(14.dp), tint = c.ink3)
        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(expiresAtMs)),
            style = MikaType.Hint, color = c.ink3)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstructionEditor(
    row: CallInstruction, saving: Boolean, saveError: String?,
    onChange: () -> Unit, onDismiss: () -> Unit, onSave: (CallInstruction) -> Unit,
) {
    val c = MikaTheme.colors
    var title by remember(row) { mutableStateOf(row.title) }
    var situation by remember(row) { mutableStateOf(row.situation) }
    var response by remember(row) { mutableStateOf(row.response) }
    var expiry by remember(row) { mutableStateOf(row.expiresAtMs) }
    var preset by remember(row) { mutableStateOf(expiryPresetOf(row.expiresAtMs, System.currentTimeMillis())) }
    val tooLong = response.length > 800
    MikaDialog(onDismissRequest = onDismiss, Modifier.imePadding().testTag("call-instruction-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(stringResource(if (row.id.isBlank()) R.string.call_instructions_add else R.string.call_instructions_edit)) },
        text = {
            val titleFocus = remember { FocusRequester() }
            val window = LocalWindowInfo.current
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(row, window) {
                // A text field can take focus before the dialog owns the IME window.
                snapshotFlow { window.isWindowFocused }.first { it }
                titleFocus.requestFocus()
                withFrameNanos { }
                keyboard?.show()
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MikaTextField(title, { title = it.take(64); onChange() }, Modifier.focusRequester(titleFocus).testTag("call-instruction-title-input"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_instructions_heading)) }, singleLine = true)
                MikaTextField(situation, { situation = it.take(200); onChange() }, Modifier.testTag("call-instruction-situation-input"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_instructions_situation)) }, maxLines = 3)
                MikaTextField(response, { response = it; onChange() }, Modifier.testTag("call-instruction-response-input"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_instructions_response)) },
                    supportingText = { Text("${response.length} / 800") }, isError = tooLong, minLines = 3, maxLines = 7)
                if (tooLong) Text(stringResource(R.string.call_instructions_review_limit), style = MikaType.Hint, color = c.bad)
                Text(stringResource(R.string.call_instructions_expiry), style = MikaType.Label, color = c.ink2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpiryPreset.entries.forEach { p ->
                        val label = when (p) {
                            ExpiryPreset.Forever -> R.string.call_instructions_forever
                            ExpiryPreset.Tonight -> R.string.call_instructions_today
                            ExpiryPreset.TwoHours -> R.string.call_instructions_two_hours
                        }
                        SelectChip(stringResource(label), preset == p,
                            { preset = p; expiry = p.expiresAt(System.currentTimeMillis()); onChange() },
                            Modifier.testTag("call-instruction-expiry-${p.tag}"), small = true, enabled = !saving)
                    }
                }
                expiry?.let { ExpiryLine(it, Modifier.testTag("call-instruction-expiry-preview")) }
                saveError?.let { Text(it, Modifier.testTag("call-instruction-save-error"), style = MikaType.Hint, color = c.bad) }
            }
        },
        confirmButton = {
            TextButton({ onSave(row.copy(title = title, situation = situation, response = response, expiresAtMs = expiry)) },
                Modifier.testTag("call-instruction-save"),
                enabled = !saving && title.isNotBlank() && situation.isNotBlank() && response.isNotBlank() && !tooLong) {
                Text(stringResource(R.string.call_instructions_save))
            }
        },
        dismissButton = {
            TextButton(onDismiss, Modifier.testTag("call-instruction-cancel"), enabled = !saving) {
                Text(stringResource(R.string.call_instructions_cancel))
            }
        })
}
