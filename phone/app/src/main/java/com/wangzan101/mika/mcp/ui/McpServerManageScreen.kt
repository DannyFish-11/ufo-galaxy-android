package com.wangzan101.mika.mcp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.settings.McpServerConfig
import com.wangzan101.mika.settings.McpServerStore
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.openInSystemBrowser
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.launch

/** 设置 › MCP 服务器 › 服务管理:查看真实工具、启停、重新测试、重新授权、替换凭据、删除。 */
@Composable
fun McpServerManageScreen(
    store: McpServerStore,
    connector: McpConnectorState,
    config: McpServerConfig,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val langTag = remember(context) { AppLanguage.resolved(context).tag ?: "en" }
    val logos = remember(context) { McpLogos.load(context) }
    val servers by store.servers.collectAsState()
    val savedTokenIds by store.savedTokenIds.collectAsState()
    val health by store.health.collectAsState()
    val current = servers.firstOrNull { it.id == config.id } ?: config
    val state = health[current.id]
    val scope = rememberCoroutineScope()
    val c = MikaTheme.colors

    var showTools by remember(current.id) { mutableStateOf(false) }
    var replacing by remember(current.id) { mutableStateOf(false) }
    var confirmingClearToken by remember(current.id) { mutableStateOf(false) }
    var confirmingDelete by remember(current.id) { mutableStateOf(false) }
    var testing by remember(current.id) { mutableStateOf(false) }
    var signingIn by remember(current.id) { mutableStateOf(false) }
    var actionFeedback by remember(current.id) { mutableStateOf<Pair<String, Boolean>?>(null) }

    val isPreset = current.presetSnapshot != null
    val isOAuth = current.auth == "oauth"
    val secretFields = current.presetSnapshot?.fields?.filter { it.secret }.orEmpty()
    val isCustomToken = !isPreset && current.transport != "stdio" && current.auth == "token"
    val hasCredentials = secretFields.isNotEmpty() || isCustomToken
    val hasSavedToken = isCustomToken && current.id in savedTokenIds
    val address = if (current.transport == "stdio") current.command else current.url
    val (icon, brandTile) = mcpServerIcon(current, logos)
    val savedLabel = stringResource(R.string.models_key_saved)
    val busy = testing || signingIn

    fun saveCredentials(change: () -> Unit): Boolean = try {
        change()
        true
    } catch (_: java.io.IOException) {
        actionFeedback = context.getString(R.string.device_access_save_failed) to true
        false
    }

    fun runTest() {
        if (busy) return
        testing = true
        actionFeedback = null
        scope.launch {
            try {
                val result = store.test(current)
                result.onFailure { err ->
                    if (store.health.value[current.id]?.ok != false) {
                        actionFeedback = (err.message ?: err.javaClass.simpleName) to true
                    }
                }
            } finally {
                testing = false
            }
        }
    }

    val statusTitle = when {
        testing -> stringResource(R.string.mcp_servers_testing)
        signingIn -> stringResource(R.string.mcp_servers_signing_in)
        state != null && !state.ok -> stringResource(R.string.mcp_servers_status_fail, state.message.orEmpty())
        !current.enabled -> stringResource(R.string.state_off)
        state?.ok == true -> stringResource(R.string.mcp_servers_status_ok, state.tools.size)
        else -> stringResource(R.string.state_on)
    }
    val statusColor = if (!busy && state != null && !state.ok) c.bad else Color.Unspecified
    val statusTone = when {
        !busy && state != null && !state.ok -> TileTone.Bad
        !busy && current.enabled && state?.ok == true -> TileTone.Ok
        else -> TileTone.Neutral
    }

    PageScaffold(current.name, onBack, viewportModifier = Modifier.imePadding()) {
        GroupCard {
            ListRow(
                icon = icon,
                title = statusTitle,
                subtitle = address.takeIf { it.isNotBlank() },
                first = true,
                titleColor = statusColor,
                tone = statusTone,
                brandTile = brandTile,
            ) {
                MikaSwitch(current.enabled, { on -> store.setEnabled(current.id, on) })
            }
        }

        McpToolsFoldCard(
            expanded = showTools,
            onToggle = {
                val opening = !showTools
                showTools = opening
                if (opening && state == null && !busy) {
                    runTest()
                }
            },
            tools = if (state?.ok == true) state.tools else null,
            loading = testing,
            error = if (state != null && !state.ok) state.message.orEmpty() else actionFeedback?.takeIf { it.second }?.first,
            onRetry = ::runTest,
        )

        GroupCard {
            ListRow(
                MikaIcons.Refresh,
                stringResource(R.string.mcp_manage_test),
                first = true,
                onClick = if (busy) null else ::runTest,
            ) {
                if (testing) RowValue(stringResource(R.string.mcp_servers_testing)) else RowChevron()
            }
            if (isOAuth) {
                ListRow(
                    MikaIcons.Key,
                    stringResource(R.string.mcp_manage_reauthorize),
                    onClick = if (busy) null else ({
                        signingIn = true
                        actionFeedback = null
                        scope.launch {
                            try {
                                val authResult = store.authorize(current) { link -> openInSystemBrowser(context, link) }
                                authResult.fold(
                                    onSuccess = {
                                        val testResult = store.test(current)
                                        testResult.onFailure { err ->
                                            if (store.health.value[current.id]?.ok != false) {
                                                actionFeedback = (err.message ?: err.javaClass.simpleName) to true
                                            }
                                        }
                                    },
                                    onFailure = { err ->
                                        actionFeedback = (err.message ?: err.javaClass.simpleName) to true
                                    },
                                )
                            } finally {
                                signingIn = false
                            }
                        }
                    }),
                ) {
                    if (signingIn) RowValue(stringResource(R.string.mcp_servers_signing_in)) else RowChevron()
                }
            }
            if (hasCredentials) {
                ListRow(
                    MikaIcons.Key,
                    stringResource(R.string.mcp_manage_replace),
                    onClick = if (busy) null else ({ replacing = true }),
                ) { RowChevron() }
            }
            if (!isPreset) {
                ListRow(
                    MikaIcons.Edit,
                    stringResource(R.string.mcp_manage_edit),
                    onClick = if (busy) null else onEdit,
                ) { RowChevron() }
            }
        }

        actionFeedback?.let { (text, isError) ->
            FooterNote(text, color = if (isError) c.bad else c.ok)
        }

        GroupCard {
            if (hasSavedToken) {
                ListRow(
                    MikaIcons.Close,
                    stringResource(R.string.mcp_manage_clear_token),
                    titleColor = c.bad,
                    tone = TileTone.Bad,
                    first = true,
                    onClick = if (busy) null else ({ confirmingClearToken = true }),
                    modifier = Modifier.testTag("mcp-manage-clear-token"),
                )
            }
            ListRow(
                MikaIcons.Trash,
                stringResource(R.string.mcp_servers_delete),
                titleColor = c.bad,
                tone = TileTone.Bad,
                first = !hasSavedToken,
                onClick = { confirmingDelete = true },
            )
        }
    }

    if (replacing && hasCredentials) {
        var secretValues by remember(current.id) { mutableStateOf(secretFields.associate { it.id to "" }) }
        var token by remember(current.id) { mutableStateOf("") }
        var saveFailed by remember(current.id) { mutableStateOf(false) }
        val hasInput = mcpReplaceCredentialCanSave(secretFields.size, secretValues, token)
        MikaDialog(
            onDismissRequest = { replacing = false },
            title = { Text(stringResource(R.string.mcp_manage_replace)) },
            text = {
                KeyboardDismissArea {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (secretFields.isNotEmpty()) {
                            secretFields.forEach { field ->
                                McpFieldBox(
                                    label = field.label.resolve(langTag),
                                    value = secretValues[field.id].orEmpty(),
                                    onValueChange = { v -> secretValues = secretValues + (field.id to v) },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    placeholder = field.help?.resolve(langTag),
                                    secret = true,
                                )
                            }
                        } else {
                            McpFieldBox(
                                label = stringResource(R.string.mcp_token),
                                value = token,
                                onValueChange = { token = it },
                                containerModifier = Modifier.fillMaxWidth(),
                                secret = true,
                            )
                        }
                        Text(
                            stringResource(if (saveFailed) R.string.device_access_save_failed else mcpReplaceCredentialHintRes(secretFields.size)),
                            style = MikaType.Hint,
                            color = if (saveFailed) c.bad else c.ink3,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val saved = saveCredentials {
                            if (secretFields.isNotEmpty()) connector.replaceSecrets(current, secretValues)
                            else if (token.isNotBlank()) store.setToken(current.id, token)
                        }
                        saveFailed = !saved
                        if (!saved) return@TextButton
                        replacing = false
                        showTools = false
                        actionFeedback = savedLabel to false
                    },
                    enabled = hasInput,
                ) {
                    Text(stringResource(R.string.mcp_servers_save))
                }
            },
            dismissButton = {
                TextButton({ replacing = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (confirmingClearToken && hasSavedToken) {
        MikaDialog(
            onDismissRequest = { confirmingClearToken = false },
            title = { Text(stringResource(R.string.mcp_clear_token_title)) },
            text = { Text(stringResource(R.string.mcp_clear_token_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingClearToken = false
                        if (saveCredentials { store.clearToken(current.id) }) {
                            replacing = false
                            showTools = false
                            actionFeedback = null
                        }
                    },
                    modifier = Modifier.testTag("mcp-clear-token-confirm"),
                ) { Text(stringResource(R.string.clear), color = c.bad) }
            },
            dismissButton = {
                TextButton({ confirmingClearToken = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (confirmingDelete) {
        McpDeleteDialog(
            serverName = current.name,
            onConfirm = {
                confirmingDelete = false
                if (saveCredentials { store.remove(current.id) }) onDeleted()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

/**
 * 更换凭据弹窗的提示文案资源：
 * - 多密钥字段预设（> 1 项）允许只填其中一项、其余留空保留当前值；
 * - 单字段场景（自定义令牌或单密钥预设）需输入新值后才启用保存，避免与禁用态矛盾。
 */
internal fun mcpReplaceCredentialHintRes(secretFieldCount: Int): Int =
    if (secretFieldCount > 1) R.string.mcp_manage_replace_hint else R.string.mcp_manage_replace_single_hint

/** 更换凭据弹窗的保存按钮启用条件：至少一项输入非空。 */
internal fun mcpReplaceCredentialCanSave(
    secretFieldCount: Int,
    secretValues: Map<String, String>,
    token: String,
): Boolean = if (secretFieldCount > 0) {
    secretValues.values.any { it.isNotBlank() }
} else {
    token.isNotBlank()
}
