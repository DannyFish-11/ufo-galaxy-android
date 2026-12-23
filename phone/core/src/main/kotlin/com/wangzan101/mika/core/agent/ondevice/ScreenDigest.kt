package com.wangzan101.mika.core.agent.ondevice

import com.wangzan101.mika.core.agent.ScreenElementTable
import com.wangzan101.mika.core.model.takeWhole
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 一次读屏里小模型用得上的部分:哪个 App、能指着说的元素(编号就是它在 [items] 里的位置加一)、树里读不到的字。 */
internal class ScreenDigest(val app: String?, val snapshotId: String, val items: List<Item>, val loose: List<String>) {
    class Item(val ref: String, val line: String)

    /** 元素清单,一行一个,最多 [maxTokens];放不下的从后面截。返回清单和真的列了出来的元素数。 */
    fun render(maxTokens: Int): Pair<String, Int> {
        var left = maxTokens
        val out = StringBuilder()
        var shown = 0
        for ((i, item) in items.withIndex()) {
            val line = "[${i + 1}] ${item.line}\n"
            left -= OnDeviceModel.tokens(line)
            if (left < 0) return out.toString() to shown
            out.append(line)
            shown++
        }
        for (text in loose) {
            val line = "text $text\n"
            left -= OnDeviceModel.tokens(line)
            if (left < 0) break
            out.append(line)
        }
        return out.toString() to shown
    }

    companion object {
        private const val NAME_CHARS = 60

        /** 工具结果里带着的整屏;没带、只带了差异、读不了的为 null。 */
        fun of(result: JsonObject): ScreenDigest? {
            val screen = result.obj("screen") ?: result
            val id = screen.text("snapshotId") ?: return null
            val rows = ScreenElementTable.rows(screen) ?: return null
            val states = HashMap<String, List<String>>()
            screen.items("tree").forEach { window -> window.items("nodes").forEach { collect(it, states) } }
            val items = rows.mapNotNull { e ->
                val ref = e.text("ref") ?: return@mapNotNull null
                val own = (e["states"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } +
                    FLAGS.filter { e[it] == JsonPrimitive(true) }
                val marks = (states[ref].orEmpty() + own).distinct()
                val name = e.text("name").orEmpty().replace('\n', ' ').trim().takeWhole(NAME_CHARS)
                if (name.isEmpty() && marks.none { it == "editable" || it == "scrollable" } && e.text("role") !in TAPPABLE) return@mapNotNull null
                val state = if (marks.isEmpty()) "" else marks.joinToString(", ", " (", ")")
                ScreenDigest.Item(ref, "${e.text("role").orEmpty()} \"$name\"$state")
            }
            val loose = screen.items("visibleText").mapNotNull { line ->
                val at = (line["center"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.size == 2 }
                line.text("text")?.replace('\n', ' ')?.takeWhole(NAME_CHARS)?.let { t -> "\"$t\"" + at?.let { " at x=${it[0]}, y=${it[1]}" }.orEmpty() }
            }
            return ScreenDigest(screen.text("currentApp"), id, items, loose)
        }

        private val FLAGS = listOf("editable", "scrollable", "focused", "secret")
        private val TAPPABLE = setOf("button", "checkbox", "switch", "radio", "tab", "edit", "image")

        private fun collect(node: JsonObject, into: MutableMap<String, List<String>>) {
            node.text("ref")?.let { ref ->
                val marks = buildList {
                    when (node.text("checked")) { "true" -> add("on"); "false" -> add("off"); null -> Unit; else -> add("partly on") }
                    if (node.text("selected") == "true") add("selected")
                    if (node.text("enabled") == "false") add("disabled")
                    FLAGS.filter { node.text(it) == "true" }.forEach(::add)
                }
                if (marks.isNotEmpty()) into[ref] = marks
            }
            node.items("children").forEach { collect(it, into) }
        }
    }
}
