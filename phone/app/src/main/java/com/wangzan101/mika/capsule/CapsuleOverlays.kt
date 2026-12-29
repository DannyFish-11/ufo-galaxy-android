package com.wangzan101.mika.capsule

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.TransformOrigin
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.crossdevice.CrossDeviceState
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import kotlinx.coroutines.delay

// 胶囊:卡片、语音面板与胶囊本体的界面
/** 卡片窗口里:展开时是卡片,收起时窗口先显式隐藏、内容随后清空。标题栏的电源按钮点过时换成退出的确认,扇形里点了「常用任务」时是那个小列表,点了要先填的那条时是填写框。
 * 非标准档时整张卡换 [Density.zoomed] 的密度渲染:宽、字、间距等比缩放;高度上限仍按真实屏幕高换算(在 Provider 里 toDp)。 */
@Composable
internal fun CapsuleController.CardOverlay() {
    val c = card ?: return
    MikaTheme(reduceMotion = animationsOff(context)) {
        val scale = last?.cardScale ?: CapsuleCardScale.DEFAULT
        CompositionLocalProvider(
            LocalDensity provides LocalDensity.current.zoomed(scale.factor),
            LocalCapsuleCardScale provides scale,
        ) {
            val height = if (cardHeight > 0) with(LocalDensity.current) { cardHeight.toDp() } else Dp.Unspecified
            // 窗口和屏幕一样宽:卡片往边上推时一直看得见,不在窗口边上被切掉一截。卡片两旁那两条照样算卡片外面,点了收起
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { outside() } })
                OverlayMotion(open = !closing, origin = ::cardOrigin, onClosed = ::closed, onOpened = {
                    cardOut = true
                    // 从扇形入口来的:卡片出来了,胶囊不用再特意让开(卡片开着时本来就让开)
                    launching = false
                    syncWindowVisibility()
                }) {
                    // 点在卡片空白处不算点了外面
                    Box(Modifier.pointerInput(Unit) {}) {
                        val fill = savedFill
                        if (fill != null) {
                            FillCard(
                                fill, focusable = inputUi.open, onValue = { i, text -> savedFill = savedFill?.with(i, text) },
                                onFocus = ::openInput, onSend = ::sendFill, onClose = ::collapse, height = height,
                            )
                        } else if (savedList) {
                            val tasks by (context.applicationContext as MikaApp).recommendedTasks.tasks.collectAsState()
                            SavedCard(
                                tasks, onPick = { task -> pinned?.let { pickSaved(task, it) } },
                                onManage = {
                                    open(null)
                                    collapse()
                                },
                                onClose = ::collapse, height = height,
                            )
                        } else if (showsBar()) {
                            SayBar(
                                CapsuleCards.input(c)?.hint ?: CapsuleCards.HINT_START, inputUi, actions, replyStop(c),
                                onTalk = if (voiceOn()) ::talkFromBar else null, pushable(),
                            )
                        } else CapsuleCard(
                            c, preview, zoomed, actions, { elapsed(it) }, pushable(), input = inputUi, thread = thread, height = height, onHandle = ::onHandle,
                            onStopReply = replyStop(c),
                            queuedCount = CapsuleCards.conversationOf(c)?.let { id ->
                                followUps.count { it.conversationId == id && !it.claimed && it.source == com.wangzan101.mika.task.QueuedSource.Explicit }
                            } ?: 0,
                            onQueued = { CapsuleCards.conversationOf(c)?.let(::open) },
                        )
                    }
                }
            }
        }
    }
}

/** 这段对话里有一句还没回完时,停下它。 */
private fun CapsuleController.replyStop(c: CardView): (() -> Unit)? = (c as? CardView.Chat)?.target?.takeIf { it == threadOf && said.isNotEmpty() }
    ?.let { id -> { (context.applicationContext as MikaApp).deskTurns.line(id).stop() } }

/** 整张卡片往停靠的那一边推就收起:推的时候跟着手指走,推够了松手缩回边上,没推够弹回来。里面能左右滑的(表格、代码块)先用掉自己的。 */
@Composable
private fun CapsuleController.pushable(): Modifier {
    val drag = rememberDraggableState { pushCard(cardPush + it) }
    return Modifier.draggable(drag, Orientation.Horizontal, onDragStopped = { letGoCard() }).graphicsLayer { translationX = cardPush }
}

/** 面板窗口里:按着说话时整屏的那一层,贴着一颗此刻的位置;平时什么都没有。 */
@Composable
internal fun CapsuleController.VoicePanelOverlay() {
    if (!talk.active) return
    val a = windowOn?.overlays()?.area()
    val top = placedY + room()
    val bottom = placedY + (window?.height ?: 0) - room()
    MikaTheme(reduceMotion = animationsOff(context)) {
        CapsuleVoicePanel(
            talk, top, bottom.coerceAtLeast(top), a?.insetTop ?: 0, a?.insetBottom ?: 0, tapSends = talkInto != null,
            onCancel = if (talkInto != null) ::cancelTalk else null,
        )
    }
}

/** 边上那个窗口里:一颗、胶囊或那一条;卡片出来后、扇形开着(还没开始收起)时是空的,卡片往回缩时一颗同时从边上冒出来。胶囊上闪着一句时显示那句。 */
@Composable
internal fun CapsuleController.CapsuleOverlay() {
    val shown = view ?: return
    if (card != null && cardOut && !closing) return
    // 扇形开着:一颗让开(窗口同时显式隐藏),扇形一开始收起就从边上冒出来,按钮缩回它那里
    if (arcOpen && !arcClosing) return
    // 点了扇形里去卡片的入口、卡片还没出来:接着让开(窗口同时显式隐藏),不先回来再被卡片顶走
    if (launching) return
    val n = note
    val v = if (n == null || shown.kind == CapsuleKind.HandedOver) shown
        else shown.copy(kind = n.kind, text = n.text, detail = null, count = 0, needCount = 0, pill = true, widthEpoch = -n.id)
    if (edgeHidden) {
        MikaTheme(reduceMotion = animationsOff(context)) {
            // 窗口和一颗一样大,藏起来时大半块在屏幕外,只露出贴着实边的那颗侧键;往里拉时整块往里挪,看着就是从边里长出来
            val link by (context.applicationContext as MikaApp).crossDevice.state.collectAsState()
            CapsuleEdgeKey(
                dock.side, alpha, lit = link is CrossDeviceState.Connected, running = answering > 0 || CapsuleEdge.showsRunningGlow(v.kind, v.needCount),
                onPull = ::pullOpen,
                onPress = {
                    wake()
                    place()
                    tapCapsule()
                },
            )
        }
        return
    }
    val talking = talk.active && !talk.released
    MikaTheme(reduceMotion = animationsOff(context)) {
        // 收起时放收起动效,播完才换成侧键([finishTuck]);[tuckPending] 那一帧也别把一颗再放出来。
        OverlayMotion(open = !tucking && !tuckPending, origin = { TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, 0.5f) },
            onClosed = { finishTuck() }) {
            CapsuleContent(
                v,
                onTap = ::tapCapsule,
                onSendScreen = ::previewScreen,
                flash = flash,
                onStop = { v.runKey?.let { TaskService.cancel(context, it) } },
                onHandBack = { v.runKey?.let { TaskService.handBack(context, runKey = it) } },
                side = dock.side,
                tapLabel = CapsuleLauncher.tapLabel(v.kind, noteOpensMika = n?.opensMika == true),
                onSwapSide = if (v.kind == CapsuleKind.HandedOver) null else ::swapSide,
                alpha = alpha,
                holding = talking && talk.byTouch,
                onTalk = if (canTalk()) ::toggleTalk else null,
                talkLabel = tr(if (talking && !talk.byTouch) R.string.capsule_voice_send else R.string.capsule_voice_talk),
            )
        }
    }
}

/** 用时,每秒更新;不显示用时时为 null。 */
@Composable
internal fun CapsuleController.elapsed(startedAt: Long?): String? {
    if (startedAt == null) return null
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return ChatCopy.clock(now - startedAt)
}

internal fun CapsuleController.appLabel(pkg: String): String = appLabels.getOrPut(pkg) { ConfirmationNotifier.appLabel(context, pkg) }

internal fun CapsuleController.reasonLabel(reason: String): String? = when (reason) {
    "captcha" -> R.string.takeover_reason_captcha
    "login" -> R.string.takeover_reason_login
    "access_blocked" -> R.string.takeover_reason_access_blocked
    "payment" -> R.string.takeover_reason_payment
    // 「需要你决定」接在「需要你：」后面重复了,用模型写的话
    else -> null
}?.let(context::getString)
