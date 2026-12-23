package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionDecl
import com.wangzan101.mika.core.miniapp.ActionKind
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppSamples
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.parseManifest
import com.wangzan101.mika.core.miniapp.PageValues
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** 页面的桥：真的端口和库（JDBC），收集发回页面的脚本，按 mika-ui.js 顶上的线上约定解析。 */
class MiniAppBridgeTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }) }
    private val host = FakeHost()
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), host, ZoneOffset.UTC) }
    private val posted = mutableListOf<String>()

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private class FakeHost : MiniAppHost {
        val asked = mutableListOf<String>()
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = "started".also { asked += goal }
        override suspend fun ai(appId: String, prompt: String) = error("no model")
        override suspend fun script(appId: String, file: File, input: String) = error("no sandbox")
    }

    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()
    private val files = mapOf("ui/index.html" to MiniAppSamples.LEDGER_HTML.toByteArray())

    private fun create(m: MiniAppManifest = ledger) = store.create(m, files, AppOrigin.Own, null).id

    private fun TestScope.bridge(id: String, ui: MiniAppBridge.Ui? = null, page: PageCaller = PageCaller { false }) =
        MiniAppBridge(id, port, this, { posted += it }, ui, page = page)

    /** 发一次调用，跑完协程，取这次的回复（`{"ok":…}`）。 */
    private fun TestScope.call(b: MiniAppBridge, method: String, args: String, id: String = "m${posted.size + 1}"): JsonObject {
        val before = posted.size
        b.call(id, method, args)
        advanceUntilIdle()
        val script = posted.drop(before).single()
        val (callId, json) = parseReply(script)
        assertEquals(id, callId)
        return Json.parseToJsonElement(json).jsonObject
    }

    private fun JsonObject.value(): JsonElement {
        assertEquals(this.toString(), JsonPrimitive(true), this["ok"])
        return getValue("value")
    }

    private fun JsonObject.errorCode(): String {
        assertEquals(this.toString(), JsonPrimitive(false), this["ok"])
        return getValue("error").jsonObject.getValue("code").jsonPrimitive.content
    }

    @Test fun runRepliesWithBatch() = runTest {
        val id = create()
        val b = bridge(id)
        val v = call(b, "run", """{"action":"add","params":{"amount":12.5,"note":"午饭"}}""").value().jsonObject
        assertEquals("insert", v.getValue("op").jsonPrimitive.content)
        assertEquals(listOf(1L), v.getValue("rows").jsonArray.map { it.jsonPrimitive.long })
        val batch = v.getValue("batch").jsonPrimitive.long
        assertTrue(batch > 0)
        // 来源固定 user；金额按元收、库里是分
        assertEquals(listOf<Any?>(1250L, "user"), store.db(id).query("SELECT amount, _source FROM entries").rows.single())
        // 查询、汇总动作：行是对象，money 是元
        val sum = call(b, "run", """{"action":"summary"}""").value().jsonObject
        assertEquals(listOf("category", "sum_amount"), sum.getValue("columns").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(Json.parseToJsonElement("""[{"category":"其他","sum_amount":12.5}]"""), sum.getValue("rows"))
        assertEquals(1L, sum.getValue("total").jsonPrimitive.long)
        // 参数不对：原样的拒绝码
        assertEquals("bad_params", call(b, "run", """{"action":"add","params":{"nope":1}}""").errorCode())
        assertEquals("no_action", call(b, "run", """{"action":"nope"}""").errorCode())
    }

    @Test fun unknownMethodRepliesError() = runTest {
        val id = create()
        val b = bridge(id)
        assertEquals("unknown_method", call(b, "eval", "{}").errorCode())
        assertEquals("bad_args", call(b, "run", "not json").errorCode())
        assertEquals("bad_args", call(b, "run", """{"params":{}}""").errorCode())
        // 没有界面一侧（试跑、单测）时 ui.* 回不支持
        assertEquals("unsupported", call(b, "toast", """{"text":"hi"}""").errorCode())
        // 小应用不在了
        assertEquals("no_app", call(bridge("gone-0000"), "run", """{"action":"add","params":{"amount":1}}""").errorCode())
    }

    @Test fun askNeedsTaskUse() = runTest {
        val ask = mapOf("look_up" to ActionDecl("去查", ActionKind.ask_mika, goal = "查 {{what}}", params = listOf("what")))
        // 清单检查会挡住没声明 task 的 ask_mika；直接写进存储的（导入、旧版本）由端口再挡一次
        val bare = create(ledger.copy(uses = emptySet(), actions = ledger.actions + ask))
        val r = call(bridge(bare), "run", """{"action":"look_up","params":{"what":"牛奶"}}""")
        assertEquals("not_declared", r.errorCode())
        assertTrue(host.asked.isEmpty())
        val declared = create(ledger.copy(uses = setOf("task"), actions = ledger.actions + ask))
        call(bridge(declared, page = PageCaller { true }), "run", """{"action":"look_up","params":{"what":"牛奶"}}""").value()
        assertEquals(listOf("查 " + PageValues.mark("牛奶")), host.asked)
    }

    /**
     * 桥发起的 ask_mika 是页面发起的：用户没刚点过页面（页面脚本自己调）回 needs_gesture，什么都没派；
     * 点过（mika-ask 按钮）照常派。没给点按来源的桥一律当没点过。写动作不受影响。
     */
    @Test fun askFromPageScriptWithoutTouchIsRefused() = runTest {
        val ask = mapOf("look_up" to ActionDecl("去查", ActionKind.ask_mika, goal = "查 {{what}}", params = listOf("what")))
        val id = create(ledger.copy(uses = setOf("task"), actions = ledger.actions + ask))
        var touched = false
        val b = bridge(id, page = PageCaller { touched.also { touched = false } })
        val args = """{"action":"look_up","params":{"what":"牛奶"}}"""
        assertEquals("needs_gesture", call(b, "run", args).errorCode())
        assertEquals("needs_gesture", call(bridge(id), "run", args).errorCode())
        assertTrue(host.asked.isEmpty())
        call(b, "run", """{"action":"add","params":{"amount":1}}""").value()
        touched = true
        call(b, "run", args).value()
        assertEquals(1, host.asked.size)
    }

    @Test fun queryIsNotModelCapped() = runTest {
        val id = create()
        store.db(id).exec(
            "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1005) " +
                "INSERT INTO entries (amount, category, at, _created, _updated, _source) SELECT x, '其他', $now, $now, $now, 'user' FROM n",
        )
        val b = bridge(id)
        val all = call(b, "query", """{"sql":"SELECT _id, amount FROM entries ORDER BY _id","args":[]}""").value().jsonArray
        assertEquals(1_000, all.size)
        // 原始 SQL 里 money 是分；行是对象
        assertEquals(Json.parseToJsonElement("""{"_id":1,"amount":1}"""), all.first())
        // args 依次填 ?
        val some = call(b, "query", """{"sql":"SELECT _id FROM entries WHERE amount > ? AND category = ?","args":[1000,"其他"]}""").value().jsonArray
        assertEquals(5, some.size)
        assertEquals("not_select", call(b, "query", """{"sql":"DELETE FROM entries"}""").errorCode())
        assertEquals("internal_table", call(b, "query", """{"sql":"SELECT * FROM _mika_log"}""").errorCode())
    }

    @Test fun schemaIsTablesAndActions() = runTest {
        val id = create()
        val v = call(bridge(id), "schema", "{}").value().jsonObject
        assertEquals(setOf("tables", "actions"), v.keys)
        assertEquals(MiniAppBridge.schema(ledger), v)
        assertEquals("money", v["tables"]!!.jsonObject["entries"]!!.jsonObject["columns"]!!.jsonObject["amount"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun schemaMarksScriptActionsThisPhoneCannotRun() = runTest {
        val categorize = ActionDecl(
            "自动归类", ActionKind.script, file = "scripts/categorize.py",
            inputs = mapOf("rows" to "SELECT _id, note FROM entries"), writes = listOf("add"),
        )
        val m = ledger.copy(uses = setOf("script"), actions = ledger.actions + ("categorize" to categorize))
        val id = store.create(m, files + ("scripts/categorize.py" to "print('{}')".toByteArray()), AppOrigin.Own, null).id
        fun actions(scripts: Boolean) =
            call(MiniAppBridge(id, port, this, { posted += it }, scriptsAvailable = { scripts }), "schema", "{}").value().jsonObject["actions"]!!.jsonObject
        // 没有沙箱（非 arm64）：脚本动作带上 unavailable，界面上的按钮据此置灰；别的动作不带
        val off = actions(scripts = false)
        assertEquals("no_sandbox", off["categorize"]!!.jsonObject["unavailable"]!!.jsonPrimitive.content)
        assertTrue(off.filterKeys { it != "categorize" }.values.none { "unavailable" in it.jsonObject })
        // 能跑：和 app.json 里一个样子
        assertEquals(MiniAppBridge.schema(m)["actions"], actions(scripts = true))
    }

    @Test fun undoByBatchOrRow() = runTest {
        val id = create()
        val b = bridge(id)
        val first = call(b, "run", """{"action":"add","params":{"amount":1}}""").value().jsonObject.getValue("batch").jsonPrimitive.long
        call(b, "run", """{"action":"add","params":{"amount":2}}""")
        // 按行：撤销插入第 2 行的那一批
        val byRow = call(b, "undo", """{"table":"entries","row":2}""").value().jsonObject
        assertEquals("undo", byRow.getValue("op").jsonPrimitive.content)
        assertEquals(listOf(listOf<Any?>(1L)), store.db(id).query("SELECT _id FROM entries").rows)
        // 按批
        call(b, "undo", """{"batch":$first}""").value()
        assertEquals(0, store.db(id).query("SELECT _id FROM entries").rows.size)
        assertEquals("already_undone", call(b, "undo", """{"batch":$first}""").errorCode())
        assertEquals("no_batch", call(b, "undo", """{"table":"entries","row":99}""").errorCode())
        assertEquals("bad_args", call(b, "undo", """{"table":"entries"}""").errorCode())
        // 撤销的来源是 user
        assertEquals(listOf("user"), store.db(id).query("SELECT DISTINCT source FROM _mika_log WHERE action LIKE 'undo:%'").rows.map { it.single() })
    }

    @Test fun uiCallsGoToTheScreen() = runTest {
        val id = create()
        val ui = object : MiniAppBridge.Ui {
            val seen = mutableListOf<String>()
            override suspend fun toast(text: String) { seen += "toast:$text" }
            override suspend fun shareText(text: String) { seen += "share:$text" }
            override suspend fun shareFile(path: String) { seen += "shareFile:$path" }
            override suspend fun openFile(path: String, asText: Boolean) { seen += "open:$path" + if (asText) " as text" else "" }
            override suspend fun head(path: String): ByteArray = ByteArray(0)
            override suspend fun pickFile(accept: String?): String? = "receipt.jpg".also { seen += "pick:$accept" }
        }
        val b = bridge(id, ui)
        assertEquals(JsonNull, call(b, "toast", """{"text":"已记下"}""").value())
        assertEquals(JsonNull, call(b, "share", """{"text":"本月 12 元"}""").value())
        assertEquals(JsonNull, call(b, "share", """{"path":"a/b.png"}""").value())
        assertEquals(JsonNull, call(b, "openFile", """{"path":"a/b.png"}""").value())
        assertEquals(JsonPrimitive("receipt.jpg"), call(b, "pickFile", """{"accept":"image/*"}""").value())
        assertEquals("bad_args", call(b, "openFile", """{"path":"../app.db"}""").errorCode())
        assertEquals("bad_args", call(b, "share", """{"path":"/etc/hosts"}""").errorCode())
        assertEquals(listOf("toast:已记下", "share:本月 12 元", "shareFile:a/b.png", "open:a/b.png", "pick:image/*"), ui.seen)
    }

    @Test fun openFileShowsActiveContentAsText() = runTest {
        val id = create()
        // 导入的数据里能带进 data/files 的网页、SVG：打开时一律当文字看，不跑脚本、不联网
        val heads = mapOf(
            "page.html" to "<p>hi</p>", "pic.svg" to "<svg/>", "feed.xml" to "x", "a.HTM" to "", "b.xhtml" to "",
            "noext" to "\uFEFF  <!doctype html><script>fetch('//x')</script>", "data.bin" to "<svg onload=alert(1)>",
            "photo.png" to "\u0089PNG", "notes.txt" to "plain", "report.pdf" to "%PDF-1.7",
        )
        val ui = object : MiniAppBridge.Ui {
            val seen = mutableListOf<String>()
            override suspend fun toast(text: String) = Unit
            override suspend fun shareText(text: String) = Unit
            override suspend fun shareFile(path: String) = Unit
            override suspend fun openFile(path: String, asText: Boolean) { seen += "$path:$asText" }
            override suspend fun head(path: String): ByteArray = heads.getValue(path).toByteArray()
            override suspend fun pickFile(accept: String?): String? = null
        }
        val b = bridge(id, ui)
        heads.keys.forEach { assertEquals(JsonNull, call(b, "openFile", """{"path":"$it"}""").value()) }
        assertEquals(
            listOf(
                "page.html:true", "pic.svg:true", "feed.xml:true", "a.HTM:true", "b.xhtml:true", "noext:true", "data.bin:true",
                "photo.png:false", "notes.txt:false", "report.pdf:false",
            ),
            ui.seen,
        )
    }

    @Test fun changesOfThisAppReachThePage() = runTest {
        val id = create()
        val changes = MutableStateFlow(mapOf(id to 3L, "other-0000" to 1L))
        val job = bridge(id).watch(changes)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf(id to 3L, "other-0000" to 2L)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf(id to 4L, "other-0000" to 2L)
        runCurrent()
        assertEquals(listOf("window.__mikaChanged && window.__mikaChanged()"), posted)
        job.cancel()
    }

    /** 冷启动时 changes 里还没有这个小应用的键：第一次 bump 也要通知页面，不能被当成「开始时的那一次」丢掉。 */
    @Test fun firstChangeAfterColdStartReachesThePage() = runTest {
        val id = create()
        val changes = MutableStateFlow(emptyMap<String, Long>())
        val job = bridge(id).watch(changes)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf("other-0000" to 1L)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf("other-0000" to 1L, id to 1L)
        runCurrent()
        assertEquals(listOf("window.__mikaChanged && window.__mikaChanged()"), posted)
        job.cancel()
    }

    @Test fun replyEscapesForJavaScript() {
        val tricky = "a\u2028b\u2029'\\"
        val s = MiniAppBridge.replyScript("m\"1</script>", JsonObject(mapOf("ok" to JsonPrimitive(true), "value" to JsonArray(listOf(JsonPrimitive(tricky))))))
        val (callId, json) = parseReply(s)
        assertEquals("m\"1</script>", callId)
        assertTrue(s, '\u2028' !in s && '\u2029' !in s && "</" !in s)
        assertEquals(tricky, Json.parseToJsonElement(json).jsonObject.value().jsonArray.single().jsonPrimitive.content)
    }

    private companion object {
        const val HEAD = "window.__mikaReply("

        /** `window.__mikaReply("id", "json")` → (id, json)：两个参数都是 JSON 字符串字面量（第二个是 JSON 文字）。 */
        fun parseReply(script: String): Pair<String, String> {
            assertTrue(script, script.startsWith(HEAD) && script.endsWith(")"))
            val args = Json.parseToJsonElement("[" + script.substring(HEAD.length, script.length - 1) + "]").jsonArray
            assertEquals(script, 2, args.size)
            assertTrue(script, args.all { it is JsonPrimitive && it.isString })
            return args[0].jsonPrimitive.content to args[1].jsonPrimitive.content
        }
    }
}
