package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import android.view.Display
import android.util.DisplayMetrics
import android.hardware.display.DisplayManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.wangzan101.mika.ui.theme.MikaType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.chat.ui.PipPhysics.Corner
import com.wangzan101.mika.cap.phone.display.PipInput
import com.wangzan101.mika.core.run.ManualControl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaRadius
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.components.floatShadow
import androidx.compose.ui.unit.Dp

/** 小窗宽度:收起 / 展开。高度按画面(没有画面时按主屏)的长宽比算,整屏完整显示、不裁底部。 */
private val CollapsedWidth = 76.dp
private val ExpandedWidth = 220.dp
private val PipButtonSize = 26.dp
private val PipToolbarSpacing = 6.dp
private val PipToolbarPadding = 6.dp
private val PipExpandedInset = 4.dp

/** 主屏的高宽比(按真实像素,含系统栏):虚拟屏按主屏尺寸建,还没有画面时小窗先按它定大小。 */
private fun mainScreenAspect(context: Context): Float {
    val m = DisplayMetrics()
    context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(m)
    return if (m.widthPixels > 0 && m.heightPixels > 0) m.heightPixels.toFloat() / m.widthPixels else DEFAULT_ASPECT
}

private const val DEFAULT_ASPECT = 2.2f
private val Ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private enum class PipControlAction { TakeOver, HandBack }
private class PipControlNotice(val text: Int)

/**
 * 长按小窗的接管按钮时给的那句提示。小窗里点画面不是接管 / 交回的入口(未接管时只拖窗,接管后点画面是操作虚拟屏),
 * 所以不用分屏那两句「点击接管 / 点击交回」——那边的这两句写在可以点的标题栏上。
 */
internal fun pipControlNotice(operate: Boolean, needsYou: Boolean): Int = when {
    operate -> R.string.pip_control_active
    needsYou -> R.string.screen_control_start
    else -> R.string.pip_control_hint
}
private const val PIP_CONTROL_NOTICE_MS = 2_000L
private const val PIP_CONTROL_WAIT_NOTICE_MS = 300L

/**
 * 悬浮画中画显示 Agent 虚拟屏的实时画面，展开后可接管操作。
 * 细绿边表示在干活，橙色呼吸光晕表示需要你处理，具体事项在对话卡片里。
 * 平时停在右上角、顶栏下面,不和输入栏、输入栏上方的提示和回到底部按钮抢地方。
 * 拖动 1:1 跟手;松手按速度投射落点吸到最近的角(临界阻尼弹簧,见 [PipPhysics]);
 * 点一下展开,点 × 或外面收起;需要你时点一下交给 [onAttention](收起并滚到那张卡片)。
 * 展开时左上角「关掉小画面」([onClose]):这个任务结束前只剩右上角一个小按钮([PipUi.closed]),
 * 点它再打开([onReopen]);要你处理的事在对话里那张卡片上,小按钮不再另外变橙。
 * [reduceMotion] 时(系统关了动画)不做弹簧、缩放和呼吸,直接到位。
 * [topInset]/[bottomInset] 是顶栏和输入框占的像素高度,小窗不会停在它们下面。
 */
@Composable
fun AgentPip(
    pip: PipUi,
    frame: Bitmap?,
    webContent: Boolean,
    /** 小窗直接操作的口子(点/滑/返回注入到虚拟屏);屏没建好或任务结束时为 null。 */
    pipInput: PipInput? = null,
    /** 目标 App 的声音被用户恢复过:按钮显示「静音」,再按一次静回去;否则「恢复声音」。 */
    soundOn: Boolean = false,
    reduceMotion: Boolean,
    topInset: Float,
    bottomInset: Float,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onAttention: () -> Unit,
    onClose: () -> Unit = {},
    onReopen: () -> Unit = {},
    onToggleSound: () -> Unit = {},
    /** 画面左下角写的事情名字(前台同时办着几件时说明这是哪件);为 null 不写。 */
    label: String? = null,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fade = if (reduceMotion) tween<Float>(150) else tween(300)
        // 关掉了:只留右上角的小按钮(任务做完那几秒不留)
        AnimatedVisibility(
            pip.visible && pip.closed && pip.mode != PipMode.Done, Modifier.align(Alignment.TopEnd),
            enter = fadeIn(fade), exit = fadeOut(fade),
        ) {
            val top = with(LocalDensity.current) { topInset.toDp() }
            ClosedPip(false, reduceMotion, Modifier.padding(end = 12.dp, top = top + 8.dp), onReopen, onAttention)
        }
        AnimatedVisibility(pip.visible && !pip.closed && pip.expanded, enter = fadeIn(fade), exit = fadeOut(fade)) {
            Box(Modifier.fillMaxSize().background(MikaTheme.colors.floatShadow.copy(alpha = 0.12f)).pointerInput(Unit) { detectTapGestures { onCollapse() } })
        }
        AnimatedVisibility(pip.visible && !pip.closed, enter = fadeIn(fade), exit = fadeOut(if (reduceMotion) tween(150) else tween(500))) {
            PipWindow(
                pip, frame, webContent, pipInput, soundOn, reduceMotion,
                areaWidth = constraints.maxWidth.toFloat(), areaHeight = constraints.maxHeight.toFloat(),
                topInset = topInset, bottomInset = bottomInset, onExpand = onExpand, onCollapse = onCollapse, onAttention = onAttention,
                onClose = onClose,
                onToggleSound = onToggleSound,
                label = label,
            )
        }
    }
}

/**
 * 小画面关掉后剩下的小按钮:平时写「显示画面」,点了再打开;要你处理时橙色呼吸、写「等你处理」,
 * 点了滚到要你处理的那张卡片(小画面关着也不漏掉要你做的事)。
 */
@Composable
private fun ClosedPip(needsYou: Boolean, reduceMotion: Boolean, modifier: Modifier, onReopen: () -> Unit, onAttention: () -> Unit) {
    val c = MikaTheme.colors
    val shape = MikaShapes.Pill
    val breath = if (needsYou && !reduceMotion) {
        rememberInfiniteTransition(label = "closedBreathe").animateFloat(
            1f, 0.45f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "closedBreathe",
        ).value
    } else 1f
    val label = stringResource(if (needsYou) R.string.pip_closed_needs_you else R.string.pip_reopen)
    Row(
        modifier.floatShadow(c, shape).background(c.glass, shape)
            .border(if (needsYou) 2.dp else 0.5.dp, if (needsYou) c.warnSolid.copy(alpha = breath) else c.glassEdge, shape)
            .clip(shape)
            .clickable(onClickLabel = label, role = Role.Button) { if (needsYou) onAttention() else onReopen() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("pip-closed"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (needsYou) Box(Modifier.size(7.dp).alpha(breath).background(c.warnSolid, CircleShape))
        else Icon(MikaIcons.Screens, null, Modifier.size(14.dp), tint = c.ink2)
        Text(label, style = MikaType.Hint, color = if (needsYou) c.warn else c.ink2)
    }
}

@Composable
private fun PipWindow(
    pip: PipUi,
    frame: Bitmap?,
    webContent: Boolean,
    pipInput: PipInput?,
    soundOn: Boolean,
    reduceMotion: Boolean,
    areaWidth: Float,
    areaHeight: Float,
    topInset: Float,
    bottomInset: Float,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onAttention: () -> Unit,
    onClose: () -> Unit,
    onToggleSound: () -> Unit,
    label: String?,
) {
    val density = LocalDensity.current
    var expandedScale by rememberSaveable { mutableStateOf(1f) }
    var pinching by remember { mutableStateOf(false) }
    val sizeSpec = if (reduceMotion || pinching) snap() else tween<androidx.compose.ui.unit.Dp>(350, easing = Ease)
    // 大小跟着画面的长宽比走:手机游戏和桌面网页都可能横向,按固定的宽度定高度,
    // 画面整张放得下;放不下时按比例整体缩小
    val context = LocalContext.current
    val screenAspect = remember { mainScreenAspect(context) }
    val landscapeFrame = frame != null && frame.width > frame.height
    val aspect = frame?.let { it.height.toFloat() / it.width } ?: screenAspect
    val emptyControl = remember { MutableStateFlow(ManualControl.State.Automatic) }
    val controlState by (pipInput?.controlState ?: emptyControl).collectAsState()
    val showControl = pipInput != null && pip.visible && !pip.closed && !webContent && pip.expanded &&
        pip.mode != PipMode.Done && controlState != ManualControl.State.Closed
    val minControlWidth = if (showControl) {
        val toolbarWidth = PipButtonSize * 5 + PipToolbarSpacing * 5 + PipToolbarPadding * 2 + PipExpandedInset * 2
        minOf(toolbarWidth, with(density) { (areaWidth - 24.dp.toPx()).coerceAtLeast(1f).toDp() })
    } else 0.dp
    val target = run {
        val margin = with(density) { 24.dp.toPx() }
        val availableWidth = with(density) { (areaWidth - margin).coerceAtLeast(1f).toDp() }
        val availableHeight = with(density) { (areaHeight - topInset - bottomInset - margin).coerceAtLeast(1f).toDp() }
        val base = when {
            landscapeFrame -> if (pip.expanded) 320.dp else 220.dp
            else -> if (pip.expanded) ExpandedWidth else CollapsedWidth
        }
        val inset = if (pip.expanded) 8.dp else 6.dp
        val requested = base * if (pip.expanded) PipSizing.scale(expandedScale) else 1f
        val fitted = with(density) { PipSizing.fit(requested.toPx(), aspect, availableWidth.toPx(), availableHeight.toPx(), inset.toPx()) }
        with(density) { fitted.width.toDp() to fitted.height.toDp() }
    }
    val animatedWidth by animateDpAsState(maxOf(target.first, minControlWidth), sizeSpec, label = "pipW")
    val w = maxOf(animatedWidth, minControlWidth)
    val h by animateDpAsState(target.second, sizeSpec, label = "pipH")
    val wPx = with(density) { w.toPx() }
    val hPx = with(density) { h.toPx() }
    // 收起的小窗让开顶栏和输入栏(别挡住打字和顶栏的按钮);展开时整块背景已经压暗、它们本来也点不到,
    // 小窗改放到整屏、只让开系统栏,不再挤在中间一小块里挪。展开收起途中按同一个时长插值,跟着大小一起挪,不跳。
    val collapsedShare by animateFloatAsState(
        if (pip.expanded) 0f else 1f,
        if (reduceMotion) snap() else tween<Float>(350, easing = Ease),
        label = "pipInset",
    )
    val (restTop, restBottom) = PipPhysics.restingInsets(
        collapsedTop = topInset,
        collapsedBottom = bottomInset,
        safeTop = WindowInsets.statusBars.getTop(density).toFloat(),
        safeBottom = WindowInsets.navigationBars.getBottom(density).toFloat(),
        collapsedShare = collapsedShare,
    )
    val bounds = PipPhysics.Bounds(areaWidth, areaHeight, wPx, hPx, with(density) { 12.dp.toPx() }, restTop, restBottom)
    val currentBounds by rememberUpdatedState(bounds)
    val motionOff by rememberUpdatedState(reduceMotion)
    val expanded by rememberUpdatedState(pip.expanded)
    val expand by rememberUpdatedState(onExpand)
    val needsYou by rememberUpdatedState(pip.mode == PipMode.NeedsYou)
    val attend by rememberUpdatedState(onAttention)

    var corner by rememberSaveable { mutableStateOf(Corner.TopEnd) }
    // 拖动或弹簧途中的位置;为空表示贴在 corner 上(展开收起时跟着大小一起贴角)
    var free by remember { mutableStateOf<Offset?>(null) }
    val scope = rememberCoroutineScope()
    var settle by remember { mutableStateOf<Job?>(null) }

    /** 从 [start] 以速度 (vx, vy) 弹到角 [c];关了动画时直接到位。 */
    fun springTo(c: Corner, start: Offset, vx: Float, vy: Float) {
        settle?.cancel()
        corner = c
        if (motionOff) {
            free = null
            return
        }
        settle = scope.launch {
            val spring = PipPhysics.Spring()
            var mx = PipPhysics.Motion(start.x, vx)
            var my = PipPhysics.Motion(start.y, vy)
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val dt = (now - last) / 1e9f
                last = now
                val (tx, ty) = currentBounds.position(c)
                mx = spring.step(mx, tx, dt)
                my = spring.step(my, ty, dt)
                free = Offset(mx.position, my.position)
                if (spring.settled(mx, tx) && spring.settled(my, ty)) break
            }
            free = null
        }
    }

    fun release(vx: Float, vy: Float) {
        val start = free ?: return
        springTo(PipPhysics.snapCorner(start.x, start.y, vx, vy, currentBounds), start, vx, vy)
    }

    // 完成时如果停在下方两个角,先挪到同侧上方,免得盖住刚出来的结果卡片
    LaunchedEffect(pip.mode) {
        if (pip.mode != PipMode.Done) return@LaunchedEffect
        val up = when (corner) {
            Corner.BottomStart -> Corner.TopStart
            Corner.BottomEnd -> Corner.TopEnd
            else -> return@LaunchedEffect
        }
        springTo(up, free ?: currentBounds.position(corner).let { (x, y) -> Offset(x, y) }, 0f, 0f)
    }

    val pos = free ?: bounds.position(corner).let { (x, y) -> Offset(x, y) }
    val outer = RoundedCornerShape(if (pip.expanded) MikaRadius.Sheet else MikaRadius.Card)
    val inner = RoundedCornerShape(if (pip.expanded) MikaRadius.Bubble else MikaRadius.Chip)
    val insetDp = if (pip.expanded) PipExpandedInset else 3.dp
    val canOperate = showControl && frame != null
    var controlAction by remember(pipInput, showControl) { mutableStateOf<PipControlAction?>(null) }
    var controlSession by remember(pipInput, showControl) { mutableStateOf<ManualControl.Session?>(null) }
    val requesting = controlState == ManualControl.State.Requesting || controlAction == PipControlAction.TakeOver
    val handingBack = controlAction == PipControlAction.HandBack
    val controlBusy = requesting || handingBack
    val operate = showControl && !requesting && controlState == ManualControl.State.Manual
    val operateInput = pipInput.takeIf { canOperate && operate && !handingBack }
    // 放大后的大屏：未接管时拖整窗、不碰内部内容；接管只走按钮，接管后点/滑才操作虚拟屏内容。
    val latestMode by rememberUpdatedState(pip.mode)
    var notice by remember(pipInput, showControl) { mutableStateOf<PipControlNotice?>(null) }
    var waitingNotice by remember(pipInput, showControl) { mutableStateOf(false) }
    var hadManualControl by remember(pipInput, showControl) { mutableStateOf(false) }

    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        delay(PIP_CONTROL_NOTICE_MS)
        notice = null
    }
    LaunchedEffect(canOperate, requesting) {
        waitingNotice = false
        if (canOperate && requesting) {
            notice = null
            delay(PIP_CONTROL_WAIT_NOTICE_MS)
            waitingNotice = true
            delay(PIP_CONTROL_NOTICE_MS)
            waitingNotice = false
        }
    }
    LaunchedEffect(canOperate, controlBusy, operate, controlState) {
        if (!canOperate || controlBusy) return@LaunchedEffect
        if (operate && !hadManualControl) {
            hadManualControl = true
            notice = PipControlNotice(R.string.pip_control_active)
        } else if (hadManualControl && controlState == ManualControl.State.Automatic) {
            hadManualControl = false
            // 聊天卡片的任务状态可能比控制权晚一帧更新。
            val resumed = withTimeoutOrNull(500) { snapshotFlow { latestMode }.first { it == PipMode.Running } }
            if (resumed != null) notice = PipControlNotice(R.string.task_running)
        }
    }

    fun releaseControl(input: PipInput) {
        val session = controlSession ?: return
        controlSession = null
        if (controlAction == PipControlAction.TakeOver) controlAction = null
        input.releaseControl(session)
    }

    fun requestControl(input: PipInput) {
        val session = ManualControl.Session()
        controlSession = session
        controlAction = PipControlAction.TakeOver
        scope.launch {
            val acquired = try {
                input.beginControl(session)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                if (controlSession === session) controlAction = null
            }
            if (controlSession !== session) return@launch
            if (!acquired) {
                releaseControl(input)
                Toast.makeText(context, R.string.screen_control_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    DisposableEffect(pipInput, operate) {
        if (operate) pipInput?.onInteractiveChanged(true)
        onDispose {
            if (operate) pipInput?.onInteractiveChanged(false)
        }
    }

    // 收起或切走时只交还这次小窗取得的控制权。暂时没有画面时停用触摸。
    DisposableEffect(pipInput, showControl) {
        onDispose {
            if (showControl) releaseControl(pipInput)
        }
    }

    fun toggleOperate() {
        val input = pipInput ?: return
        if ((!canOperate && !operate) || controlBusy) return
        notice = null
        if (operate) {
            controlAction = PipControlAction.HandBack
            controlSession = null
            val handBack = input.endControl()
            scope.launch {
                try {
                    handBack.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.screen_control_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    controlAction = null
                }
            }
        } else {
            requestControl(input)
        }
    }

    val breath = if (pip.mode == PipMode.NeedsYou && !operate && !reduceMotion) {
        rememberInfiniteTransition(label = "breathe").animateFloat(
            1f, 0.55f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "breathe",
        ).value
    } else 1f

    val hint = when {
        !canOperate || handingBack -> null
        requesting -> R.string.screen_control_wait.takeIf { waitingNotice }
        notice?.text == R.string.task_running && pip.mode != PipMode.Running -> null
        else -> notice?.text
    }

    Box(Modifier.offset { IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) }) {
        if (pip.mode == PipMode.NeedsYou && !operate) {
            // 橙色光晕:比窗口大一圈,模糊后透出边缘(安卓 12 以下不模糊,只是一圈淡橙色)
            Box(
                Modifier.offset((-5).dp, (-5).dp).size(w + 10.dp, h + 10.dp).alpha(breath)
                    .blur(10.dp).background(MikaTheme.colors.warnSolid.copy(alpha = 0.55f), outer),
            )
        }
        Box(
            Modifier.testTag("pip-window").size(w, h)
                .alpha(if (pip.mode == PipMode.Done) 0.85f else 1f)
                .floatShadow(MikaTheme.colors, outer)
                .background(MikaTheme.colors.glass, outer)
                .border(0.5.dp, MikaTheme.colors.glassEdge, outer)
                .then(if (operate || controlBusy) Modifier else Modifier.pointerInput(Unit) {
                    val tracker = VelocityTracker()
                    // 自己数位移而不用 detectDragGestures:越过触摸阈值时把阈值内的那段也补上,
                    // 窗口始终保持按下时的抓取位置,真正 1:1 跟手
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val origin = free ?: currentBounds.position(corner).let { (x, y) -> Offset(x, y) }
                        var total = Offset.Zero
                        var dragging = false
                        var resized = false
                        tracker.resetTracking()
                        tracker.addPosition(down.uptimeMillis, origin + down.position)
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (expanded && event.changes.count { it.pressed } >= 2) {
                                    resized = true
                                    pinching = true
                                    settle?.cancel()
                                    free = null
                                    expandedScale = PipSizing.scale(expandedScale * event.calculateZoom())
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                                // Once a pinch starts, no remaining finger can become a drag or tap.
                                if (resized) {
                                    event.changes.forEach { it.consume() }
                                    if (event.changes.none { it.pressed }) break
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                total += change.positionChange()
                                if (!dragging && total.getDistance() > viewConfiguration.touchSlop) {
                                    dragging = true
                                    settle?.cancel()
                                }
                                if (dragging) {
                                    change.consume()
                                    free = origin + total
                                    tracker.addPosition(change.uptimeMillis, origin + down.position + total)
                                }
                            }
                        } finally {
                            pinching = false
                        }
                        if (dragging && !resized) tracker.calculateVelocity().let { v -> release(v.x, v.y) }
                    }
                })
                .then(if (operate || controlBusy) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { if (needsYou) attend() else if (!expanded) expand() } })
                .padding(insetDp),
        ) {
            // 画面按长宽比塞满整个内框;操控开启后按内框归一化坐标流式透传到虚拟屏
            Box(
                Modifier.fillMaxSize().clip(inner).background(MikaTheme.colors.surface),
                contentAlignment = Alignment.Center,
            ) {
                if (frame != null) {
                    val image = remember(frame) { frame.asImageBitmap() }
                    val fit = fittedSize(frame.width, frame.height, w - insetDp * 2, h - insetDp * 2)
                    Box(
                        Modifier.size(fit.first, fit.second).testTag("pip-frame")
                            .then(operateInput?.let { Modifier.virtualScreenTouch(it) } ?: Modifier),
                    ) {
                        Image(image, stringResource(R.string.pip_screen), Modifier.fillMaxSize(), alignment = Alignment.Center,
                            contentScale = ContentScale.Fit)
                    }
                }
            }
            if (label != null) {
                Text(
                    label,
                    Modifier.align(Alignment.BottomStart).padding(6.dp).widthIn(max = if (pip.expanded) w * 0.5f else w - 12.dp)
                        .background(MikaTheme.colors.glass, MikaShapes.Pill).padding(horizontal = 7.dp, vertical = 1.dp)
                        .testTag("pip-label"),
                    style = MikaType.Micro, color = MikaTheme.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (pip.expanded) {
                Row(Modifier.align(Alignment.BottomEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PipSizeButton("−", stringResource(R.string.pip_size_smaller), "pip-size-smaller") {
                        expandedScale = PipSizing.scale(expandedScale / 1.2f)
                    }
                    PipSizeButton("+", stringResource(R.string.pip_size_larger), "pip-size-larger") {
                        expandedScale = PipSizing.scale(expandedScale * 1.2f)
                    }
                    PipSizeButton("↺", stringResource(R.string.pip_size_reset), "pip-size-reset") { expandedScale = 1f }
                }
                val maxButtons = if (showControl) 5 else 3
                val toolbarWidth = (w - insetDp * 2 - PipToolbarPadding * 2).coerceAtLeast(0.dp)
                val spacing = minOf(PipToolbarSpacing, toolbarWidth / (maxButtons * 3))
                val buttonSize = minOf(PipButtonSize, (toolbarWidth - spacing * maxButtons) / maxButtons)
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(PipToolbarPadding),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    if (operateInput != null) {
                        PipButton(
                            icon = MikaIcons.Back,
                            label = stringResource(R.string.pip_back),
                            onClick = {
                                val version = operateInput.controlVersion
                                scope.launch { operateInput.back(version) }
                            },
                            tag = "pip-back",
                            size = buttonSize,
                        )
                    }
                    PipButton(
                        icon = if (soundOn) MikaIcons.Sound else MikaIcons.Mute,
                        label = stringResource(if (soundOn) R.string.pip_mute else R.string.pip_unmute),
                        onClick = onToggleSound,
                        tag = if (soundOn) "pip-mute" else "pip-unmute",
                        size = buttonSize,
                    )
                    PipButton(
                        icon = MikaIcons.EyeOff,
                        label = stringResource(R.string.pip_close),
                        onClick = onClose,
                        tag = "pip-close",
                        size = buttonSize,
                    )
                    Spacer(Modifier.weight(1f))
                    if (showControl) {
                        PipButton(
                            icon = MikaIcons.TouchControl,
                            label = stringResource(if (operate || handingBack) R.string.screen_control_resume else R.string.screen_control_start),
                            onClick = ::toggleOperate,
                            size = buttonSize,
                            active = operate || handingBack,
                            enabled = (canOperate || operate) && !controlBusy,
                            loading = controlBusy,
                            onLongClick = { notice = PipControlNotice(pipControlNotice(operate, pip.mode == PipMode.NeedsYou)) },
                        )
                    }
                    PipButton(
                        icon = MikaIcons.Close,
                        label = stringResource(R.string.collapse),
                        onClick = onCollapse,
                        size = buttonSize,
                    )
                }
                if (hint != null) {
                    Text(
                        stringResource(hint),
                        Modifier.align(Alignment.TopEnd)
                            .padding(
                                start = PipToolbarPadding,
                                top = PipToolbarPadding + buttonSize + PipToolbarSpacing,
                                end = PipToolbarPadding + buttonSize + spacing,
                                bottom = PipToolbarPadding + PipButtonSize,
                            )
                            .background(MikaTheme.colors.surface, MikaShapes.Chip)
                            .border(0.5.dp, MikaTheme.colors.glassEdge, MikaShapes.Chip)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        style = MikaType.Hint,
                        color = MikaTheme.colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // 边框光画在玻璃框外沿
        val glow = when {
            operate -> MikaTheme.colors.accent to 2.dp
            pip.mode == PipMode.Running -> MikaTheme.colors.ok to 2.dp
            pip.mode == PipMode.NeedsYou -> MikaTheme.colors.warnSolid.copy(alpha = breath) to 2.dp
            else -> null
        }
        if (glow != null) Box(Modifier.size(w, h).border(glow.second, glow.first, outer))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PipButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tag: String? = null,
    size: Dp = PipButtonSize,
    active: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val bg = if (active) MikaTheme.colors.accent else MikaTheme.colors.glass
    val tint = if (active) MikaTheme.colors.onAccent else MikaTheme.colors.ink
    Box(
        Modifier.size(size)
            .alpha(if (enabled || loading) 1f else 0.5f)
            .floatShadow(MikaTheme.colors, CircleShape).background(bg, CircleShape).clip(CircleShape)
            .combinedClickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .then(if (tag == null) Modifier else Modifier.testTag(tag)),
        contentAlignment = Alignment.Center,
    ) {
        val iconSize = minOf(13.dp, size)
        if (loading) CircularProgressIndicator(Modifier.size(iconSize), color = tint, strokeWidth = 1.5.dp)
        else Icon(icon, label, Modifier.size(iconSize), tint = tint)
    }
}

/** 画面按长宽比塞进 innerW×innerH 后的尺寸(不裁、不拉伸),没画面或尺寸异常时退回整框。 */
private fun fittedSize(frameW: Int, frameH: Int, innerW: Dp, innerH: Dp): Pair<Dp, Dp> {
    if (frameW <= 0 || frameH <= 0) return innerW to innerH
    val a = frameW.toFloat() / frameH
    val w = if (innerW / a <= innerH) innerW else innerH * a
    return w to w / a
}

/** Discrete controls also let a screen-reader user resize without a two-finger gesture. */
@Composable
private fun PipSizeButton(mark: String, label: String, tag: String, onClick: () -> Unit) {
    Box(Modifier.size(26.dp).floatShadow(MikaTheme.colors, CircleShape)
        .background(MikaTheme.colors.glass, CircleShape).clip(CircleShape)
        .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center) {
        Text(mark, style = MikaType.Hint, color = MikaTheme.colors.ink)
    }
}
