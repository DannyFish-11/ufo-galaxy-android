package com.wangzan101.mika.capsule.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.assistant.ui.AssistantRoleRow
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.wangzan101.mika.settings.FeatureFlags
import androidx.compose.foundation.layout.size
import com.wangzan101.mika.ui.components.MikaSwitch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.capsule.CapsuleCardScale
import com.wangzan101.mika.capsule.CapsuleIdleOpacity
import com.wangzan101.mika.capsule.CapsuleMode
import com.wangzan101.mika.capsule.CapsuleTileService
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlin.math.roundToInt

/** 设置 › 悬浮胶囊的文字。 */
object CapsuleSettingsCopy {
    val TITLE: String get() = tr(R.string.capsule_settings_title)
    /** 系统可能关掉后台的 App,胶囊跟着不见:请用户在系统设置里放行。 */
    val BACKGROUND: String get() = tr(R.string.capsule_settings_background)
    val IDLE_OPACITY: String get() = tr(R.string.capsule_idle_opacity)
    val CARD_SIZE: String get() = tr(R.string.capsule_card_size)

    fun scaleLabel(scale: CapsuleCardScale): String = when (scale) {
        CapsuleCardScale.Small -> tr(R.string.capsule_card_size_small)
        CapsuleCardScale.Normal -> tr(R.string.capsule_card_size_normal)
        CapsuleCardScale.Large -> tr(R.string.capsule_card_size_large)
        CapsuleCardScale.XLarge -> tr(R.string.capsule_card_size_xlarge)
    }

    fun label(mode: CapsuleMode): String = when (mode) {
        CapsuleMode.Off -> tr(R.string.capsule_mode_off)
        CapsuleMode.DuringTasks -> tr(R.string.capsule_mode_tasks)
        CapsuleMode.Always -> tr(R.string.capsule_mode_always)
    }

    fun detail(mode: CapsuleMode): String = when (mode) {
        CapsuleMode.Off -> tr(R.string.capsule_mode_off_detail)
        CapsuleMode.DuringTasks -> tr(R.string.capsule_mode_tasks_detail)
        CapsuleMode.Always -> tr(R.string.capsule_mode_always_detail)
    }
}

/** 设置 › 悬浮胶囊:关闭 / 有任务时显示(默认) / 一直显示,选了当场生效;静置不透明度与展开卡片的大小;点开胶囊后的入口([onOpenEntries] 进那一页)。 */
@Composable
fun CapsuleScreen(
    mode: CapsuleMode,
    onMode: (CapsuleMode) -> Unit,
    onBack: () -> Unit,
    idleOpacity: CapsuleIdleOpacity = CapsuleIdleOpacity.DEFAULT,
    onIdleOpacity: (CapsuleIdleOpacity) -> Unit = {},
    cardScale: CapsuleCardScale = CapsuleCardScale.DEFAULT,
    onCardScale: (CapsuleCardScale) -> Unit = {},
    onOpenEntries: () -> Unit = {},
) {
    val context = LocalContext.current
    val flags = remember { FeatureFlags.get(context) }
    val hideAtEdge by remember(flags) { flags.capsuleHideAtEdgeChanges() }.collectAsState(flags.capsuleHideAtEdge())
    val hideFullscreen by remember(flags) { flags.capsuleHideFullscreenChanges() }.collectAsState(flags.capsuleHideFullscreen())
    var quickSettings by remember { mutableStateOf(CapsuleTileService.isAvailable(context)) }
    fun setQuickSettings(on: Boolean) {
        CapsuleTileService.setAvailable(context, on)
        quickSettings = CapsuleTileService.isAvailable(context)
    }
    PageScaffold(CapsuleSettingsCopy.TITLE, onBack) {
        GroupCard {
            CapsuleMode.entries.forEachIndexed { i, m ->
                RadioRow(
                    CapsuleSettingsCopy.label(m), selected = m == mode, onClick = { onMode(m) },
                    subtitle = CapsuleSettingsCopy.detail(m), first = i == 0,
                )
            }
        }
        // 胶囊关着时,样式和行为的设置都收起来,只留「不用胶囊也能叫出 Mika」
        if (mode != CapsuleMode.Off) {
            GroupCard {
                ListRow(MikaIcons.More, stringResource(R.string.capsule_entries_title), first = true, onClick = onOpenEntries,
                    modifier = Modifier.testTag("capsule-entries")) { RowChevron() }
            }
            GroupLabel(stringResource(R.string.capsule_look_group))
            GroupCard {
                StepSlider(
                    CapsuleSettingsCopy.IDLE_OPACITY, "${idleOpacity.percent}%",
                    CapsuleIdleOpacity.entries.indexOf(idleOpacity),
                    onStep = { onIdleOpacity(CapsuleIdleOpacity.entries[it.coerceIn(CapsuleIdleOpacity.entries.indices)]) },
                    Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_IDLE_OPACITY), tag = "capsule-idle-opacity",
                )
                Hairline(start = 16.dp)
                StepSlider(
                    CapsuleSettingsCopy.CARD_SIZE, CapsuleSettingsCopy.scaleLabel(cardScale),
                    CapsuleCardScale.entries.indexOf(cardScale),
                    onStep = { onCardScale(CapsuleCardScale.entries[it.coerceIn(CapsuleCardScale.entries.indices)]) },
                    Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_CARD_SIZE), tag = "capsule-card-size",
                )
            }
            GroupCard {
                ListRow(MikaIcons.EyeOff, stringResource(R.string.capsule_hide_at_edge), first = true,
                    onClick = { flags.setCapsuleHideAtEdge(!hideAtEdge) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HIDE_AT_EDGE)) {
                    MikaSwitch(hideAtEdge, flags::setCapsuleHideAtEdge, Modifier.testTag("capsule-hide-at-edge"))
                }
                ListRow(MikaIcons.Screens, stringResource(R.string.capsule_hide_fullscreen),
                    onClick = { flags.setCapsuleHideFullscreen(!hideFullscreen) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN)) {
                    MikaSwitch(hideFullscreen, flags::setCapsuleHideFullscreen, Modifier.testTag("capsule-hide-fullscreen"))
                }
                ListRow(MikaIcons.Apps, stringResource(R.string.capsule_tile_enabled),
                    onClick = { setQuickSettings(!quickSettings) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_QUICK_SETTINGS)) {
                    MikaSwitch(quickSettings, ::setQuickSettings, Modifier.testTag("capsule-quick-settings"))
                }
            }
        }
        GroupLabel(stringResource(R.string.capsule_assistant_group))
        AssistantRoleRow()
        if (mode != CapsuleMode.Off) FooterNote(CapsuleSettingsCopy.BACKGROUND)
    }
}

/** 四档的滑块:名字和当前值在同一行,滑块在下面。 */
@Composable
private fun StepSlider(title: String, value: String, index: Int, onStep: (Int) -> Unit, modifier: Modifier, tag: String) {
    val c = MikaTheme.colors
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MikaType.Body, color = c.ink)
            Text(value, style = MikaType.Value, color = c.ink3)
        }
        Slider(
            value = index.toFloat(),
            onValueChange = { onStep(it.roundToInt()) },
            valueRange = 0f..3f,
            steps = 2,
            modifier = Modifier.testTag(tag),
        )
    }
}
