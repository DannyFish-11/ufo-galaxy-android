package com.wangzan101.mika.capsule

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.node.RootForTest
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityManager
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import com.wangzan101.mika.crossdevice.CrossDeviceState
import com.wangzan101.mika.crossdevice.label
import com.wangzan101.mika.capsule.region.pressOrHold
import com.wangzan101.mika.capsule.region.RegionCopy
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import kotlin.math.ceil

// 胶囊:扇形入口的界面
/**
 * 扇形那一块窗口里:扇形开着时是一圈入口,正在收起时按钮缩回胶囊,收起后什么都没有(窗口同时显式藏起来,见 [syncWindowVisibility])。
 */
@Composable
internal fun CapsuleController.ArcOverlay() {
    if (!arcOpen) return
    val frame = arcFrame ?: return
    val view = LocalView.current
    MikaTheme(reduceMotion = animationsOff(context)) {
        ArcContent(
            arcItems, frame, closing = arcClosing, onItem = ::onArcItem, onItemLong = ::onArcItemLong,
            onClose = { closeArc() }, onClosed = ::arcClosed, onShown = { focusFirstArcEntry(view) },
        )
    }
}

/**
 * 扇形的样子(不碰控制器):[items] 从上到下,第 i 个的按钮中心在 [frame] 的第 i 个位置,标签在按钮靠屏幕里的那一侧、隔 8dp,
 * 放不下时截断。状态入口用主题色底(办好了用绿色底),「问这一屏」实心主题色,隐藏最淡;按钮有自己的底色,深浅色下都看得清。
 * 点一个入口(按钮或它的标签)交给 [onItem];点在这块里别的地方(包括胶囊让开后留下的那块,见 [ArcFrame.cover])交给 [onClose],
 * 这一下由窗口接住,不传给下面的 App。
 * 读屏下每个入口是一个按钮,读标签全文(含状态入口的任务名),按从上到下的顺序;每个上面另有一个「收起」操作。
 * 展开时按钮从胶囊中心依次长出来([ArcFrame.from]),都到位后调 [onShown](读屏焦点放到第一个入口上,见 [focusFirstArcEntry]);
 * [closing] 时倒着缩回去,缩完交给 [onClosed],这时点按钮不算。
 * 减少动态效果时直接出现、直接收起。
 */
@Composable
internal fun ArcContent(
    items: List<ArcItem>, frame: ArcFrame, onItem: (ArcItem) -> Unit, onClose: () -> Unit,
    closing: Boolean = false, onClosed: () -> Unit = {}, onShown: () -> Unit = {},
    onItemLong: ((ArcItem) -> Unit)? = null,
) {
    if (items.isEmpty() || items.size != frame.spots.size) return
    val still = MikaTheme.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    val total = ARC_IN_MS + ARC_STAGGER_MS * (items.size - 1).coerceAtLeast(0)
    val pick by rememberUpdatedState(onItem)
    val longPick by rememberUpdatedState(onItemLong)
    val done by rememberUpdatedState(onClosed)
    val shut by rememberUpdatedState(closing)
    val dismiss by rememberUpdatedState(onClose)
    val ready by rememberUpdatedState(onShown)
    LaunchedEffect(closing) {
        if (!closing) {
            // 收到一半又展开:从此刻的大小接着长,剩下的路按比例走
            runOverlayOpen(still) { shown.animateTo(1f, tween((total * (1f - shown.value)).toInt(), easing = LinearEasing)) }
            // 帧停了(浮层收不到下一帧)时上面走不完:直接到位,不留一圈看不见却点得到的按钮
            shown.snapTo(1f)
            // 到位的这一帧画出来、读屏那边的树跟上了,再把读屏焦点挪过来(看不见的按钮读屏摸不到)
            withFrameNanos { }
            ready()
        } else {
            runOverlayClose(still) {
                shown.animateTo(0f, tween((ARC_OUT_MS * shown.value).toInt(), easing = LinearEasing))
                // 完全看不见的那一帧先画出来,再藏窗口,不留一帧半透明的按钮
                withFrameNanos { }
            }
            // 帧停了也不把中间帧留在屏上
            shown.snapTo(0f)
            done()
        }
    }
    val tap = { item: ArcItem -> if (!shut) pick(item) }
    val density = LocalDensity.current.density
    // 和 [ArcLayout.spots] 同一个按钮半径
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val pad = with(LocalDensity.current) { CapsuleShadowRoom.roundToPx() }
    val right = frame.side == DockSide.Right
    val close = CustomAccessibilityAction(CardCopy.COLLAPSE) { dismiss(); true }
    // 位置都是按屏幕算好的([ArcFrame.spots]、哪边是屏幕里):从右往左的语言下也不镜像,不然按钮和标签在一行里对调,
    // 按钮离开算好的位置、标签跑到屏幕边那一侧。字本身照常按内容从右往左排
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Layout(
            content = {
                items.forEachIndexed { i, item ->
                    val spot = frame.spots[i]
                    ArcEntry(
                        item, labelFirst = right, order = i, close = close, onClick = { tap(item) },
                        onRegion = longPick?.takeIf { item.isAskScreen() }?.let { handler ->
                            { if (!shut) handler(item) }
                        },
                        modifier = Modifier.graphicsLayer {
                            val p = MikaMotion.Decelerate.transform(((shown.value * total - i * ARC_STAGGER_MS) / ARC_IN_MS).coerceIn(0f, 1f))
                            // 从胶囊中心挪到自己的位置,同时放大、淡入;缩放以按钮为中心
                            translationX = (if (right) spot.x - frame.from.x else frame.from.x - spot.x) * (1f - p)
                            translationY = (frame.from.y - spot.y) * (1f - p)
                            val scale = ARC_FROM_SCALE + (1f - ARC_FROM_SCALE) * p
                            scaleX = scale
                            scaleY = scale
                            alpha = (p * 2f).coerceAtMost(1f)
                            val ox = if (size.width > 0f) half / size.width else 0.5f
                            transformOrigin = TransformOrigin(if (right) 1f - ox else ox, 0.5f)
                        },
                    )
                }
            },
            modifier = Modifier.testTag("capsule-arc")
                .semantics { isTraversalGroup = true }
                .pointerInput(Unit) { detectTapGestures { dismiss() } },
        ) { measurables, _ ->
            // 每个入口(按钮连标签)从按钮靠屏幕边的那一侧朝里排,最宽到 [ArcFrame.reach]
            val rows = measurables.mapIndexed { i, m ->
                val edge = frame.spots[i].x - half
                m.measure(Constraints(maxWidth = (frame.reach - edge).coerceAtLeast(2 * half)))
            }
            // 胶囊让开后留下的那块也在窗口里([ArcFrame.cover])
            val width = maxOf(rows.indices.maxOf { frame.spots[it].x - half + rows[it].width } + pad, frame.cover.x)
            val height = maxOf(rows.indices.maxOf { frame.spots[it].y + rows[it].height / 2 } + pad, frame.cover.y)
            layout(width, height) {
                rows.forEachIndexed { i, r ->
                    val s = frame.spots[i]
                    val edge = s.x - half
                    r.place(if (right) width - edge - r.width else edge, s.y - r.height / 2)
                }
            }
        }
    }
}

/** 一个入口:按钮和它的标签一起是一个按钮(点哪儿都算),读屏读标签全文。
 * 「问这一屏」另有长按:整行都能长按,到点立刻开框选(和相机按钮一样),之后松手不再算短按,也不把这一下交给外面收起扇形。 */
@Composable
private fun ArcEntry(
    item: ArcItem, labelFirst: Boolean, order: Int, close: CustomAccessibilityAction,
    onClick: () -> Unit, onRegion: (() -> Unit)?, modifier: Modifier,
) {
    val text = arcLabel(item)
    val tone = ArcTone.of(item)
    val click = rememberUpdatedState(onClick)
    val longClick = rememberUpdatedState(onRegion)
    val view = LocalView.current
    Row(
        modifier
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { click.value(); true }
                if (onRegion != null) onLongClick(label = RegionCopy.action) { longClick.value?.invoke(); true }
                customActions = listOf(close)
                traversalIndex = order.toFloat()
            }
            .then(
                if (onRegion != null) Modifier.pressOrHold(view, onClick = { click.value() }, onLongPress = { longClick.value?.invoke() })
                else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = { click.value() })
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LABEL_GAP),
    ) {
        if (labelFirst) ArcLabel(text, tone, Modifier.weight(1f, fill = false))
        ArcButton(arcIcon(item), tone)
        if (!labelFirst) ArcLabel(text, tone, Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun ArcButton(icon: ImageVector, tone: ArcTone) {
    val c = MikaTheme.colors
    val (tint, fg) = when (tone) {
        ArcTone.Primary -> c.accent to c.onAccent
        ArcTone.Status -> c.accentSoft to c.accent
        ArcTone.Done -> c.okSoft to c.ok
        ArcTone.Plain -> null to c.ink
        ArcTone.Quiet -> null to c.ink3
    }
    Box(
        Modifier.size(ArcLayout.BUTTON_DP.dp).glass(c, CircleShape, need = false)
            .then(if (tint != null) Modifier.background(tint) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = fg) }
}

@Composable
private fun ArcLabel(text: String, tone: ArcTone, modifier: Modifier) {
    val c = MikaTheme.colors
    Text(
        text, modifier.glass(c, MikaShapes.Pill, need = false).padding(horizontal = 10.dp, vertical = 5.dp),
        style = ArcText, color = if (tone == ArcTone.Quiet) c.ink2 else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** 按钮的底色:「问这一屏」最突出,状态入口带主题色(办好了带绿),隐藏最淡,其余是普通的玻璃底。 */
private enum class ArcTone {
    Primary, Status, Done, Plain, Quiet;

    companion object {
        fun of(item: ArcItem): ArcTone = when (item) {
            is ArcItem.Status -> if (item.kind == CapsuleKind.Done) Done else Status
            is ArcItem.Result -> of(item.status)
            is ArcItem.Slot -> if (item.slot.entry == LaunchEntry.AskScreen) Primary else Plain
            is ArcItem.CrossDevice -> if (item.state is CrossDeviceState.Connected) Done else Plain
            ArcItem.Hide -> Quiet
        }
    }
}

/** 入口旁的字(读屏也读它)。 */
internal fun arcLabel(item: ArcItem): String = when (item) {
    is ArcItem.Status -> CapsuleLauncher.statusLabel(item)
    is ArcItem.Result -> CapsuleLauncher.statusLabel(item.status)
    is ArcItem.Slot -> item.label
    // 扇形就这么宽:走的哪条路、为什么连不上在设置那一页说,这里只说到开没开、连没连上
    is ArcItem.CrossDevice -> when (item.state) {
        CrossDeviceState.NotPaired -> null
        is CrossDeviceState.Connected -> tr(R.string.state_on)
        is CrossDeviceState.Retrying -> CrossDeviceState.Connecting.label()
        else -> item.state.label()
    }.let { listOfNotNull(tr(R.string.cross_device_title), it).joinToString(" · ") }
    ArcItem.Hide -> tr(R.string.capsule_arc_hide)
}

private fun arcIcon(item: ArcItem): ImageVector = when (item) {
    is ArcItem.Status -> when (item.kind) {
        CapsuleKind.Done -> MikaIcons.Check
        CapsuleKind.Failed -> MikaIcons.Exclaim
        CapsuleKind.Cancelled -> MikaIcons.Stop
        CapsuleKind.KeptPage -> MikaIcons.Globe
        CapsuleKind.Notice -> MikaIcons.Bell
        else -> MikaIcons.Spark
    }
    is ArcItem.Result -> arcIcon(item.status)
    is ArcItem.Slot -> launchIcon(item.slot.entry)
    is ArcItem.CrossDevice -> MikaIcons.Desktop
    ArcItem.Hide -> MikaIcons.EyeOff
}

/** 固定四格里一个入口的图标(扇形、设置页共用)。 */
internal fun launchIcon(entry: LaunchEntry): ImageVector = when (entry) {
    LaunchEntry.AskScreen -> MikaIcons.Camera
    LaunchEntry.Talk -> MikaIcons.Mic
    LaunchEntry.Type -> MikaIcons.Keyboard
    LaunchEntry.Favorites -> MikaIcons.Star
    LaunchEntry.NewChat -> MikaIcons.New
    LaunchEntry.VoiceCall -> MikaIcons.Wave
    LaunchEntry.Teach -> MikaIcons.Hand
    LaunchEntry.OpenMika -> MikaIcons.External
    LaunchEntry.Saved -> MikaIcons.Bookmark
    LaunchEntry.MiniApp -> MikaIcons.Apps
}

private val ArcText = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
private val LABEL_GAP = 8.dp
/** 每个按钮长出来要多久,一个接一个隔多久,从多小长起;整圈缩回去要多久(比展开快)。 */
private const val ARC_IN_MS = 260
private const val ARC_OUT_MS = 180
private const val ARC_STAGGER_MS = 26
private const val ARC_FROM_SCALE = 0.3f

/**
 * 读屏开着时扇形一展开,读屏焦点放到最上面那个入口(读屏顺序第一个),不留在胶囊或下面的 App 上,
 * 用户不用满屏去摸刚冒出来的一圈按钮;接着左右滑就是从上到下一个个入口。读屏没开、找不到那个入口时什么都不做,返回 false。
 * [view] 是扇形窗口里的 Compose 视图(LocalView)。
 */
internal fun focusFirstArcEntry(view: View): Boolean {
    val a11y = view.context.getSystemService(AccessibilityManager::class.java) ?: return false
    if (!a11y.isEnabled || !a11y.isTouchExplorationEnabled) return false
    val first = firstArcEntry(view) ?: return false
    // Compose 给读屏的虚拟节点编号就是语义节点的编号
    return view.accessibilityNodeProvider?.performAction(first.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) == true
}

/** 扇形里读屏顺序第一个入口(按钮、[traversalIndex] 是 0 的那个);不是 Compose 视图、还没排好时为 null。 */
internal fun firstArcEntry(view: View): SemanticsNode? {
    fun find(node: SemanticsNode): SemanticsNode? {
        val c = node.config
        if (c.getOrNull(SemanticsProperties.Role) == Role.Button && c.getOrNull(SemanticsProperties.TraversalIndex) == 0f) return node
        return node.children.firstNotNullOfOrNull(::find)
    }
    return (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.let(::find)
}
