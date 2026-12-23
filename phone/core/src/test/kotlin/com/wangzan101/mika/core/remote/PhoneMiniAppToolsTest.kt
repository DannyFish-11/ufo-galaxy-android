package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.mcp.FakeRemoteTasks
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.InstallResult
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.PackageContent
import com.wangzan101.mika.core.miniapp.PackageMeta
import com.wangzan101.mika.core.miniapp.parseManifest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset
import kotlin.random.Random

/** 电脑直接用小应用（手机工具，HTTP 接口 /api/v1/miniapps… 调的就是它）：真的存储和库，只假宿主。 */
class PhoneMiniAppToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }, Random(7)) }
    private val saver by lazy { MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC) }
    private val port by lazy { LocalMiniAppPort(store, saver, NoHost, ZoneOffset.UTC) { _, _ -> } }
    private val tools by lazy { PhoneTools(miniapps = port) }
    /** 带装包的：和 App 里的导入一样清绑定、经保存器的 install，来源记导入。 */
    private val install: suspend (PackageContent) -> InstallResult = { c ->
        InstallResult(saver.install(MiniAppPackage.stripBindings(c.manifest), c.files, AppOrigin.Imported, c.meta.note))
    }
    private val importing by lazy { PhoneTools(miniapps = port, miniappInstall = install) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    private fun ledger(origin: AppOrigin = AppOrigin.Own) =
        store.create(parseManifest(LEDGER_JSON).getOrThrow(), mapOf("ui/index.html" to LEDGER_HTML.toByteArray()), origin, "conv-x").id

    private fun args(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private val none = JsonObject(emptyMap())

    @Test fun listsApps() = runTest {
        val l = ledger()
        port.run(l, "add", args("""{"amount":30}"""), "user", allowAsk = true)
        assertTrue(tools.has(MiniAppTools.LIST))
        val r = tools.call(MiniAppTools.LIST, none)
        assertEquals("true", r.s("ok"))
        assertEquals("1", r.s("count"))
        val app = r["apps"]!!.jsonArray.single().jsonObject
        assertEquals(l, app.s("id"))
        assertEquals("账本", app.s("name"))
        assertTrue(app.s("for_mika").isNotBlank())
        assertEquals("1", app["tables"]!!.jsonObject.s("entries"))
        assertTrue("used_at_ms" in app && "updated_at_ms" in app)
        assertEquals("false", app.s("imported"))
        // 对话绑定、改进建议是本机的事，不给电脑
        assertFalse(r.toString().contains("conv-x"))

        // 只读、不改手机：工具照 readOnly 标
        fun readOnly(n: String) = tools.tools.single { it.name == n }.readOnly
        assertTrue(readOnly(MiniAppTools.LIST))
        assertTrue(readOnly(MiniAppTools.QUERY))
        assertFalse(readOnly(MiniAppTools.RUN))
    }

    @Test fun listMarksImportedAndSaysWhenEmpty() = runTest {
        val empty = tools.call(MiniAppTools.LIST, none)
        assertEquals("0", empty.s("count"))
        assertTrue(empty.s("note").isNotBlank())
        ledger(AppOrigin.Imported)
        assertEquals("true", tools.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.single().jsonObject.s("imported"))
    }

    @Test fun runWritesWithMcpSource() = runTest {
        val l = ledger()
        val r = tools.call(MiniAppTools.RUN, args("""{"id":"$l","action":"add","params":{"amount":30,"note":"午饭"}}"""))
        // 和 miniapp_run 一样的样子
        assertEquals("true", r.s("ok"))
        assertEquals("账本", r.s("app"))
        assertEquals("insert", r.s("op"))
        assertEquals(listOf("1"), r["rows"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(r.s("batch").toLong() > 0)
        val src = port.query(l, null, "SELECT _source FROM entries", none, forModel = true) as ActionResult.Rows
        assertEquals(JsonPrimitive("mcp"), src.rows.single().single())

        // 参数不对：端口的拒绝原样给，不抛
        val bad = tools.call(MiniAppTools.RUN, args("""{"id":"$l","action":"add"}"""))
        assertEquals("false", bad.s("ok"))
        assertEquals("bad_params", bad.s("error"))
    }

    @Test fun queryMatchesMiniAppShapeWithoutUntrustedWrapping() = runTest {
        val l = ledger()
        tools.call(MiniAppTools.RUN, args("""{"id":"$l","action":"add","params":{"amount":12.5,"note":"午饭"}}"""))
        val r = tools.call(MiniAppTools.QUERY, args("""{"id":"$l","sql":"SELECT amount, note FROM entries WHERE amount > ?","params":{"args":[100]}}"""))
        assertEquals("true", r.s("ok"))
        assertEquals("1", r.s("rows"))
        assertEquals("1", r.s("total"))
        assertEquals("false", r.s("truncated"))
        assertEquals("amount | note\n1250 | 午饭", r.s("table"))

        assertEquals("true", tools.call(MiniAppTools.QUERY, args("""{"id":"$l","action":"summary"}""")).s("ok"))
        assertEquals("not_select", tools.call(MiniAppTools.QUERY, args("""{"id":"$l","sql":"DELETE FROM entries"}""")).s("error"))
        assertEquals("not_query", tools.call(MiniAppTools.QUERY, args("""{"id":"$l","action":"add"}""")).s("error"))
    }

    @Test fun queryCapsAtFiftyRows() = runTest {
        val l = ledger()
        repeat(60) { port.run(l, "add", args("""{"amount":$it}"""), "user", allowAsk = true) }
        val r = tools.call(MiniAppTools.QUERY, args("""{"id":"$l","sql":"SELECT _id, amount FROM entries"}"""))
        assertEquals("50", r.s("rows"))
        assertEquals("60", r.s("total"))
        assertEquals("true", r.s("truncated"))
    }

    @Test fun unknownIdIsNoApp() = runTest {
        for ((name, a) in listOf(
            MiniAppTools.QUERY to """{"id":"nope-0000","sql":"SELECT 1"}""",
            MiniAppTools.RUN to """{"id":"nope-0000","action":"add"}""",
        )) {
            val r = tools.call(name, args(a))
            assertEquals(name, "false", r.s("ok"))
            assertEquals(name, "no_app", r.s("error"))
            assertTrue(name, r.s("message").contains("nope-0000"))
        }
    }

    @Test fun badArgumentsAreToolErrors() = runTest {
        val l = ledger()
        for ((name, a) in listOf(
            MiniAppTools.QUERY to """{"id":"$l"}""",
            MiniAppTools.QUERY to """{"id":"$l","action":"summary","sql":"SELECT 1"}""",
            MiniAppTools.QUERY to """{"sql":"SELECT 1"}""",
            MiniAppTools.QUERY to """{"id":"$l","sql":"SELECT 1","params":[1]}""",
            MiniAppTools.RUN to """{"id":"$l"}""",
            MiniAppTools.RUN to """{"id":7,"action":"add"}""",
            MiniAppTools.RUN to """{"id":"$l","action":"add","extra":1}""",
            MiniAppTools.LIST to """{"limit":1}""",
        )) {
            try {
                tools.call(name, args(a))
                fail("$name $a should be refused")
            } catch (_: RemoteToolError) {
            }
        }
        val rows = port.query(l, null, "SELECT count(*) FROM entries", none, forModel = false) as ActionResult.Rows
        assertEquals("0", rows.rows.single().single().jsonPrimitive.content)
    }

    @Test fun absentWhenNoPort() {
        val bare = PhoneTools(miniapps = null)
        for (n in listOf(MiniAppTools.LIST, MiniAppTools.QUERY, MiniAppTools.RUN, MiniAppTools.SAVE)) assertFalse(n, bare.has(n))
        assertEquals(0, bare.tools.size)
        // 列出、查询、跑动作、写法、打开、保存；没给装包的就没有导入
        assertEquals(bare.tools.size + 6, tools.tools.size)
        assertFalse(tools.has(MiniAppTools.IMPORT))
        assertTrue(importing.has(MiniAppTools.IMPORT))
    }
    /** 服务端每次请求现问一次端口：总开关关着（给 null）时这些接口不存在，开了马上出现。 */
    @Test fun endpointsOfferTheRoutesOnlyWhileThePortIsThere() {
        var on = false
        val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", miniapps = { port.takeIf { on } })
        fun get(path: String) = endpoints.handle(HttpRequest("GET", path, emptyMap(), ByteArray(0), java.net.InetAddress.getLoopbackAddress()))
        assertFalse(get("/api/v1").body.toString(Charsets.UTF_8).contains("miniapps"))
        assertEquals(404, get("/api/v1/miniapps").status)
        on = true
        assertTrue(get("/api/v1").body.toString(Charsets.UTF_8).contains("miniapps"))
        val listed = get("/api/v1/miniapps")
        assertEquals(200, listed.status)
        assertEquals("0", Json.parseToJsonElement(listed.body.toString(Charsets.UTF_8)).jsonObject.s("count"))
    }

    // ---- 电脑上的编程助手写小应用 ----

    private suspend fun call(name: String, a: String, t: PhoneTools = tools) = t.call(name, args(a))

    private suspend fun guide(): JsonObject = tools.call(MiniAppTools.AUTHORING, none)

    /** 写法里的账本例子原样当保存参数，新建一个。 */
    private suspend fun savedLedger(): String {
        val example = guide()["examples"]!!.jsonArray.map { it.jsonObject }.single { it.s("name") == "ledger" }
        val r = tools.call(MiniAppTools.SAVE, example["save"]!!.jsonObject)
        assertEquals(r.toString(), "true", r.s("ok"))
        return r.s("id")
    }

    @Test fun authoringGivesTheSkillTheNameMapAndEveryListedExample() = runTest {
        val r = guide()
        assertEquals("true", r.s("ok"))
        val text = r.s("guide")
        // 技能正文，去掉了头部
        assertTrue(text.contains("app.json"))
        assertFalse(text.startsWith("---"))
        assertFalse(text.contains("aliases:"))
        // 手机上的工具名换成哪个 MCP 工具，写在前面
        for (n in listOf(MiniAppTools.SAVE, MiniAppTools.OPEN, MiniAppTools.IMPORT)) assertTrue(n, r.s("mcp").contains(n))
        // 技能列出的例子都在，每个都是完整的保存参数
        val listed = Regex("examples/([a-z0-9-]+)\\.json").findAll(text).map { it.groupValues[1] }.toSet()
        val examples = r["examples"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listed, examples.map { it.s("name") }.toSet())
        assertTrue(listed.size >= 3)
        examples.forEach { assertTrue(it.s("name"), "manifest" in it["save"]!!.jsonObject) }
        fun readOnly(n: String) = tools.tools.single { it.name == n }.readOnly
        assertTrue(readOnly(MiniAppTools.AUTHORING))
        assertTrue(readOnly(MiniAppTools.OPEN))
        assertFalse(readOnly(MiniAppTools.SAVE))
    }

    @Test fun everyExampleSavesAsAnOwnAppThatListsAndRuns() = runTest {
        guide()["examples"]!!.jsonArray.map { it.jsonObject }.forEach { e ->
            val r = tools.call(MiniAppTools.SAVE, e["save"]!!.jsonObject)
            // 和 miniapp_save 一样的样子
            assertEquals(e.s("name"), "true", r.s("ok"))
            assertEquals("true", r.s("created"))
            assertEquals("1", r.s("version"))
            assertEquals("miniapp:${r.s("id")}", r.s("card"))
        }
        val apps = tools.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, apps.size)
        // 电脑上写的算用户自己的，不标导入；新建的不绑对话
        apps.forEach { assertEquals("false", it.s("imported")); assertEquals(null, store.entry(it.s("id"))!!.conversationId) }
        val l = apps.single { it.s("name") == "账本" }.s("id")
        assertEquals("true", call(MiniAppTools.RUN, """{"id":"$l","action":"add","params":{"amount":30}}""").s("ok"))
    }

    @Test fun openThenEditSavesANewVersionAndKeepsData() = runTest {
        val l = savedLedger()
        call(MiniAppTools.RUN, """{"id":"$l","action":"add","params":{"amount":30}}""")
        val card = call(MiniAppTools.OPEN, """{"id":"$l"}""")
        assertEquals("true", card.s("ok"))
        assertTrue(card.s("card").contains("version 1"))
        val html = call(MiniAppTools.OPEN, """{"id":"$l","file":"ui/index.html"}""").s("content")
        assertEquals(LEDGER_HTML, html)

        val r = call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":1,"note":"加预算",
            "manifestPatch":[{"op":"add","path":"/tables/entries/columns/budget","value":{"type":"money"}}],
            "files":[{"path":"ui/index.html","edits":[{"find":"</body>","replace":"<p>预算</p></body>","expect":1}]}]}""")
        assertEquals(r.toString(), "true", r.s("ok"))
        assertEquals("false", r.s("created"))
        assertEquals("2", r.s("version"))
        assertEquals(listOf("add column entries.budget"), r["steps"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(call(MiniAppTools.OPEN, """{"id":"$l","file":"ui/index.html"}""").s("content").contains("<p>预算</p>"))
        assertEquals("1", tools.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.single().jsonObject["tables"]!!.jsonObject.s("entries"))
    }

    @Test fun saveErrorsHaveTheOnPhoneShapes() = runTest {
        val l = savedLedger()
        call(MiniAppTools.RUN, """{"id":"$l","action":"add","params":{"amount":30,"note":"午饭"}}""")
        fun JsonObject.failed(code: String) {
            assertEquals(toString(), "false", s("ok")); assertEquals(code, s("error")); assertEquals("true", s("recoverable"))
            assertTrue(s("message").isNotBlank())
        }
        // 版本对不上
        call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":7,"note":"x"}""").failed("miniapp_conflict")
        // 清单检查：逐条原话
        val bad = call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":1,"note":"x",
            "manifestPatch":[{"op":"add","path":"/actions/bad","value":{"title":"坏","kind":"insert","table":"nope"}}]}""")
        bad.failed("miniapp_invalid")
        assertTrue(bad.s("message"), bad.s("message").contains("nope"))
        // 查找替换对不上
        call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":1,"note":"x",
            "files":[{"path":"ui/index.html","edits":[{"find":"不存在的字","replace":"y","expect":1}]}]}""").failed("miniapp_invalid")
        // 会丢数据：先拒，电脑端问过用户带 confirmDestructive 再存
        val drop = """"id":"$l","baseVersion":1,"note":"去掉备注","manifestPatch":[{"op":"remove","path":"/tables/entries/columns/note"}]"""
        val refused = call(MiniAppTools.SAVE, "{$drop}")
        refused.failed("miniapp_needs_confirm")
        assertTrue(refused.s("message").contains("entries.note"))
        val ok = call(MiniAppTools.SAVE, """{$drop,"confirmDestructive":true}""")
        assertEquals(ok.toString(), "2", ok.s("version"))
        // 新建缺清单
        call(MiniAppTools.SAVE, """{"note":"x","files":[{"path":"ui/index.html","content":"<p></p>"}]}""").failed("miniapp_invalid")
        // 参数本身的形状不对是工具错误
        for (a in listOf("""{"id":"$l"}""", """{"note":"x","files":[{"nope":1}]}""", """{"note":"x","baseVersion":"1"}""", """{"note":"x","manifest":[]}""")) {
            try {
                call(MiniAppTools.SAVE, a)
                fail("$a should be refused")
            } catch (_: RemoteToolError) {
            }
        }
    }

    @Test fun openUnknownAppOrFile() = runTest {
        call(MiniAppTools.OPEN, """{"id":"nope-0000"}""").let { assertEquals("no_app", it.s("error")) }
        val l = ledger(AppOrigin.Imported)
        assertEquals("true", call(MiniAppTools.OPEN, """{"id":"$l"}""").s("imported"))
        call(MiniAppTools.OPEN, """{"id":"$l","file":"ui/none.html"}""").let { assertEquals("miniapp_no_file", it.s("error")) }
    }

    private fun packed(withData: Boolean = false): String {
        val m = parseManifest(LEDGER_JSON).getOrThrow()
        val content = PackageContent(m, mapOf("ui/index.html" to LEDGER_HTML.toByteArray()),
            PackageMeta(mikaVersion = "test", lib = m.lib, note = "分享来的账本", withData = withData), if (withData) byteArrayOf(1) else null)
        return java.util.Base64.getEncoder().encodeToString(MiniAppPackage.export(content))
    }

    @Test fun importInstallsAPackageAsANewImportedApp() = runTest {
        val r = call(MiniAppTools.IMPORT, """{"package":"${packed()}"}""", importing)
        assertEquals(r.toString(), "true", r.s("ok"))
        assertEquals("true", r.s("created"))
        assertEquals("1", r.s("version"))
        val app = importing.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.single().jsonObject
        assertEquals(r.s("id"), app.s("id"))
        assertEquals("true", app.s("imported"))
        // 同一个包再导入一次是另一个新小应用
        assertTrue(call(MiniAppTools.IMPORT, """{"package":"${packed()}"}""", importing).s("id") != r.s("id"))
        // 导入后照样能当新版本改
        val edit = call(MiniAppTools.SAVE, """{"id":"${r.s("id")}","baseVersion":1,"note":"改名",
            "manifestPatch":[{"op":"replace","path":"/name","value":"我的账本"}]}""", importing)
        assertEquals(edit.toString(), "2", edit.s("version"))
    }

    @Test fun importRefusesWhatIsNotAPackage() = runTest {
        val garbage = java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val r = call(MiniAppTools.IMPORT, """{"package":"$garbage"}""", importing)
        assertEquals("false", r.s("ok"))
        assertEquals("miniapp_bad_package", r.s("error"))
        try {
            call(MiniAppTools.IMPORT, """{"package":"not base64 ***"}""", importing)
            fail("bad base64 should be refused")
        } catch (_: RemoteToolError) {
        }
        assertEquals("0", importing.call(MiniAppTools.LIST, none).s("count"))
    }

}
