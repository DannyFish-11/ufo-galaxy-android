package com.wangzan101.mika.core.model

import java.lang.Character.UnicodeScript

/**
 * 模型给的名字(对话标题、派出去的任务名、个人助手的任务名……)都过这一关:不像名字就不收,绝不截一段凑数。
 *
 * 模型偶尔不起名字,而是回答、解释或拒绝那句话(「抱歉，我无法直接打开您设备上的设置……」);把这种回复截到上限存下,
 * 名字就成了半句回答,还一直挂在列表、卡片上。所以:取第一行有字的,去掉两头的引号、「标题:」前缀和结尾标点,
 * 超过上限的不收(名字不会这么长,长成这样说明它没在起名字)。不收时由调用方退回:起标题换下一个模型、都不行就不记
 * (界面用第一句话);任务名退回用户的原话。
 */
object ModelName {
    /** 对话标题:中日韩文 16 字,其余 40 字符(含任何中日韩文字就按 16)。 */
    val Title = Limit(16, 40)

    /** 派出去的一件事的名字:卡片、汇报上一行放得下。 */
    val Task = Limit(24, 60)

    data class Limit(val cjk: Int, val alphabetic: Int) {
        fun of(name: String): Int = if (hasCjk(name)) cjk else alphabetic
    }

    private val PREFIX = Regex("^(标题|名称|任务名|title|name)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val WRAP = "\"'“”‘’「」『』《》`*#".toSet()
    private val TAIL = "。.!！?？,，;；:：、 ".toSet()

    /** 收下 [raw] 当名字;空的、超过 [limit] 的为 null。 */
    fun accept(raw: String?, limit: Limit): String? {
        var t = raw?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        t = t.replace(PREFIX, "")
        t = t.trim { it in WRAP || it.isWhitespace() }.trimEnd { it in TAIL }.trim { it in WRAP || it.isWhitespace() }
        if (t.isBlank() || t.length > limit.of(t)) return null
        return t
    }

    /** 按码点认文字体系,含兼容汉字和基本多文种平面以外的汉字。 */
    private fun hasCjk(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            when (UnicodeScript.of(codePoint)) {
                UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> return true
                else -> Unit
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}
