package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.ResFileTexts
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 界面文字里写的「设置 › … › …」要是设置里真实的一条路:每一段都是该语言里的页面名,
 * 顺序和 [SettingsSearchIndex] 登记的位置一致(首页上的分组名不算一层,不写)。
 * 设置改了分组、改了名字而提示文字没跟上,这里会失败。15 种语言都查。
 */
class SettingsPathTextsTest {
    @Test
    fun settingsPathsInUiTextsLeadToRealPages() {
        val problems = mutableListOf<String>()
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val label = { id: Int -> texts.string(id, emptyArray()) }
            val pageTitles = SettingsSearchIndex.entries.map { it.title }.toSet()
            // 每个条目从设置首页点进去经过的页面名(分组名不是页面,跳过)
            val routes = SettingsSearchIndex.entries.map { e -> (e.path.filter { it in pageTitles } + e.title).map(label) }.toSet()
            val known = routes.flatten().toSet().sortedByDescending { it.length }
            val root = label(R.string.settings_title) + SEP
            val spaced = folder !in GLUED_LANGUAGES
            for ((name, text) in texts.strings) {
                if (name in SYSTEM_SETTINGS_PATHS) continue
                var start = text.indexOf(root)
                while (start >= 0) {
                    var pos = start + root.length
                    val segments = mutableListOf<String>()
                    var problem: String? = null
                    while (true) {
                        if (text.startsWith("%", pos)) { segments.clear(); break } // 由代码填进去的名字,不在这里查
                        val hit = known.firstOrNull { text.startsWith(it, pos) }
                        if (hit == null) { problem = "「${text.substring(pos).take(20)}」不是设置里的页面名"; break }
                        segments += hit
                        pos += hit.length
                        if (text.startsWith(SEP, pos)) pos += SEP.length else break
                    }
                    if (problem == null && spaced && pos < text.length && text[pos].isLetterOrDigit()) {
                        problem = "「${segments.last()}${text.substring(pos).takeWhile { it.isLetterOrDigit() }}」不是设置里的页面名"
                    }
                    if (problem == null && segments.isNotEmpty() && segments !in routes) {
                        problem = "${segments.joinToString(SEP)} 不是设置里的路径"
                    }
                    if (problem != null) problems += "$folder/$name: $problem"
                    start = text.indexOf(root, pos)
                }
            }
        }
        assertTrue("提示文字里的设置路径和设置不一致:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private companion object {
        const val SEP = " › "

        /** 这些写的是安卓系统「设置」里的路径,不是 Mika 的设置。 */
        val SYSTEM_SETTINGS_PATHS = setOf("notif_footer", "heads_up_path", "phone_step_dev_body", "phone_trouble_dev")

        /** 页面名后面可以紧跟着字的语言:中日文词间不空格,韩文、土耳其文把助词/词尾直接接在名字后面。 */
        val GLUED_LANGUAGES = setOf("values-zh", "values-b+zh+Hant", "values-ja", "values-ko", "values-tr")

        val LANGUAGES = listOf(
            "values" to Locale.ENGLISH,
            "values-zh" to Locale.SIMPLIFIED_CHINESE,
            "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
            "values-ja" to Locale.JAPANESE,
            "values-ko" to Locale.KOREAN,
            "values-es" to Locale("es"),
            "values-pt" to Locale("pt"),
            "values-ru" to Locale("ru"),
            "values-tr" to Locale("tr"),
            "values-vi" to Locale("vi"),
            "values-in" to Locale("in"),
            "values-ar" to Locale("ar"),
            "values-fa" to Locale("fa"),
            "values-ug" to Locale("ug"),
            "values-b+ug+Latn" to Locale.forLanguageTag("ug-Latn"),
        )
    }
}
