package com.wangzan101.mika.core.safety.gate

import com.wangzan101.mika.core.screen.uistate.Hant
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.screen.uistate.UiStates
import kotlin.math.abs

/**
 * 数字键盘上的「删除 / 确定」是在改输入框里的数,不是删东西、提交东西。只按结构认,不认某个 App 的字段名:
 * - 一副完整、排得整齐的十键盘(1–9 三行三列,下面一行小数点和 0,各只有一个),在屏幕下半部;
 * - 删除键在键盘右侧上两行,确定键在右侧下面,大小和数字键相当;
 * - 键盘上方有正在编辑的数(获得焦点或可编辑的输入框,或自己画的框里显示着数字);
 * - 不在付款页,屏上除了这把删除键也没有别的付款、下单、删除一类的控件。
 * 坐标都是读屏的归一化坐标(0–999)。
 */
internal object NumericKeypadEditing {
    private val keyNames = (0..9).map(Int::toString) + "."
    private val backspaceNames = setOf("删除", "退格", "backspace", "delete")
    private val confirmNames = setOf("确定", "完成", "ok", "confirm")
    private val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))

    /** 同一行、同一列的键中心最多差这么多。 */
    private const val ALIGN = 30
    /** 相邻两列的键中心至少隔这么远。 */
    private const val MIN_COLUMN_GAP = 60
    /** 相邻两行的键中心隔这么远。 */
    private val ROW_GAP = 30..200
    /** 键盘的顶不高于屏幕中线,整副键盘不高于半屏。 */
    private const val KEYPAD_MIN_TOP = 500
    private const val KEYPAD_MAX_HEIGHT = 500
    /** 删除、确定键最多比数字键宽两倍、高三倍(再大是一整块容器,不是一个键)。 */
    private const val MAX_KEY_WIDTH_RATIO = 2
    private const val MAX_KEY_HEIGHT_RATIO = 3

    fun edits(target: UiElement, screen: ScreenSnapshot): Boolean {
        if (screen.changedDuringRead || screen.protected || !screen.hasWindow) return false
        val targetName = name(target)
        if (targetName !in backspaceNames && targetName !in confirmNames) return false
        if (!validButton(target)) return false
        if (target.resourceId?.let(IrreversibleDetector::matchResource) != null) return false
        val keys = screen.elements.filter { validButton(it) && name(it) in keyNames }
            .groupBy(::name)
        if (keyNames.any { keys[it]?.size != 1 }) return false
        val digits = keyNames.associateWith { keys.getValue(it).single() }
        val columns = rows.first().map { x(digits.getValue(it)) }
        val rowY = rows.map { row -> row.map { y(digits.getValue(it)) }.average().toInt() }
        if (columns.zipWithNext().any { (left, right) -> right - left < MIN_COLUMN_GAP }) return false
        if (rowY.zipWithNext().any { (top, bottom) -> bottom - top !in ROW_GAP }) return false
        for ((rowIndex, row) in rows.withIndex()) {
            for ((column, key) in row.withIndex()) {
                val element = digits.getValue(key)
                if (abs(x(element) - columns[column]) > ALIGN || abs(y(element) - rowY[rowIndex]) > ALIGN) return false
            }
        }
        val zero = digits.getValue("0")
        val dot = digits.getValue(".")
        if (abs(x(zero) - columns[1]) > ALIGN || abs(x(dot) - columns[0]) > ALIGN) return false
        if (abs(y(zero) - y(dot)) > ALIGN || y(zero) - rowY.last() !in ROW_GAP) return false
        val keypadTop = digits.values.minOf { it.bounds[1] }
        if (keypadTop < KEYPAD_MIN_TOP || digits.values.maxOf { it.bounds[3] } - keypadTop > KEYPAD_MAX_HEIGHT) return false

        val rightEdge = digits.values.maxOf { it.bounds[2] }
        val maxWidth = digits.values.maxOf { it.bounds[2] - it.bounds[0] }
        val maxHeight = digits.values.maxOf { it.bounds[3] - it.bounds[1] }
        if (target.bounds[0] < rightEdge || target.bounds[2] - target.bounds[0] > maxWidth * MAX_KEY_WIDTH_RATIO) return false
        if (target.bounds[3] - target.bounds[1] > maxHeight * MAX_KEY_HEIGHT_RATIO) return false

        val upperRows = (rowY.first() - ALIGN)..(rowY[1] + ALIGN)
        if (targetName in backspaceNames) return y(target) in upperRows
        if (y(target) !in (rowY.last() - ALIGN)..(y(zero) + ALIGN)) return false
        if (screen.elements.none { editingNumber(it, keypadTop) }) return false
        if (IrreversibleDetector.paymentPage(screen) != null) return false
        // 屏上另有付款、下单、删除对象一类的控件时,确定键照常拦
        return screen.elements.none {
            it !== target && !(name(it) in backspaceNames && validButton(it) &&
                it.resourceId?.let(IrreversibleDetector::matchResource) == null &&
                it.bounds[0] >= rightEdge && y(it) in upperRows) &&
                (IrreversibleDetector.matchName(it.name) != null ||
                    it.resourceId?.let(IrreversibleDetector::matchResource) != null)
        }
    }

    /** 键盘上方正在编辑的数:获得焦点或可编辑的输入框,或自己画的框里显示着数字。 */
    private fun editingNumber(e: UiElement, keypadTop: Int): Boolean =
        e.bounds.size == 4 && e.bounds[3] < keypadTop && !e.secret &&
            (e.focused || e.editable || e.name.any(Char::isDigit))

    private fun validButton(element: UiElement): Boolean = element.clickable && !element.editable &&
        UiStates.DISABLED !in element.states &&
        element.bounds.size == 4 && element.bounds[0] in 0..998 && element.bounds[1] in 0..998 &&
        element.bounds[2] in (element.bounds[0] + 1)..999 &&
        element.bounds[3] in (element.bounds[1] + 1)..999

    private fun name(element: UiElement): String = Hant.fold(element.name).filterNot(Char::isWhitespace).lowercase()
    private fun x(element: UiElement): Int = (element.bounds[0] + element.bounds[2]) / 2
    private fun y(element: UiElement): Int = (element.bounds[1] + element.bounds[3]) / 2
}
