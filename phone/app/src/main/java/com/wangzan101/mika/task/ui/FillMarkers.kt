package com.wangzan101.mika.task.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle

/**
 * 常用任务里「每次要填的空」存成 `{{名字}}`。给人看时不露花括号:
 * 列表里写成 `[名字]`,编辑框里只显示名字并标上强调色(存的文字不变)。
 */
internal object FillMarkers {
    private val marker = Regex("\\{\\{([^{}\\r\\n]{1,40})\\}\\}")

    fun plain(prompt: String): String = marker.replace(prompt) { "[${it.groupValues[1]}]" }

    fun transformation(color: Color): VisualTransformation = VisualTransformation { text -> transform(text, color) }

    internal fun transform(text: AnnotatedString, color: Color): TransformedText {
        val raw = text.text
        val matches = marker.findAll(raw).toList()
        if (matches.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        // 原文每个位置对应显示里的位置;花括号本身映到名字的开头或结尾
        val toShown = IntArray(raw.length + 1)
        val toRaw = ArrayList<Int>(raw.length + 1)
        val shown = buildAnnotatedString {
            var i = 0
            for (m in matches) {
                while (i < m.range.first) { toShown[i] = length; toRaw.add(i); append(raw[i]); i++ }
                val name = m.groupValues[1]
                toShown[i] = length; toShown[i + 1] = length
                withStyle(SpanStyle(color = color, background = color.copy(alpha = 0.12f))) {
                    name.forEachIndexed { k, ch -> toShown[i + 2 + k] = length; toRaw.add(i + 2 + k); append(ch) }
                }
                val end = m.range.last
                toShown[end - 1] = length; toShown[end] = length
                i = end + 1
            }
            while (i < raw.length) { toShown[i] = length; toRaw.add(i); append(raw[i]); i++ }
            toShown[raw.length] = length
            toRaw.add(raw.length)
        }
        return TransformedText(shown, object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = toShown[offset.coerceIn(0, raw.length)]
            override fun transformedToOriginal(offset: Int) = toRaw[offset.coerceIn(0, toRaw.lastIndex)]
        })
    }
}
