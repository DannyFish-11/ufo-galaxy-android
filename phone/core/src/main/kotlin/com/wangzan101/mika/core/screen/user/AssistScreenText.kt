package com.wangzan101.mika.core.screen.user

import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.normalize

/**
 * 默认数字助理拿到的界面里的一段字(安卓把前台 App 的界面结构交给助手,展平成一段段字):
 * [left]..[bottom] 是它在屏幕上的像素位置;[secret] 是密码框之类,不收。
 */
data class AssistText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val secret: Boolean = false)

/**
 * 助手拿到的界面结构换成屏上的字:和胶囊截屏同一套([UserScreenText.lines]),只是字的来源从无障碍树换成系统交给助手的界面结构。
 * 中心点落在屏外的(滚出去的列表项、别的页)不算;[ocr] 是结构里没字时认出来的字(0–999),和截屏时一样只补结构里没有的。
 */
object AssistScreenText {
    fun lines(texts: List<AssistText>, width: Int, height: Int, ocr: List<VisibleTextLine>? = null): Pair<List<ScreenLine>, Boolean> {
        val elements = texts.mapIndexedNotNull { i, t ->
            val name = t.text.trim()
            val cx = (t.left + t.right) / 2
            val cy = (t.top + t.bottom) / 2
            if (name.isEmpty() || cx !in 0 until width || cy !in 0 until height) return@mapIndexedNotNull null
            UiElement(
                ref = "@a$i", role = "text", name = name, centerX = cx, centerY = cy,
                bounds = listOf(normalize(t.left, width), normalize(t.top, height), normalize(t.right, width), normalize(t.bottom, height)),
                resourceId = null, clickable = false, editable = false, scrollable = false, secret = t.secret,
            )
        }
        return UserScreenText.lines(ScreenSnapshot("assist", null, elements, width, height), ocr)
    }
}
