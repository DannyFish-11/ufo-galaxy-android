package com.wangzan101.mika.mcp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.cap.mcp.McpPreset
import com.wangzan101.mika.core.cap.mcp.McpPresetField
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.settings.McpServerConfig
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.openInBrowser
import com.wangzan101.mika.ui.openInSystemBrowser
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme

/** 设置 › MCP 服务器 › 引导式连接:只呈现预设声明的字段,连接/授权/确认包/成功/失败按 [McpConnectorState]。 */
@Composable
fun McpConnectScreen(
    connector: McpConnectorState,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val stage by connector.stage.collectAsState()
    val context = LocalContext.current
    val langTag = remember(context) { AppLanguage.resolved(context).tag ?: "en" }
    val logos = remember(context) { McpLogos.load(context) }

    when (val s = stage) {
        McpConnectStage.Browsing -> Unit
        is McpConnectStage.Form -> ConnectForm(s.preset, s, langTag, logos, connector, onBack)
        is McpConnectStage.Connected -> ConnectSuccess(s.config, s.tools, logos, onDone, onBack)
    }
}

@Composable
private fun ConnectForm(
    preset: McpPreset,
    form: McpConnectStage.Form,
    langTag: String,
    logos: McpLogos,
    connector: McpConnectorState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val c = MikaTheme.colors
    val category = McpCategory.of(preset)
    val authLabel = stringResource(
        when {
            preset.transport == "stdio" -> R.string.mcp_connect_auth_stdio
            preset.auth == "oauth" -> R.string.mcp_connect_auth_oauth
            preset.auth == "fields" -> R.string.mcp_connect_auth_fields
            else -> R.string.mcp_connect_auth_none
        },
    )
    val spec = preset.packageSpec
    val needsConsent = form.needsPackageConsent && spec != null
    val connecting = form.connecting

    fun value(field: McpPresetField): String =
        if (field.secret) form.secretValues[field.id].orEmpty() else form.values[field.id].orEmpty()

    KeyboardDismissArea {
        PageScaffold(preset.name, onBack, viewportModifier = Modifier.imePadding()) {
            GroupCard {
                ListRow(
                    logos.logo(preset.id) ?: McpCategory.icon(category),
                    authLabel,
                    subtitle = preset.summary.resolve(langTag),
                    first = true,
                    brandTile = logos.tile(preset.id),
                )
            }
            if (preset.fields.isNotEmpty()) {
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        preset.fields.forEach { field ->
                            McpFieldBox(
                                label = field.label.resolve(langTag),
                                value = value(field),
                                onValueChange = { connector.updateField(field.id, it) },
                                containerModifier = Modifier.fillMaxWidth(),
                                fieldModifier = Modifier.testTag("mcp-field-${field.id}"),
                                placeholder = field.help?.resolve(langTag),
                                secret = field.secret,
                                enabled = !connecting,
                            )
                        }
                    }
                }
            }
            if (needsConsent) {
                GroupCard(note = stringResource(R.string.mcp_connect_package_body, spec.name, spec.version, spec.source)) {
                    ListRow(
                        MikaIcons.Download,
                        stringResource(R.string.mcp_connect_package_title),
                        subtitle = "${spec.name} ${spec.version}",
                        first = true,
                        tone = TileTone.Warn,
                    )
                }
            }

            val primaryLabel = stringResource(
                when {
                    needsConsent -> R.string.mcp_connect_package_confirm
                    preset.auth == "oauth" -> R.string.mcp_connect_authorize
                    form.error != null -> R.string.mcp_connect_retry
                    else -> R.string.mcp_connect_connect
                },
            )
            if (connecting) {
                MikaButton(
                    stringResource(R.string.mcp_connect_cancel),
                    { connector.cancel() },
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    kind = ButtonKind.Secondary,
                    size = ButtonSize.Medium,
                )
                FooterNote(stringResource(R.string.mcp_connect_connecting))
            } else {
                MikaButton(
                    primaryLabel,
                    {
                        when {
                            needsConsent -> connector.confirmPackage()
                            preset.auth == "oauth" -> connector.authorize { link -> openInSystemBrowser(context, link) }
                            else -> connector.connect()
                        }
                    },
                    Modifier.fillMaxWidth().padding(top = 4.dp).testTag("mcp-connect-action"),
                    size = ButtonSize.Medium,
                )
                form.error?.let { FooterNote(it, color = c.bad) }
            }

            GroupLabel(stringResource(R.string.mcp_connect_about), Modifier.padding(top = 8.dp))
            GroupCard(note = stringResource(R.string.mcp_connect_data_note)) {
                ListRow(
                    MikaIcons.External,
                    stringResource(R.string.mcp_connect_official),
                    first = true,
                    onClick = { openInBrowser(context, preset.officialSource) },
                ) { RowChevron() }
                if (preset.auth == "fields") {
                    ListRow(
                        MikaIcons.Key,
                        stringResource(R.string.mcp_connect_help),
                        onClick = { openInBrowser(context, preset.officialSource) },
                    ) { RowChevron() }
                }
            }
        }
    }
}

@Composable
private fun ConnectSuccess(
    config: McpServerConfig,
    tools: List<String>,
    logos: McpLogos,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    var showTools by remember { mutableStateOf(false) }
    val (icon, brandTile) = mcpServerIcon(config, logos)
    PageScaffold(stringResource(R.string.mcp_connect_success_title), onBack) {
        GroupCard {
            ListRow(
                icon,
                config.name,
                subtitle = stringResource(R.string.mcp_connect_success_tools, tools.size),
                first = true,
                tone = TileTone.Ok,
                brandTile = brandTile,
            )
        }
        McpToolsFoldCard(
            expanded = showTools,
            onToggle = { showTools = !showTools },
            tools = tools,
        )
        MikaButton(
            stringResource(R.string.mcp_connect_done),
            onDone,
            Modifier.fillMaxWidth().padding(top = 4.dp),
            size = ButtonSize.Medium,
        )
    }
}
