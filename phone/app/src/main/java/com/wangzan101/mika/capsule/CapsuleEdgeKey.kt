package com.wangzan101.mika.capsule

import android.animation.ValueAnimator
import android.content.Intent
import android.view.Gravity
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.OverlayPlacement
import com.wangzan101.mika.capsule.CapsuleController.Companion.BALL_DP
import com.wangzan101.mika.capsule.CapsuleController.Companion.SLIVER_DP
import com.wangzan101.mika.capsule.CapsuleController.Companion.SNAP_MS
import com.wangzan101.mika.capsule.CapsuleController.Companion.TAG
import com.wangzan101.mika.chat.ui.AttachCopy
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.AttachTray
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// 侧键:胶囊平时的样子。屏幕边上扁扁的一条;往里拉就是一条发送框([SayBar]),推回去收起。

/** 手指在侧键上拖的是哪件事:往里拉开对话,还是沿着边上下挪。 */
enum class EdgeGrip { Undecided, Pull, Slide }

/** 侧键的手势(纯逻辑,像素)。 */
object EdgeKey {
    /** 往里拉过这么多(dp)就打开。 */
    const val OPEN_DP = 44

    /** 卡片往边上推过这么多(dp)再松手就收起。 */
    const val CLOSE_DP = 64

    /** 横着动了多少算往屏幕里([side] 是停靠的那一边);往外为负。 */
    fun inward(dx: Float, side: DockSide): Float = if (side == DockSide.Right) -dx else dx

    /** 移过触摸阈值那一下定下来,这串触摸里不再变。 */
    fun decide(dx: Float, dy: Float, side: DockSide): EdgeGrip = inward(dx, side).let { if (it > 0 && it >= abs(dy)) EdgeGrip.Pull else EdgeGrip.Slide }

    /** 手指往里拉了 [inward],侧键长出来多少:越拉越沉,最多 [max](窗口还在屏幕外的那一截)。 */
    fun stretch(inward: Float, max: Int): Int = if (inward <= 0f) 0 else (max * inward / (inward + max)).roundToInt()

    /** 卡片跟着手指推了 [dx]:只能往停靠的那一边推。 */
    fun push(dx: Float, side: DockSide): Float = if (side == DockSide.Right) dx.coerceAtLeast(0f) else dx.coerceAtMost(0f)
}

/** 手指在侧键上开始拖:这时还不知道是拉还是挪。 */
internal fun CapsuleController.gripKey() {
    grip = EdgeGrip.Undecided
    dragging = true
    dragStartY = placedY
    fade()
}

internal fun CapsuleController.moveKey(dx: Float, dy: Float) {
    val w = window ?: return
    val a = area() ?: return
    if (grip == EdgeGrip.Undecided) grip = EdgeKey.decide(dx, dy, dock.side)
    if (grip == EdgeGrip.Slide) {
        placeKey(CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height), 0)
        return
    }
    val inward = EdgeKey.inward(dx, dock.side)
    if (inward < dp(EdgeKey.OPEN_DP)) return placeKey(dragStartY, EdgeKey.stretch(inward, dp(BALL_DP - SLIVER_DP)))
    grip = null
    dragging = false
    w.tick()
    pullOpen()
}

/** 松手:挪了就记下新的高度,没拉够就缩回边上。 */
internal fun CapsuleController.releaseKey(dy: Float) {
    val w = window
    val a = area()
    val was = grip
    grip = null
    if (w == null || a == null) return
    if (was == EdgeGrip.Slide) {
        val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
        dock = dock.copy(fraction = CapsuleDocking.fraction(y, area(ime = false) ?: a, w.height))
        flags.setCapsuleDock(dock)
    }
    lastActive = 0L
    fade()
    place()
}

/** 侧键摆在 [y],从边里长出来 [out]。 */
private fun CapsuleController.placeKey(y: Int, out: Int) {
    val a = area() ?: return
    val side = if (dock.side == DockSide.Left) Gravity.LEFT else Gravity.RIGHT
    window?.place(OverlayPlacement(Gravity.TOP or side, CapsuleEdge.tuckedOffset(dock.side, a, room(), dp(BALL_DP - SLIVER_DP)) + out, y))
    placedY = y
}

/**
 * 把侧键拉开:一条发送框([SayBar]),说的就是用户此刻所在的那段对话([loadIdle]),不另开一段,也不被正在办的事换掉(要看那件事,按一下侧键再点「看进度」)。
 * 有新提醒时和点开提醒一样([expand]),先把它们写进今天的提醒对话再打开那张卡片看。
 */
internal fun CapsuleController.pullOpen(): Job? {
    val v = view ?: return null
    pulled = true
    if (v.kind == CapsuleKind.Notice) return expand()
    return scope.launch {
        idle = loadIdle()
        openBar(checkNotNull(idle))
    }
}

/** 打开发送框,说的话进 [chat] 那段对话;[ui] 给了时框里就是它。 */
internal fun CapsuleController.openBar(chat: CardView.Chat, ui: CardInputUi = inputUi) {
    slim = true
    pinned = chat
    inputUi = ui.copy(open = false)
    open()
    refresh()
}

/** 此刻开着的就是那一条;那段对话正等你处理(没法接着说)时开的是整张卡片。 */
internal fun CapsuleController.showsBar(): Boolean = slim && (card as? CardView.Chat)?.let(CapsuleCards::input) != null

/** 去系统界面里挑:框让开,挑完([picked])带着挑好的回来。 */
internal fun CapsuleController.pick(kind: PickKind) {
    val chat = card as? CardView.Chat ?: return
    val bar = AsideBar(chat, inputUi)
    val intent = Intent(context, CapsulePickActivity::class.java).putExtra(CapsulePickActivity.KIND, kind.name)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    if (runCatching { context.startActivity(intent) }.onFailure { MikaLog.w(TAG, "could not open the picker", it) }.isFailure) return
    resetCard()
    aside = bar
    refresh()
}

/** 挑好了(空的是没挑):发送框照走开时的样子回来,多出这几份。 */
internal fun CapsuleController.picked(uris: List<String>) {
    val bar = aside.also { aside = null }
    scope.launch {
        val chat = bar?.chat ?: loadIdle()
        val now = bar?.ui ?: inputUi
        val (files, dropped) = AttachTray.add(now.files, AttachFiles.describe(context, uris))
        if (dropped > 0) Toast.makeText(context, AttachCopy.FULL, Toast.LENGTH_SHORT).show()
        openBar(chat, now.copy(files = files))
    }
}

/** 听你说话时点了「取消」:回到原来的框。 */
internal fun CapsuleController.comeBack(bar: AsideBar) {
    aside = null
    openBar(bar.chat, bar.ui)
}

/** 卡片跟着手指往边上走。 */
internal fun CapsuleController.pushCard(dx: Float) {
    cardPush = EdgeKey.push(dx, dock.side)
}

/** 推够了收起,没推够弹回来。 */
internal fun CapsuleController.letGoCard() {
    if (abs(cardPush) >= dp(EdgeKey.CLOSE_DP)) return collapse()
    if (animationsOff(context)) {
        cardPush = 0f
        return
    }
    ValueAnimator.ofFloat(cardPush, 0f).setDuration(SNAP_MS).apply { addUpdateListener { cardPush = it.animatedValue as Float } }.start()
}

/** 看得见的侧键多宽;长就是窗口的高。 */
private val KeyWide = 6.dp

/**
 * 侧键的画面:贴着屏幕边的一条扁平长条,和 Mika 的圆钮一样只有黑白(深色主题里反过来),没有影子,朝里的两个角是圆的。
 * 外面一道反色细边:底下的画面深浅都看得见。实色([lit])是连着电脑,话由电脑上的智能体答;灰的是手机自己答。[running] 时有事在办,整条一明一暗(关了动画时一直是实的)。
 * 长条画到窗口外侧,平时外侧那截在屏幕外;往里拉时窗口往里挪,它就从边里长出来。
 * 静着时不放动效(常驻的浮层一直重画费电)。
 */
@Composable
fun CapsuleEdgeKey(
    side: DockSide,
    alpha: Float,
    lit: Boolean,
    running: Boolean = false,
    onPull: () -> Unit = {},
    onPress: () -> Unit,
) {
    val name = tr(R.string.capsule_edge_reveal)
    val openChat = tr(R.string.capsule_arc_type)
    val breath: State<Float>? = if (!running || MikaTheme.reduceMotion) null else rememberInfiniteTransition(label = "edge-key").animateFloat(
        1f, BREATH_LOW, infiniteRepeatable(tween(BREATH_MS, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "edge-key-breath",
    )
    val c = MikaTheme.colors
    val shape = if (side == DockSide.Left) RoundedCornerShape(topEnd = KeyWide, bottomEnd = KeyWide) else RoundedCornerShape(topStart = KeyWide, bottomStart = KeyWide)
    // 闲置透明度照用户设的走,但不淡到找不着
    val rest = SOLID * (FAINTEST + (1f - FAINTEST) * alpha)
    val left = side == DockSide.Left
    Box(Modifier.size(BALL_DP.dp), contentAlignment = if (left) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            Modifier.fillMaxSize().padding(start = if (left) 0.dp else SLIVER_DP.dp - KeyWide, end = if (left) SLIVER_DP.dp - KeyWide else 0.dp)
                .graphicsLayer { this.alpha = if (running) breath?.value ?: 1f else rest }
                .background(if (lit) c.ink else c.ink3, shape).border(1.dp, c.bg.copy(alpha = 0.7f), shape)
                .then(if (running) Modifier.testTag("capsule-edge-running") else Modifier),
        )
        // 按得到的只有露在屏幕里的这一条(比看得见的宽一点好按)
        Box(
            Modifier.width(SLIVER_DP.dp).fillMaxHeight().testTag("capsule-edge")
                .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClickLabel = name, onClick = onPress)
                .semantics {
                    contentDescription = name
                    customActions = listOf(CustomAccessibilityAction(openChat) { onPull(); true })
                },
        )
    }
}

private const val SOLID = 0.85f
private const val FAINTEST = 0.75f
private const val BREATH_LOW = 0.35f
private const val BREATH_MS = 900
