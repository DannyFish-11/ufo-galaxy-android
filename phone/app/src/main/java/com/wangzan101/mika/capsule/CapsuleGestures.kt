package com.wangzan101.mika.capsule

import com.wangzan101.mika.diag.MikaLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import com.wangzan101.mika.task.TaskRun
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.theme.animationsOff
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.wangzan101.mika.capsule.CapsuleController.Companion.TAG

// 胶囊:点按、展开收起与卡片动作
/**
 * 点一颗或胶囊(真实触摸和读屏的点按一样,不等双击):闪着一句时只处理那句(说要打开 Mika 就打开,否则收掉);
 * 从扇形「说话」开始、还在听时马上发出;扇形开着时收起;能出扇形时马上展开扇形,有急事、App 已交到你手上时照旧直接展开卡片。
 */
internal fun CapsuleController.tapCapsule() {
    val n = note
    clearNote()
    if (n != null) {
        if (n.opensMika) open(null)
        return
    }
    // 正在截屏;点了扇形里去卡片的入口、卡片还没出来(胶囊让开着,读屏之类的途径才点得到):这一下不算
    if (capturing || launching) return
    val v = view ?: return
    // 没有手指按着的那种说话(扇形「说话」、读屏的「说话」):点胶囊就是「发出」,不等它自己听完
    if (talk.active && !talk.byTouch && !talk.released) {
        toggleTalk()
        return
    }
    when {
        // 防御性的:扇形开着时一颗的窗口藏着、扇形窗口盖住它那块(见 [ArcFrame.cover]),真实触摸点不到这里;
        // 别的途径(读屏)走到这里时照样收起。正在收起时一颗已经回来、点它就是重新展开
        arcOpen && !arcClosing -> closeArc()
        CapsuleLauncher.opensArc(v.kind) -> openArc()
        else -> expand()
    }
}

/**
 * 展开卡片(空闲图标是空闲卡片)。每次展开都按用户此刻在哪个对话重读一次空闲卡片,不拿上次那份。
 * 要先读盘才展开的(提醒、空闲)返回那一下的 [Job],做完时卡片已经展开;马上展开的返回 null。
 */
internal fun CapsuleController.expand(): Job? {
    val v = view ?: return null
    // 展开的是此刻该看的那件(进度、结果、急事),不是扇形入口上次指定的那张
    pinned = null
    savedList = false
    savedFill = null
    slim = false
    // 值得提醒:点开时把挑出来的几条通知写进今天的提醒对话(Mika 的一条消息,不调模型),那个对话成为当前对话;
    // 再和空闲时一样展开卡片,卡片接着的就是它。没写成(出了错)也照常展开。发送屏幕、长按说话和空闲时一样
    if (v.kind == CapsuleKind.Notice) {
        return scope.launch {
            com.wangzan101.mika.proactive.NoticeHintList.openTalk(context)
            idle = loadIdle()
            open()
            refresh()
        }
    }
    if (v.kind == CapsuleKind.Idle) return openIdle()
    open()
    refresh()
    scope.launch {
        val fresh = loadIdle()
        if (fresh != idle) {
            idle = fresh
            refresh()
        }
    }
    return null
}

/**
 * 展开卡片:先记下此刻那一颗的方位,卡片从那边长出来。扇形和卡片不同时开着:扇形还在(包括正在收起)时直接收起,
 * 不留收起动效那 180ms 的扇形窗口压在卡片上、吞掉点在重叠处的那一下。
 */
internal fun CapsuleController.open() {
    if (arcOpen) closeArc(instant = true)
    if (!expanded) anchorY = placedY + (window?.height ?: 0) / 2
    expanded = true
    closing = false
    syncWindowVisibility()
}

/** 回到 Mika 的那个对话(和点通知同一个入口)。 */
internal fun CapsuleController.open(conversationId: String?) {
    runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
        .onFailure { MikaLog.w(TAG, "could not open Galaxy from capsule", it) }
}

/** 打开 Mika 的「教 Mika」;[hint] 是带过去的目标(卡片输入框里没发出的字),没有时不带。 */
internal fun CapsuleController.openTeach(hint: String? = null) {
    val intent = TaskService.openAppIntent(context).putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_OPEN_TEACH, true)
    if (hint != null) intent.putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_TEACH_GOAL, hint)
    runCatching { context.startActivity(intent) }.onFailure { MikaLog.w(TAG, "could not open teaching from capsule", it) }
}

/** 跨设备还没配对(或要重新配):打开配对那一页。 */
internal fun CapsuleController.openCrossDevice() {
    val intent = TaskService.openAppIntent(context).putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_OPEN_CROSS_DEVICE, true)
    runCatching { context.startActivity(intent) }.onFailure { MikaLog.w(TAG, "could not open pairing from capsule", it) }
}

/** 点在窗口外面:先关掉放大的画面,再收起卡片;正常显示的一颗收起贴边(和空闲到时同一条路)。 */
internal fun CapsuleController.outside() {
    val v = view
    when {
        zoomed -> zoom(false)
        expanded -> collapse()
        v != null && CapsuleEdge.shouldTuckOnOutside(
            hideAtEdge = last?.hideAtEdge == true,
            edgeHidden = edgeHidden,
            kind = v.kind,
            pill = v.pill,
            needs = v.needCount,
            expanded = expanded,
            arcOpen = arcOpen,
            dragging = dragging,
            talking = talk.active,
            note = note != null,
        ) -> tuckAtEdge()
    }
}

/**
 * 把正常显示的一颗贴边收起:和空闲到时走同一条路,先把上次活动的时刻清零再 [fade] 起收起动效,
 * 播完由 [finishTuck] 挪窗口、[commitTuck] 换侧键;不另造动画。
 */
internal fun CapsuleController.tuckAtEdge() {
    lastActive = 0L
    fade()
}

internal fun CapsuleController.freshChat(fresh: Boolean) {
    idle = idle?.copy(fresh = fresh)
    // 扇形入口指定的那张(接着用户此刻的对话)也能换成新对话、再换回来
    pinned = pinned?.copy(fresh = fresh)
    refresh()
}

/** 收起卡片:输入框马上收起(焦点还给下面的 App),卡片缩回那一颗的方位后([closed])才真的收起;关了动画时直接收起。 */
internal fun CapsuleController.collapse() {
    if (capturing || !expanded) return
    closeInput()
    if (closing) return
    if (animationsOff(context) || card == null) {
        resetCard()
        refresh()
        return
    }
    closing = true
    syncWindowVisibility()
}

internal fun CapsuleController.closed() {
    if (!closing) return
    resetCard()
    refresh()
}

/** 卡片缩放的原点:那一颗停靠的那一边,高度是那一颗的中心在卡片上的位置(超出卡片时取上下边)。 */
internal fun CapsuleController.cardOrigin(size: Size): TransformOrigin {
    val y = if (size.height > 0f) ((anchorY - cardTop) / size.height).coerceIn(0f, 1f) else 0f
    return TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, y)
}

internal fun CapsuleController.runFor(key: String): TaskRun? = tasks.runs.value.firstOrNull { it.key == key }
