package com.wangzan101.mika.core.frontdesk

/** 坐标形态:界面树/点击位置常见的 [x,y]、(x,y) 及其全角变体;bounds 是相邻两对,逐对剥。 */
private val COORDINATE_PATTERN = Regex("""[\[\(（【]\s*\d+\s*[,，、]\s*\d+\s*[\]\)）】]""")

private val WHITESPACE_RUN = Regex("""\s+""")

/**
 * 剥掉坐标(给机器看的,对人没有意思),并把空白收拢成一行。引号里的 App 名、联系人、标题这些正是要紧的内容,原样留着。
 */
fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(text, ""), " ").trim()

/** 一句进度说明变成前台的一行:任务写的原话,只去掉坐标、收成一行,不截字数;没字时为 null。 */
fun deskLine(narration: String?): String? =
    narration?.let(::stripDetails)?.ifBlank { null }
