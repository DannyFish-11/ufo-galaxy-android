package com.wangzan101.mika.crossdevice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.crossdevice.CrossDeviceState
import com.wangzan101.mika.crossdevice.label
import com.wangzan101.mika.ui.components.GlassSurface
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import dev.chrisbanes.haze.HazeState

/** 对话页右下角的跨设备按钮。圆点说此刻的样子:绿是连着,黄是正在连、连不上,灰是没开或还没连过电脑。 */
@Composable
fun CrossDeviceButton(state: CrossDeviceState, onClick: () -> Unit, modifier: Modifier = Modifier, haze: HazeState? = null) {
    val c = MikaTheme.colors
    val now = state.label()
    GlassSurface(modifier.height(MikaSize.IconButton).testTag("chat-cross-device"), haze) {
        Row(
            Modifier.height(MikaSize.IconButton).clip(MikaShapes.Pill).clickable(role = Role.Button, onClick = onClick)
                .semantics { stateDescription = now }.padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MikaIcons.Desktop, null, Modifier.size(18.dp), tint = c.ink)
            Text(stringResource(R.string.cross_device_title), style = MikaType.BodyStrong, color = c.ink)
            Box(Modifier.size(8.dp).background(when (state) {
                is CrossDeviceState.Connected -> c.ok
                CrossDeviceState.Connecting, is CrossDeviceState.Retrying, CrossDeviceState.NeedsPairing -> c.warnSolid
                CrossDeviceState.Off, CrossDeviceState.NotPaired -> c.ink3
            }, CircleShape))
        }
    }
}
