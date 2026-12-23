package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer

/** 对一个文件的一处查找替换：[find] 在当前文字里须恰好出现 [expect] 次（互不重叠），全部换成 [replace]。 */
@Serializable
data class FileEdit(val find: String, val replace: String, val expect: Int = 1)

/** 对一个文件的改动，三选一：[content] 整个换掉（没有就新建）、[edits] 按顺序查找替换、[delete] 删掉。 */
@Serializable
data class FileChange(val path: String, val content: String? = null, val edits: List<FileEdit> = emptyList(), val delete: Boolean = false)

/**
 * Mika 迭代小应用时的增量补丁：清单用 JSON Patch（RFC 6902）的 add / replace / remove / move 子集，
 * 文件用查找替换。都按顺序作用在逐步改过的内容上，任何一处失败整次失败、不给半截结果；
 * 失败消息是英文，指明第几个 op 或哪个文件的第几处 edit。路径是否安全不在这里查，交给 [MiniAppStore.commit]。
 */
object PackagePatch {
    private val INDEX = Regex("0|[1-9][0-9]*")

    /**
     * 把 [ops] 依次作用到 [base] 上。同一张表里 `/tables/<t>/columns/<c>` 之间的 move 记成 [Rename]，
     * 迁移靠它改列名而不是删了再加；同一列连着改几次名合成一个，改回原名等于没改。
     */
    fun manifest(base: JsonObject, ops: JsonArray): Result<Pair<JsonObject, List<Rename>>> {
        var doc: JsonElement = base
        val renames = mutableListOf<Rename>()
        ops.forEachIndexed { i, op ->
            try {
                doc = apply(doc, op, renames)
            } catch (e: Failure) {
                return Result.failure(IllegalArgumentException("ops[$i]: ${e.message}"))
            }
        }
        // 路径不许是根，所以结果一定还是对象
        val out = doc as JsonObject
        // 只留旧清单里有、新清单里还在的列：本次新加的列改名不算改名
        val kept = renames.filter { it.from in columnsOf(base, it.table) && it.to in columnsOf(out, it.table) }
        return Result.success(out to kept)
    }

    /** 把 [changes] 依次作用到 [base]（路径 → 文件内容）上，返回改完的整套文件。 */
    fun files(base: Map<String, ByteArray>, changes: List<FileChange>): Result<Map<String, ByteArray>> {
        val out = LinkedHashMap(base)
        for (c in changes) {
            val modes = listOf(c.content != null, c.edits.isNotEmpty(), c.delete).count { it }
            if (modes != 1) return failure("${c.path}: give exactly one of content, edits, delete")
            when {
                c.content != null -> out[c.path] = c.content.toByteArray()
                c.delete -> out.remove(c.path) ?: return failure("${c.path}: not found")
                else -> {
                    val bytes = out[c.path] ?: return failure("${c.path}: not found")
                    var text = utf8(bytes) ?: return failure("${c.path}: not UTF-8 text")
                    c.edits.forEachIndexed { i, e ->
                        if (e.find.isEmpty()) return failure("${c.path} edits[$i]: find is empty")
                        val found = occurrences(text, e.find)
                        if (found != e.expect) return failure("${c.path} edits[$i]: found $found, expected ${e.expect}")
                        text = text.replace(e.find, e.replace)
                    }
                    out[c.path] = text.toByteArray()
                }
            }
        }
        return Result.success(out)
    }

    private fun apply(doc: JsonElement, raw: JsonElement, renames: MutableList<Rename>): JsonElement {
        val op = raw as? JsonObject ?: fail("not an object")
        val name = op.string("op") ?: fail("missing op")
        val pathText = op.string("path") ?: fail("missing path")
        val path = pointer(pathText)
        return when (name) {
            "add" -> {
                val value = op["value"] ?: fail("missing value")
                at("path") { edit(doc, path, 0) { node, key -> put(node, key, value, append = true) } }
            }
            "replace" -> {
                val value = op["value"] ?: fail("missing value")
                at("path") { edit(doc, path, 0) { node, key -> put(node, key, value, append = false) } }
            }
            "remove" -> {
                // 删掉的列（或它所在的表）不再算改名的去处
                renames.removeAll { under(columnPath(it.table, it.to), path) }
                at("path") { edit(doc, path, 0, ::drop) }
            }
            "move" -> {
                val fromText = op.string("from") ?: fail("missing from")
                val from = pointer(fromText)
                if (from == path) return doc
                if (path.size > from.size && under(path, from)) fail("cannot move $fromText into itself")
                val fromCol = columnOf(from)
                val toCol = columnOf(path)
                if (fromCol != null && toCol != null && fromCol.first != toCol.first) fail("cannot move a column between tables")
                val value = at("from") { lookup(doc, from) }
                val moved = at("path") { edit(edit(doc, from, 0, ::drop), path, 0) { node, key -> put(node, key, value, append = true) } }
                if (fromCol != null && toCol != null) rename(renames, fromCol.first, fromCol.second, toCol.second)
                moved
            }
            else -> fail("unknown op ${JsonPrimitive(name)}")
        }
    }

    /** 记一次改名；[from] 若是本次已改过名的列，接到原来那条上。 */
    private fun rename(renames: MutableList<Rename>, table: String, from: String, to: String) {
        val prior = renames.indexOfFirst { it.table == table && it.to == from }
        if (prior < 0) {
            renames += Rename(table, from, to)
            return
        }
        val origin = renames.removeAt(prior).from
        if (origin != to) renames.add(prior, Rename(table, origin, to))
    }

    /** 沿 [tokens] 走到第 [depth] 层，把最后一级交给 [leaf] 改；哪一级不存在就抛出到那一级为止的路径。 */
    private fun edit(node: JsonElement, tokens: List<String>, depth: Int, leaf: (JsonElement, String) -> JsonElement?): JsonElement {
        val key = tokens[depth]
        if (depth == tokens.lastIndex) return leaf(node, key) ?: throw Missing(tokens)
        val next = child(node, key) ?: throw Missing(tokens.take(depth + 1))
        return when (node) {
            is JsonObject -> JsonObject(node + (key to edit(next, tokens, depth + 1, leaf)))
            is JsonArray -> JsonArray(node.toMutableList().also { it[key.toInt()] = edit(next, tokens, depth + 1, leaf) })
            else -> throw Missing(tokens.take(depth + 1))
        }
    }

    private fun lookup(doc: JsonElement, tokens: List<String>): JsonElement =
        tokens.indices.fold(doc) { node, i -> child(node, tokens[i]) ?: throw Missing(tokens.take(i + 1)) }

    private fun child(node: JsonElement, key: String): JsonElement? = when (node) {
        is JsonObject -> node[key]
        is JsonArray -> index(key, node.size - 1)?.let { node[it] }
        else -> null
    }

    /** add（[append]）在对象上已有的键直接覆盖，数组里插在该位置、`-` 接在末尾；replace 要求那一项已存在。 */
    private fun put(node: JsonElement, key: String, value: JsonElement, append: Boolean): JsonElement? = when (node) {
        is JsonObject -> if (append || key in node) JsonObject(node + (key to value)) else null
        is JsonArray -> {
            val i = if (append && key == "-") node.size else index(key, if (append) node.size else node.size - 1)
            i?.let { node.toMutableList().apply { if (append) add(it, value) else set(it, value) }.let(::JsonArray) }
        }
        else -> null
    }

    private fun drop(node: JsonElement, key: String): JsonElement? = when (node) {
        is JsonObject -> if (key in node) JsonObject(node - key) else null
        is JsonArray -> index(key, node.size - 1)?.let { i -> JsonArray(node.toMutableList().apply { removeAt(i) }) }
        else -> null
    }

    /** 数组下标：不带前导零的十进制，且不超过 [max]。 */
    private fun index(token: String, max: Int): Int? = token.takeIf { INDEX.matches(it) }?.toIntOrNull()?.takeIf { it <= max }

    /** JSON Pointer（RFC 6901）：必须以 / 开头（不许改整个文档），`~1` → `/`、`~0` → `~`。 */
    private fun pointer(text: String): List<String> {
        if (!text.startsWith("/")) fail("bad path ${JsonPrimitive(text)}")
        return text.substring(1).split("/").map { it.replace("~1", "/").replace("~0", "~") }
    }

    private fun encode(tokens: List<String>) = tokens.joinToString("") { "/" + it.replace("~", "~0").replace("/", "~1") }

    /** `/tables/<t>/columns/<c>` → (t, c)；别的路径为 null。 */
    private fun columnOf(tokens: List<String>): Pair<String, String>? =
        if (tokens.size == 4 && tokens[0] == "tables" && tokens[2] == "columns") tokens[1] to tokens[3] else null

    private fun columnPath(table: String, column: String) = listOf("tables", table, "columns", column)

    /** [tokens] 是 [prefix] 本身或在它下面。 */
    private fun under(tokens: List<String>, prefix: List<String>) = tokens.size >= prefix.size && tokens.subList(0, prefix.size) == prefix

    private fun columnsOf(doc: JsonObject, table: String): Set<String> =
        (((doc["tables"] as? JsonObject)?.get(table) as? JsonObject)?.get("columns") as? JsonObject)?.keys.orEmpty()

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private inline fun <T> at(label: String, block: () -> T): T =
        try { block() } catch (e: Missing) { fail("$label ${encode(e.at)} not found") }

    /** 严格按 UTF-8 解码，坏字节返回 null（不拿二进制文件做查找替换）。 */
    private fun utf8(bytes: ByteArray): String? = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()

    private fun occurrences(text: String, find: String): Int {
        var n = 0
        var from = text.indexOf(find)
        while (from >= 0) {
            n++
            from = text.indexOf(find, from + find.length)
        }
        return n
    }

    private fun <T> failure(message: String): Result<T> = Result.failure(IllegalArgumentException(message))

    private fun fail(message: String): Nothing = throw Failure(message)

    private class Failure(message: String) : Exception(message, null, false, false)

    /** 路径 [at] 这一级不存在。 */
    private class Missing(val at: List<String>) : Exception(null, null, false, false)
}
