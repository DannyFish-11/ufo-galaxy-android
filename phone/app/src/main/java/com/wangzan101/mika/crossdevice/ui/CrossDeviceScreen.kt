package com.wangzan101.mika.crossdevice.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ufo.galaxy.network.GatewayDiscovery
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.crossdevice.AwayState
import com.wangzan101.mika.crossdevice.CenterAddress
import com.wangzan101.mika.crossdevice.CrossDeviceState
import com.wangzan101.mika.crossdevice.label
import com.wangzan101.mika.setup.ui.Onboarding
import com.wangzan101.mika.setup.ui.OnboardingStep
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.ProgressDots
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 跨设备:没配过对(或要重新配)时先接上电脑;配过之后就是一个开关。 */
@Composable
fun CrossDeviceScreen(app: MikaApp, onBack: () -> Unit) {
    val state by app.crossDevice.state.collectAsState()
    PageScaffold(stringResource(R.string.cross_device_title), onBack, Modifier.imePadding()) {
        StateCard(MikaIcons.Desktop, state.label(), stringResource(R.string.cross_device_intro), when (state) {
            is CrossDeviceState.Connected -> TileTone.Ok
            is CrossDeviceState.Retrying, CrossDeviceState.NeedsPairing -> TileTone.Warn
            else -> TileTone.Neutral
        })
        if (state.pairs) Connect(app) else PairedOptions(app, on = state != CrossDeviceState.Off)
    }
}

/** 上手时的「连接电脑」:配对和登录 Tailscale 都可以先不做,以后在设置 › 跨设备里是同一套。 */
@Composable
fun CrossDeviceSetupScreen(app: MikaApp, onBack: () -> Unit, onNext: () -> Unit) {
    val state by app.crossDevice.state.collectAsState()
    val away by app.crossDevice.away.collectAsState()
    BackHandler(onBack = onBack)
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(stringResource(R.string.cross_device_setup_title), MikaIcons.Back, onBack, stringResource(R.string.back))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                PageIntro(stringResource(R.string.cross_device_setup_lead))
                if (state.pairs) Connect(app) else {
                    StateCard(MikaIcons.Desktop, state.label(), tone = if (state is CrossDeviceState.Connected) TileTone.Ok else TileTone.Neutral)
                    AwayFromHome(app)
                }
                Spacer(Modifier.height(16.dp))
            }
            if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Computer), Modifier.padding(bottom = 14.dp))
                if (!state.pairs || away == AwayState.SignedIn) MikaButton(stringResource(R.string.next), onNext, Modifier.fillMaxWidth().testTag("setup-next"))
                else MikaButton(stringResource(R.string.phone_later), onNext, Modifier.fillMaxWidth().testTag("setup-later"),
                    kind = ButtonKind.Text, size = ButtonSize.Medium)
            }
        }
    }
}

private val CrossDeviceState.pairs get() = this == CrossDeviceState.NotPaired || this == CrossDeviceState.NeedsPairing

/** 两件事不分先后:接上电脑;登录 Tailscale,出门也能连。 */
@Composable
private fun Connect(app: MikaApp) {
    PairForm(app)
    AwayFromHome(app)
}

/** 同一个 Wi-Fi 里找到了电脑:点「连接」、两边核对数字。不在一个网络里,或者就想用码:填码。 */
@Composable
private fun PairForm(app: MikaApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var withCode by rememberSaveable { mutableStateOf(false) }
    var found by remember { mutableStateOf<GatewayDiscovery.Found?>(null) }
    var busy by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }

    // 找到为止:人可能打开这一页之后才去开电脑、才连上 Wi-Fi;找到的那台连不上(换了地址)就重新找
    LaunchedEffect(found == null) {
        while (found == null) {
            found = GatewayDiscovery(context.applicationContext).discover()
            if (found == null) delay(LOOK_AGAIN_MS)
        }
        if (address.isBlank()) address = found!!.restUrl
    }

    fun connect(bases: List<String>, codeOrLink: String) {
        if (bases.isEmpty()) {
            problem = R.string.cross_device_error_address
            return
        }
        busy = true
        problem = null
        scope.launch {
            try {
                val error = app.pairCrossDevice(bases, codeOrLink) { number ->
                    waiting = number?.let { context.getString(R.string.cross_device_waiting_number, it) }
                        ?: context.getString(R.string.cross_device_waiting)
                }
                if (error == "need_code") withCode = true
                if (error == "network_error") found = null
                problem = error?.let(::problemText)
            } finally {
                busy = false
                waiting = null
            }
        }
    }

    if (withCode) GroupCard {
        InputRow(stringResource(R.string.cross_device_code), code, { code = it; problem = null }, stringResource(R.string.cross_device_code_hint),
            first = true, keyboard = KeyboardType.Ascii, modifier = Modifier.testTag("cross-device-code"))
        InputRow(stringResource(R.string.cross_device_address), address, { address = it; problem = null }, "192.168.1.5:${CenterAddress.DEFAULT_PORT}",
            keyboard = KeyboardType.Uri, modifier = Modifier.testTag("cross-device-address"))
    } else found?.let {
        GroupCard {
            ListRow(MikaIcons.Desktop, it.name ?: stringResource(R.string.cross_device_address), it.host, first = true,
                modifier = Modifier.testTag("cross-device-found"))
        }
    }
    when {
        waiting != null -> FooterNote(waiting!!, Modifier.testTag("cross-device-waiting"))
        problem != null -> FooterNote(stringResource(problem!!), Modifier.testTag("cross-device-problem"), color = MikaTheme.colors.bad)
        !withCode && found == null -> FooterNote(stringResource(R.string.cross_device_looking), Modifier.testTag("cross-device-looking"))
    }
    MikaButton(stringResource(R.string.cross_device_connect), {
        if (withCode) connect(CenterAddress.candidates(code, address), code) else found?.let { connect(listOf(it.restUrl), "") }
    }, Modifier.fillMaxWidth().testTag("cross-device-connect"), enabled = !busy && if (withCode) code.isNotBlank() else found != null)
    if (!withCode) TextButton({ withCode = true; problem = null }, Modifier.fillMaxWidth().testTag("cross-device-use-code"), enabled = !busy) {
        Text(stringResource(R.string.cross_device_use_code))
    }
}

private const val LOOK_AGAIN_MS = 1_500L

@Composable
private fun PairedOptions(app: MikaApp, on: Boolean) {
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    GroupCard {
        ListRow(MikaIcons.Desktop, stringResource(R.string.cross_device_title), first = true, onClick = app::toggleCrossDevice) {
            MikaSwitch(on, null, Modifier.testTag("cross-device-enabled"))
        }
    }
    if (on) AwayFromHome(app)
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

/** 出门也能连:电脑和手机各登录一次同一个 Tailscale 账号,不用装它的 App。 */
@Composable
private fun AwayFromHome(app: MikaApp) {
    val context = LocalContext.current
    val away by app.crossDevice.away.collectAsState()
    fun signIn() = app.crossDevice.signIn { url ->
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    when (val a = away) {
        AwayState.Unavailable -> Unit
        AwayState.ComputerFirst -> FooterNote(stringResource(R.string.cross_device_hint_away), Modifier.testTag("cross-device-away-computer"))
        AwayState.SignedIn -> FooterNote(stringResource(R.string.cross_device_signed_in), Modifier.testTag("cross-device-signed-in"))
        AwayState.Ready -> FooterNote(stringResource(R.string.cross_device_away_ready), Modifier.testTag("cross-device-away-ready"))
        is AwayState.SignIn, is AwayState.Waiting -> {
            val starting = a is AwayState.Waiting && a.url == null
            GroupCard { ListRow(MikaIcons.Globe, stringResource(R.string.ts_login_title), stringResource(R.string.cross_device_sign_in), first = true) }
            if (a is AwayState.SignIn && a.wrongAccount)
                FooterNote(stringResource(R.string.cross_device_wrong_account), Modifier.testTag("cross-device-wrong-account"), color = MikaTheme.colors.bad)
            MikaButton(stringResource(if (starting) R.string.ts_starting else R.string.ts_login), ::signIn,
                Modifier.fillMaxWidth().testTag("cross-device-sign-in"), kind = ButtonKind.Tonal, enabled = !starting)
        }
    }
}

/** 配对没成的原因([com.ufo.galaxy.config.DevicePairingClient] 给的代号)说成人话。 */
private fun problemText(error: String): Int = when (error) {
    "network_error" -> R.string.cross_device_error_network
    "nobody_clicked" -> R.string.cross_device_error_nobody
    "not_approved" -> R.string.cross_device_error_refused
    "need_code" -> R.string.cross_device_error_need_code
    "too_many_attempts" -> R.string.cross_device_error_busy
    else -> R.string.cross_device_error_code
}
