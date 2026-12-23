package com.wangzan101.mika.device.ui

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.device.CredentialUnlock
import com.wangzan101.mika.settings.DeviceAccessSettings
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机操作页「熄屏和锁屏时」一组最上面的「亮屏和解锁」:一个开关管所有来源的任务(组和脚注由 ScreenOffGroup 给)。
 * 开着时凭据状态写在这一行下面,点这一行存或换凭据(关着时点了是打开)。
 * 新凭据不进可恢复状态,不显示旧凭据;编辑时禁止截屏。
 */
@Composable
fun DeviceAccessSection(settings: DeviceAccessSettings) {
    val config by settings.config.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(CredentialKind.Pin) }
    var value by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun change(action: () -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; done() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    fun closeEditor() { value = ""; repeat = ""; editing = false }

    val on = config.enabled
    // 滑动解锁或没有锁屏的手机不用凭据也能解;只有设了安全锁屏(PIN、密码、图案)时才提醒。读不到按设了算。
    val deviceSecure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    // 安卓 13 以下设了锁屏密码:锁屏时输不了凭据,如实说明,不让存用不上的凭据(已存的仍可清除)
    val unsupported = deviceSecure && !CredentialUnlock.supported()
    // 任一占位落下都说「已暂停」:重新保存凭据两个一起解除
    val blocked = config.localBlocked || config.blocked
    val missingRequiredCredential = on && deviceSecure && config.kind == null && !blocked && !unsupported
    fun openEditor() { if (!busy) { kind = config.kind ?: CredentialKind.Pin; editing = true } }
    // 开着时凭据状态就写在开关这一行下面,不另起一行;没要处理的写平常的说明
    val sub = when {
        !on -> null
        unsupported -> R.string.device_access_unlock_unsupported
        blocked -> R.string.device_access_blocked
        config.kind == CredentialKind.Pin -> R.string.device_access_pin_saved
        config.kind == CredentialKind.Password -> R.string.device_access_password_saved
        missingRequiredCredential -> R.string.device_local_credential_missing
        else -> null
    }
    ListRow(
        MikaIcons.Lock, stringResource(R.string.device_local_title),
        subtitle = stringResource(sub ?: R.string.device_local_sub),
        first = true,
        tone = when {
            sub == null -> TileTone.Neutral
            blocked && !unsupported -> TileTone.Bad
            missingRequiredCredential || unsupported -> TileTone.Warn
            else -> TileTone.Neutral
        },
        onClick = if (on) { if (unsupported) null else ({ openEditor() }) } else ({ if (!busy) change({ settings.setEnabled(true) }) }),
        modifier = Modifier.focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_TASKS)
            // 从搜索找「锁屏凭据」也落到这一行
            .focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_CREDENTIAL),
    ) {
        MikaSwitch(on, { v -> change({ settings.setEnabled(v) }) }, Modifier.testTag("device-access-enabled"), enabled = !busy)
    }
    ListRow(
        MikaIcons.Screens, stringResource(R.string.device_virtual_display_title),
        subtitle = stringResource(R.string.device_virtual_display_sub),
        tone = TileTone.Neutral,
        modifier = Modifier.testTag("device-virtual-display-locked"),
    ) {
        MikaSwitch(config.virtualDisplayWhileLocked, { v -> change({ settings.setVirtualDisplayWhileLocked(v) }) },
            Modifier.testTag("device-access-virtual-display-enabled"), enabled = !busy)
    }
    if (on && config.kind != null) RowActions {
        MikaButton(stringResource(R.string.device_access_clear), { change({ settings.clearCredential() }) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
    }
    if (failed && !editing) FooterNote(stringResource(R.string.device_access_save_failed))
    if (editing) {
        val keyboard = if (kind == CredentialKind.Pin) KeyboardType.NumberPassword else KeyboardType.Password
        val mismatch = repeat.isNotEmpty() && value != repeat
        MikaDialog(
            onDismissRequest = { if (!busy) closeEditor() },
            title = { Text(stringResource(R.string.device_access_credential)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SegmentedControl(
                        listOf(stringResource(R.string.device_access_pin), stringResource(R.string.device_access_password)),
                        if (kind == CredentialKind.Pin) 0 else 1,
                        onSelect = { idx ->
                            val next = if (idx == 0) CredentialKind.Pin else CredentialKind.Password
                            if (!busy && next != kind) { kind = next; value = ""; repeat = "" }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    MikaTextField(
                        value = value,
                        onValueChange = { if (!busy) value = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-credential"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_value)) },
                        placeholder = { Text(stringResource(R.string.device_access_value_hint)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    MikaTextField(
                        value = repeat,
                        onValueChange = { if (!busy) repeat = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-repeat"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_repeat)) },
                        placeholder = { Text(stringResource(R.string.device_access_repeat_hint)) },
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    Text(
                        stringResource(if (kind == CredentialKind.Pin) R.string.device_access_pin_hint else R.string.device_access_password_hint),
                        style = MikaType.Hint,
                        color = MikaTheme.colors.ink3,
                    )
                    if (failed) {
                        Text(
                            stringResource(R.string.device_access_save_failed),
                            style = MikaType.Hint,
                            color = MikaTheme.colors.bad,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val k = kind; val v = value
                        change({ settings.setCredential(k, v) }, ::closeEditor)
                    },
                    enabled = !busy && value == repeat && DeviceCredential.valid(kind, value.toCharArray()),
                ) { Text(stringResource(R.string.save), maxLines = 1) }
            },
            dismissButton = {
                TextButton(onClick = ::closeEditor, enabled = !busy) { Text(stringResource(R.string.cancel), maxLines = 1) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}
