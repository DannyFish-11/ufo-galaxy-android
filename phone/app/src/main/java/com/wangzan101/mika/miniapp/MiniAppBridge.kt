package com.wangzan101.mika.miniapp

import android.webkit.JavascriptInterface
import com.wangzan101.mika.core.miniapp.ActionKind
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.MiniAppJson
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.parseManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 小应用页面与原生之间的桥（设计稿 §8.3），页面里叫 `MikaBridge`。线上约定见组件库 `mika-ui.js` 顶上的注释：
 * 页面调 `MikaBridge.call(id, method, argsJson)`，这里在 [scope] 里办完后经 [post] 执行 `window.__mikaReply(id, json)`。
 *
 * - run：来源固定 `user`，ask_mika 允许（端口按清单的 uses 放行：没声明 task 回 not_declared）；
 *   调用算页面发起的（[page]）：ask_mika 要用户刚点过这个页面（不然 needs_gesture），ai 同一个小应用同时只跑一个（不然 busy）
 * - query：只读 SQL，最多 1,000 行（不是给模型的 50 行），值原样（money 是分）
 * - undo：按撤销编号，或按行（插入这一行的那一批）；来源 `user`
 * - schema：[scriptsAvailable] 为假（这台手机没有沙箱）时脚本动作带 `"unavailable": "no_sandbox"`，组件据此把按钮置灰（设计稿 §7.5）
 * - toast、share、openFile、pickFile：交给界面一侧 [ui]；没有（试跑、单测）时回 unsupported
 *
 * 只有注解来自 Android：在 JVM 单测里能直接跑。[scope] 决定在哪个线程办（界面给 IO 线程），[post] 自己回主线程。
 * [page] 是原生记下的「用户刚点过这个页面」（见 [PageTouch]）；不给就当从没点过。
 */
class MiniAppBridge(
    private val appId: String,
    private val port: MiniAppPort,
    private val scope: CoroutineScope,
    private val post: (String) -> Unit,
    private val ui: Ui? = null,
    private val scriptsAvailable: () -> Boolean = { true },
    private val page: PageCaller = PageCaller { false },
) {
    /** 要界面办的几件事。路径都是 data/files 下的相对路径，已检查过不出界。 */
    interface Ui {
        suspend fun toast(text: String)
        suspend fun shareText(text: String)
        suspend fun shareFile(path: String)
        /** 打开 data/files/ 下的文件；[asText] 为真时只当纯文字给人看（网页、SVG 这类会跑东西的内容）。 */
        suspend fun openFile(path: String, asText: Boolean)

        /** 文件开头最多 [ACTIVE_SNIFF] 个字节，用来认出没有扩展名的网页、SVG。 */
        suspend fun head(path: String): ByteArray

        /** 让用户选一个文件，存进 data/files/ 后返回相对路径；取消了为 null。 */
        suspend fun pickFile(accept: String?): String?
    }

    @JavascriptInterface
    fun call(id: String?, method: String?, argsJson: String?) {
        val callId = id ?: return
        scope.launch {
            val reply = try {
                ok(handle(method.orEmpty(), parseArgs(argsJson)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: BridgeError) {
                error(e.code, e.detail)
            } catch (e: Exception) {
                error("failed", e.message ?: e.toString())
            }
            post(replyScript(callId, reply))
        }
    }

    /**
     * 这个小应用的数据版本变了（不算开始时的那一次）就通知页面重查。
     * 冷启动后 changes 里还没有它的键（第一次 bump 才有），没有键当 0：第一次 bump 是 0→1 的变化，照样通知。
     */
    fun watch(changes: Flow<Map<String, Long>>): Job = scope.launch {
        changes.map { it[appId] ?: 0L }.distinctUntilChanged().drop(1).collect { post(CHANGED) }
    }

    private suspend fun handle(method: String, args: JsonObject): JsonElement = when (method) {
        "run" -> {
            val action = args.string("action") ?: bad("run needs {\"action\", \"params\"}")
            val params = when (val p = args["params"]) {
                null, is JsonNull -> JsonObject(emptyMap())
                is JsonObject -> p
                else -> bad("params must be an object")
            }
            when (val r = port.run(appId, action, params, SOURCE, allowAsk = true, page = page)) {
                is ActionResult.Rows -> buildJsonObject {
                    put("columns", JsonArray(r.columns.map(::JsonPrimitive)))
                    put("rows", objects(r))
                    put("total", r.total)
                }
                else -> value(r)
            }
        }
        "query" -> {
            val sql = args.string("sql") ?: bad("query needs {\"sql\", \"args\"}")
            val sqlArgs = when (val a = args["args"]) {
                null, is JsonNull -> JsonArray(emptyList())
                is JsonArray -> a
                else -> bad("args must be an array")
            }
            when (val r = port.query(appId, null, sql, JsonObject(mapOf("args" to sqlArgs)), forModel = false)) {
                is ActionResult.Rows -> objects(r)
                else -> value(r)
            }
        }
        "schema" -> {
            val text = port.file(appId, "app.json") ?: throw BridgeError("no_app", "no mini app \"$appId\"")
            schema(parseManifest(text).getOrElse { throw BridgeError("failed", it.message ?: "bad app.json") }, scriptsAvailable())
        }
        "undo" -> {
            val batch = (args["batch"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            val table = args.string("table")
            val row = (args["row"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            val b = when {
                batch != null -> batch
                table != null && row != null -> port.batchOf(appId, table, row) ?: run {
                    if (port.file(appId, "app.json") == null) throw BridgeError("no_app", "no mini app \"$appId\"")
                    throw BridgeError("no_batch", "no insert of $table #$row in the change log (it keeps 30 days)")
                }
                else -> bad("undo needs {\"batch\"} or {\"table\", \"row\"}")
            }
            value(port.undo(appId, b, SOURCE))
        }
        "toast" -> JsonNull.also { ui().toast(args.string("text") ?: bad("toast needs {\"text\"}")) }
        "share" -> JsonNull.also {
            val text = args.string("text")
            val path = args.string("path")
            when {
                text != null -> ui().shareText(text)
                path != null -> ui().shareFile(filePath(path))
                else -> bad("share needs {\"text\"} or {\"path\"}")
            }
        }
        "openFile" -> JsonNull.also {
            val p = filePath(args.string("path") ?: bad("openFile needs {\"path\"}"))
            ui().openFile(p, asText = activeContent(p, ui().head(p)))
        }
        "pickFile" -> ui().pickFile(args.string("accept"))?.let(::JsonPrimitive) ?: JsonNull
        else -> throw BridgeError("unknown_method", "no method \"$method\"")
    }

    private fun ui(): Ui = ui ?: throw BridgeError("unsupported", "not available here")

    private fun filePath(path: String): String {
        MiniAppStore.pathIssue(path)?.let { bad("path \"$path\": $it") }
        return path
    }

    private class BridgeError(val code: String, val detail: String) : Exception("$code: $detail")

    private fun bad(detail: String): Nothing = throw BridgeError("bad_args", detail)

    private fun parseArgs(json: String?): JsonObject {
        if (json.isNullOrBlank()) return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: bad("arguments must be a JSON object")
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** 写入、撤销的结果；拒绝变成错误。 */
    private fun value(r: ActionResult): JsonElement = when (r) {
        is ActionResult.Wrote -> buildJsonObject {
            put("batch", r.batch)
            put("op", r.op)
            put("rows", JsonArray(r.rows.map(::JsonPrimitive)))
            r.note?.let { put("note", it) }
        }
        is ActionResult.Rejected -> throw BridgeError(r.code, r.message)
        is ActionResult.Rows -> objects(r)
        is ActionResult.Deferred -> throw BridgeError("failed", "action \"${r.action}\" was not carried out")
    }

    private fun objects(r: ActionResult.Rows) = JsonArray(r.rows.map { row -> JsonObject(r.columns.zip(row).toMap()) })

    companion object {
        private const val SOURCE = "user"

        /** 认内容时看文件开头多少字节。 */
        const val ACTIVE_SNIFF = 512

        /** 浏览器、查看器会当网页或脚本跑的扩展名。 */
        private val ACTIVE_EXT = setOf("html", "htm", "xhtml", "xht", "shtml", "svg", "svgz", "xml", "xsl", "xslt", "mht", "mhtml", "hta")

        /**
         * data/files/ 里的文件是不是会跑东西的内容：按扩展名，或开头（去掉 BOM、空白、NUL）是 `<`。
         * 导入的数据能带进别人放的网页、SVG（设计稿 §12.2），交给别的 App 用网页方式打开就能跑脚本、联网，
         * 所以这类文件一律只当文字给人看。
         */
        internal fun activeContent(path: String, head: ByteArray): Boolean {
            val name = path.substringAfterLast('/')
            if (name.contains('.') && name.substringAfterLast('.').lowercase() in ACTIVE_EXT) return true
            val text = String(head.copyOf(minOf(head.size, ACTIVE_SNIFF)), Charsets.ISO_8859_1)
            val start = text.indexOfFirst { it != '\u0000' && !it.isWhitespace() && it !in "\u00EF\u00BB\u00BF\u00FE\u00FF" }
            return start >= 0 && text[start] == '<'
        }

        internal const val CHANGED = "window.__mikaChanged && window.__mikaChanged()"

        /**
         * `mika.schema()` 给的：app.json 里的 tables 与 actions，同一个样子（省掉默认值）。试跑的假桥也用它。
         * [scripts] 为假时每个脚本动作多一个 `"unavailable": "no_sandbox"`（和端口拒绝时的 code 一样）。
         */
        fun schema(manifest: MiniAppManifest, scripts: Boolean = true): JsonObject {
            val full = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), manifest).jsonObject
            val actions = full["actions"]?.jsonObject ?: JsonObject(emptyMap())
            return buildJsonObject {
                put("tables", full["tables"] ?: JsonObject(emptyMap()))
                put("actions", if (scripts) actions else JsonObject(actions.mapValues { (name, a) ->
                    if (manifest.actions[name]?.kind != ActionKind.script) a else JsonObject(a.jsonObject + ("unavailable" to JsonPrimitive(NO_SANDBOX)))
                }))
            }
        }

        /** 脚本动作在这台手机上跑不了的原因码，和 `LocalMiniAppPort` 拒绝时一样。 */
        internal const val NO_SANDBOX = "no_sandbox"

        private fun ok(value: JsonElement) = buildJsonObject {
            put("ok", true)
            put("value", value)
        }

        private fun error(code: String, detail: String) = buildJsonObject {
            put("ok", false)
            put("error", buildJsonObject {
                put("code", code)
                put("detail", detail)
            })
        }

        /** `window.__mikaReply(id, "json")`：两个参数都是 JS 字符串字面量，U+2028/2029 与 `</` 转义掉。 */
        internal fun replyScript(id: String, reply: JsonObject): String =
            "window.__mikaReply(${jsString(id)}, ${jsString(reply.toString())})"

        private fun jsString(s: String): String = JsonPrimitive(s).toString()
            .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029").replace("</", "<\\/")
    }
}
