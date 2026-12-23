package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 「连接电脑」页「复制给电脑上的 AI」复制出去的整段说明(`mcp_cli_install_prompt` 安装引导)是给电脑上的 Agent 看的,按界面语言出;在每种非英语语言里都要有译文。条目数和占位符都对得上、
 * 内容却是英文原句的时候,[StringResourcesTest] 查不出来,4 个语言目录曾留着英文。
 */
class McpInstructionsTranslationTest {
    private val names = listOf("mcp_cli_install_prompt")

    private val others = listOf(
        "values-zh" to Locale.SIMPLIFIED_CHINESE,
        "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
        "values-ja" to Locale.JAPANESE,
        "values-ko" to Locale.KOREAN,
        "values-es" to Locale.forLanguageTag("es"),
        "values-pt" to Locale.forLanguageTag("pt"),
        "values-ru" to Locale.forLanguageTag("ru"),
        "values-tr" to Locale.forLanguageTag("tr"),
        "values-ar" to Locale.forLanguageTag("ar"),
        "values-fa" to Locale.forLanguageTag("fa"),
        // 印尼语的资源文件夹沿用安卓的旧语言代码 in
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    private val en = ResFileTexts.english

    @Test
    fun computerLinkInstructionsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> texts.strings[name] == en.strings[name] }.map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
