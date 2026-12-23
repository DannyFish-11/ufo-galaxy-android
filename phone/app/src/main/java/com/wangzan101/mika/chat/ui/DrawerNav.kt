package com.wangzan101.mika.chat.ui

import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.components.DirectionalIcon
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlin.math.roundToInt

/** 侧栏里的一个功能:存顺序用的 [key]、图标、名字、测试标签和点了做什么。 */
internal data class DrawerEntry(val key: String, val icon: ImageVector, val label: String, val tag: String, val onClick: () -> Unit)

/** 顺序里的分界线(「更多」那一行):它上面的功能显示在侧栏,下面的收在「更多」里。 */
internal const val NAV_DIVIDER = "|"

/**
 * 第一次打开时:让 AI 用 Mika、消息渠道、浏览器排最前(在手机外面找 Mika、Mika 最不一样的两件事和最常用的工具),
 * 常用任务、定时任务跟着;文件和其余收在「更多」里。
 */
internal val DefaultNavOrder = listOf("connect", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach")

/** 侧栏里最前面这几个是后来才放上来的:以前存过顺序的人,第一次见到时挪到最上面,之后照样随他拖。 */
private val RaisedNav = listOf("connect", "channels", "browser")

/**
 * 存下的顺序和此刻有的功能对齐:不认识的丢掉;新加的功能接在最后,也就是收在「更多」里。
 * 存的顺序里还没有「让 AI 用 Mika」的(那时它还不在侧栏),把 [RaisedNav] 挪到最上面;拖过一次存下来就带上它,不会再挪。
 */
internal fun normalizeNavOrder(saved: List<String>?, keys: List<String>): List<String> {
    val base = saved?.takeIf { NAV_DIVIDER in it }?.let { s -> if ("connect" in s) s else RaisedNav + (s - RaisedNav.toSet()) } ?: DefaultNavOrder
    val kept = base.filter { it == NAV_DIVIDER || it in keys }.distinct()
    return kept + keys.filter { it !in kept }
}

/** 把 [key] 挪到第 [to] 位;越过分界线就是放进或拿出侧栏。 */
internal fun moveNav(order: List<String>, key: String, to: Int): List<String> {
    val rest = order - key
    return rest.toMutableList().apply { add(to.coerceIn(0, rest.size), key) }
}

/** 放到侧栏:挪到分界线正上方(侧栏里的最后一个)。 */
internal fun pinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER))

/** 从侧栏移走:挪到分界线正下方(「更多」里的第一个)。 */
internal fun unpinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER) + 1)

/** 侧栏功能的顺序和「更多」是否展开,存在本机。 */
internal object DrawerNavPrefs {
    private const val PREFS = "drawer_nav"
    private const val ORDER = "order"
    private const val OPEN = "open"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun order(context: Context): List<String>? = prefs(context).getString(ORDER, null)?.split(',')
    fun setOrder(context: Context, order: List<String>) = prefs(context).edit().putString(ORDER, order.joinToString(",")).apply()
    fun open(context: Context): Boolean = prefs(context).getBoolean(OPEN, false)
    fun setOpen(context: Context, open: Boolean) = prefs(context).edit().putBoolean(OPEN, open).apply()
}

private val NavRowHeight = DrawerNavRowHeight
private val NavRowShape = RoundedCornerShape(24.dp)
private val NavBlockShape = RoundedCornerShape(16.dp)
private const val TAP = 1
private const val CANCEL = 2
private const val LONG = 3

/**
 * 侧栏的功能列表:一行一个功能,「更多」那一行是分界线,上面的显示在侧栏,下面的收起来,点它原地展开或收起。
 * 展开时「更多」连同收着的几项垫一块淡底,像拉开的一格抽屉;「更多」这一行右边写着可以长按拖动。
 * 按住一行约 0.4 秒(振一下)它浮起来,拖动排序;拖过分界线就放进或拿出侧栏,拖的时候分界线写清上下各是什么。
 * 收着时长按会先展开,放下后恢复原来的样子。无障碍里每行有上移、下移、放到侧栏 / 从侧栏移走。
 */
@Composable
internal fun DrawerNavList(entries: List<DrawerEntry>, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val keys = entries.map { it.key }
    var saved by remember { mutableStateOf(DrawerNavPrefs.order(context)) }
    val order = remember(saved, keys) { normalizeNavOrder(saved, keys) }
    var open by remember { mutableStateOf(DrawerNavPrefs.open(context)) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf<String?>(null) }
    val divider = order.indexOf(NAV_DIVIDER)
    val expanded = open || dragKey != null
    val height by animateDpAsState(NavRowHeight * (if (expanded) order.size else divider + 1), tween(280, easing = FastOutSlowInEasing), label = "nav-height")
    val rowPx = with(LocalDensity.current) { NavRowHeight.toPx() }
    val byKey = entries.associateBy { it.key }
    // 手势只装一次,里面读的顺序和回调要是最新的
    val latestOrder by rememberUpdatedState(order)
    val latestEntries by rememberUpdatedState(byKey)
    fun setOrder(o: List<String>) {
        saved = o
        DrawerNavPrefs.setOrder(context, o)
    }
    fun toggleOpen() {
        open = !open
        DrawerNavPrefs.setOpen(context, open)
    }
    val upLabel = stringResource(R.string.drawer_nav_move_up)
    val downLabel = stringResource(R.string.drawer_nav_move_down)
    val pinLabel = stringResource(R.string.drawer_nav_pin)
    val unpinLabel = stringResource(R.string.drawer_nav_unpin)
    Box(
        modifier.fillMaxWidth().height(height).clipToBounds().testTag("drawer-nav")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = (down.position.y / rowPx).toInt()
                    val k = latestOrder.getOrNull(start) ?: return@awaitEachGesture
                    pressed = k
                    // 0.4 秒内松手是点一下;先滑出去(列表滚动)就不算;按满是长按
                    val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var r = 0
                        while (r == 0) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            r = when {
                                ch == null -> CANCEL
                                ch.changedToUpIgnoreConsumed() -> if (ch.isConsumed) CANCEL else TAP
                                ch.isConsumed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop -> CANCEL
                                else -> 0
                            }
                        }
                        r
                    } ?: LONG
                    pressed = null
                    when {
                        outcome == TAP && k == NAV_DIVIDER -> toggleOpen()
                        outcome == TAP -> latestEntries[k]?.onClick?.invoke()
                        outcome == LONG && k != NAV_DIVIDER -> {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragY = start * rowPx
                            dragKey = k
                            drag(down.id) { ch ->
                                // 先读位移再标记消费:消费过的位移读出来是零
                                val dy = ch.positionChange().y
                                ch.consume()
                                val o = latestOrder
                                dragY = (dragY + dy).coerceIn(0f, (o.size - 1) * rowPx)
                                val to = (dragY / rowPx).roundToInt().coerceIn(0, o.size - 1)
                                if (o.indexOf(k) != to) setOrder(moveNav(o, k, to))
                            }
                            dragKey = null
                        }
                    }
                }
            },
    ) {
        // 淡底:从分界线那一行铺到最后,高度跟着展开动画走;收起时淡出
        val blockAlpha by animateFloatAsState(if (expanded) 1f else 0f, tween(220), label = "nav-block")
        if (blockAlpha > 0f) {
            val top = NavRowHeight * divider
            Box(
                Modifier.offset(y = top).fillMaxWidth().height((height - top).coerceAtLeast(NavRowHeight))
                    .padding(horizontal = DrawerRowOuter).graphicsLayer { alpha = blockAlpha }
                    .background(c.fill, NavBlockShape),
            )
        }
        order.forEachIndexed { i, k ->
            key(k) {
                val hidden = !expanded && i > divider
                val lifted = k == dragKey
                val slot by animateDpAsState(NavRowHeight * i, tween(200, easing = FastOutSlowInEasing), label = "nav-slot")
                val lift by animateFloatAsState(if (lifted) 1f else 0f, tween(180), label = "nav-lift")
                val entry = byKey[k]
                val a11y = if (hidden) Modifier.clearAndSetSemantics {} else if (entry == null) {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick { toggleOpen(); true }
                    }
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick { entry.onClick(); true }
                        customActions = buildList {
                            if (i > 0) add(CustomAccessibilityAction(upLabel) { setOrder(moveNav(order, k, i - 1)); true })
                            if (i < order.size - 1) add(CustomAccessibilityAction(downLabel) { setOrder(moveNav(order, k, i + 1)); true })
                            if (i > divider) add(CustomAccessibilityAction(pinLabel) { setOrder(pinNav(order, k)); true })
                            else add(CustomAccessibilityAction(unpinLabel) { setOrder(unpinNav(order, k)); true })
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(NavRowHeight)
                        .offset { IntOffset(0, if (lifted) dragY.roundToInt() else slot.roundToPx()) }
                        .zIndex(if (lifted) 1f else 0f)
                        .padding(horizontal = DrawerRowOuter)
                        .graphicsLayer {
                            val s = 1f + 0.035f * lift
                            scaleX = s
                            scaleY = s
                            shadowElevation = 10.dp.toPx() * lift
                            shape = NavRowShape
                            clip = true
                        }
                        .background(
                            when {
                                lifted -> c.bg
                                pressed == k && dragKey == null -> c.fill
                                else -> androidx.compose.ui.graphics.Color.Transparent
                            },
                        )
                        .then(a11y)
                        .then(if (entry != null) Modifier.testTag(entry.tag) else Modifier.testTag("drawer-all-features"))
                        .padding(horizontal = DrawerRowInner),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DrawerIconGap),
                ) {
                    if (entry != null) {
                        Icon(entry.icon, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Text(entry.label, Modifier.weight(1f), style = NavText, color = c.ink, maxLines = 1)
                        if (dragKey != null) Icon(MikaIcons.Grip, null, Modifier.size(20.dp), tint = c.ink3)
                    } else if (dragKey == null) {
                        // 箭头紧跟文字(和项目分组一样):原地展开,不是「点进去还有一页」
                        val turn by animateFloatAsState(if (open) 90f else 0f, tween(250), label = "nav-chevron")
                        Icon(MikaIcons.Apps, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.drawer_all_features), style = NavText, color = c.ink, maxLines = 1)
                            DirectionalIcon(MikaIcons.Chevron, null, Modifier.size(12.dp).rotate(turn), tint = c.ink3)
                        }
                        // 展开时写在分界线上:拖过这一行就是放进 / 拿出侧栏
                        if (open) Text(stringResource(R.string.drawer_nav_drag_hint), style = MikaType.Hint, color = c.ink3, maxLines = 1)
                    } else {
                        // 拖动时分界线写清上下各是什么
                        Text("↑ " + stringResource(R.string.drawer_nav_pinned_hint), style = MikaType.Hint, color = c.ink3, maxLines = 1)
                        Box(Modifier.weight(1f).height(1.dp).background(c.hair))
                        Text(stringResource(R.string.drawer_nav_more_hint) + " ↓", style = MikaType.Hint, color = c.ink3, maxLines = 1)
                    }
                }
            }
        }
    }
}

// 导航和对话同一档字,靠图标区分
private val NavText = ConversationTitle
