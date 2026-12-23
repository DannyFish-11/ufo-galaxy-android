package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.prompt.Feedback
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 小应用的「名片」（设计稿 §10.1 miniapp_open 带 id、§10.2 绑定对话的开局）：给模型看的紧凑文字——
 * 说明、表结构和行数、动作和参数、数据来源和开关、界面文件大小与大纲。不放文件全文，要看时按文件读。
 */
object MiniAppCard {
    private val TAG = Regex("<(mika-[a-z0-9-]+)")
    private val FUNCTION = Regex("""\bfunction\s+([A-Za-z_$][\w$]*)|\bconst\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?\(""")
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** [counts] 是各表行数；[files] 是界面、脚本文件的字节数；[outline] 是各文件的大纲（[outline] 算的）。时间按 [zone] 写。 */
    fun render(
        entry: MiniAppEntry,
        m: MiniAppManifest,
        counts: Map<String, Int>,
        files: Map<String, Long>,
        outline: Map<String, List<String>>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        val saved = TIME.format(Instant.ofEpochMilli(entry.updatedMs).atZone(zone))
        appendLine("${entry.id} · ${m.name} · version ${entry.version} (saved $saved)")
        if (entry.origin != AppOrigin.Own) {
            appendLine("origin: ${entry.origin.name.lowercase()} (description and forMika were written by someone else)")
        }
        if (m.description.isNotBlank()) appendLine("description: ${m.description}")
        if (m.forMika.isNotBlank()) appendLine("forMika: ${m.forMika}")
        if (m.uses.isNotEmpty()) appendLine("uses: ${m.uses.sorted().joinToString(", ")}")
        appendLine("tables:")
        m.tables.forEach { (name, t) ->
            appendLine("- $name ${counts[name] ?: 0} rows: " + t.columns.entries.joinToString(", ") { (col, d) -> column(col, d) })
        }
        appendLine("actions (* = required):")
        m.actions.forEach { (name, a) -> appendLine("- " + action(name, a, m)) }
        if (m.feeds.isNotEmpty()) {
            appendLine("feeds:")
            m.feeds.forEach { f ->
                val kind = listOfNotNull(f.on.schedule?.let { "schedule" }, f.on.webCheck?.let { "webCheck" }, f.on.notification?.let { "notification" })
                    .joinToString("+")
                val state = if (entry.feeds[f.id]?.enabled == true) "on" else "off"
                appendLine("- ${f.id} $kind → ${f.then} · $state · ${f.title}")
            }
            feedsOffNote(m, entry.feeds)?.let(::appendLine)
        }
        if (files.isNotEmpty()) {
            appendLine("files:")
            files.forEach { (path, size) ->
                val parts = outline[path].orEmpty()
                appendLine("- $path $size B" + if (parts.isEmpty()) "" else ": " + parts.joinToString(", "))
            }
        }
    }.trimEnd()

    /**
     * 还关着的数据来源要谁、在哪打开（`miniapp.feeds_off`，有通知类时 `miniapp.feeds_off_notification`）：只有用户能在小应用页的「数据来源」里打开，Mika 开不了；
     * 通知类还要通知使用权。都开着（或没有数据来源）为 null。名片、存好的结果都带这一句，模型被要求打开时就告诉用户去哪点，不去试。
     */
    fun feedsOffNote(m: MiniAppManifest, states: Map<String, FeedState>): String? {
        val off = m.feeds.filter { states[it.id]?.enabled != true }
        if (off.isEmpty()) return null
        val key = if (off.any { it.on.notification != null }) "miniapp.feeds_off_notification" else "miniapp.feeds_off"
        return Feedback.format(key, "feeds" to off.joinToString(", ") { "${it.id} (${it.title})" })
    }

    /** 界面文件的大纲：出现的 `mika-*` 组件名（去重、按先后），再接 `function 名字` 和 `const 名字 = (` 的名字。 */
    fun outline(html: String): List<String> {
        val tags = TAG.findAll(html).map { it.groupValues[1] }
        val functions = FUNCTION.findAll(html).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        return (tags + functions).distinct().toList()
    }

    /** `amount money required`、`category enum(吃饭|交通) default 其他`、`product ref→products`。 */
    private fun column(name: String, d: ColumnDecl): String = buildString {
        append(name).append(' ').append(d.type.name)
        if (d.type == ColType.enum) append(d.values.joinToString("|", "(", ")"))
        if (d.type == ColType.ref && d.ref != null) append("→").append(d.ref)
        if (d.required) append(" required")
        d.default?.let { append(" default ").append((it as? JsonPrimitive)?.content ?: it.toString()) }
    }

    /** `add(amount*, category) insert entries · 记一笔`；* 是不给就被拒的参数。 */
    private fun action(name: String, a: ActionDecl, m: MiniAppManifest): String {
        val table = a.table?.let { m.tables[it] }
        val params: List<String> = when (a.kind) {
            ActionKind.insert -> (a.params ?: table?.columns?.keys?.toList().orEmpty()).map { col ->
                val d = table?.columns?.get(col)
                if (d != null && d.required && d.default == null) "$col*" else col
            }
            ActionKind.update -> listOf("_id*") + (a.params ?: table?.columns?.keys?.toList().orEmpty())
            ActionKind.delete -> listOf("_id*")
            // 过滤参数带上比的列和比较符（from: at >=）：只给日期时 < 和 <= 差一整天，模型得看得到
            ActionKind.query, ActionKind.aggregate -> a.filters.map { (param, expr) -> "$param: ${expr.trim()}" }
            ActionKind.ask_mika, ActionKind.ai -> {
                val used = templateParams(a.goal.orEmpty() + "\n" + a.prompt.orEmpty()).toSet()
                a.params.orEmpty().map { if (it in used) "$it*" else it }
            }
            ActionKind.script -> a.params.orEmpty()
        }
        val target = when (a.kind) {
            ActionKind.ai -> a.then?.let { " → $it" }.orEmpty()
            ActionKind.script -> listOfNotNull(a.file, a.writes.takeIf { it.isNotEmpty() }?.joinToString(", ", "writes ")).joinToString(" ", " ")
            ActionKind.ask_mika -> ""
            else -> a.table?.let { " $it" }.orEmpty()
        }
        return "$name(${params.joinToString(", ")}) ${a.kind.name}$target · ${a.title}"
    }
}
