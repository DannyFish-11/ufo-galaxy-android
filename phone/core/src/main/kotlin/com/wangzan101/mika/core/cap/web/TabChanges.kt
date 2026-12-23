package com.wangzan101.mika.core.cap.web

/**
 * 一次网页动作前后,本任务的标签有什么变化(页面开了新窗口、页面关掉了自己、为腾位置关掉了旧标签),写成给模型的一句提示。
 * 网页工具只作用于当前标签:当前标签换了而模型不知道,它会以为点了没反应,或在错的页面上接着做。
 */
object TabChanges {
    /** [actedOn] 是这次动作所在的标签;[reason] 给出被关标签的原因(见标签池)。没有变化为 null。 */
    fun describe(before: List<TabInfo>, after: List<TabInfo>, actedOn: String, reason: (String) -> String?): String? {
        val was = before.mapTo(HashSet()) { it.tabId }
        val now = after.associateBy { it.tabId }
        val opened = after.filter { it.tabId !in was }
        val closed = before.filter { it.tabId !in now }
        if (opened.isEmpty() && closed.isEmpty()) return null
        val current = after.firstOrNull { it.current }
        val parts = ArrayList<String>()
        for (t in opened) {
            val where = t.url.takeIf { it.isNotEmpty() && it != "about:blank" }?.let { " (${it.take(URL_CHARS)})" }.orEmpty()
            parts += "This opened a new tab ${t.tabId}$where" +
                if (t.current) " and it is now the current tab: the web_ tools act on it." else "."
        }
        for (t in closed) {
            val which = if (t.tabId == actedOn) " (the page you acted on)" else ""
            val why = when (reason(t.tabId)) {
                "limit" -> " to stay within the tab limit"
                "page_closed" -> " by the page itself"
                "crashed" -> " because it crashed"
                else -> ""
            }
            parts += "Tab ${t.tabId}$which was closed$why."
        }
        when {
            actedOn in now && current != null && current.tabId != actedOn ->
                parts += "The page you acted on stays open as tab $actedOn; switch back with web_tabs when you need it."
            actedOn !in now && current != null && opened.none { it.current } ->
                parts += "The current tab is now ${current.tabId}."
        }
        return parts.joinToString(" ")
    }

    private const val URL_CHARS = 120
}
