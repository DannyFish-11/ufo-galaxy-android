package com.wangzan101.mika.settings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.EnvVarStore
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import java.util.Locale

internal const val ENV_VAR_MASK = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"

internal fun formatEnvVarDisplayValue(value: String, revealed: Boolean): String = when {
    value.isEmpty() -> ""
    revealed -> value
    else -> ENV_VAR_MASK
}

internal fun toggleRevealedKey(revealedKeys: Set<String>, key: String): Set<String> =
    if (key in revealedKeys) revealedKeys - key else revealedKeys + key

internal fun sortedEnvVarEntries(vars: Map<String, String>): List<Map.Entry<String, String>> =
    vars.entries.sortedWith(compareBy({ it.key.lowercase(Locale.ROOT) }, { it.key }))

internal data class EnvVarDraftValidation(
    val trimmedName: String,
    val invalidName: Boolean,
    val willOverwrite: Boolean,
    val canSave: Boolean,
)

internal fun validateEnvVarDraft(
    rawName: String,
    value: String,
    existingKeys: Set<String>,
    originalName: String? = null,
): EnvVarDraftValidation {
    val trimmed = rawName.trim()
    val invalid = trimmed.any { it == '=' || it == '\n' || it == '\r' || it == '\u0000' }
    val willOverwrite = trimmed.isNotEmpty() && !invalid && trimmed != originalName && trimmed in existingKeys
    val canSave = trimmed.isNotEmpty() && !invalid && value.isNotEmpty()
    return EnvVarDraftValidation(
        trimmedName = trimmed,
        invalidName = invalid,
        willOverwrite = willOverwrite,
        canSave = canSave,
    )
}

private sealed interface EnvVarEditorMode {
    data object Add : EnvVarEditorMode
    data class Edit(val originalName: String, val originalValue: String) : EnvVarEditorMode
}

/** 设置 › 环境变量:插件脚本(如 translate)读的名字=值键值对;增删改,空值即删除。 */
@Composable
fun EnvVarSettingsScreen(store: EnvVarStore, onBack: () -> Unit) {
    remember(store) { store.all() }
    val vars by store.changes.collectAsState()
    val entries = remember(vars) { sortedEnvVarEntries(vars) }
    var editor by remember { mutableStateOf<EnvVarEditorMode?>(null) }
    var deletingKey by remember { mutableStateOf<String?>(null) }
    var revealedKeys by remember { mutableStateOf(emptySet<String>()) }

    PageScaffold(stringResource(R.string.env_vars_title), onBack) {
        if (entries.isEmpty()) {
            StateCard(
                icon = MikaIcons.Code,
                title = stringResource(R.string.env_vars_empty),
                subtitle = stringResource(R.string.env_vars_empty_sub),
                modifier = Modifier.testTag("env-vars-empty"),
            )
            MikaButton(
                text = stringResource(R.string.env_vars_add),
                onClick = { editor = EnvVarEditorMode.Add },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .testTag("env-vars-add"),
                size = ButtonSize.Medium,
            )
        } else {
            GroupLabel("${stringResource(R.string.env_vars_title)} · ${entries.size}")
            GroupCard {
                entries.forEachIndexed { index, (name, value) ->
                    EnvVarRow(
                        name = name,
                        value = value,
                        revealed = name in revealedKeys,
                        first = index == 0,
                        onToggleReveal = { revealedKeys = toggleRevealedKey(revealedKeys, name) },
                        onEdit = { editor = EnvVarEditorMode.Edit(name, value) },
                        onDelete = { deletingKey = name },
                    )
                }
            }
            MikaButton(
                text = stringResource(R.string.env_vars_add),
                onClick = { editor = EnvVarEditorMode.Add },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .testTag("env-vars-add"),
                size = ButtonSize.Medium,
            )
            FooterNote(stringResource(R.string.env_vars_empty_sub))
        }
    }

    editor?.let { mode ->
        EnvVarEditorDialog(
            mode = mode,
            existingKeys = vars.keys,
            onSave = { name, value, previousName ->
                store.set(name, value, previousKey = previousName)
                revealedKeys = revealedKeys - setOfNotNull(previousName, name)
                editor = null
            },
            onDismiss = { editor = null },
        )
    }

    deletingKey?.let { keyToDelete ->
        EnvVarDeleteDialog(
            name = keyToDelete,
            onConfirm = {
                store.remove(keyToDelete)
                revealedKeys = revealedKeys - keyToDelete
                deletingKey = null
            },
            onDismiss = { deletingKey = null },
        )
    }
}

@Composable
private fun EnvVarRow(
    name: String,
    value: String,
    revealed: Boolean,
    first: Boolean,
    onToggleReveal: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = MikaTheme.colors
    val displayValue = formatEnvVarDisplayValue(value, revealed)
    val revealLabel = stringResource(if (revealed) R.string.hide else R.string.show)
    val editLabel = stringResource(R.string.env_vars_edit)
    val deleteLabel = stringResource(R.string.confirm_delete)
    val hiddenLabel = stringResource(R.string.env_vars_value_hidden)

    if (!first) Hairline(start = 16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MikaSize.RowMin)
            .padding(end = 6.dp)
            .testTag("env-var-row-$name"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = MikaSize.RowMin)
                .clickable(role = Role.Button, onClickLabel = editLabel, onClick = onEdit)
                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            Text(
                name,
                style = MikaType.Body.copy(fontFamily = FontFamily.Monospace),
                color = c.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (displayValue.isNotEmpty()) {
                Text(
                    displayValue,
                    modifier = Modifier
                        .then(if (revealed) Modifier else Modifier.semantics { contentDescription = hiddenLabel })
                        .testTag("env-var-value-$name"),
                    style = if (revealed) MikaType.Caption.copy(fontFamily = FontFamily.Monospace) else MikaType.Caption,
                    color = if (revealed) c.ink2 else c.ink3,
                    maxLines = if (revealed) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BarIconButton(
                if (revealed) MikaIcons.EyeOff else MikaIcons.Eye,
                revealLabel,
                onToggleReveal,
                modifier = Modifier.testTag("env-var-reveal-$name"),
                tint = if (revealed) c.accent else c.ink3,
                iconSize = MikaSize.TileIcon,
            )
            BarIconButton(
                MikaIcons.Edit,
                editLabel,
                onEdit,
                modifier = Modifier.testTag("env-var-edit-$name"),
                tint = c.ink3,
                iconSize = MikaSize.TileIcon,
            )
            BarIconButton(
                MikaIcons.Trash,
                deleteLabel,
                onDelete,
                modifier = Modifier.testTag("env-var-delete-$name"),
                tint = c.ink3,
                iconSize = MikaSize.TileIcon,
            )
        }
    }
}

@Composable
private fun EnvVarEditorDialog(
    mode: EnvVarEditorMode,
    existingKeys: Set<String>,
    onSave: (name: String, value: String, previousName: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val originalName = (mode as? EnvVarEditorMode.Edit)?.originalName
    val initialValue = (mode as? EnvVarEditorMode.Edit)?.originalValue.orEmpty()
    var name by remember(mode) { mutableStateOf(originalName.orEmpty()) }
    var value by remember(mode) { mutableStateOf(initialValue) }
    val validation = validateEnvVarDraft(name, value, existingKeys, originalName)

    MikaDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (mode is EnvVarEditorMode.Edit) R.string.env_vars_edit else R.string.env_vars_add,
                ),
            )
        },
        text = {
            KeyboardDismissArea {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MikaTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .keepsKeyboard()
                            .testTag("env-var-dialog-name"),
                        textStyle = MikaType.Body.copy(fontFamily = FontFamily.Monospace),
                        label = { Text(stringResource(R.string.env_vars_name)) },
                        placeholder = {
                            Text(
                                stringResource(R.string.env_vars_name_placeholder),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        isError = validation.invalidName,
                        supportingText = when {
                            validation.invalidName -> ({ Text(stringResource(R.string.env_vars_name_invalid)) })
                            validation.willOverwrite -> ({ Text(stringResource(R.string.env_vars_overwrite_hint)) })
                            else -> null
                        },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    MikaTextField(
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .keepsKeyboard()
                            .testTag("env-var-dialog-value"),
                        textStyle = MikaType.Body.copy(fontFamily = FontFamily.Monospace),
                        label = { Text(stringResource(R.string.env_vars_value)) },
                        secret = true,
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(validation.trimmedName, value, originalName) },
                enabled = validation.canSave,
                modifier = Modifier.testTag("env-var-dialog-confirm"),
            ) {
                Text(stringResource(if (mode is EnvVarEditorMode.Edit) R.string.save else R.string.add))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("env-var-dialog-cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}

@Composable
private fun EnvVarDeleteDialog(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.env_vars_delete_title)) },
        text = { Text(stringResource(R.string.env_vars_delete_body, name)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("env-var-delete-confirm"),
            ) {
                Text(stringResource(R.string.confirm_delete), color = MikaTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("env-var-delete-cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
