package com.wangzan101.mika.chat.ui

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * 空对话的案例库(`assets/chat/empty_ideas.json`):挑过的一份门面名单,不是越多越好。按界面语言各一套:
 * 中文界面用国内 App 的那套(简体、繁体两种写法),维吾尔语也用国内 App 的那套，其他语言用海外 App 的那套,文字是该语言的。
 * 每条绑定具体 App 的包名,手机上装了才显示。挑的规矩:一句话就看得出是替你进 App 办事、一行放得下、
 * 不放领金币签到这类;场景(吃喝、购物、出行……)分开,空对话每次凑三条不同场景的。
 */
internal object IdeaLibrary {
    private const val ASSET_PATH = "chat/empty_ideas.json"

    /** 一条案例:场景(吃喝、购物……,用来把同类错开、挑图标)、能接它的包名(按先后取第一个装了的)、这条话。 */
    data class Entry(val scene: String, val packages: List<String>, val text: String)

    @Volatile private var cached: JSONObject? = null

    private fun root(context: Context): JSONObject =
        cached ?: JSONObject(context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) }).also { cached = it }

    fun load(context: Context, locale: Locale): List<Entry> = runCatching {
        val root = root(context)
        val (set, key) = setFor(locale)
        val list = root.getJSONArray(set)
        (0 until list.length()).mapNotNull { i ->
            val e = list.getJSONObject(i)
            val texts = e.getJSONObject("text")
            val text = texts.optString(key).ifEmpty { texts.optString(if (set == "zh") "zh-Hans" else "en") }
            val pkgs = e.getJSONArray("packages").let { a -> (0 until a.length()).map(a::getString) }
            text.takeIf { it.isNotEmpty() }?.let { Entry(e.getString("scene"), pkgs, it) }
        }
    }.getOrDefault(emptyList())

    /** 界面语言 → (用哪套, 取哪种文字)。中文看文字体系或地区分简繁;印尼语老写法 in 当 id。 */
    internal fun setFor(locale: Locale): Pair<String, String> {
        val lang = locale.language.let { if (it == "in") "id" else it }
        if (lang == "zh") {
            val hant = locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
            return "zh" to (if (hant) "zh-Hant" else "zh-Hans")
        }
        if (lang == "ug") return "zh" to (if (locale.script == "Latn") "ug-Latn" else "ug")
        return "intl" to lang
    }
}
