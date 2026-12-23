package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.ui.components.MikaDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.wangzan101.mika.R
import com.wangzan101.mika.core.remote.RelayGateway
import com.wangzan101.mika.core.remote.RelayState
import com.wangzan101.mika.mcp.McpRuntime
import com.wangzan101.mika.settings.RelayConfig
import com.wangzan101.mika.settings.TailscaleSettings
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「其他连接方式 › 自建网关」。远程平常用 Tailscale;自己有服务器时在这里改用网关,网关这边没配对时一行改回 Tailscale。
 * 正用着 Tailscale 时不能直接改:先退出 Tailscale,免得两条远程路同时开着。
 */
@Composable
internal fun GatewayPage(runtime: McpRuntime, onCopy: (String) -> Unit) {
    val tailscaleConfig by runtime.tailscaleSettings.config.collectAsState()
    val relayConfig by runtime.relaySettings.config.collectAsState()
    val mode = remember(tailscaleConfig, relayConfig) { runtime.remoteMode }
    if (mode == TailscaleSettings.TAILSCALE && runtime.tailscale != null)
        UseGateway(tailscaleOn = tailscaleConfig.on, onUseGateway = { runtime.setRemoteMode(TailscaleSettings.GATEWAY) })
    else GatewaySection(runtime, onCopy,
        onUseTailscale = runtime.tailscale?.let { { runtime.setRemoteMode(TailscaleSettings.TAILSCALE) } })
}

/** 现在远程用的是 Tailscale:一行「改用自建网关」;Tailscale 开着时胶囊变淡,卡片底下说先退出。 */
@Composable
internal fun UseGateway(tailscaleOn: Boolean, onUseGateway: () -> Unit) {
    GroupCard {
        ListRow(MikaIcons.Cloud, stringResource(R.string.relay_use_gateway), stringResource(R.string.connect_gateway_use_sub), first = true) {
            MikaButton(stringResource(R.string.connect_use), onUseGateway, kind = ButtonKind.Tonal, size = ButtonSize.Small,
                enabled = !tailscaleOn, modifier = Modifier.testTag("remote-use-gateway"))
        }
    }
    FooterNote(stringResource(if (tailscaleOn) R.string.connect_gateway_logout_first else R.string.relay_intro))
}

@Composable
private fun GatewaySection(runtime: McpRuntime, onCopy: (String) -> Unit, onUseTailscale: (() -> Unit)?) {
    val config by runtime.relaySettings.config.collectAsState()
    val state by runtime.relayState.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<RelayFailure?>(null) }
    fun change(pairing: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true; failure = null
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { failure = relayFailure(pairing, e) }
            finally { busy = false }
        }
    }
    RelayControls(config, state, busy, failure,
        onPair = { url, code -> change(pairing = true) { runtime.pairRelay(url, code) } },
        onEnabled = { on -> change { runtime.setRelayEnabled(on) } },
        onUnpair = { change { runtime.unpairRelay() } },
        onCopyAddress = { config.gateway?.let { onCopy(RelayGateway.parse(it).newBuilder().encodedPath("/mcp").build().toString()) } },
        onCopyConfig = { change {
            runtime.relaySettings.pairing()?.let { p ->
                // 配置里带的令牌一个 AI 一个,和「接一个新的 AI」里复制的一样
                val token = runtime.tokenClients.newToken()
                runtime.issueToken(token, com.wangzan101.mika.core.remote.TokenClients.FROM_CONFIG)
                val text = McpRuntime.clientConfig(RelayGateway.parse(p.gateway).newBuilder().encodedPath("/mcp").build().toString(), token)
                withContext(Dispatchers.Main) { onCopy(text) }
            }
        } },
        onUseTailscale = onUseTailscale)
}

/** 纯展示与用户动作回调,测试不依赖真实网关。配对码不进可恢复状态;旧令牌不显示。 */
@Composable
internal fun RelayControls(config: RelayConfig, state: RelayState, busy: Boolean, failure: RelayFailure?,
    onPair: (String, String) -> Unit, onEnabled: (Boolean) -> Unit, onUnpair: () -> Unit,
    onCopyAddress: () -> Unit, onCopyConfig: () -> Unit,
    /** 这台手机带了 Tailscale 时,底下一行「改用 Tailscale」。 */
    onUseTailscale: (() -> Unit)? = null) {
    var gateway by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    if (!config.paired) {
        GroupCard {
            ListRow(MikaIcons.Link, stringResource(R.string.relay_pair_title), note = stringResource(R.string.relay_pair_sub), first = true)
            InputRow(stringResource(R.string.relay_gateway), gateway, { if (!busy) gateway = it.take(2048) },
                "https://mika.example.com", keyboard = KeyboardType.Uri, modifier = Modifier.testTag("relay-gateway"))
            InputRow(stringResource(R.string.relay_code), code, { if (!busy) code = it.take(64) },
                stringResource(R.string.relay_code_hint), secret = true, keyboard = KeyboardType.Password, modifier = Modifier.testTag("relay-code"))
            RowActions {
                MikaButton(stringResource(if (busy) R.string.relay_busy else R.string.relay_pair), {
                    onPair(gateway.trim(), code.trim()); code = ""
                }, size = ButtonSize.Small, enabled = !busy && code.trim().length in 8..64 && runCatching { RelayGateway.parse(gateway) }.isSuccess,
                    modifier = Modifier.testTag("relay-pair"))
            }
        }
    } else {
        val status = when {
            !config.enabled -> R.string.relay_disabled
            state == RelayState.Online -> R.string.relay_online
            state == RelayState.Unauthorized -> R.string.relay_unauthorized
            state == RelayState.Incompatible -> R.string.relay_incompatible
            state == RelayState.Offline -> R.string.relay_offline
            else -> R.string.relay_connecting
        }
        GroupCard {
            ListRow(MikaIcons.Link, stringResource(R.string.relay_enable), stringResource(status), first = true) {
                MikaSwitch(config.enabled, onEnabled, Modifier.testTag("relay-enabled"), enabled = !busy)
            }
            ListRow(null, stringResource(R.string.relay_gateway), config.gateway)
            RowActions {
                MikaButton(stringResource(R.string.relay_copy_address), onCopyAddress, size = ButtonSize.Small, enabled = !busy)
                MikaButton(stringResource(R.string.mcp_copy_config), onCopyConfig, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
            }
            RowActions {
                MikaButton(stringResource(R.string.relay_unpair), { confirm = true }, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = !busy)
            }
        }
        FooterNote(stringResource(R.string.relay_client_help))
    }
    FooterNote(stringResource(R.string.relay_intro))
    if (onUseTailscale != null && !config.paired) Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        MikaButton(stringResource(R.string.relay_use_tailscale), onUseTailscale, kind = ButtonKind.Text, size = ButtonSize.Small,
            modifier = Modifier.testTag("remote-use-tailscale"))
    }
    if (failure != null) FooterNote(stringResource(when (failure) {
        RelayFailure.PairingRejected -> R.string.relay_pair_rejected
        RelayFailure.PairingRateLimited -> R.string.relay_pair_rate_limited
        RelayFailure.Generic -> R.string.relay_failed
    }))
    if (confirm) MikaDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.relay_unpair)) }, text = { Text(stringResource(R.string.relay_unpair_body)) },
        confirmButton = { TextButton({ confirm = false; onUnpair() }) { Text(stringResource(R.string.relay_unpair)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } })
}
