package com.wangzan101.mika.assistant.ui

import android.widget.Toast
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.AssistantRole
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlinx.coroutines.launch

/**
 * 设置里「设为默认数字助理」那一组:Mika 此刻是不是默认数字助理(回到页面时重新看),点了去系统里选;
 * 内置助手连着、还没设时多一行「用内置助手一键设置」。
 */
@Composable
fun AssistantRoleRow() {
    val context = LocalContext.current
    var held by remember { mutableStateOf(AssistantRole.held(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { held = AssistantRole.held(context) }
    val shell by remember { PhoneServices.of(context).shellControl.status }.collectAsState()
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    GroupCard {
        ListRow(
            MikaIcons.Mic, stringResource(R.string.assistant_role_title),
            subtitle = stringResource(if (held) R.string.assistant_role_on else R.string.assistant_role_off),
            first = true,
            onClick = { runCatching { context.startActivity(AssistantRole.settingsIntent(context)) } },
            modifier = Modifier.testTag("assistant-role"),
        ) { RowValue(stringResource(if (held) R.string.assistant_role_held else R.string.assistant_role_not_held)) }
        if (!held && shell == BuiltinShellStatus.Running) {
            ListRow(
                MikaIcons.Link, stringResource(R.string.assistant_role_set_now),
                onClick = {
                    if (busy) return@ListRow
                    busy = true
                    scope.launch {
                        held = AssistantRole.setByShell(context)
                        busy = false
                        if (!held) Toast.makeText(context, tr(R.string.assistant_role_set_failed), Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.testTag("assistant-role-shell"),
            )
        }
    }
}
