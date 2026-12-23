package com.wangzan101.mika.capsule.region

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 长按相机按钮:到点算长按之后,松手不再算短按。 */
internal class CameraPress(private val slopPx: Float) {
    enum class Phase { Idle, Down, Long, Drag }
    enum class Release { Click, Ignore }

    var phase: Phase = Phase.Idle
        private set

    fun down() {
        phase = Phase.Down
    }

    fun move(dist: Float): Phase {
        if (phase == Phase.Down && dist > slopPx) phase = Phase.Drag
        return phase
    }

    /** 只有还停在按下、没滑开时才算长按,并且只算一次。 */
    fun longPress(): Boolean {
        if (phase != Phase.Down) return false
        phase = Phase.Long
        return true
    }

    fun up(): Release {
        val click = phase == Phase.Down
        phase = Phase.Idle
        return if (click) Release.Click else Release.Ignore
    }

    fun cancel() {
        phase = Phase.Idle
    }
}

/** 框选示例:斜向画出一角,停大约一秒,再淡出。只播这一遍。 */
internal object HintMotion {
    const val DRAW_MS = 900L
    const val PAUSE_MS = 1000L
    const val FADE_MS = 400L
    const val TOTAL_MS = DRAW_MS + PAUSE_MS + FADE_MS
    const val START_X = 0.239f
    const val START_Y = 0.321f
    const val END_X = 0.761f
    const val END_Y = 0.551f

    fun frame(elapsedMs: Long, viewW: Int, viewH: Int): HintFrame? {
        if (elapsedMs < 0 || viewW <= 0 || viewH <= 0 || elapsedMs >= TOTAL_MS) return null
        val sx = viewW * START_X
        val sy = viewH * START_Y
        val ex = viewW * END_X
        val ey = viewH * END_Y
        val drawT = elapsedMs.coerceAtMost(DRAW_MS).toFloat() / DRAW_MS
        val eased = 1f - (1f - drawT) * (1f - drawT) * (1f - drawT)
        val x = sx + (ex - sx) * eased
        val y = sy + (ey - sy) * eased
        val opacity = if (elapsedMs <= DRAW_MS + PAUSE_MS) 1f
        else 1f - (elapsedMs - DRAW_MS - PAUSE_MS).toFloat() / FADE_MS
        return HintFrame(
            left = min(sx, x),
            top = min(sy, y),
            right = max(sx, x).coerceAtLeast(min(sx, x) + HINT_MIN),
            bottom = max(sy, y).coerceAtLeast(min(sy, y) + HINT_MIN),
            opacity = opacity.coerceIn(0f, 1f),
            fingerX = x,
            fingerY = y,
        )
    }

    private const val HINT_MIN = 8f
}

internal data class HintFrame(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val opacity: Float,
    val fingerX: Float,
    val fingerY: Float,
)

/** 马赛克是一级打码。标记里是方框、圆圈和箭头。涂抹不再提供。 */
internal enum class RegionTool { Mosaic, Box, Oval, Smear, Arrow, Text }

/** 标记上弹框：方框、圆圈、箭头。没有涂抹。 */
internal val editorMarkTools = listOf(RegionTool.Box, RegionTool.Oval, RegionTool.Arrow)

internal enum class RegionStage { Hint, Idle, Dragging, Selected, Editing }

/**
 * 框选前和拖动中只有取消。松手后才是重画、编辑、完成。
 * 编辑换成马赛克、标记、文字、撤销、完成;标记再向上弹出方框、圆圈、箭头。
 */
internal enum class RegionChrome { None, Actions, Tools }

internal enum class BoxHandle { Create, Move, N, S, E, W, NE, NW, SE, SW, Start, End, Body }

internal sealed class RegionMark {
    data class Mosaic(val points: List<Pair<Float, Float>>, val radius: Float) : RegionMark()
    data class Box(val rect: PxRect) : RegionMark()
    data class Oval(val rect: PxRect) : RegionMark()
    data class Smear(val points: List<Pair<Float, Float>>, val radius: Float) : RegionMark()
    data class Arrow(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : RegionMark()
    data class Label(val text: String, val bounds: PxRect, val fontPx: Float = bounds.height * 0.85f) : RegionMark()
}

/** [tool] 为空是在拉选区;有工具才是在选区里标注。 */
internal data class RegionDrag(
    val tool: RegionTool?,
    val handle: BoxHandle,
    val startX: Float,
    val startY: Float,
    val origin: PxRect?,
    val x: Float,
    val y: Float,
    val points: List<Pair<Float, Float>> = emptyList(),
    val markIndex: Int? = null,
    val baseMark: RegionMark? = null,
    /** 点在已经选中的文字上，松手后才打开输入。 */
    val retap: Boolean = false,
)

internal data class EditorModel(
    val bitmapW: Int,
    val bitmapH: Int,
    val selection: PxRect? = null,
    val marks: List<RegionMark> = emptyList(),
    val drag: RegionDrag? = null,
    /** 正在输入的文字下标。空字符串还没提交，离开时丢掉。 */
    val editing: Int? = null,
    val selected: Int? = null,
) {
    val bounds: PxRect get() = PxRect(0, 0, bitmapW, bitmapH)

    fun canConfirm(minPx: Int = MIN_CONFIRM): Boolean {
        val s = selection ?: return false
        return s.width >= minPx && s.height >= minPx && s.l >= 0 && s.t >= 0 && s.r <= bitmapW && s.b <= bitmapH
    }
}

/** 确认时用的选区。不够大就不给,也不会把选区悄悄放大。 */
internal fun confirmedCrop(model: EditorModel, minPx: Int = MIN_CONFIRM): PxRect? =
    model.selection?.takeIf { model.canConfirm(minPx) }

internal data class RegionEdit(val crop: PxRect, val marks: List<RegionMark>)

/** 完成放进待发图,取消回到原来的草稿。两条路都不发送。 */
internal enum class RegionDelivery { Restore, Pending }

internal fun regionDelivery(edit: RegionEdit?): RegionDelivery {
    val crop = edit?.crop ?: return RegionDelivery.Restore
    if (crop.width < MIN_CONFIRM || crop.height < MIN_CONFIRM) return RegionDelivery.Restore
    return RegionDelivery.Pending
}

/**
 * 卡片里已有的字和待发截图:取消原样留下,确认只换上新的选区。
 * [screenToken] 为 null 表示本来没有待发图;非 null 的替换值表示换成这一张。
 */
internal data class RegionInputState(val draft: String, val open: Boolean, val screenToken: String?)

internal fun regionInputAfter(previous: RegionInputState, replacement: String?): RegionInputState =
    if (replacement == null) previous else previous.copy(screenToken = replacement)

/**
 * 区域截图结束后怎么挂回对话。
 * 扇形「问这一屏」长按([fromAskScreen]):只有确认才打开 [launchTarget] 那张卡片并挂上选区;
 * 取消什么都不挂、不打开卡片、不重开扇形。打字卡片里的相机:始终留在当前卡片,取消还原已有输入。
 */
internal enum class RegionCaptureAttach { RestoreCard, StageOnCard, OpenTarget, None }

internal data class RegionCaptureFinish(val attach: RegionCaptureAttach, val reopenInput: Boolean)

internal fun regionCaptureFinish(
    fromAskScreen: Boolean, confirmed: Boolean, cardOpen: Boolean, inputOpen: Boolean,
): RegionCaptureFinish = when {
    fromAskScreen && confirmed -> RegionCaptureFinish(RegionCaptureAttach.OpenTarget, reopenInput = true)
    fromAskScreen -> RegionCaptureFinish(RegionCaptureAttach.None, reopenInput = false)
    confirmed -> RegionCaptureFinish(RegionCaptureAttach.StageOnCard, reopenInput = cardOpen && inputOpen)
    else -> RegionCaptureFinish(RegionCaptureAttach.RestoreCard, reopenInput = cardOpen && inputOpen)
}

/**
 * 冻结之后的交互。示例动画只在进入时播一次,手指一点就停,重画也不会再播。
 * 底部操作要等选区松手才出现。
 */
internal data class RegionFlow(
    val stage: RegionStage = RegionStage.Hint,
    val model: EditorModel,
    val tool: RegionTool? = null,
    val markMenu: Boolean = false,
    val hintConsumed: Boolean = false,
    val history: List<List<RegionMark>> = emptyList(),
    /** 当前选中的形状已经记过一次「改之前」的快照。同一次选中里继续拖，不再另记一步。 */
    val reshaping: Boolean = false,
    /** 马赛克笔刷粗细，0 最细，1 最粗。 */
    val brush: Float = 0.5f,
    /** 新文字框的初始字号，单位是截图像素。拖锚点之后改由框高决定。 */
    val labelPx: Int = 48,
) {
    val canUndo: Boolean get() = history.isNotEmpty()
    val chrome: RegionChrome
        get() = when (stage) {
            RegionStage.Selected -> RegionChrome.Actions
            RegionStage.Editing -> RegionChrome.Tools
            RegionStage.Hint, RegionStage.Idle, RegionStage.Dragging -> RegionChrome.None
        }

    fun hintFrame(elapsedMs: Long, viewW: Int, viewH: Int): HintFrame? =
        if (stage == RegionStage.Hint) HintMotion.frame(elapsedMs, viewW, viewH) else null

    fun afterHintClock(elapsedMs: Long, viewW: Int, viewH: Int): RegionFlow {
        if (stage != RegionStage.Hint) return this
        if (HintMotion.frame(elapsedMs, viewW, viewH) != null) return this
        return copy(stage = RegionStage.Idle, hintConsumed = true)
    }

    /** 系统关了动画时直接停在空白蒙层,不补播。 */
    fun skipHint(): RegionFlow =
        if (stage == RegionStage.Hint) copy(stage = RegionStage.Idle, hintConsumed = true) else this

    fun pointerDown(map: FrameMap, vx: Float, vy: Float, handlePx: Float): RegionFlow {
        val base = if (stage == RegionStage.Hint) copy(stage = RegionStage.Idle, hintConsumed = true) else this
        return when (base.stage) {
            RegionStage.Hint -> base
            RegionStage.Idle, RegionStage.Dragging -> base.beginSelection(map, vx, vy)
            RegionStage.Selected -> base.adjustOrReselect(map, vx, vy, handlePx)
            RegionStage.Editing -> base.beginMark(map, vx, vy, handlePx)
        }
    }

    fun pointerMove(map: FrameMap, vx: Float, vy: Float): RegionFlow {
        val drag = model.drag ?: return this
        val (bx, by) = map.viewToBitmapClamped(vx, vy)
        val free = drag.markIndex != null && freeMove(drag.handle, drag.baseMark)
        val (x, y) = if (drag.tool != null && drag.origin != null && !free) clampPoint(bx, by, drag.origin) else bx to by
        if (drag.markIndex != null) return moveExisting(drag, x, y)
        val points = if (drag.tool == RegionTool.Mosaic || drag.tool == RegionTool.Smear) drag.points + (x to y) else drag.points
        val next = drag.copy(x = x, y = y, points = points)
        val selection = if (drag.tool == null) boxFromDrag(next, model.bounds) else model.selection
        return copy(model = model.copy(drag = next, selection = selection))
    }

    fun pointerUp(map: FrameMap): RegionFlow {
        val drag = model.drag ?: return this
        return if (drag.tool == null) finishSelection(map, drag) else finishMark(drag)
    }

    /** 清掉选区和标注,回到可以再拖的蒙层。不重播示例。 */
    fun redraw(): RegionFlow = copy(
        stage = RegionStage.Idle,
        tool = null,
        markMenu = false,
        hintConsumed = true,
        history = emptyList(),
        reshaping = false,
        model = model.copy(selection = null, marks = emptyList(), drag = null, editing = null, selected = null),
    )

    /** 离开冻结全屏,只编辑这一块选区。这次编辑从空标注开始,默认马赛克。 */
    fun edit(): RegionFlow =
        if (stage != RegionStage.Selected && stage != RegionStage.Editing) this
        else copy(
            stage = RegionStage.Editing,
            tool = RegionTool.Mosaic,
            markMenu = false,
            history = if (stage == RegionStage.Editing) history else emptyList(),
            reshaping = if (stage == RegionStage.Editing) reshaping else false,
            model = if (stage == RegionStage.Editing) model else model.copy(marks = emptyList(), drag = null, editing = null, selected = null),
        )

    /** 丢掉这次编辑的标注,回到框选结果。不退出区域截图,也不重播示例。 */
    fun discardEdit(): RegionFlow =
        if (stage != RegionStage.Editing) this
        else copy(
            stage = RegionStage.Selected,
            tool = null,
            markMenu = false,
            history = emptyList(),
            reshaping = false,
            model = model.copy(marks = emptyList(), drag = null, editing = null, selected = null),
        )

    /** 撤回一步：一次落笔，或同一次选中里的整段移动/改大小。 */
    fun undo(): RegionFlow {
        if (stage != RegionStage.Editing || history.isEmpty()) return this
        return copy(
            history = history.dropLast(1),
            reshaping = false,
            markMenu = false,
            model = model.copy(marks = history.last(), drag = null, editing = null, selected = null),
        )
    }

    fun setBrush(value: Float): RegionFlow =
        if (stage != RegionStage.Editing) this else copy(brush = value.coerceIn(0f, 1f))

    fun withLabelPx(px: Int): RegionFlow {
        val next = px.coerceAtLeast(8)
        return if (next == labelPx) this else copy(labelPx = next)
    }

    fun toggleMarkMenu(): RegionFlow {
        if (stage != RegionStage.Editing) return this
        val settled = endTyping()
        return settled.copy(
            markMenu = !settled.markMenu,
            reshaping = false,
            model = settled.model.copy(selected = null, drag = null, editing = null),
        )
    }

    fun pick(next: RegionTool): RegionFlow {
        if (stage != RegionStage.Editing) return this
        val settled = endTyping()
        return settled.copy(
            tool = next,
            markMenu = false,
            reshaping = false,
            model = settled.model.copy(drag = null, editing = null, selected = null),
        )
    }

    /** 输入法收起。一个字都没有的框不留下。 */
    fun finishTyping(): RegionFlow = if (stage != RegionStage.Editing) this else endTyping()

    fun typeText(value: String): RegionFlow {
        if (stage != RegionStage.Editing) return this
        val index = model.editing ?: return this
        val label = model.marks.getOrNull(index) as? RegionMark.Label ?: return this
        val selection = model.selection ?: return this
        val marks = model.marks.toMutableList()
        marks[index] = reflowLabel(label, value, selection)
        return copy(model = model.copy(marks = marks))
    }

    /** 完成时用的标注。空文字框不进图。 */
    fun exportMarks(): List<RegionMark> {
        val settled = if (stage == RegionStage.Editing) endTyping() else this
        return settled.model.marks.filter { it !is RegionMark.Label || it.text.isNotBlank() }
    }

    fun previewMosaic(): RegionMark.Mosaic? {
        val drag = model.drag ?: return null
        if (drag.tool != RegionTool.Mosaic || drag.markIndex != null || drag.points.isEmpty()) return null
        val crop = drag.origin ?: return null
        return RegionMark.Mosaic(drag.points, brushRadius(brush, crop))
    }

    fun previewBox(): PxRect? = previewRect(RegionTool.Box)

    fun previewOval(): PxRect? = previewRect(RegionTool.Oval)

    fun previewArrow(): RegionMark.Arrow? {
        val drag = model.drag ?: return null
        if (drag.markIndex != null || drag.tool != RegionTool.Arrow) return null
        return RegionMark.Arrow(drag.startX, drag.startY, drag.x, drag.y)
    }

    fun previewSmear(): RegionMark.Smear? {
        val drag = model.drag ?: return null
        if (drag.tool != RegionTool.Smear || drag.points.isEmpty()) return null
        val radius = drag.origin?.let(::smearRadius) ?: return null
        return RegionMark.Smear(drag.points, radius)
    }

    private fun beginSelection(map: FrameMap, vx: Float, vy: Float): RegionFlow {
        val (x, y) = map.viewToBitmap(vx, vy) ?: return this
        val drag = RegionDrag(null, BoxHandle.Create, x, y, null, x, y)
        return copy(
            stage = RegionStage.Dragging,
            tool = null,
            markMenu = false,
            model = model.copy(drag = drag, selection = boxFromDrag(drag, model.bounds), editing = null),
        )
    }

    private fun adjustOrReselect(map: FrameMap, vx: Float, vy: Float, handlePx: Float): RegionFlow {
        val sel = model.selection ?: return beginSelection(map, vx, vy)
        val handle = hitBox(sel, map, vx, vy, handlePx)
        if (handle == BoxHandle.Create) return beginSelection(map, vx, vy)
        val (x, y) = map.viewToBitmapClamped(vx, vy)
        return copy(
            stage = RegionStage.Dragging,
            markMenu = false,
            model = model.copy(drag = RegionDrag(null, handle, x, y, sel, x, y), editing = null),
        )
    }

    private fun beginMark(map: FrameMap, vx: Float, vy: Float, handlePx: Float): RegionFlow {
        val closingBlank = model.editing?.let { index ->
            val label = model.marks.getOrNull(index) as? RegionMark.Label
            label == null || label.text.isBlank()
        } == true
        val settled = endTyping()
        val selection = settled.model.selection ?: return settled.copy(markMenu = false)
        // 选中的标注先认把手：文字框的移动把手在框顶上方，贴近选区顶边时落在选区外
        settled.model.selected?.let { index ->
            val mark = settled.model.marks.getOrNull(index) ?: return@let
            val handle = hitMark(mark, map, vx, vy, handlePx) ?: return@let
            val (bx, by) = map.viewToBitmapClamped(vx, vy)
            val (x, y) = if (freeMove(handle, mark)) bx to by else clampPoint(bx, by, selection)
            return settled.startTransform(selection, index, mark, handle, x, y)
        }
        val raw = map.viewToBitmap(vx, vy) ?: return settled.closeSelection()
        if (!selection.contains(raw.first.toInt(), raw.second.toInt())) return settled.closeSelection()
        val (x, y) = clampPoint(raw.first, raw.second, selection)
        val hit = hitTopShape(settled.model.marks, map, vx, vy, handlePx)
        if (hit != null) {
            val (index, handle) = hit
            return settled.startTransform(selection, index, settled.model.marks[index], handle, x, y)
        }
        val active = settled.tool ?: return settled.closeSelection()
        if (active == RegionTool.Text && (settled.model.selected != null || closingBlank)) {
            return settled.copy(reshaping = false, markMenu = false, model = settled.model.copy(selected = null, drag = null))
        }
        val points = if (active == RegionTool.Mosaic || active == RegionTool.Smear) listOf(x to y) else emptyList()
        return settled.copy(
            markMenu = false,
            reshaping = false,
            model = settled.model.copy(
                selected = null,
                drag = RegionDrag(active, BoxHandle.Create, x, y, selection, x, y, points),
                editing = null,
            ),
        )
    }

    /** 正在输入的空框直接丢掉，并撤掉为它记的那一步。有字的只是关掉输入法。 */
    private fun endTyping(): RegionFlow {
        val index = model.editing ?: return this
        val label = model.marks.getOrNull(index) as? RegionMark.Label
        if (label == null) return copy(model = model.copy(editing = null))
        if (label.text.isNotBlank()) return copy(model = model.copy(editing = null))
        val marks = model.marks.filterIndexed { i, _ -> i != index }
        val nextHistory = if (history.lastOrNull() == marks) history.dropLast(1) else history
        val selected = model.selected?.let { sel ->
            when {
                sel == index -> null
                sel > index -> sel - 1
                else -> sel
            }
        }
        return copy(
            history = nextHistory,
            reshaping = false,
            model = model.copy(marks = marks, editing = null, selected = selected, drag = null),
        )
    }

    private fun closeSelection(): RegionFlow =
        copy(markMenu = false, reshaping = false, model = model.copy(selected = null, drag = null))

    private fun startTransform(selection: PxRect, index: Int, mark: RegionMark, handle: BoxHandle, x: Float, y: Float): RegionFlow =
        copy(
            markMenu = false,
            reshaping = reshaping && model.selected == index,
            model = model.copy(
                selected = index,
                editing = null,
                drag = RegionDrag(
                    toolOf(mark), handle, x, y, selection, x, y,
                    markIndex = index,
                    baseMark = mark,
                    retap = model.selected == index && mark is RegionMark.Label && handle == BoxHandle.Body,
                ),
            ),
        )

    private fun moveExisting(drag: RegionDrag, x: Float, y: Float): RegionFlow {
        val index = drag.markIndex ?: return this
        val base = drag.baseMark ?: return this
        val selection = drag.origin ?: model.selection ?: return this
        val moved = transformMark(base, drag, x, y, selection) ?: return copy(model = model.copy(drag = drag.copy(x = x, y = y)))
        val changed = moved != base
        val history = if (changed && !reshaping) history + listOf(model.marks) else history
        val marks = model.marks.toMutableList()
        if (index in marks.indices) marks[index] = moved
        return copy(
            history = history,
            reshaping = reshaping || changed,
            model = model.copy(marks = marks, drag = drag.copy(x = x, y = y)),
        )
    }

    private fun finishSelection(map: FrameMap, drag: RegionDrag): RegionFlow {
        val rect = boxFromDrag(drag, model.bounds).takeIf { it.width >= 2 && it.height >= 2 }
        val fresh = drag.handle == BoxHandle.Create
        if (rect == null || rect.width < MIN_CONFIRM || rect.height < MIN_CONFIRM || (fresh && !viewLarge(map, rect))) {
            return copy(
                stage = RegionStage.Idle,
                tool = null,
                markMenu = false,
                model = model.copy(selection = null, marks = emptyList(), drag = null, editing = null),
            )
        }
        return copy(
            stage = RegionStage.Selected,
            tool = null,
            markMenu = false,
            model = model.copy(selection = rect, marks = if (fresh) emptyList() else model.marks, drag = null, editing = null),
        )
    }

    private fun finishMark(drag: RegionDrag): RegionFlow {
        if (drag.markIndex != null) {
            val moved = hypot(drag.x - drag.startX, drag.y - drag.startY) > TEXT_TAP_PX
            val editing = if (!moved && drag.retap) drag.markIndex else null
            return copy(model = model.copy(drag = null, editing = editing))
        }
        if (drag.tool == RegionTool.Text) {
            val selection = drag.origin
            val tap = hypot(drag.x - drag.startX, drag.y - drag.startY) <= TEXT_TAP_PX
            if (!tap || selection == null) return copy(model = model.copy(drag = null))
            return openText(drag.startX, drag.startY, selection)
        }
        val selection = drag.origin
        val before = model.marks
        val added: RegionMark? = when (drag.tool) {
            RegionTool.Mosaic -> {
                val box = selection ?: return copy(model = model.copy(drag = null))
                if (pathLength(drag.points) < MIN_MARK) null
                else RegionMark.Mosaic(drag.points, brushRadius(brush, box))
            }
            RegionTool.Box -> markedOne(drag, selection)?.let { RegionMark.Box(it) }
            RegionTool.Oval -> markedOne(drag, selection)?.let { RegionMark.Oval(it) }
            RegionTool.Smear -> {
                val box = selection ?: return copy(model = model.copy(drag = null))
                if (pathLength(drag.points) < MIN_MARK) null
                else RegionMark.Smear(drag.points, smearRadius(box))
            }
            RegionTool.Arrow -> {
                val far = hypot(drag.x - drag.startX, drag.y - drag.startY) >= MIN_MARK
                if (far) RegionMark.Arrow(drag.startX, drag.startY, drag.x, drag.y) else null
            }
            RegionTool.Text, null -> null
        }
        if (added == null) return copy(model = model.copy(drag = null))
        val marks = before + added
        val keepSelected = added is RegionMark.Box || added is RegionMark.Oval || added is RegionMark.Arrow
        return copy(
            history = history + listOf(before),
            reshaping = false,
            model = model.copy(marks = marks, drag = null, editing = null, selected = if (keepSelected) marks.lastIndex else null),
        )
    }

    private fun openText(x: Float, y: Float, selection: PxRect): RegionFlow {
        val font = labelPx.toFloat().coerceAtLeast(8f)
        val bounds = newLabelBounds(x, y, font, selection) ?: return copy(model = model.copy(drag = null))
        val before = model.marks
        val marks = before + RegionMark.Label("", bounds, font)
        return copy(
            history = history + listOf(before),
            reshaping = false,
            markMenu = false,
            model = model.copy(
                marks = marks,
                drag = null,
                selected = marks.lastIndex,
                editing = marks.lastIndex,
            ),
        )
    }

    private fun markedOne(drag: RegionDrag, selection: PxRect?): PxRect? =
        rectInside(drag, selection)?.takeIf { it.width >= MIN_MARK && it.height >= MIN_MARK }

    private fun previewRect(tool: RegionTool): PxRect? {
        val drag = model.drag ?: return null
        if (drag.markIndex != null || drag.tool != tool) return null
        return rectInside(drag, drag.origin)
    }

    companion object {
        fun start(bitmapW: Int, bitmapH: Int) = RegionFlow(model = EditorModel(bitmapW, bitmapH))
    }
}

internal fun brushRadius(fraction: Float, crop: PxRect): Float {
    val side = min(crop.width, crop.height).toFloat()
    val minR = (side * 0.012f).coerceAtLeast(3f)
    val maxR = (side * 0.16f).coerceAtLeast(minR + 8f)
    return minR + (maxR - minR) * fraction.coerceIn(0f, 1f)
}

internal data class ArrowHead(val tipX: Float, val tipY: Float, val leftX: Float, val leftY: Float, val rightX: Float, val rightY: Float)

/** 箭头终点上的三角箭头。底边两点离开箭杆，避免画成一条直线。 */
internal fun arrowHead(x1: Float, y1: Float, x2: Float, y2: Float, length: Float = 28f): ArrowHead? {
    val dx = x2 - x1
    val dy = y2 - y1
    val len = hypot(dx, dy)
    if (len < 1f) return null
    val ux = dx / len
    val uy = dy / len
    val head = length.coerceAtMost(len * 0.45f).coerceAtLeast(8f)
    val spread = head * 0.55f
    return ArrowHead(
        tipX = x2,
        tipY = y2,
        leftX = x2 - ux * head - uy * spread,
        leftY = y2 - uy * head + ux * spread,
        rightX = x2 - ux * head + uy * spread,
        rightY = y2 - uy * head - ux * spread,
    )
}

private fun toolOf(mark: RegionMark): RegionTool? = when (mark) {
    is RegionMark.Mosaic -> RegionTool.Mosaic
    is RegionMark.Box -> RegionTool.Box
    is RegionMark.Oval -> RegionTool.Oval
    is RegionMark.Smear -> RegionTool.Smear
    is RegionMark.Arrow -> RegionTool.Arrow
    is RegionMark.Label -> RegionTool.Text
}

private fun transformMark(base: RegionMark, drag: RegionDrag, x: Float, y: Float, bounds: PxRect): RegionMark? {
    val dx = x - drag.startX
    val dy = y - drag.startY
    return when (base) {
        is RegionMark.Box -> RegionMark.Box(transformRect(base.rect, drag, x, y, bounds))
        is RegionMark.Oval -> RegionMark.Oval(transformRect(base.rect, drag, x, y, bounds))
        is RegionMark.Arrow -> when (drag.handle) {
            BoxHandle.Start -> RegionMark.Arrow(x, y, base.x2, base.y2)
            BoxHandle.End -> RegionMark.Arrow(base.x1, base.y1, x, y)
            else -> RegionMark.Arrow(base.x1 + dx, base.y1 + dy, base.x2 + dx, base.y2 + dy)
        }
        is RegionMark.Label -> transformLabel(base, drag, x, y, bounds)
        else -> null
    }
}

private fun transformRect(origin: PxRect, drag: RegionDrag, x: Float, y: Float, bounds: PxRect): PxRect = when (drag.handle) {
    BoxHandle.Move -> {
        val dx = (x - drag.startX).roundToInt().coerceIn(bounds.l - origin.l, bounds.r - origin.r)
        val dy = (y - drag.startY).roundToInt().coerceIn(bounds.t - origin.t, bounds.b - origin.b)
        PxRect(origin.l + dx, origin.t + dy, origin.r + dx, origin.b + dy)
    }
    else -> resize(origin, drag.handle, x, y, bounds)
}

internal fun hitMark(mark: RegionMark, map: FrameMap, vx: Float, vy: Float, handlePx: Float): BoxHandle? = when (mark) {
    is RegionMark.Box -> hitBox(mark.rect, map, vx, vy, handlePx).takeUnless { it == BoxHandle.Create }
    is RegionMark.Oval -> hitBox(mark.rect, map, vx, vy, handlePx).takeUnless { it == BoxHandle.Create }
    is RegionMark.Arrow -> hitArrow(mark, map, vx, vy, handlePx)
    is RegionMark.Label -> hitLabel(mark, map, vx, vy, handlePx)
    else -> null
}

private fun hitTopShape(marks: List<RegionMark>, map: FrameMap, vx: Float, vy: Float, handlePx: Float): Pair<Int, BoxHandle>? {
    for (index in marks.indices.reversed()) {
        val handle = hitMark(marks[index], map, vx, vy, handlePx) ?: continue
        if (handle == BoxHandle.Move || handle == BoxHandle.Start || handle == BoxHandle.End) return index to handle
        return index to handle
    }
    return null
}

private fun hitArrow(mark: RegionMark.Arrow, map: FrameMap, vx: Float, vy: Float, handlePx: Float): BoxHandle? {
    val (x1, y1) = map.bitmapToView(mark.x1, mark.y1)
    val (x2, y2) = map.bitmapToView(mark.x2, mark.y2)
    if (hypot(vx - x2, vy - y2) <= handlePx) return BoxHandle.End
    if (hypot(vx - x1, vy - y1) <= handlePx) return BoxHandle.Start
    if (segmentDistance(vx, vy, x1, y1, x2, y2) <= handlePx) return BoxHandle.Move
    return null
}

private fun segmentDistance(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val len2 = dx * dx + dy * dy
    if (len2 <= 1f) return hypot(px - x1, py - y1)
    val t = (((px - x1) * dx + (py - y1) * dy) / len2).coerceIn(0f, 1f)
    return hypot(px - (x1 + dx * t), py - (y1 + dy * t))
}

internal fun smearRadius(selection: PxRect): Float {
    val side = min(selection.width, selection.height).toFloat()
    return (side / 18f).coerceIn(10f, 36f)
}

internal fun hitBox(sel: PxRect, map: FrameMap, vx: Float, vy: Float, handlePx: Float): BoxHandle {
    val v = map.viewRectOf(sel)
    val corners = listOf(
        BoxHandle.NW to (v.l to v.t),
        BoxHandle.NE to (v.r to v.t),
        BoxHandle.SW to (v.l to v.b),
        BoxHandle.SE to (v.r to v.b),
    )
    corners.firstOrNull { (_, point) ->
        hypot(vx - point.first, vy - point.second) <= handlePx
    }?.let { return it.first }
    val withinY = vy in (v.t - handlePx)..(v.b + handlePx)
    val withinX = vx in (v.l - handlePx)..(v.r + handlePx)
    if (withinY && kotlin.math.abs(vx - v.l) <= handlePx) return BoxHandle.W
    if (withinY && kotlin.math.abs(vx - v.r) <= handlePx) return BoxHandle.E
    if (withinX && kotlin.math.abs(vy - v.t) <= handlePx) return BoxHandle.N
    if (withinX && kotlin.math.abs(vy - v.b) <= handlePx) return BoxHandle.S
    if (vx in v.l..v.r && vy in v.t..v.b) return BoxHandle.Move
    return BoxHandle.Create
}

/** 字号是文字自己的属性，不跟着框高变。预览和导出读同一个数。 */
internal fun labelFontPx(label: RegionMark.Label): Float = label.fontPx.coerceAtLeast(1f)

internal fun charWidth(ch: Char, font: Float): Float =
    if (ch == '\n') 0f else if (ch.code >= CJK_START) font else font * 0.55f

/** 按字宽折行。框和字号按同一比例放大时，折行位置不变。 */
internal fun wrapText(text: String, fontPx: Float, innerWidth: Float): List<String> {
    if (text.isEmpty()) return emptyList()
    val limit = innerWidth.coerceAtLeast(1f)
    val lines = mutableListOf<String>()
    var line = ""
    var width = 0f
    for (ch in text) {
        if (ch == '\n') {
            lines.add(line)
            line = ""
            width = 0f
            continue
        }
        val w = charWidth(ch, fontPx)
        if (line.isNotEmpty() && width + w > limit) {
            lines.add(line)
            line = ch.toString()
            width = w
        } else {
            line += ch
            width += w
        }
    }
    lines.add(line)
    return lines
}

internal data class LabelRun(val text: String, val x: Float, val baseline: Float)

/**
 * 文字在框里的排版。框外的行不返回；贴着下沿的一行仍返回，绘制时再按框裁切。
 * 编辑预览和完成导出都用这份结果。
 */
internal fun layoutLabel(text: String, fontPx: Float, bounds: PxRect): List<LabelRun> {
    val font = fontPx.coerceAtLeast(1f)
    val padX = font * 0.25f
    val inner = (bounds.width - padX * 2f).coerceAtLeast(1f)
    val lineH = font * LABEL_LINE
    val top = bounds.t + font * 0.2f
    return wrapText(text, font, inner).mapIndexedNotNull { index, line ->
        val baseline = top + font * 0.85f + index * lineH
        val lineTop = baseline - font * 0.85f
        if (lineTop >= bounds.b) null else LabelRun(line, bounds.l + padX, baseline)
    }
}

internal fun layoutLabel(label: RegionMark.Label): List<LabelRun> =
    layoutLabel(label.text, labelFontPx(label), label.bounds)

/** 移动把手在框顶上方，和上边中点的锚点分开。 */
internal fun labelGrip(view: ViewRect, handlePx: Float): Pair<Float, Float> {
    val cx = (view.l + view.r) / 2f
    return cx to (view.t - handlePx * 1.8f)
}

internal fun hitLabel(mark: RegionMark.Label, map: FrameMap, vx: Float, vy: Float, handlePx: Float): BoxHandle? {
    val v = map.viewRectOf(mark.bounds)
    val grip = labelGrip(v, handlePx)
    if (hypot(vx - grip.first, vy - grip.second) <= handlePx * 0.65f) return BoxHandle.Move
    val corners = listOf(
        BoxHandle.NW to (v.l to v.t),
        BoxHandle.NE to (v.r to v.t),
        BoxHandle.SW to (v.l to v.b),
        BoxHandle.SE to (v.r to v.b),
    )
    corners.firstOrNull { (_, point) -> hypot(vx - point.first, vy - point.second) <= handlePx }?.let { return it.first }
    val withinY = vy in (v.t - handlePx)..(v.b + handlePx)
    val withinX = vx in (v.l - handlePx)..(v.r + handlePx)
    if (withinY && kotlin.math.abs(vx - v.l) <= handlePx) return BoxHandle.W
    if (withinY && kotlin.math.abs(vx - v.r) <= handlePx) return BoxHandle.E
    if (withinX && kotlin.math.abs(vy - v.t) <= handlePx) return BoxHandle.N
    if (withinX && kotlin.math.abs(vy - v.b) <= handlePx) return BoxHandle.S
    if (vx in v.l..v.r && vy in v.t..v.b) return BoxHandle.Body
    return null
}

internal fun newLabelBounds(x: Float, y: Float, fontPx: Float, limit: PxRect): PxRect? {
    val font = fontPx.coerceAtLeast(8f)
    val height = (font * (0.35f + LABEL_LINE)).roundToInt().coerceAtLeast(8)
    val width = (font * 6f).roundToInt().coerceAtLeast(height)
    val left = x.roundToInt() - width / 2
    val top = y.roundToInt() - height / 2
    return shiftInside(PxRect(left, top, left + width, top + height), limit)
}

internal fun reflowLabel(label: RegionMark.Label, text: String, limit: PxRect): RegionMark.Label {
    val bounds = shiftInside(label.bounds, limit) ?: label.bounds
    return label.copy(text = text, bounds = bounds)
}

private fun transformLabel(base: RegionMark.Label, drag: RegionDrag, x: Float, y: Float, limit: PxRect): RegionMark.Label {
    val origin = base.bounds
    return when (drag.handle) {
        BoxHandle.Move -> {
            val dx = (x - drag.startX).roundToInt().coerceIn(limit.l - origin.l, limit.r - origin.r)
            val dy = (y - drag.startY).roundToInt().coerceIn(limit.t - origin.t, limit.b - origin.b)
            base.copy(bounds = PxRect(origin.l + dx, origin.t + dy, origin.r + dx, origin.b + dy))
        }
        BoxHandle.Body -> base
        BoxHandle.E, BoxHandle.W, BoxHandle.N, BoxHandle.S ->
            base.copy(bounds = resize(origin, drag.handle, x, y, limit))
        BoxHandle.NE, BoxHandle.NW, BoxHandle.SE, BoxHandle.SW -> scaleLabel(base, drag.handle, x, y, limit)
        else -> base
    }
}

/** 角点按同一比例缩放字号和框，已有的折行保持不变。 */
private fun scaleLabel(base: RegionMark.Label, handle: BoxHandle, x: Float, y: Float, limit: PxRect): RegionMark.Label {
    val origin = base.bounds
    val anchorLeft = handle == BoxHandle.NE || handle == BoxHandle.SE
    val anchorTop = handle == BoxHandle.SW || handle == BoxHandle.SE
    val ax = if (anchorLeft) origin.l.toFloat() else origin.r.toFloat()
    val ay = if (anchorTop) origin.t.toFloat() else origin.b.toFloat()
    val ox = if (anchorLeft) origin.r.toFloat() else origin.l.toFloat()
    val oy = if (anchorTop) origin.b.toFloat() else origin.t.toFloat()
    val orig = hypot(ox - ax, oy - ay).coerceAtLeast(1f)
    val now = hypot(x - ax, y - ay).coerceAtLeast(8f)
    val roomW = if (anchorLeft) (limit.r - origin.l).toFloat() else (origin.r - limit.l).toFloat()
    val roomH = if (anchorTop) (limit.b - origin.t).toFloat() else (origin.b - limit.t).toFloat()
    val fit = min(roomW / origin.width.coerceAtLeast(1), roomH / origin.height.coerceAtLeast(1))
    val scale = (now / orig).coerceIn(0.35f, fit.coerceAtLeast(0.35f))
    val width = (origin.width * scale).roundToInt().coerceAtLeast(8)
    val height = (origin.height * scale).roundToInt().coerceAtLeast(8)
    val left = if (anchorLeft) origin.l else origin.r - width
    val top = if (anchorTop) origin.t else origin.b - height
    val bounds = shiftInside(PxRect(left, top, left + width, top + height), limit) ?: origin
    return base.copy(bounds = bounds, fontPx = (base.fontPx * scale).coerceAtLeast(8f))
}

internal fun shiftInside(rect: PxRect, box: PxRect): PxRect? {
    if (box.width < 4 || box.height < 4) return null
    val w = minOf(rect.width, box.width)
    val h = minOf(rect.height, box.height)
    if (w < 4 || h < 4) return null
    var l = rect.l
    var t = rect.t
    if (l < box.l) l = box.l
    if (t < box.t) t = box.t
    if (l + w > box.r) l = box.r - w
    if (t + h > box.b) t = box.b - h
    return PxRect(l, t, l + w, t + h)
}

private fun boxFromDrag(drag: RegionDrag, bounds: PxRect): PxRect = when (drag.handle) {
    BoxHandle.Create -> boxInside(drag.startX.roundToInt(), drag.startY.roundToInt(), drag.x.roundToInt(), drag.y.roundToInt(), bounds)
    BoxHandle.Move -> {
        val origin = drag.origin ?: return boxInside(drag.x.roundToInt(), drag.y.roundToInt(), drag.x.roundToInt() + 1, drag.y.roundToInt() + 1, bounds)
        val dx = (drag.x - drag.startX).roundToInt().coerceIn(bounds.l - origin.l, bounds.r - origin.r)
        val dy = (drag.y - drag.startY).roundToInt().coerceIn(bounds.t - origin.t, bounds.b - origin.b)
        PxRect(origin.l + dx, origin.t + dy, origin.r + dx, origin.b + dy)
    }
    else -> resize(drag.origin ?: bounds, drag.handle, drag.x, drag.y, bounds)
}

private fun resize(origin: PxRect, handle: BoxHandle, x: Float, y: Float, bounds: PxRect): PxRect {
    val px = x.roundToInt()
    val py = y.roundToInt()
    var l = origin.l
    var t = origin.t
    var r = origin.r
    var b = origin.b
    when (handle) {
        BoxHandle.E, BoxHandle.NE, BoxHandle.SE -> r = px
        BoxHandle.W, BoxHandle.NW, BoxHandle.SW -> l = px
        else -> Unit
    }
    when (handle) {
        BoxHandle.S, BoxHandle.SE, BoxHandle.SW -> b = py
        BoxHandle.N, BoxHandle.NE, BoxHandle.NW -> t = py
        else -> Unit
    }
    return boxInside(l, t, r, b, bounds)
}

private fun rectInside(drag: RegionDrag, bounds: PxRect?): PxRect? {
    val box = bounds ?: return null
    return boxInside(drag.startX.roundToInt(), drag.startY.roundToInt(), drag.x.roundToInt(), drag.y.roundToInt(), box)
}

private fun viewLarge(map: FrameMap, rect: PxRect): Boolean {
    val view = map.viewRectOf(rect)
    return view.r - view.l >= MIN_SELECTION_VIEW && view.b - view.t >= MIN_SELECTION_VIEW
}

/** 整体移动不把手指限制在选区内，由 [transformRect] / [transformLabel] 把结果收在选区内。箭头整体移动没有这层收边，仍限制手指。 */
private fun freeMove(handle: BoxHandle, mark: RegionMark?): Boolean =
    handle == BoxHandle.Move && mark != null && mark !is RegionMark.Arrow

private fun clampPoint(x: Float, y: Float, box: PxRect): Pair<Float, Float> {
    val right = (box.r - 1).coerceAtLeast(box.l).toFloat()
    val bottom = (box.b - 1).coerceAtLeast(box.t).toFloat()
    return x.coerceIn(box.l.toFloat(), right) to y.coerceIn(box.t.toFloat(), bottom)
}

private fun pathLength(points: List<Pair<Float, Float>>): Float {
    var total = 0f
    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        total += hypot(b.first - a.first, b.second - a.second)
    }
    return total
}

/** 选区短边小于它就不能完成,避免裁出空图;不会为了达到它去多裁。 */
internal const val MIN_CONFIRM = 8

/** 新拉出来的选区,在屏幕上短边至少这么多才算框完。 */
internal const val MIN_SELECTION_VIEW = 36f

private const val MIN_MARK = 8
private const val TEXT_TAP_PX = 12f
private const val CJK_START = 0x2E80
private const val LABEL_LINE = 1.25f
