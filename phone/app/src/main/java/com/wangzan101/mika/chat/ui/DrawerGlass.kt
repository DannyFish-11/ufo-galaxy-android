package com.wangzan101.mika.chat.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

private val PillShape = RoundedCornerShape(percent = 50)

/**
 * 侧栏最底下的一条:搜索框和新对话两块玻璃,悬在对话列表上面,对话从下面滚过时透过玻璃模糊可见。
 * 正在搜索([searching])时键盘在下面,右边从「设置」换成「取消」,搜索框还是同一块玻璃,不换灰底。
 * 没有搜索索引([canSearch] 为假)时只留新对话,靠右。
 */
@Composable
internal fun DrawerBottomBar(
    haze: HazeState,
    searching: Boolean,
    canSearch: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    settingsDot: Boolean,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth()
            // 搜索框和设置的外沿和当前对话的浅灰底一样宽
            .padding(start = DrawerRowOuter, end = DrawerRowOuter, top = 8.dp, bottom = 12.dp)
            .testTag("drawer-bottom"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (canSearch) {
            val source = remember { MutableInteractionSource() }
            DrawerSearchField(
                query, onQueryChange,
                Modifier.weight(1f).glass(haze, PillShape, source),
                onFocusChange = onFocusChange,
                interactionSource = source,
            )
        }
        if (searching) {
            DrawerSearchCancel(haze, onCancel)
        } else {
            // 设置在右下角:用得最少,但习惯在底部找它
            SettingsButton(haze, dot = settingsDot, onClick = onSettings)
        }
    }
}

/** 搜索状态右侧的「取消」:和搜索框同材质的玻璃胶囊,里面是字,点一下退出搜索。 */
@Composable
private fun DrawerSearchCancel(haze: HazeState, onClick: () -> Unit) {
    val c = MikaTheme.colors
    val label = stringResource(R.string.cancel)
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.height(DrawerBottomHeight).glass(haze, PillShape, source)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 18.dp)
            .testTag("drawer-search-cancel"),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MikaType.Body.copy(fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1)
    }
}

/**
 * 一块玻璃:后面的内容模糊、提亮(安卓 12 起;更早的系统没有这种模糊,退回成几乎不透明的底)。
 * 浅色时玻璃带一点灰,不然白玻璃放在白底上分不出边;上边一道白高光、下边一圈极细的暗边,下面一层阴影让它浮起来。
 * 按下缩一点,松手带回弹。
 */
@Composable
internal fun Modifier.glass(haze: HazeState, shape: Shape, interaction: InteractionSource): Modifier {
    val c = MikaTheme.colors
    val dark = c.bg.luminance() < 0.5f
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.955f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "glass-press")
    val style = remember(c.bg, c.surface, dark) {
        HazeStyle(
            backgroundColor = c.bg,
            // 浅色是白玻璃:不染灰,和白底分开靠一圈细线和两层轻影;模糊大一点,滚到后面的字只剩一片柔和的颜色
            tints = listOf(HazeTint(if (dark) c.surface.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.78f))),
            blurRadius = 22.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(if (dark) c.surface.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)),
        )
    }
    val glow = Color.White.copy(alpha = if (dark) 0.10f else 0.35f)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (dark) {
                Modifier.shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
            } else {
                // 一层大而淡的影给空气感,一层贴身的小影让它浮起来;都很轻,底部不被压灰
                Modifier
                    .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.03f), spotColor = Color.Black.copy(alpha = 0.10f))
                    .shadow(2.dp, shape, ambientColor = Color.Black.copy(alpha = 0.05f), spotColor = Color.Black.copy(alpha = 0.10f))
            },
        )
        .clip(shape)
        .hazeEffect(haze, style)
        .drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(glow, Color.Transparent),
                    center = Offset(size.width * 0.28f, -size.height * 0.1f),
                    radius = maxOf(size.width * 0.6f, size.height),
                ),
            )
        }
        .then(
            if (dark) {
                Modifier.border(
                    1.dp,
                    Brush.linearGradient(0f to Color.White.copy(alpha = 0.32f), 0.4f to Color.White.copy(alpha = 0.06f), 0.65f to Color.White.copy(alpha = 0.02f), 1f to Color.White.copy(alpha = 0.22f)),
                    shape,
                )
            } else {
                // 一圈均匀的浅灰细线,在白底上分界;和 Glass.kt 的浅色玻璃描边一致
                Modifier.border(0.5.dp, Color.Black.copy(alpha = 0.12f), shape)
            },
        )
}
