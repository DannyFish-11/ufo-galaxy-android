package com.wangzan101.mika.crossdevice.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.ufo.galaxy.network.GatewayDiscovery
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.crossdevice.CenterAddress
import com.wangzan101.mika.crossdevice.CenterUnreachable
import com.wangzan101.mika.crossdevice.CrossDeviceState
import com.wangzan101.mika.crossdevice.label
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.launch

/** 跨设备:没配过对(或要重新配)时填电脑上显示的码;配过之后就是一个开关。 */
@Composable
fun CrossDeviceScreen(app: MikaApp, onBack: () -> Unit) {
    val state by app.crossDevice.state.collectAsState()
    val pairs = state == CrossDeviceState.NotPaired || state == CrossDeviceState.NeedsPairing
    PageScaffold(stringResource(R.string.cross_device_title), onBack, Modifier.imePadding()) {
        StateCard(MikaIcons.Desktop, state.label(), stringResource(R.string.cross_device_intro), when (state) {
            is CrossDeviceState.Connected -> TileTone.Ok
            is CrossDeviceState.Retrying, CrossDeviceState.NeedsPairing -> TileTone.Warn
            else -> TileTone.Neutral
        })
        if (((state as? CrossDeviceState.Retrying)?.why as? CenterUnreachable)?.needsTailscale == true)
            FooterNote(stringResource(R.string.cross_device_hint_tailscale))
        if (pairs) PairForm(app) else PairedOptions(app, on = state != CrossDeviceState.Off)
    }
}

@Composable
private fun PairForm(app: MikaApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }

    // 同一个局域网里的电脑自己会报地址;找不到就手填
    LaunchedEffect(Unit) {
        GatewayDiscovery(context.applicationContext).discover()?.let { if (address.isBlank()) address = it.restUrl }
    }

    fun connect() {
        val bases = CenterAddress.candidates(code, address)
        if (bases.isEmpty()) {
            problem = R.string.cross_device_error_address
            return
        }
        busy = true
        problem = null
        scope.launch {
            try {
                problem = app.pairCrossDevice(bases, code) { waiting = true }?.let(::problemText)
            } finally {
                busy = false
                waiting = false
            }
        }
    }

    GroupCard {
        InputRow(stringResource(R.string.cross_device_code), code, { code = it; problem = null }, stringResource(R.string.cross_device_code_hint),
            first = true, keyboard = KeyboardType.Ascii, modifier = Modifier.testTag("cross-device-code"))
        InputRow(stringResource(R.string.cross_device_address), address, { address = it; problem = null }, "192.168.1.5:${CenterAddress.DEFAULT_PORT}",
            keyboard = KeyboardType.Uri, modifier = Modifier.testTag("cross-device-address"))
    }
    when {
        waiting -> FooterNote(stringResource(R.string.cross_device_waiting), Modifier.testTag("cross-device-waiting"))
        problem != null -> FooterNote(stringResource(problem!!), Modifier.testTag("cross-device-problem"), color = MikaTheme.colors.bad)
    }
    MikaButton(stringResource(R.string.cross_device_connect), ::connect, Modifier.fillMaxWidth().testTag("cross-device-connect"),
        enabled = !busy && code.isNotBlank())
}

@Composable
private fun PairedOptions(app: MikaApp, on: Boolean) {
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    GroupCard {
        ListRow(MikaIcons.Desktop, stringResource(R.string.cross_device_title), first = true, onClick = app::toggleCrossDevice) {
            MikaSwitch(on, null, Modifier.testTag("cross-device-enabled"))
        }
    }
    TextButton({ confirming = true }, Modifier.fillMaxWidth().testTag("cross-device-unpair")) {
        Text(stringResource(R.string.cross_device_unpair), color = MikaTheme.colors.bad)
    }
    if (confirming) MikaDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.cross_device_unpair)) },
        text = { Text(stringResource(R.string.cross_device_unpair_note)) },
        confirmButton = { TextButton({ confirming = false; scope.launch { app.unpairCrossDevice() } }) { Text(stringResource(R.string.cross_device_unpair)) } },
        dismissButton = { TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** 配对没成的原因([com.ufo.galaxy.config.DevicePairingClient] 给的代号)说成人话。 */
private fun problemText(error: String): Int = when (error) {
    "network_error" -> R.string.cross_device_error_network
    "nobody_clicked" -> R.string.cross_device_error_nobody
    "not_approved" -> R.string.cross_device_error_refused
    "too_many_attempts" -> R.string.cross_device_error_busy
    else -> R.string.cross_device_error_code
}
