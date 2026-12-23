package com.wangzan101.mika.core.agent

/**
 * 随工具调用写的字界面上只当一步的进度说明显示,下一步就换掉。模型有时把整段回答(表格、清单)写在这里,
 * 收尾那句只说「上面表格里列出了…」:用户、回答核对和渠道里拿到的回答都缺了正文。
 * 一段随调用写的字是有结构的正文([isBody]:至少两行表格行或列表项),就先记下;
 * 交最终回答时它的内容回答里没有([merge]),接在回答前面一起交出。
 * 只认结构不认行数、长度:随调用写两三行进度说明(「已打开设置。现在核对结果。」)很常见,那不是回答的一部分。
 */
internal object AnswerCarry {
    /** 正文至少要有这么多行表格行或列表项。 */
    private const val MIN_ROWS = 2
    /** Markdown 表格行,或无序 / 有序列表项。 */
    private val ROW = Regex("^\\s*(\\|.*\\||[-*•]\\s+\\S|\\d+(\\.\\s+|[、)]\\s*)\\S)")
    /** 判断回答里有没有那段正文时,一行至少这么多个字才拿来比(太短的行处处都有)。 */
    private const val MIN_LINE = 6
    private val NON_TEXT = Regex("[^\\p{L}\\p{N}]+")

    fun isBody(text: String?): Boolean = text.orEmpty().lines().count { ROW.containsMatchIn(it) } >= MIN_ROWS

    /** [carried] 是最近一段随调用写的正文;回答里已有它一半以上的内容行时原样交出 [answer]。 */
    fun merge(carried: String?, answer: String): String {
        val body = carried?.trim()?.takeIf { isBody(it) } ?: return answer
        val lines = body.lines().map { it.replace(NON_TEXT, "") }.filter { it.length >= MIN_LINE }
        val plain = answer.replace(NON_TEXT, "")
        if (lines.isEmpty() || lines.count { it in plain } * 2 >= lines.size) return answer
        return body + "\n\n" + answer.trim()
    }
}
