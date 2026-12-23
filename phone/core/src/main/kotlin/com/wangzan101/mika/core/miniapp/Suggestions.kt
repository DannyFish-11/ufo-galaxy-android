package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.observation.Untrusted
import kotlinx.serialization.json.JsonPrimitive

/**
 * Mika 主动提议改进（设计稿 §11.5）：用户在场的任务用到小应用、工具记下了信号（`rejected_params` 参数被拒、
 * `raw_sql` 用了只读 SQL）后，交出回答之后在后台用轻量模型起草一条建议。这里只管规则：
 * 哪些信号要起草、给模型的提示、回复怎么收、登记里留几条。
 */
object Suggestions {
    /** 每个小应用最多留几条未处理的建议。 */
    const val MAX = 3

    /** 同样的信号多久之内不重复起草。 */
    const val WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /** 给人看的那句话最多几个字。 */
    const val TEXT_MAX = 40

    /** 当迭代目标的那句话最多几个字。 */
    const val GOAL_MAX = 120

    /**
     * [signals] 里这次该起草的：未处理的已满 [MAX] 条时一个都不起草；
     * 7 天内起草过同一信号的去掉——看 [MiniAppEntry.drafted]（建议被「不用」删掉后还记着）和还在的建议。
     */
    fun shouldDraft(entry: MiniAppEntry, signals: Set<String>, nowMs: Long): Set<String> {
        if (entry.suggestions.size >= MAX) return emptySet()
        fun recent(atMs: Long) = nowMs - atMs < WINDOW_MS
        return signals.filterTo(linkedSetOf()) { signal ->
            entry.drafted[signal]?.let(::recent) != true && entry.suggestions.none { it.signal == signal && recent(it.atMs) }
        }
    }

    /**
     * 给轻量模型的提示（`roles/miniapp_suggest.md`）：信号、小应用的名片 [card]、用户这次的话 [userWords]。
     * 名片和用户的话都包在 untrusted 里；名片为空（端口没取到）时用清单 [m] 的名字和说明顶上。
     */
    fun prompt(m: MiniAppManifest, card: String, signals: Set<String>, userWords: String): String {
        val shown = card.trim().ifEmpty { listOf(m.name, m.description).filter { it.isNotBlank() }.joinToString("\n") }
        return Prompts.fill(
            Prompts.role("miniapp_suggest"),
            mapOf(
                "signals" to signals.sorted().joinToString(", "),
                "card" to Untrusted.wrap(shown, "miniapp"),
                "words" to Untrusted.wrap(userWords.trim(), "user"),
                "text_max" to TEXT_MAX,
                "goal_max" to GOAL_MAX,
            ),
        )
    }

    /**
     * 模型回复里的 `{"text":"…","goal":"…"}`（可能包在说明或代码块里）变成一条建议；
     * 去掉首尾空白后 text 为空或超过 [TEXT_MAX] 字、goal 为空或超过 [GOAL_MAX] 字、不是字符串，都为 null。
     */
    fun parse(reply: String, signal: String, nowMs: Long, id: String): Suggestion? {
        val obj = firstJsonObject(reply) ?: return null
        fun field(name: String, max: Int): String? =
            (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.length <= max }
        val text = field("text", TEXT_MAX) ?: return null
        val goal = field("goal", GOAL_MAX) ?: return null
        return Suggestion(id, text, goal, signal, nowMs)
    }

    /** 把 [s] 加进登记：只留按时间最新的 [MAX] 条、最新的在前（同 id 的替换）；[MiniAppEntry.drafted] 记下这种信号起草的时间（只往后挪）。 */
    fun add(entry: MiniAppEntry, s: Suggestion): MiniAppEntry {
        val kept = (entry.suggestions.filter { it.id != s.id } + s).sortedByDescending { it.atMs }.take(MAX)
        val at = maxOf(entry.drafted[s.signal] ?: s.atMs, s.atMs)
        return entry.copy(suggestions = kept, drafted = entry.drafted + (s.signal to at))
    }
}
