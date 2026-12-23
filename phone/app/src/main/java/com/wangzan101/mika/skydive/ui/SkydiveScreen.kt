package com.wangzan101.mika.skydive.ui

import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ui.TopBarIcon
import com.wangzan101.mika.chat.ui.TopBarShape
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLive
import com.wangzan101.mika.skydive.SkydiveController
import com.wangzan101.mika.skydive.SkydiveController.Phase
import com.wangzan101.mika.skydive.SkydiveTeach
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.GlassSurface
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSheet
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Skydive 实时操控(聊天页右上角 ⋯ 进来;设计稿 docs/design/prototypes/2026-12-21-skydive-voice-v3.html)。
 * 白底,和 Mika 别的页一样。中间是 Mika 自己的一块虚拟屏:屏上除了 Skydive 的手指(一个小黑箭头)什么都不放,
 * 边框也不表示任何状态。你刚说的话(灰色小字)和它此刻在做什么(黑字)写在屏下面两行。
 * 底部黑色圆钮是整页唯一会动的东西:在听时音柱跟着声音跳,它干活时变方块、按了停。右边是暂停:真正断开 Skydive,不耗额度;
 * 一会儿没动静、Mika 退到后台也自动暂停(后者回来自动续上)。不进聊天记录;没登录时整页只做登录。
 */
@Composable
fun SkydiveScreen(
    onBack: () -> Unit,
    /** 内置助手此刻的状态:从没配对过就不用干等,弄好(变成 Running)时自动再连。 */
    phoneHelper: BuiltinShellStatus = BuiltinShellStatus.Running,
    /** 「手机操作没设置好」页上的按钮:去和对话页同一个手机操作引导 / 修复。 */
    onPhoneSetup: () -> Unit = {},
) {
    val context = LocalContext.current
    val c = MikaTheme.colors
    val phase by SkydiveController.phase.collectAsState()
    var menu by remember { mutableStateOf(false) }
    // 全屏:虚拟屏铺满整页,顶部只留一条半透明胶囊
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { SkydiveController.enter(context, phoneReady = phoneHelper !is BuiltinShellStatus.NotPaired) }
    // 去设置里弄好手机操作回来(或在别处连上了),还停在「没设置好」就自动再连,不用退出重进
    LaunchedEffect(phoneHelper) { if (phoneHelper == BuiltinShellStatus.Running && SkydiveController.phase.value == Phase.NoPhone) SkydiveController.connect(context) }
    // 离开 Mika(回桌面、切到别的 App)就暂停,回来自动续上:连着就在耗额度
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { SkydiveController.backgrounded() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { SkydiveController.foregrounded(context) }
    val leave = { SkydiveController.leave(); onBack() }
    val live = phase == Phase.Connecting || phase == Phase.Live || phase == Phase.Paused
    // 全屏时返回先退出全屏
    BackHandler { if (full && live) full = false else leave() }

    Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        when (phase) {
            Phase.SignIn, Phase.SigningIn, Phase.NoPlan -> SkydiveSignInPage(busy = phase == Phase.SigningIn, noPlan = phase == Phase.NoPlan)
            Phase.NoPhone -> Empty(null, stringResource(R.string.skydive_no_phone), stringResource(R.string.skydive_phone_setup), onClick = onPhoneSetup)
            Phase.Unsupported -> Empty(null, stringResource(R.string.skydive_unsupported), null) {}
            Phase.Ended -> {
                val problem by SkydiveController.problem.collectAsState()
                Empty(null, stringResource(R.string.skydive_failed, problem.orEmpty()), stringResource(R.string.skydive_reconnect)) {
                    SkydiveController.connect(context)
                }
            }
            Phase.Connecting, Phase.Live, Phase.Paused -> LiveBody(phase, full) { full = it }
        }
        // 没有顶栏:返回和 ⋯ 是两颗小圆按钮,放在屏幕上方两侧的空白里;全屏时收起来
        if (!(full && live)) {
            CornerButton(MikaIcons.Back, stringResource(R.string.back), "skydive-back", Modifier.align(Alignment.TopStart), onClick = leave)
            if (live || phase == Phase.Ended || phase == Phase.NoPlan) {
                CornerButton(MikaIcons.More, stringResource(R.string.more), "skydive-more", Modifier.align(Alignment.TopEnd)) { menu = true }
            }
        }
    }
    if (menu) MoreSheet(onDismiss = { menu = false })
}

/** 角落里的小圆按钮(返回、⋯)。 */
@Composable
private fun CornerButton(icon: ImageVector, label: String, tag: String, modifier: Modifier, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Box(
        modifier.padding(8.dp).size(34.dp)
            .shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.06f), spotColor = Color.Black.copy(alpha = 0.06f))
            .clip(CircleShape).background(c.surface).border(0.5.dp, c.hair, CircleShape)
            .clickable(onClickLabel = label, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(18.dp), tint = c.ink) }
}

/** 一句话的空态:虚线小框、标题、说明、一个按钮。 */
@Composable
private fun Empty(title: String?, body: String, button: String?, note: String? = null, busy: Boolean = false, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(width = 120.dp, height = 250.dp).border(1.5.dp, c.hair, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Icon(MikaIcons.TouchControl, null, Modifier.size(34.dp), tint = c.ink3)
        }
        Spacer(Modifier.height(28.dp))
        title?.let { Text(it, style = MikaType.Title, color = c.ink, textAlign = TextAlign.Center) }
        Spacer(Modifier.height(8.dp))
        Text(body, style = MikaType.Body, color = c.ink2, textAlign = TextAlign.Center)
        button?.let {
            Spacer(Modifier.height(22.dp))
            MikaButton(it, onClick, enabled = !busy, size = ButtonSize.Medium, modifier = Modifier.testTag("skydive-primary"))
        }
        note?.let {
            Spacer(Modifier.height(14.dp))
            Text(it, style = MikaType.Hint, color = c.ink3, textAlign = TextAlign.Center)
        }
    }
}

/**
 * 连上以后。普通:虚拟屏(左右留出放角落按钮的空)、屏下两行状态、底部语音坞或打字条。
 * 全屏:虚拟屏铺满,顶部正中一条半透明胶囊(状态、主按钮、退出全屏),状态始终看得见。
 */
@Composable
private fun LiveBody(phase: Phase, full: Boolean, onFull: (Boolean) -> Unit) {
    val context = LocalContext.current
    val live by SkydiveController.live.collectAsState()
    val state = live?.state?.collectAsState()?.value
    // 进来、每次连上都是语音页;打字发出一句后也回到语音页(在听就不用输入框)
    var typing by remember { mutableStateOf(false) }
    LaunchedEffect(live) { typing = false }
    // 「点中间暂停」只在前几次进来时教一下
    val teach = remember { SkydiveTeach.take(context) }
    val paused = phase == Phase.Paused
    val stage by SkydiveController.stage.collectAsState()
    val text = statusText(state, live, paused, typing && !paused)
    if (full) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            stage?.let { s -> Stage(s.width.toFloat() / s.height.coerceAtLeast(1), state, live, full = true) }
            Island(state, paused, text, Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) { onFull(false) }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 50.dp).padding(top = 8.dp), contentAlignment = Alignment.Center) {
            stage?.let { s -> Stage(s.width.toFloat() / s.height.coerceAtLeast(1), state, live, full = false) }
        }
        Status(state, text, teach && !typing && !paused)
        if (typing && !paused) TypeBar(enabled = state != null && state != SkydiveLive.State.Connecting, onVoice = { typing = false }, onSent = { typing = false })
        else Dock(state, paused, onKeyboard = { typing = true }, onFull = { onFull(true) })
    }
}

/** 虚拟屏:画面、它的手指和落指波纹。边框一直不变。用户碰一下就是自己在操作。 */
@Composable
private fun Stage(ratio: Float, state: SkydiveLive.State?, live: SkydiveLive?, full: Boolean) {
    val c = MikaTheme.colors
    val stage by SkydiveController.stage.collectAsState()
    val frame = stage?.frames?.collectAsState()?.value
    val pointer = live?.pointer?.collectAsState()?.value
    val shape = RoundedCornerShape(if (full) 0.dp else 22.dp)
    // 波纹:(编号, 位置, 是不是用户自己点的)
    val ripples = remember { mutableStateListOf<Triple<Long, Offset, Boolean>>() }
    LaunchedEffect(live) { live?.taps?.collect { (x, y) -> ripples += Triple(System.nanoTime(), Offset(x, y), false) } }
    Box(
        Modifier.aspectRatio(ratio)
            .then(if (full) Modifier else Modifier.shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.10f)))
            .clip(shape).background(Color.White).then(if (full) Modifier else Modifier.border(1.dp, c.hair, shape))
            .testTag("skydive-stage")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val t0 = down.uptimeMillis
                    val pts = mutableListOf(Triple(down.position.x / size.width, down.position.y / size.height, 0L))
                    var moved = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: break
                        if (hypot(ch.position.x - down.position.x, ch.position.y - down.position.y) > viewConfiguration.touchSlop) moved = true
                        pts += Triple(ch.position.x / size.width, ch.position.y / size.height, ch.uptimeMillis - t0)
                        if (!ch.pressed) break
                    }
                    val clamp = pts.map { Triple(it.first.coerceIn(0f, 1f), it.second.coerceIn(0f, 1f), it.third) }
                    ripples += Triple(System.nanoTime(), Offset(clamp.first().first, clamp.first().second), true)
                    if (moved) SkydiveController.userStroke(clamp.filterIndexed { i, _ -> i % maxOf(1, clamp.size / 30) == 0 } + clamp.last())
                    else SkydiveController.userTap(clamp.first().first, clamp.first().second)
                }
            },
    ) {
        frame?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        ripples.toList().forEach { (id, at, user) ->
            key(id) {
                val a = remember { Animatable(0f) }
                LaunchedEffect(Unit) { a.animateTo(1f, tween(520)); ripples.removeAll { it.first == id } }
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle((if (user) Color(0xFF8E8E93) else Color(0xFF1C1C1E)).copy(alpha = 1f - a.value), (12 + 16 * a.value).dp.toPx(),
                        Offset(at.x * size.width, at.y * size.height), style = Stroke(2.5.dp.toPx()))
                }
            }
        }
        if (state is SkydiveLive.State.Working) pointer?.let { (x, y) -> Cursor(x, y) }
    }
}

/** 它的手指:一个小黑箭头,滑到下一处。 */
@Composable
private fun Cursor(x: Float, y: Float) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    val ax by animateFloatAsState(x, tween(420), label = "cx")
    val ay by animateFloatAsState(y, tween(420), label = "cy")
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().onSizeChanged { box = it }) {
        val px = (ax * box.width).roundToInt() - with(density) { 3.dp.roundToPx() }
        val py = (ay * box.height).roundToInt() - with(density) { 2.dp.roundToPx() }
        Box(Modifier.offset { IntOffset(px, py) }) {
            Canvas(Modifier.size(20.dp)) {
                val s = size.width / 24f
                val path = Path().apply { moveTo(4 * s, 3 * s); lineTo(10.5f * s, 20 * s); lineTo(12.9f * s, 12.9f * s); lineTo(20 * s, 10.5f * s); close() }
                drawPath(path, Color(0xFF1C1C1E))
                drawPath(path, Color.White, style = Stroke(1.6f * s))
            }
        }
    }
}

/** 状态文字:[said] 是你刚说的一句(灰字,没有为空),[line] 是此刻的状态(黑字),[working] / [talking] 决定前面画黑点还是小声波。 */
private class StatusText(val said: String, val line: String, val working: Boolean, val talking: Boolean, val paused: Boolean, val giveBack: Boolean)

/** 屏下那行和全屏胶囊共用的状态文字。 */
@Composable
private fun statusText(state: SkydiveLive.State?, live: SkydiveLive?, paused: Boolean, typing: Boolean): StatusText {
    val said by SkydiveController.lastSaid.collectAsState()
    val micOn by SkydiveController.mic.collectAsState()
    val step = live?.step?.collectAsState()?.value
    var fresh by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        fresh = state is SkydiveLive.State.Idle && (state.done || state.stopped)
        if (fresh) { delay(3500); fresh = false }
    }
    // 打字时不写「在听」那句:要打字就用不着它
    val idle = if (typing) "" else if (micOn) stringResource(R.string.skydive_listening) else stringResource(R.string.skydive_hint)
    val reason by SkydiveController.pauseReason.collectAsState()
    val soundNote by SkydiveController.soundNote.collectAsState()
    val talking = skydiveTalking()
    val heard = live?.said?.collectAsState()?.value.orEmpty()
    val line = when {
        soundNote != null -> stringResource(if (soundNote == true) R.string.skydive_sound_on else R.string.skydive_sound_off)
        paused && reason == SkydiveController.PauseReason.Idle -> stringResource(R.string.skydive_paused_idle)
        paused -> stringResource(R.string.skydive_paused)
        talking && state != SkydiveLive.State.Working ->
            if (heard.isNotBlank()) stringResource(R.string.skydive_said, heard) else stringResource(R.string.skydive_speaking)
        state == null || state == SkydiveLive.State.Connecting -> stringResource(R.string.skydive_connecting)
        state == SkydiveLive.State.Working -> step?.let { stepText(it) } ?: stringResource(R.string.skydive_working)
        state == SkydiveLive.State.Paused -> stringResource(R.string.skydive_mine)
        state is SkydiveLive.State.Idle && fresh && state.stopped -> stringResource(R.string.skydive_stopped)
        state is SkydiveLive.State.Idle && fresh -> stringResource(R.string.skydive_done)
        else -> idle
    }
    val showSaid = said.isNotBlank() && !paused && (state == SkydiveLive.State.Working || state == SkydiveLive.State.Paused || fresh)
    return StatusText(if (showSaid) said else "", line, state == SkydiveLive.State.Working && !paused, talking && !paused,
        paused, state == SkydiveLive.State.Paused && !paused)
}

/**
 * 屏下两行,贴着下面的按钮:上面灰色小字是你刚说的一句,下面黑字是它此刻在做什么(在做时前面一个黑点)。
 * 前几次进来,在听时下面多一行灰字教「点中间暂停」;你在操作时下面一颗「交还」。
 */
@Composable
private fun Status(state: SkydiveLive.State?, t: StatusText, teach: Boolean) {
    val c = MikaTheme.colors
    val showTeach = teach && state is SkydiveLive.State.Idle && t.said.isEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 6.dp).height(if (t.giveBack) 86.dp else 46.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        if (t.said.isNotEmpty()) Text(t.said, fontSize = 13.sp, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Row(Modifier.padding(top = if (t.said.isNotEmpty()) 3.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            if (t.working) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(c.ink))
                Spacer(Modifier.width(7.dp))
            } else if (t.talking) {
                Wave()
                Spacer(Modifier.width(7.dp))
            }
            Text(t.line, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showTeach) Text(stringResource(R.string.skydive_teach_pause), fontSize = 12.sp, color = c.ink3, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        if (t.giveBack) {
            Spacer(Modifier.height(8.dp))
            MikaButton(stringResource(R.string.skydive_give_back), SkydiveController::giveBack, size = ButtonSize.Small,
                modifier = Modifier.testTag("skydive-give-back"))
        }
    }
}

/**
 * 全屏时顶部正中的半透明胶囊(像灵动岛,压在 App 的状态栏那一条上,不挡底部导航):
 * 左边小圆钮和底部主按钮一样(看状态、点了暂停 / 停下 / 继续),中间一行状态(你刚说的话优先),右边退出全屏。
 */
@Composable
private fun Island(state: SkydiveLive.State?, paused: Boolean, t: StatusText, modifier: Modifier, onExit: () -> Unit) {
    val context = LocalContext.current
    val working = state is SkydiveLive.State.Working
    val connecting = !paused && (state == null || state == SkydiveLive.State.Connecting)
    val level by SkydiveController.micLevel.collectAsState()
    val micOn by SkydiveController.mic.collectAsState()
    Row(
        modifier.height(34.dp).widthIn(max = 300.dp).clip(RoundedCornerShape(17.dp)).background(Color(0xFF1C1C1E).copy(alpha = 0.72f))
            .padding(start = 5.dp, end = 4.dp).testTag("skydive-island"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = if (connecting) 0.4f else 1f))
                .clickable(enabled = !connecting) {
                    when {
                        paused -> SkydiveController.resume(context)
                        working -> SkydiveController.stop()
                        else -> SkydiveController.pause(SkydiveController.PauseReason.Manual)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                paused -> Icon(MikaIcons.Play, null, Modifier.size(12.dp).offset(x = 1.dp), tint = Ink)
                working -> Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(Ink))
                else -> Row(horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.CenterVertically) {
                    val lv = if (micOn) level else 0f
                    listOf(0.6f, 1f, 1f, 0.6f).forEach { w -> Box(Modifier.size(width = 2.dp, height = (4 + 9 * w * maxOf(lv, 0.08f)).dp).clip(RoundedCornerShape(1.dp)).background(Ink)) }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        val line = t.said.takeIf { it.isNotEmpty() && !working } ?: t.line
        Text(line, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(4.dp))
        val exit = stringResource(R.string.skydive_exit_fullscreen)
        Box(Modifier.size(26.dp).clip(CircleShape).clickable(onClickLabel = exit, onClick = onExit).testTag("skydive-exit-full"), contentAlignment = Alignment.Center) {
            Icon(MikaIcons.Collapse, exit, Modifier.size(15.dp), tint = Color.White)
        }
    }
}

private val Ink = Color(0xFF1C1C1E)

/** Skydive 此刻在不在说话:放出来的声音超过阈值算在说,停下 0.7 秒才算说完(句中的停顿不闪)。 */
@Composable
private fun skydiveTalking(): Boolean {
    val level by SkydiveController.speakLevel.collectAsState()
    var talking by remember { mutableStateOf(false) }
    LaunchedEffect(level > SkydiveController.SKYDIVE_TALKING) {
        if (level > SkydiveController.SKYDIVE_TALKING) talking = true else { delay(700); talking = false }
    }
    return talking
}

/** 状态行前的小声波(Skydive 在说时)。 */
@Composable
private fun Wave() {
    val c = MikaTheme.colors
    val t = rememberInfiniteTransition(label = "wave")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "wave")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(a, 1f - a, a).forEach { v -> Box(Modifier.size(width = 2.dp, height = (4 + 8 * v).dp).clip(RoundedCornerShape(1.dp)).background(c.ink)) }
    }
}

@Composable
private fun stepText(s: SkydiveLive.Step): String = when (s.kind) {
    SkydiveLive.Step.Kind.Tap -> stringResource(R.string.skydive_step_tap)
    SkydiveLive.Step.Kind.Swipe -> stringResource(R.string.skydive_step_swipe)
    SkydiveLive.Step.Kind.Scroll -> stringResource(R.string.skydive_step_scroll)
    SkydiveLive.Step.Kind.Type -> stringResource(R.string.skydive_step_type, s.text.orEmpty())
    SkydiveLive.Step.Kind.Key -> stringResource(R.string.skydive_step_key, s.text.orEmpty())
    SkydiveLive.Step.Kind.LongPress -> stringResource(R.string.skydive_step_long)
    SkydiveLive.Step.Kind.Wait -> stringResource(R.string.skydive_step_wait)
}

/**
 * 语音坞:左边切打字,中间一颗主按钮管整个会话。
 * 主按钮:在听时音柱跟着你的声音跳(Skydive 说话时换成浅色、跟着它的声音跳),点了暂停(断开、不耗额度);
 * 它在干活时是白方块,点了停下这件事;已暂停时是白底播放键,点了继续;还没给麦克风权限时是麦克风图标,点了去允许。
 */
@Composable
private fun Dock(state: SkydiveLive.State?, paused: Boolean, onKeyboard: () -> Unit, onFull: () -> Unit) {
    val context = LocalContext.current
    val c = MikaTheme.colors
    val micOn by SkydiveController.mic.collectAsState()
    val mine by SkydiveController.micLevel.collectAsState()
    val theirs by SkydiveController.speakLevel.collectAsState()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) SkydiveController.setMic(context, true) }
    val working = state is SkydiveLive.State.Working
    val connecting = !paused && (state == null || state == SkydiveLive.State.Connecting)
    val needMic = !paused && !connecting && !micOn &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
    val skydiveTalks = !working && theirs > SkydiveController.SKYDIVE_TALKING && theirs >= mine
    val label = stringResource(when { paused -> R.string.skydive_resume; working -> R.string.skydive_stop; needMic -> R.string.skydive_mic; else -> R.string.skydive_pause })
    val lv by animateFloatAsState(when { working || paused || connecting -> 0f; skydiveTalks -> theirs; micOn -> mine; else -> 0f }, tween(90), label = "lv")
    Row(Modifier.fillMaxWidth().height(78.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally)) {
        SideButton(MikaIcons.Keyboard, stringResource(R.string.skydive_input), "skydive-keyboard", onClick = onKeyboard)
        Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
            // 声音大时外面一圈圈放大
            val ring = if (lv > 0.03f) 1f else 0f
            Box(Modifier.size(54.dp).scale(1f + lv * 0.6f).border(1.5.dp, c.ink.copy(alpha = 0.16f * ring), CircleShape))
            Box(Modifier.size(54.dp).scale(1f + lv * 0.3f).border(1.5.dp, c.ink.copy(alpha = 0.32f * ring), CircleShape))
            val solid = !paused && !connecting && !needMic
            // 按住时:在听的话音柱换成暂停的两竖条,看图就知道这一下是暂停
            val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val pressed by press.collectIsPressedAsState()
            Box(
                Modifier.size(54.dp).then(if (solid) Modifier.shadow(6.dp, CircleShape) else Modifier).clip(CircleShape)
                    .background(when { connecting -> c.ink.copy(alpha = 0.12f); solid -> c.ink; else -> c.surface })
                    .then(if (!solid && !connecting) Modifier.border(1.dp, c.hair, CircleShape) else Modifier)
                    .clickable(interactionSource = press, indication = androidx.compose.material3.ripple(), enabled = !connecting, onClickLabel = label) {
                        when {
                            paused -> SkydiveController.resume(context)
                            working -> SkydiveController.stop()
                            needMic -> ask.launch(Manifest.permission.RECORD_AUDIO)
                            else -> SkydiveController.pause(SkydiveController.PauseReason.Manual)
                        }
                    }.testTag(when { paused -> "skydive-resume"; working -> "skydive-stop"; else -> "skydive-pause" }),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    paused -> Icon(MikaIcons.Play, label, Modifier.size(21.dp).offset(x = 2.dp), tint = c.ink)
                    connecting -> Bars(0f, c.ink.copy(alpha = 0.35f), still = true)
                    working -> Box(Modifier.size(17.dp).clip(RoundedCornerShape(4.dp)).background(c.surface))
                    needMic -> Icon(MikaIcons.Mic, label, Modifier.size(21.dp), tint = c.ink)
                    pressed -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        repeat(2) { Box(Modifier.size(width = 4.5.dp, height = 17.dp).clip(RoundedCornerShape(1.5.dp)).background(c.surface)) }
                    }
                    else -> Bars(lv, if (skydiveTalks) c.surface.copy(alpha = 0.55f) else c.surface)
                }
            }
        }
        // 右边:全屏(Skydive 在这个模式下不开口说话,声音开关只放在右上角 ⋯ 里)
        SideButton(MikaIcons.Expand, stringResource(R.string.skydive_fullscreen), "skydive-fullscreen", onClick = onFull)
    }
}

/** 圆钮里的五根音柱;没声音时轻轻起伏。 */
@Composable
private fun Bars(level: Float, color: Color, still: Boolean = false) {
    val t = rememberInfiniteTransition(label = "bars")
    val moving by t.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "idle")
    val idle = if (still) 0.5f else moving
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(0.55f, 0.85f, 1f, 0.85f, 0.55f).forEachIndexed { i, w ->
            val h = 5f + 15f * w * maxOf(level, 0.06f * (if (i % 2 == 0) idle else 1f - idle))
            Box(Modifier.width(3.5.dp).height(h.dp).clip(RoundedCornerShape(2.dp)).background(color))
        }
    }
}

@Composable
private fun SideButton(icon: ImageVector, label: String, tag: String, dim: Boolean = false, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Box(
        Modifier.size(40.dp).shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.06f), spotColor = Color.Black.copy(alpha = 0.06f))
            .clip(CircleShape).background(c.surface).border(0.5.dp, c.hair, CircleShape)
            .clickable(onClickLabel = label, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(19.dp), tint = c.ink.copy(alpha = if (dim) 0.35f else 1f)) }
}

/** 打字条:白色输入框,麦克风回到语音,箭头发送。 */
@Composable
private fun TypeBar(enabled: Boolean, onVoice: () -> Unit, onSent: () -> Unit) {
    val c = MikaTheme.colors
    var text by remember { mutableStateOf("") }
    fun send() {
        val t = text.trim()
        if (t.isEmpty() || !enabled) return
        SkydiveController.say(t)
        text = ""
        onSent()
    }
    Row(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp).fillMaxWidth().height(52.dp)
            .shadow(6.dp, RoundedCornerShape(28.dp), ambientColor = Color.Black.copy(alpha = 0.06f), spotColor = Color.Black.copy(alpha = 0.06f))
            .clip(RoundedCornerShape(28.dp)).background(c.surface).border(0.5.dp, c.hair, RoundedCornerShape(28.dp))
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(stringResource(R.string.skydive_input), style = MikaType.Body, color = c.ink3, maxLines = 1)
            BasicTextField(
                text, { text = it }, Modifier.fillMaxWidth().testTag("skydive-input"), enabled = enabled, singleLine = true,
                textStyle = MikaType.Body.copy(color = c.ink), cursorBrush = SolidColor(c.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            )
        }
        val micLabel = stringResource(R.string.skydive_mic)
        Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = micLabel, onClick = onVoice).testTag("skydive-to-voice"), contentAlignment = Alignment.Center) {
            Icon(MikaIcons.Mic, micLabel, Modifier.size(22.dp), tint = c.ink)
        }
        Spacer(Modifier.width(4.dp))
        val go = text.isNotBlank() && enabled
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (go) c.ink else c.fill)
                .clickable(enabled = go, onClickLabel = stringResource(R.string.skydive_send)) { send() }.testTag("skydive-send"),
            contentAlignment = Alignment.Center,
        ) { Icon(MikaIcons.Up, null, Modifier.size(20.dp), tint = if (go) c.surface else c.ink3) }
    }
}

/** 页面右上角 ⋯:极速、声音、账号、退出登录。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MoreSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = MikaTheme.colors
    val fast by SkydiveController.fast.collectAsState()
    val voice by SkydiveController.voice.collectAsState()
    val account by SkydiveController.account(context).collectAsState()
    MikaSheet(onDismissRequest = onDismiss) {
        ListRow(null, stringResource(R.string.skydive_fast), stringResource(R.string.skydive_fast_sub), first = true,
            onClick = { SkydiveController.setFast(context, !fast) }) { MikaSwitch(fast, { SkydiveController.setFast(context, it) }) }
        ListRow(null, stringResource(R.string.skydive_voice), stringResource(R.string.skydive_voice_sub),
            onClick = { SkydiveController.setVoice(!voice) }) { MikaSwitch(voice, SkydiveController::setVoice) }
        account?.let { a ->
            ListRow(null, stringResource(R.string.skydive_account), detail = listOf(a.email, a.plan.replaceFirstChar { it.uppercase() })
                .filter { it.isNotBlank() }.joinToString(" · "))
            ListRow(null, stringResource(R.string.skydive_sign_out), titleColor = c.bad,
                onClick = { onDismiss(); SkydiveController.signOut(context) }, modifier = Modifier.testTag("skydive-sign-out"))
        }
        Spacer(Modifier.height(20.dp))
    }
}
