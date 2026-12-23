package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.wangzan101.mika.core.agent.SpeedFlags
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.task.ui.RunMetricsCopy
import com.wangzan101.mika.task.ui.TraceSettingsRows

/** 一个工程开关:[id] 用作测试标签,[change] 算出改过这一项之后的整组开关。 */
data class DevSwitch(
    val id: String, val title: String, val subtitle: String, val checked: Boolean, val change: (Boolean) -> SpeedFlags,
)

/**
 * 开发者选项「实验」组里还没定下来的提速开关(默认关)。其余提速已转正、一直开,不在这里列;
 * 评测仍可经 FeatureFlags.setSpeed 临时关掉它们做对比。开关的值与存储([SpeedFlags])不变。
 */
object DeveloperSwitches {
    fun experimental(flags: SpeedFlags): List<DevSwitch> = listOf(
        DevSwitch("deep-links", tr(R.string.dev_deep_links), tr(R.string.dev_deep_links_sub), flags.deepLinks) { flags.copy(deepLinks = it) },
    )
}

/** 当前看图模型的「看图定位已验证」:[model] 是它的模型名。 */
data class GroundingSetting(val model: String, val verified: Boolean)

object GroundingCopy {
    val GROUP: String get() = tr(R.string.cap_vision)
    val TITLE: String get() = tr(R.string.dev_grounding)

    fun subtitle(model: String) = tr(R.string.dev_grounding_sub, model)
}

/**
 * 设置 › 高级 › 开发者选项,按「是什么」分组:实验(直接打开页面;有看图模型时还有「看图定位已验证」,[grounding] 为 null 时不显示)、
 * 运行记录(详细 Trace、存储上限、运行统计、读取通知诊断)、工具(小应用库自检)。只在调试版和性能测试版出现。
 * 每个开关的说明压成标题下的一行,不在卡片底下堆段落。
 * [scrollState] 由切页的一方给进来,从「运行统计」回来才停在原来的位置。
 */
@Composable
fun DeveloperOptionsScreen(
    speed: SpeedFlags,
    onSpeed: (SpeedFlags) -> Unit,
    onBack: () -> Unit,
    grounding: GroundingSetting? = null,
    onGrounding: (Boolean) -> Unit = {},
    onOpenRunStats: (() -> Unit)? = null,
    /** 「读取通知诊断」;为 null 时不显示这一行。 */
    onOpenProactiveDiag: (() -> Unit)? = null,
    /** 「小应用库自检」：返回失败项，空即全过；为 null 时不显示这一行。 */
    onMiniAppSelfTest: (suspend () -> List<String>)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val scope = rememberCoroutineScope()
    var selfTest by remember { mutableStateOf<String?>(null) }
    PageScaffold(tr(R.string.settings_developer), onBack, scrollState = scrollState) {
        GroupLabel(tr(R.string.dev_experiments))
        GroupCard {
            DeveloperSwitches.experimental(speed).forEachIndexed { i, s ->
                // 整行都能点:开关小,行大
                ListRow(null, s.title, s.subtitle, first = i == 0, onClick = { onSpeed(s.change(!s.checked)) }) {
                    MikaSwitch(s.checked, { onSpeed(s.change(it)) }, Modifier.testTag("dev-${s.id}"))
                }
            }
            if (grounding != null) {
                ListRow(null, GroundingCopy.TITLE, GroundingCopy.subtitle(grounding.model), onClick = { onGrounding(!grounding.verified) }) {
                    MikaSwitch(grounding.verified, onGrounding, Modifier.testTag("dev-grounding-verified"))
                }
            }
        }
        GroupLabel(tr(R.string.dev_run_log))
        GroupCard {
            TraceSettingsRows()
            if (onOpenRunStats != null) {
                ListRow(null, RunMetricsCopy.STATS_TITLE, onClick = onOpenRunStats) { RowChevron() }
            }
            if (onOpenProactiveDiag != null) {
                ListRow(null, tr(R.string.proactive_diag_title), onClick = onOpenProactiveDiag, modifier = Modifier.testTag("dev-proactive-diag")) { RowChevron() }
            }
        }
        if (onMiniAppSelfTest != null) {
            GroupLabel(tr(R.string.dev_tools))
            GroupCard {
                if (onMiniAppSelfTest != null) {
                    val running = tr(R.string.dev_miniapp_selftest_running)
                    val passed = tr(R.string.dev_miniapp_selftest_passed)
                    val failed = tr(R.string.dev_miniapp_selftest_failed)
                    ListRow(
                        null, tr(R.string.dev_miniapp_selftest), selfTest ?: tr(R.string.dev_miniapp_selftest_sub), first = true,
                        onClick = {
                            if (selfTest != running) {
                                selfTest = running
                                scope.launch {
                                    val fails = runCatching { onMiniAppSelfTest() }.getOrElse { listOf("self-test crashed: $it") }
                                    selfTest = if (fails.isEmpty()) passed else failed.format(fails.size, fails.joinToString("; "))
                                }
                            }
                        },
                        modifier = Modifier.testTag("dev-miniapp-selftest"),
                    ) { RowChevron() }
                }
            }
        }
    }
}
