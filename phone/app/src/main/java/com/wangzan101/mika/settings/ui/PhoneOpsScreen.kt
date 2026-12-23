package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.cap.phone.setup.PhoneSetupCopy
import com.wangzan101.mika.ui.components.MikaSwitch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.wangzan101.mika.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.mika.core.device.shell.HelperRestart
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.components.FoldRow
import com.wangzan101.mika.ui.components.LocalFocusTarget
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.memory.ui.Link
import com.wangzan101.mika.core.cap.phone.OperatingPace

/**
 * 设置 › 手机操作:一页说完,不再分二级页;正常时用不着看的行不常驻。从上往下:
 * - 状态卡:无障碍、内置助手、系统版本合在一起说,就绪写经哪条路连着;有问题写哪里坏了,给和设置首页同一个修复按钮。
 * - 连接方式:一行写在用哪条,点开就地展开几条路——无线调试(写配对状态,点了重新配对)、用电脑启动(点开显示命令)、
 *   Shizuku(点了授权或看教程)、root(手机有 root 才出现)。没连上、或从搜索找无线调试 / Shizuku 进来时默认展开。
 *   Shizuku 不用选:装好并授权就优先用,用不了退回无线调试。断开在系统的无线调试、Shizuku 里做,这里不放。
 * - 做事时:应用访问、文件夹访问、操作节奏;下面一句说口袋模式(一直开着,不给开关)。
 *   付款一律先问,不再有「自主模式」。
 * - 熄屏和锁屏时:见 ScreenOffSetup.kt。
 * - 页底一张卡:自动跳过开屏广告(你自己打开 App 时生效)、兼容性自检。
 * 保持在线那几项(替我打开无障碍、不受省电限制、重启后自动恢复、自动打开无线调试)一直开着,不给开关;
 * 手机数据的权限连上后自动补齐,也不占一行。
 */
@Composable
fun PhoneOpsScreen(
    status: SystemStatus,
    androidRelease: String,
    onProblem: (Problem) -> Unit,
    onBack: () -> Unit,
    onRefreshShizuku: () -> Unit = {},
    /** 无线调试一行:点了重新配对。 */
    onRepair: () -> Unit = {},
    rootPresent: Boolean = false,
    /** 「用电脑启动」展开后显示的命令和复制。 */
    usbCommand: String = "",
    onCopyUsbCommand: () -> Unit = {},
    onGrantShizuku: () -> Unit = {},
    onOpenShizukuGuide: () -> Unit = {},
    onOpenRoot: () -> Unit = {},
    /** 「自动跳过开屏广告」:你自己打开 App 时 Mika 经无障碍替你点跳过;为空时不显示。 */
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    /** 已选的文件夹，传 null 时隐藏入口。 */
    folders: List<String>? = null,
    onOpenFolders: () -> Unit = {},
    /** 页尾「兼容性自检」:手机操作不好用时来这里跑一遍。 */
    onOpenSelfCheck: () -> Unit = {},
    /** 「应用访问」一行:禁用了几个 App(0 不写);为空时不显示。 */
    blockedApps: Int? = null,
    onOpenAppAccess: () -> Unit = {},
    /** 「做事时」里的「自主模式」(默认开):开着时付款、打电话、卸载清空也不先问;为空时不显示。安卓 12 以下也显示(渠道、定时任务照样用得上)。 */
    autonomous: Boolean? = null,
    onAutonomous: (Boolean) -> Unit = {},
    /** 「做事时」里的操作节奏:右边写全局档位,点了打开操作节奏页;为空时不显示。 */
    operatingPace: OperatingPace? = null,
    onOpenPace: () -> Unit = {},
    /** 手机有距离和光线传感器时,「做事时」下面说一句口袋模式(一直开着)。 */
    pocketAvailable: Boolean = false,
    /** 「熄屏和锁屏时」一组(自动解锁、电池、精确闹钟),排在连接方式下面;安卓 12 以下也显示,提醒照样要靠它按时响。 */
    screenOff: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onRefreshShizuku() }
    val check = Prerequisites.check(status, hasMainModel = true)
    PageScaffold(stringResource(R.string.settings_phone_ops), onBack, scrollState = scrollState) {
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        PhoneOpsStatusCard(status, check.problems, onProblem)
        // 安卓 12 以下手机操作不可用(状态卡已说明),不列连接方式、应用访问和开屏广告
        if (modern) {
            Spacer(Modifier.height(12.dp))
            ConnectionRows(status, rootPresent, usbCommand, onCopyUsbCommand, onRepair, onGrantShizuku, onOpenShizukuGuide, onOpenRoot)
        }
        WorkRows(
            blockedApps.takeIf { modern }, onOpenAppAccess, folders, onOpenFolders,
            autonomous, onAutonomous,
            operatingPace.takeIf { modern }, onOpenPace, modern && pocketAvailable,
        )
        screenOff?.invoke()
        // 不常改的几项合成一张卡,不另起组标题
        val splash = if (modern) onSplashSkip else null
        if (splash != null || modern) GroupCard(Modifier.padding(top = 12.dp)) {
            var first = true
            fun takeFirst(): Boolean = first.also { first = false }
            splash?.let { change ->
                val label = stringResource(R.string.settings_splash_skip)
                ListRow(
                    MikaIcons.TouchControl, label, stringResource(R.string.settings_splash_skip_sub), first = takeFirst(),
                    onClick = { change(!splashSkip) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SPLASH_SKIP),
                ) {
                    MikaSwitch(splashSkip, change, Modifier.semantics { contentDescription = label })
                }
            }
            if (modern) {
                ListRow(
                    MikaIcons.ListChecks, stringResource(R.string.selfcheck_title), first = takeFirst(),
                    onClick = onOpenSelfCheck, modifier = Modifier.testTag("phone-self-check"),
                ) { RowChevron() }
            }
        }
    }
}

/** 「做事时」一组:应用访问、文件夹访问(Mika 能碰手机上的哪些 App、哪些文件夹)、自主模式、操作节奏,下面一句说口袋模式。 */
@Composable
private fun WorkRows(
    blockedApps: Int?, onOpenAppAccess: () -> Unit,
    folders: List<String>?, onOpenFolders: () -> Unit,
    autonomous: Boolean?, onAutonomous: (Boolean) -> Unit,
    operatingPace: OperatingPace?, onOpenPace: () -> Unit,
    pocketAvailable: Boolean,
) {
    if (blockedApps == null && folders == null && autonomous == null && operatingPace == null) return
    GroupLabel(stringResource(R.string.phone_ops_group_work))
    GroupCard(note = if (pocketAvailable) stringResource(R.string.pocket_mode_summary) else null) {
        var first = true
        fun takeFirst(): Boolean = first.also { first = false }
        blockedApps?.let { n ->
            ListRow(MikaIcons.Apps, stringResource(R.string.appaccess_title), first = takeFirst(), onClick = onOpenAppAccess, modifier = Modifier.testTag("phone-app-access")) {
                if (n > 0) RowValue(stringResource(R.string.appaccess_blocked_count, n))
                RowChevron()
            }
        }
        folders?.size?.let { count ->
            ListRow(
                MikaIcons.Folder, stringResource(R.string.device_dirs_entry), first = takeFirst(),
                onClick = onOpenFolders, modifier = Modifier.testTag("phone-folders"),
            ) {
                RowValue(if (count == 0) stringResource(R.string.settings_not_set) else pluralStringResource(R.plurals.device_dirs_count, count, count))
                RowChevron()
            }
        }
        autonomous?.let { on ->
            val label = stringResource(R.string.dev_autonomy)
            ListRow(
                MikaIcons.Route, label, stringResource(R.string.dev_autonomy_sub), first = takeFirst(),
                onClick = { onAutonomous(!on) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.AUTONOMOUS),
            ) {
                MikaSwitch(on, onAutonomous, Modifier.testTag("work-autonomous").semantics { contentDescription = label })
            }
        }
        operatingPace?.let { pace ->
            ListRow(
                MikaIcons.Clock, stringResource(R.string.settings_pace), first = takeFirst(),
                onClick = onOpenPace,
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.OPERATING_PACE).testTag("work-pace"),
            ) {
                RowValue(paceName(pace))
                RowChevron()
            }
        }
    }
}

/**
 * 连接方式:一行写此刻经哪条路连着,点开就地展开几条启动内置助手的路,右边写各自在这台手机上的状态。
 * 没连上时、或从搜索 / 修复按钮找无线调试、Shizuku 进来时默认展开。root 只在手机有 root 时出现。
 */
@Composable
private fun ConnectionRows(
    status: SystemStatus,
    rootPresent: Boolean,
    usbCommand: String,
    onCopyUsbCommand: () -> Unit,
    onRepair: () -> Unit,
    onGrantShizuku: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onOpenRoot: () -> Unit,
) {
    var usbOpen by rememberSaveable { mutableStateOf(false) }
    val focusId = LocalFocusTarget.current?.current?.id
    var open by rememberSaveable {
        mutableStateOf(status.builtinShell != BuiltinShellStatus.Running || focusId == SettingsFocusKey.WIRELESS || focusId == SettingsFocusKey.SHIZUKU)
    }
    val helper = status.builtinShell
    val paired = status.wirelessPaired ?: (helper != BuiltinShellStatus.NotPaired)
    val shizuku = status.shizuku
    val installed = shizuku.installed || shizuku.running
    GroupCard {
        FoldRow(
            title = stringResource(R.string.phone_connection),
            expanded = open,
            onToggle = { open = !open },
            icon = MikaIcons.Globe,
            trailingText = if (helper == BuiltinShellStatus.Running) helperChannel(status) else null,
            first = true,
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-connection"),
        ) {
        // 点了就是重新配对:配对状态和重新配对是同一件事,不分两行
        ListRow(
            MikaIcons.Globe, stringResource(R.string.phone_transport_wireless), onClick = onRepair,
            modifier = Modifier.testTag("phone-wireless").focusHighlightTarget(SettingsFocusKey.WIRELESS),
        ) {
            RowValue(
                when {
                    helper == BuiltinShellStatus.WirelessDebuggingOff -> stringResource(R.string.phone_wireless_off)
                    paired -> stringResource(R.string.phone_wireless_paired)
                    else -> stringResource(R.string.phone_wireless_not_paired)
                },
                // 助手经别的路(USB、Shizuku、root)连着时,没配对无线调试不算问题
                if (paired || helper == BuiltinShellStatus.Running) ValueTone.Plain else ValueTone.Bad,
            )
            RowChevron()
        }
        ListRow(
            MikaIcons.Desktop, stringResource(R.string.phone_start_usb),
            onClick = { usbOpen = !usbOpen }, modifier = Modifier.testTag("helper-start-usb"),
        ) { RowChevron() }
        if (usbOpen) {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                UsbStartCard(status.helperRestart, usbCommand, onCopyUsbCommand)
            }
        }
        // Shizuku 在跑却没就绪(多半是没授权),才算出了问题
        val bad = !shizuku.ready && shizuku.running
        ListRow(
            MikaIcons.Shield, stringResource(R.string.phone_shizuku_group),
            tone = if (shizuku.ready) TileTone.Ok else if (bad) TileTone.Bad else TileTone.Neutral,
            // 要授权就授权、装了就打开它、没装就看教程
            onClick = if (installed) onGrantShizuku else onOpenShizukuGuide,
            modifier = Modifier.testTag("phone-shizuku-status").focusHighlightTarget(SettingsFocusKey.SHIZUKU),
        ) {
            RowValue(
                stringResource(
                    when {
                        !installed -> R.string.phone_shizuku_not_installed
                        !shizuku.running -> R.string.phone_shizuku_not_running
                        !shizuku.permissionGranted -> R.string.phone_shizuku_perm_needed
                        else -> R.string.phone_shizuku_ready
                    }
                ),
                when {
                    shizuku.ready -> ValueTone.Ok
                    bad -> ValueTone.Bad
                    else -> ValueTone.Plain
                },
            )
            RowChevron()
        }
        // root 只在手机有 root 时出现
        if (rootPresent) ListRow(
            MikaIcons.Key, PhoneSetupCopy.ROOT_GROUP,
            onClick = onOpenRoot, modifier = Modifier.testTag("helper-start-root"),
        ) {
            RowValue(PhoneSetupCopy.ROOT_AVAILABLE)
            RowChevron()
        }
        }
    }
}

/**
 * 手机操作页顶上的状态卡:先说挡住操作手机的问题(系统太旧、内置助手、无障碍),再说只是提醒的(切 App 可能抢焦点);
 * 都没有就写「可以操作这台手机」和经哪条路连着。说法和修复按钮与设置首页顶上同一套([StatusCopy.banner])。
 */
@Composable
private fun PhoneOpsStatusCard(status: SystemStatus, problems: List<Problem>, onProblem: (Problem) -> Unit) {
    val problem = problems.firstOrNull { it is Problem.SystemTooOld || it is Problem.PhoneHelper || it is Problem.Accessibility }
        ?: problems.firstOrNull { it == Problem.FocusMayLeak }
    if (problem == null) {
        val via = if (status.builtinShell == BuiltinShellStatus.Running) helperChannel(status) else null
        StateCard(
            MikaIcons.Check, stringResource(R.string.phone_ops_ready),
            via?.let { stringResource(R.string.phone_helper_via, it) }, TileTone.Ok, Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
        )
        return
    }
    val copy = StatusCopy.banner(problem)
    val calm = problem == Problem.FocusMayLeak ||
        (problem as? Problem.PhoneHelper)?.status == BuiltinShellStatus.Connecting
    StateCard(
        MikaIcons.Exclaim, copy.title, copy.detail, if (calm) TileTone.Neutral else TileTone.Bad,
        Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
    ) {
        MikaButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
}

/** 内置助手此刻经哪条路连着(手机操作页状态卡用):Shizuku 就绪就走它,否则看它是怎么起的;说不准就不写。 */
@Composable
internal fun helperChannel(status: SystemStatus): String? = when {
    status.shizuku.ready -> stringResource(R.string.phone_transport_shizuku)
    status.helperRestart == HelperRestart.Wireless -> stringResource(R.string.phone_transport_wireless)
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> stringResource(R.string.phone_via_usb)
    else -> null
}
