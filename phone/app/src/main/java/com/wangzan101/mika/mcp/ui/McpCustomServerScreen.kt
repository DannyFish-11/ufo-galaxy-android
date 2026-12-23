package com.wangzan101.mika.mcp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.McpServerConfig
import com.wangzan101.mika.settings.McpServerStore
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FoldRow
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.openInSystemBrowser
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaSpace
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.launch
import java.util.UUID

/** 设置 › MCP 服务器 › 自定义服务器:完整自定义 HTTP/SSE/stdio,含多请求头与折叠的高级数值项。 */
@Composable
fun McpCustomServerScreen(
    store: McpServerStore,
    initial: McpServerConfig?,
    onSaved: () -> Unit,
    onBack: () -> Unit,
    onDeleted: (() -> Unit)? = null,
) {
    val key = initial?.id
    var name by remember(key) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(key) { mutableStateOf(initial?.url.orEmpty()) }
    var token by remember(key) { mutableStateOf("") }
    var allowLocal by remember(key) { mutableStateOf(initial?.allowLocalHttp == true) }
    var trustAnnotations by remember(key) { mutableStateOf(initial?.trust == "trust-annotations") }
    var oauth by remember(key) { mutableStateOf(initial?.auth == "oauth") }
    var transport by remember(key) { mutableStateOf(initial?.transport ?: "streamable-http") }
    var command by remember(key) { mutableStateOf(initial?.command.orEmpty()) }
    var allowlist by remember(key) { mutableStateOf(initial?.allowedTools?.joinToString(", ").orEmpty()) }
    var headers by remember(key) { mutableStateOf(initial?.headers?.map { it.key to it.value }.orEmpty()) }
    var advanced by remember(key) { mutableStateOf(false) }
    var timeout by remember(key) { mutableStateOf((initial?.timeoutSec ?: 60).toString()) }
    var preview by remember(key) { mutableStateOf((initial?.previewChars ?: 4000).toString()) }
    var budget by remember(key) { mutableStateOf(initial?.maxCostUnits?.toString().orEmpty()) }
    var feedback by remember(key) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var testing by remember(key) { mutableStateOf(false) }
    var signingIn by remember(key) { mutableStateOf(false) }
    var confirmingDelete by remember(key) { mutableStateOf(false) }
    var savedId by remember(key) { mutableStateOf(initial?.id) }
    val savedTokenIds by store.savedTokenIds.collectAsState()
    val hasSavedToken = savedId != null && savedId in savedTokenIds
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val c = MikaTheme.colors
    val signInLabel = stringResource(R.string.mcp_servers_sign_in)
    val signInOk = stringResource(R.string.mcp_servers_sign_in_ok)
    val transportIds = listOf("streamable-http", "http-sse", "stdio")
    val transportLabels = listOf(
        stringResource(R.string.mcp_servers_transport_http),
        stringResource(R.string.mcp_servers_transport_sse),
        stringResource(R.string.mcp_servers_transport_stdio),
    )
    val busy = testing || signingIn

    fun config(): McpServerConfig {
        val id = savedId ?: initial?.id ?: UUID.randomUUID().toString()
        val enabled = store.servers.value.firstOrNull { it.id == id }?.enabled ?: initial?.enabled ?: true
        val parsedTimeout = if (timeout.isBlank()) 60 else (timeout.toIntOrNull() ?: 0)
        val parsedPreview = if (preview.isBlank()) 4000 else (preview.toIntOrNull() ?: 0)
        return McpServerConfig(
            id = id,
            name = name.trim(),
            url = if (transport == "stdio") "" else url.trim(),
            enabled = enabled,
            trust = if (trustAnnotations) "trust-annotations" else "restricted",
            timeoutSec = parsedTimeout,
            previewChars = parsedPreview,
            maxCostUnits = budget.trim().toLongOrNull(),
            allowLocalHttp = allowLocal,
            transport = transport,
            command = if (transport == "stdio") command.trim() else "",
            auth = if (oauth && transport != "stdio") "oauth" else "token",
            allowedTools = allowlist.split(',').map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() },
            headers = headers.filter { it.first.isNotBlank() && it.second.isNotBlank() }
                .associate { it.first.trim() to it.second.trim() },
        )
    }

    fun persist(): McpServerConfig? {
        val cfg = config()
        val result = if (savedId == null) {
            val initialToken = token.takeIf { it.isNotBlank() && cfg.transport != "stdio" && cfg.auth != "oauth" }
            store.add(cfg, initialToken).onSuccess {
                savedId = it.id
            }
        } else {
            store.update(cfg).also {
                if (it.isSuccess) {
                    // 传输/认证切换时清掉不再适用的旧秘密,避免残留。
                    when {
                        cfg.transport == "stdio" -> {
                            store.clearToken(cfg.id)
                            store.clearOAuth(cfg.id)
                        }
                        cfg.auth == "oauth" -> {
                            store.clearToken(cfg.id)
                        }
                        else -> {
                            store.clearOAuth(cfg.id)
                            if (token.isNotBlank()) {
                                store.setToken(cfg.id, token)
                            }
                        }
                    }
                }
            }
        }
        result.exceptionOrNull()?.let { err ->
            val message = if (err is java.io.IOException) context.getString(R.string.device_access_save_failed)
                else err.message ?: err.javaClass.simpleName
            feedback = message to true
            return null
        }
        feedback = null
        return cfg
    }

    fun save(): McpServerConfig? = try {
        persist()
    } catch (_: java.io.IOException) {
        feedback = context.getString(R.string.device_access_save_failed) to true
        null
    }

    KeyboardDismissArea {
        PageBackground {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding()) {
                TopBar(
                    if (initial == null) stringResource(R.string.mcp_catalog_custom_server) else name.ifBlank { initial.name },
                    MikaIcons.Back,
                    onBack,
                    stringResource(R.string.back),
                )
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = MikaSpace.Page),
                ) {
                    Spacer(Modifier.height(MikaSpace.S4))
                    GroupCard(note = if (transport == "stdio") stringResource(R.string.mcp_servers_stdio_help) else null) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            McpFieldBox(
                                label = stringResource(R.string.mcp_servers_name),
                                value = name,
                                onValueChange = { name = it; feedback = null },
                                containerModifier = Modifier.fillMaxWidth(),
                                enabled = !busy,
                            )
                            SegmentedControl(
                                options = transportLabels,
                                selected = transportIds.indexOf(transport).coerceAtLeast(0),
                                onSelect = {
                                    transport = transportIds[it]
                                    feedback = null
                                },
                            )
                            if (transport == "stdio") {
                                McpFieldBox(
                                    label = stringResource(R.string.mcp_servers_command),
                                    value = command,
                                    onValueChange = { command = it; feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                )
                            } else {
                                McpFieldBox(
                                    label = stringResource(R.string.mcp_servers_url),
                                    value = url,
                                    onValueChange = { url = it; feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    enabled = !busy,
                                )
                                if (!oauth) {
                                    McpFieldBox(
                                        label = stringResource(R.string.mcp_servers_token),
                                        value = token,
                                        onValueChange = { token = it; feedback = null },
                                        containerModifier = Modifier.fillMaxWidth(),
                                        placeholder = if (hasSavedToken) stringResource(R.string.mcp_manage_replace_hint) else null,
                                        secret = true,
                                        enabled = !busy,
                                    )
                                }
                            }
                        }
                        if (transport != "stdio") {
                            ListRow(
                                null,
                                stringResource(R.string.mcp_servers_use_oauth),
                                onClick = if (busy) null else ({ oauth = !oauth; feedback = null }),
                            ) {
                                MikaSwitch(oauth, { oauth = it; feedback = null }, enabled = !busy)
                            }
                            ListRow(
                                null,
                                stringResource(R.string.mcp_servers_allow_local_http),
                                onClick = if (busy) null else ({ allowLocal = !allowLocal; feedback = null }),
                            ) {
                                MikaSwitch(allowLocal, { allowLocal = it; feedback = null }, enabled = !busy)
                            }
                        }
                    }

                    if (oauth && transport != "stdio") {
                        MikaButton(
                            text = if (signingIn) stringResource(R.string.mcp_servers_signing_in) else signInLabel,
                            onClick = {
                                val saved = save() ?: return@MikaButton
                                signingIn = true
                                scope.launch {
                                    try {
                                        val result = store.authorize(saved) { link -> openInSystemBrowser(context, link) }
                                        result.fold(
                                            onSuccess = { feedback = signInOk to false },
                                            onFailure = { err ->
                                                feedback = context.getString(
                                                    R.string.mcp_servers_sign_in_failed,
                                                    err.message ?: err.javaClass.simpleName,
                                                ) to true
                                            },
                                        )
                                    } finally {
                                        signingIn = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Medium,
                            enabled = !busy,
                        )
                    }

                    GroupLabel(stringResource(R.string.mcp_custom_headers))
                    GroupCard {
                        headers.forEachIndexed { i, (hname, hvalue) ->
                            if (i > 0) Hairline(start = 16.dp)
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    McpFieldBox(
                                        label = stringResource(R.string.mcp_custom_header_name),
                                        value = hname,
                                        onValueChange = { v ->
                                            headers = headers.toMutableList().also { it[i] = it[i].copy(first = v) }
                                            feedback = null
                                        },
                                        containerModifier = Modifier.weight(1f),
                                        enabled = !busy,
                                    )
                                    Box(
                                        Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                enabled = !busy,
                                                role = Role.Button,
                                                onClickLabel = stringResource(R.string.mcp_servers_delete),
                                            ) {
                                                headers = headers.filterIndexed { idx, _ -> idx != i }
                                                feedback = null
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            MikaIcons.Trash,
                                            contentDescription = stringResource(R.string.mcp_servers_delete),
                                            modifier = Modifier.size(18.dp),
                                            tint = c.bad,
                                        )
                                    }
                                }
                                McpFieldBox(
                                    label = stringResource(R.string.mcp_custom_header_value),
                                    value = hvalue,
                                    onValueChange = { v ->
                                        headers = headers.toMutableList().also { it[i] = it[i].copy(second = v) }
                                        feedback = null
                                    },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                )
                            }
                        }
                        ListRow(
                            MikaIcons.Plus,
                            stringResource(R.string.mcp_custom_add_header),
                            first = headers.isEmpty(),
                            titleColor = c.ink,
                            onClick = if (busy) null else ({
                                headers = headers + ("" to "")
                                feedback = null
                            }),
                        )
                    }

                    GroupCard {
                        McpFieldBox(
                            label = stringResource(R.string.mcp_servers_allowlist),
                            value = allowlist,
                            onValueChange = { allowlist = it; feedback = null },
                            containerModifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            enabled = !busy,
                        )
                        ListRow(
                            null,
                            stringResource(R.string.mcp_servers_trust_annotations),
                            onClick = if (busy) null else ({ trustAnnotations = !trustAnnotations; feedback = null }),
                        ) {
                            MikaSwitch(trustAnnotations, { trustAnnotations = it; feedback = null }, enabled = !busy)
                        }
                    }

                    GroupCard {
                        FoldRow(
                            title = stringResource(R.string.mcp_custom_advanced),
                            expanded = advanced,
                            onToggle = { advanced = !advanced },
                            icon = MikaIcons.Gear,
                            first = true,
                        ) {
                            Hairline(start = 0.dp)
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                McpFieldBox(
                                    label = stringResource(R.string.mcp_custom_timeout),
                                    value = timeout,
                                    onValueChange = { timeout = it.filter(Char::isDigit).take(4); feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
                                )
                                McpFieldBox(
                                    label = stringResource(R.string.mcp_custom_preview),
                                    value = preview,
                                    onValueChange = { preview = it.filter(Char::isDigit).take(6); feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
                                )
                                McpFieldBox(
                                    label = stringResource(R.string.mcp_custom_budget),
                                    value = budget,
                                    onValueChange = { budget = it.filter(Char::isDigit).take(9); feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
                                )
                            }
                        }
                    }

                    if (initial != null && onDeleted != null) {
                        GroupCard {
                            ListRow(
                                MikaIcons.Trash,
                                stringResource(R.string.mcp_servers_delete),
                                titleColor = c.bad,
                                tone = TileTone.Bad,
                                first = true,
                                onClick = if (busy) null else ({ confirmingDelete = true }),
                            )
                        }
                    }
                    Spacer(Modifier.height(MikaSpace.S12))
                }

                Column(Modifier.fillMaxWidth().background(c.bg)) {
                    Hairline(start = 0.dp)
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        feedback?.let { (text, isError) ->
                            Text(
                                text,
                                style = MikaType.Caption,
                                color = if (isError) c.bad else c.ok,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MikaButton(
                                text = stringResource(if (testing) R.string.mcp_servers_testing else R.string.mcp_servers_save_test),
                                onClick = {
                                    val saved = save() ?: return@MikaButton
                                    testing = true
                                    scope.launch {
                                        try {
                                            val result = store.test(saved)
                                            result.fold(
                                                onSuccess = {
                                                    val okSummary = context.getString(R.string.mcp_servers_status_ok, it.tools.size)
                                                    val label = it.serverName?.takeIf { n -> n.isNotBlank() }
                                                        ?.let { n -> "$n · $okSummary" } ?: okSummary
                                                    feedback = label to false
                                                },
                                                onFailure = { err ->
                                                    feedback = (err.message ?: err.javaClass.simpleName) to true
                                                },
                                            )
                                        } finally {
                                            testing = false
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                kind = ButtonKind.Secondary,
                                size = ButtonSize.Medium,
                                enabled = !busy,
                            )
                            MikaButton(
                                text = stringResource(R.string.mcp_servers_save),
                                onClick = {
                                    if (save() != null) onSaved()
                                },
                                modifier = Modifier.weight(1f),
                                size = ButtonSize.Medium,
                                enabled = !busy,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmingDelete && initial != null && onDeleted != null) {
        McpDeleteDialog(
            serverName = name.ifBlank { initial.name },
            onConfirm = {
                confirmingDelete = false
                try {
                    store.remove(initial.id)
                    onDeleted()
                } catch (_: java.io.IOException) {
                    feedback = context.getString(R.string.device_access_save_failed) to true
                }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}
