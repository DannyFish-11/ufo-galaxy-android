package com.wangzan101.mika.proactive

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.proactive.ui.ProactiveAppsScreen
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.core.proactive.GrantResult
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.TriageConsent
import com.wangzan101.mika.core.proactive.TriageGate
import com.wangzan101.mika.core.proactive.TriageTarget
import com.wangzan101.mika.core.model.usage.ProactiveBudget
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.RowChevron
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置 › 读取通知。只放要用户拿主意的:
 * 状态卡(总开关、一句现在的状态;没授权时一个「授权」按钮)→ 值得提醒(有没看的才出现)→ 读哪些 App(一行写几个;点进去在
 * [ProactiveAppsScreen] 里选)→ 页尾一句(发给谁、存多久)。打开就用模型页里选好的模型,不另外确认。
 * 归纳出的话题、联系人和各级归纳不在界面上,由 Mika 自己用(判定、任务里查通知);关掉开关时一起删。
 * 任务里一直可以问通知;敏感类推断不做;每日上限由 Mika 定;诊断在开发者选项([ProactiveDiagScreen])。
 */
@Composable
fun ProactiveScreen(
    onBack: () -> Unit,
    /** 没有通知使用权时跳到设置 › 权限那一行;为空时就地授权(内置助手或系统页)。 */
    onOpenPermission: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as MikaApp
    val runtime = app.proactive
    val enabled by runtime.enabled.collectAsState()
    val connected by runtime.isConnected.collectAsState()
    val allowed by runtime.allowed.state.collectAsState()
    val appsAuto by runtime.appsAuto.collectAsState()
    val inbox by runtime.inbox.state.collectAsState()
    val triage by runtime.triageState.collectAsState()
    val learnState by runtime.learnState.collectAsState()
    val limit by runtime.triageLimit.collectAsState()
    // 判定和归纳实际会用的服务商和模型:功能开着时才去取(关着不碰模型配置;打开开关那一下另取);回到本页时重读
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    var targetRead by remember { mutableStateOf(0) }
    LaunchedEffect(enabled, targetRead) { target = if (enabled) runtime.triageTarget() else null }
    // 打开就用选好的模型(没配模型先开着收,不发任何东西);关掉直接关,读过的一起删
    val toggle: (Boolean) -> Unit = { on -> runtime.setEnabled(on) }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    // 可选的 App(包名 → 名字);读出来之前是 null
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    // 改「读不读」没存下来(存储满了之类):提示再选一次。只要名单还有没写成的「不读」就一直提示
    // (上次运行留下的也算),不只看最近那一次——中间改别的 App 是成的,不能把提示带走
    var unsaved by remember { mutableStateOf(runtime.allowed.dirty) }
    val setReading: (String, Boolean) -> Unit = { pkg, read ->
        unsaved = !runtime.setAppReading(pkg, read) || runtime.allowed.dirty
    }
    // 「授权」:内置助手能用就由它替你打开通知使用权;用不了或没成,打开系统的通知使用权页。跑的时候转圈、不能再点
    val phone = remember { PhoneServices.of(context) }
    val shellStatus by phone.shellControl.status.collectAsState()
    val helperShell by phone.hub.shell.collectAsState()
    val helperUsable = helperShell != null || shellStatus != BuiltinShellStatus.NotPaired
    var granting by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val openSystemAccess = {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }
    val grant: () -> Unit = {
        if (onOpenPermission != null) onOpenPermission(com.wangzan101.mika.settings.ui.SettingsFocusKey.PERM_NOTIFICATION_ACCESS)
        else if (!helperUsable) openSystemAccess()
        else {
            granting = true
            uiScope.launch {
                val r = runtime.grantViaHelper()
                authorized = runtime.authorized()
                granting = false
                if (r != GrantResult.Granted && !authorized) openSystemAccess()
            }
        }
    }
    // 超时后命令仍可能生效:监听连上时也重读授权
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    // 从系统设置、模型页回来时重读授权和模型
    LifecycleResumeEffect(Unit) {
        authorized = runtime.authorized()
        targetRead++
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        // Mika 自己的各个安装包(正式版、.dev 等)不给选
        apps = withContext(Dispatchers.IO) {
            runCatching { launchableApps(app.packageManager, app.packageName) }.getOrDefault(emptyList())
                .filterNot { NoticeFilter.isSelf(it.first) }
        }
    }
    // 模型配置和用量账本只在主动能力开着时才碰
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsState()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    // 「读哪些 App」是下面一页;放在所有 remember 之后,回来时本页的状态还在
    var appsOpen by rememberSaveable { mutableStateOf(false) }
    if (appsOpen) return ProactiveAppsScreen(
        apps, allowed, auto = appsAuto, unreadable = !runtime.allowed.readable, unsaved = unsaved,
        onReading = setReading, onBack = { appsOpen = false },
    )
    val gate = TriageGate.of(true, target?.let(TriageConsent::of), target)

    PageScaffold(stringResource(R.string.proactive_title), onBack) {
        // ---- 状态卡:开关,和一句现在的状态;没授权时一个按钮 ----
        GroupCard {
            ListRow(null, stringResource(R.string.proactive_switch), first = true, onClick = { toggle(!enabled) }) {
                MikaSwitch(enabled, toggle, Modifier.testTag("proactive-switch"))
            }
            if (enabled) when {
                !authorized -> ListRow(null, stringResource(R.string.proactive_unauthorized), onClick = if (granting) null else grant) {
                    if (granting) CircularProgressIndicator(Modifier.size(20.dp).testTag("proactive-helper-grant-busy"), strokeWidth = 2.dp)
                    else MikaButton(
                        stringResource(if (onOpenPermission != null) R.string.perm_go else R.string.proactive_grant), onClick = grant,
                        kind = ButtonKind.Tonal, size = ButtonSize.Small, modifier = Modifier.testTag("proactive-grant"),
                    )
                }
                gate == TriageGate.NoModel -> ListRow(null, stringResource(R.string.proactive_triage_no_model))
                budgetOut -> ListRow(null, stringResource(R.string.proactive_learn_state_budget))
                // 连不上判定用的模型、正停着:不写「正在工作」
                triage.status == TriageStatus.Unreachable -> ListRow(null, stringResource(R.string.proactive_triage_state_unreachable))
                !connected -> ListRow(null, stringResource(R.string.proactive_listener, stringResource(R.string.proactive_state_unbound)))
                else -> ListRow(null, stringResource(R.string.proactive_status_working, inbox.received))
            }
        }
        // 值得提醒的入口(胶囊显示不了时从这里进):有没看的才出现
        val hints by runtime.hints.collectAsState()
        if (enabled && hints.unseen > 0) NoticeHintEntry(hints)

        // ---- 读哪些 App:一行,写读几个;点进去选 ----
        val reading = allowed.filterNot(NoticeFilter::isSelf)
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(
                null, stringResource(R.string.proactive_apps_title),
                first = true, onClick = { appsOpen = true }, modifier = Modifier.testTag("proactive-apps"),
            ) {
                RowValue(pluralStringResource(R.plurals.proactive_apps_count, reading.size, reading.size))
                RowChevron()
            }
        }
        if (!runtime.allowed.readable || unsaved) FooterNote(stringResource(if (unsaved) R.string.proactive_apps_unsaved else R.string.proactive_apps_unreadable))

        // ---- 页尾:一句发给谁、存多久 ----
        FooterNote(stringResource(R.string.proactive_footer))
    }
}
