package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.screen.observation.Untrusted
import java.util.concurrent.ConcurrentHashMap

/**
 * 开局上下文里的小应用索引（设计稿 §10.2）：每个小应用一行 `id · 名字 · forMika（截 60 字）· 表 行数, 表 行数`，
 * 让模型不调工具就知道有哪些小应用；动作和参数不列，要用时 miniapp_open。
 *
 * 排序：这次的话里提到了名字的 → 最近 7 天用过的（用得越近越前）→ 其余（更新得越近越前），同一档里按 id。
 * 别人写的（导入的）另起一段，段首标明只当参考，整段套不可信标记。整份不超过 [BUDGET_TOKENS]：
 * 按上面的次序一行行放，放不下就停，末尾写还有几个没列。预算按发出去的样子算（套上调用方给的外壳），
 * 所以有了这段，请求最多多出预算这么多。
 */
object MiniAppIndex {
    const val BUDGET_TOKENS = 600

    /** 前台那一份的预算：它每句回复前都重画，只要认得出名字和用处。 */
    const val DESK_BUDGET_TOKENS = 300
    const val FOR_MIKA_CHARS = 60
    private const val RECENT_MS = 7L * 24 * 3600 * 1000
    private val SPACES = Regex("\\s+")

    /**
     * 没有小应用为 null。[bound] 是这次对话绑定的小应用：它的名片由 App 侧接在索引后面，这里不管
     * （参数留着，和设计稿 §10.2 的接口一致）。[wrap] 是这段发给模型时套的外壳（开局上下文的那层标签），
     * 预算连外壳一起算；开局用的是 `ContextBuilder.miniAppIndex`，已经套好。
     */
    fun render(
        apps: List<IndexApp>,
        task: String,
        nowMs: Long,
        budgetTokens: Int = BUDGET_TOKENS,
        @Suppress("UNUSED_PARAMETER") bound: String? = null,
        wrap: (String) -> String = { it },
    ): String? {
        return fit(apps, task, nowMs, budgetTokens, wrap) { kept, dropped -> text(kept, dropped, ::line, "miniapp.index_more") }
    }

    /**
     * 给前台的那一份（前台只说话、不调小应用工具）：每行 `名字 · forMika`，不给 id 和行数；排序、别人写的另起一段、
     * 放不下写还有几个，都和 [render] 一样，只是不提 miniapp_open。没有小应用为 null。
     */
    fun desk(apps: List<IndexApp>, said: String, nowMs: Long, budgetTokens: Int = DESK_BUDGET_TOKENS): String? =
        fit(apps, said, nowMs, budgetTokens, { it }) { kept, dropped -> text(kept, dropped, ::deskLine, "miniapp.desk_index_more") }

    private fun fit(apps: List<IndexApp>, task: String, nowMs: Long, budgetTokens: Int, wrap: (String) -> String,
        text: (List<IndexApp>, Int) -> String): String? {
        if (apps.isEmpty()) return null
        val ordered = apps.sortedWith(order(task, nowMs))
        val kept = mutableListOf<IndexApp>()
        // 超预算就不再加行（不跳过去找更短的）：放进去的始终是排在最前的那几个
        for (app in ordered) {
            val trial = kept + app
            if (TokenEstimate.of(wrap(text(trial, ordered.size - trial.size))) > budgetTokens) break
            kept += app
        }
        return text(kept, ordered.size - kept.size)
    }

    private fun order(said: String, nowMs: Long): Comparator<IndexApp> {
        val task = PageValues.plain(said)
        fun rank(a: IndexApp) = when {
            a.name.isNotBlank() && task.contains(a.name.trim(), ignoreCase = true) -> 0
            a.usedMs > 0 && nowMs - a.usedMs <= RECENT_MS -> 1
            else -> 2
        }
        // 同一档里的先后：用过的按用的时间、其余按更新时间，越新越前；话里提到的之间不比时间
        fun recency(a: IndexApp) = when (rank(a)) {
            1 -> -a.usedMs
            2 -> -a.updatedMs
            else -> 0L
        }
        return compareBy<IndexApp>({ rank(it) }, { recency(it) }, { it.id })
    }

    /** 自己的在前；别人写的另起一段；[dropped] 是两段里一共没放下的个数。 */
    private fun text(kept: List<IndexApp>, dropped: Int, line: (IndexApp) -> String, moreKey: String): String {
        val foreign = kept.filter { it.foreign }.map(line)
        return buildList {
            addAll(kept.filterNot { it.foreign }.map(line))
            if (foreign.isNotEmpty()) {
                add(Feedback["miniapp.index_foreign"])
                add(Untrusted.wrap(foreign.joinToString("\n")))
            }
            if (dropped > 0) add(Feedback.format(moreKey, "count" to dropped))
        }.joinToString("\n")
    }

    /** 一个小应用一行：名字和 forMika 里的换行并成空格；空的段不写。 */
    private fun line(app: IndexApp): String {
        val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }
        return listOf(app.id, flat(app.name), clip(flat(app.forMika)), tables).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** 前台那一份的一行：名字和截过的 forMika。 */
    private fun deskLine(app: IndexApp): String =
        listOf(flat(app.name), clip(flat(app.forMika))).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun flat(s: String) = s.replace(SPACES, " ").trim()

    /** 按字（码点）数截到 [FOR_MIKA_CHARS]，截了接省略号；不劈开代理对。 */
    private fun clip(s: String): String {
        if (s.codePointCount(0, s.length) <= FOR_MIKA_CHARS) return s
        return s.substring(0, s.offsetByCodePoints(0, FOR_MIKA_CHARS)) + "…"
    }
}

/**
 * 前台每次调模型前要的小应用清单（[MiniAppIndex.desk]）从这里取：登记每次都读，新建、改名、删掉、换版本下一次就看得到；
 * 每个小应用的 forMika 按「id + 当前版本」记住——存好的版本目录不再改，同一版不用每次重读清单。
 * 读不出的不记，下次再读；登记里没有了的一并忘掉。
 */
class DeskApps(private val store: MiniAppStore) {
    private val forMika = ConcurrentHashMap<Pair<String, Int>, String>()

    fun list(): List<IndexApp> {
        val entries = store.list()
        forMika.keys.retainAll(entries.mapTo(HashSet()) { it.id to it.version })
        return entries.map { e ->
            val key = e.id to e.version
            val note = forMika[key]
                ?: runCatching { store.manifest(e.id, e.version).forMika }.getOrNull()?.also { forMika[key] = it }
            IndexApp(e.id, e.name, note.orEmpty(), emptyMap(), e.usedMs, e.updatedMs, foreign = e.origin != AppOrigin.Own)
        }
    }
}
