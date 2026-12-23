package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.screen.vision.LocScreen
import com.wangzan101.mika.core.tool.ActionPass
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * 内置技能 miniapp-authoring 的三个例子：每份都是一次新建用的 miniapp_save 完整参数，清单过检查、
 * 界面只用组件库认得的标签、照原样交给 miniapp_save 能建成；技能正文讲到了每个组件和每个例子。
 */
class AuthoringExamplesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val names = listOf("ledger", "price-watch", "parcel-codes")
    private val dir = "skills/miniapp-authoring"
    private val lib = "https://lib.mika.local/${ComponentLib.VERSION}/"

    private fun resource(path: String): String =
        javaClass.classLoader.getResourceAsStream("$dir/$path")!!.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun example(name: String): JsonObject = Json.parseToJsonElement(resource("examples/$name.json")).jsonObject

    private fun files(e: JsonObject): Map<String, String> =
        e.getValue("files").jsonArray.associate { it.jsonObject.getValue("path").jsonPrimitive.content to it.jsonObject.getValue("content").jsonPrimitive.content }

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }, Random(3)) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    @Test fun examplesPassCheck() = names.forEach { name ->
        val e = example(name)
        val m = MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), e.getValue("manifest"))
        assertEquals(name, emptyList<String>(), ManifestCheck.issues(m, files(e).keys))
    }

    @Test fun examplesUseOnlyKnownTags() = names.forEach { name ->
        val tags = files(example(name)).filterKeys { it.endsWith(".html") }.values
            .flatMap { html -> Regex("<(mika-[a-z0-9-]+)").findAll(html).map { it.groupValues[1] } }.toSet()
        assertTrue(name, tags.isNotEmpty())
        assertTrue("$name: ${tags - ComponentLib.TAGS}", ComponentLib.TAGS.containsAll(tags))
    }

    @Test fun examplesLoadOnlyTheLibrary() = names.forEach { name ->
        val urls = files(example(name)).values.flatMap(::outsideRefs)
        assertTrue("$name: $urls", urls.all { it.startsWith(lib) })
    }

    /** 查外链的办法本身要认得出各种写法：协议相对的 `//cdn`、别的协议、属性和 CSS 里的地址；相对路径、页内锚点不算。 */
    @Test fun outsideRefsCatchesEveryForm() {
        val page = """
            <script src="//cdn.jsdelivr.net/npm/chart.js"></script>
            <link rel="stylesheet" href='//fonts.googleapis.com/css'>
            <img src="http://example.com/a.png"><a href="javascript:alert(1)">x</a>
            <style>body { background: url(//cdn.example.com/bg.png) }</style>
            <script>import("//esm.sh/lodash"); fetch('https://api.example.com/x')</script>
            <script src="$lib" ></script><a href="#top">top</a><img src="img/logo.png">
        """.trimIndent()
        val found = outsideRefs(page).filterNot { it.startsWith(lib) }
        listOf("//cdn.jsdelivr.net/npm/chart.js", "//fonts.googleapis.com/css", "http://example.com/a.png", "javascript:alert(1)",
            "//cdn.example.com/bg.png", "//esm.sh/lodash", "https://api.example.com/x").forEach { assertTrue("$it in $found", it in found) }
        assertTrue(found.toString(), found.none { it == "#top" || it == "img/logo.png" })
    }

    /** 文本里指向别处的地址：带协议的、`//` 开头协议相对的（属性值、CSS url()、脚本里的字符串都算）。 */
    private fun outsideRefs(text: String): List<String> {
        val attrs = Regex("""(?:src|href|action)\s*=\s*["']([^"']*)["']""").findAll(text).map { it.groupValues[1].trim() }
        val css = Regex("""url\(\s*["']?([^"')\s]+)""").findAll(text).map { it.groupValues[1] }
        val bare = Regex("""(?:[a-zA-Z][a-zA-Z0-9+.-]*:)?//[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+[^"'\s)]*""").findAll(text).map { it.value }
        val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
        return (attrs + css + bare).filter { it.startsWith("//") || scheme.containsMatchIn(it) }.distinct().toList()
    }

    /**
     * 例子原样当作模型发来的 miniapp_save 参数：真的存储和库，只假宿主和试跑。
     * 建好后界面里每个组件的 query 都当桥上的只读 SQL 跑一遍，不能被拒。
     */
    @Test fun examplesSaveAsNewAppsAndTheirQueriesRun() = runTest {
        val saver = MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC)
        val port = LocalMiniAppPort(store, saver, NoHost, ZoneOffset.UTC) { _, _ -> }
        val spec = RunSpec(RunId("r1"), "做小应用", "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val d = toolDispatcher(LocScreen(), runSpec = spec, miniapps = port)
        for (name in names) {
            val r = d.execute(Part.ToolCall("c", "miniapp_save", resource("examples/$name.json")), ActionPass()).content
            assertEquals("$name: $r", "true", r.getValue("ok").jsonPrimitive.content)
            val id = r.getValue("id").jsonPrimitive.content
            val queries = files(example(name)).values.flatMap { html -> Regex("query=\"([^\"]*)\"").findAll(html).map { it.groupValues[1] } }
            assertTrue(name, queries.isNotEmpty())
            queries.forEach { sql ->
                val q = port.query(id, null, unescape(sql), JsonObject(emptyMap()), forModel = false)
                assertTrue("$name: $sql → $q", q is ActionResult.Rows)
            }
        }
        assertEquals(3, store.list().size)
    }

    /**
     * 价格盯梢的商品列表按组件库的填法（空值填空串）拼出来每一行都读得通：还没看过价格、没填目标价的商品，
     * 不能露出「现价  元」「想等到  元」这种空档（模拟器验收时看到过）。
     */
    @Test fun priceWatchListReadsWellBeforeAnyPrice() = runTest {
        val saver = MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC)
        val port = LocalMiniAppPort(store, saver, NoHost, ZoneOffset.UTC) { _, _ -> }
        val d = toolDispatcher(LocScreen(), runSpec = RunSpec(RunId("r1"), "做小应用", "conv-1", provenance = RunProvenance(RunOrigin.Ui)), miniapps = port)
        val id = d.execute(Part.ToolCall("c", "miniapp_save", resource("examples/price-watch.json")), ActionPass()).content
            .getValue("id").jsonPrimitive.content
        port.run(id, "add_product", buildJsonObject { put("name", "水壶") }, "user", allowAsk = false)
        port.run(id, "add_product", buildJsonObject { put("name", "耳机"); put("target", 199) }, "user", allowAsk = false)
        port.run(id, "add_product", buildJsonObject { put("name", "台灯"); put("target", 59.9) }, "user", allowAsk = false)
        port.run(id, "record_price", buildJsonObject { put("product", 2); put("price", 249.5) }, "user", allowAsk = false)
        val list = Regex("<mika-list[^>]*>").find(files(example("price-watch")).getValue("ui/index.html"))!!.value
        val item = unescape(Regex("item=\"([^\"]*)\"").find(list)!!.groupValues[1])
        val rows = port.query(id, null, unescape(Regex("query=\"([^\"]*)\"").find(list)!!.groupValues[1]), JsonObject(emptyMap()), forModel = false)
            as ActionResult.Rows
        val texts = rows.rows.map { row ->
            item.replace(Regex("""\{\{(\w+)\}\}""")) { m ->
                row[rows.columns.indexOf(m.groupValues[1])].let { if (it is JsonNull) "" else it.jsonPrimitive.content }
            }
        }
        assertEquals(listOf("水壶 · 还没看过价格", "耳机 · 现价 249.50 元 · 想等到 199.00 元", "台灯 · 还没看过价格 · 想等到 59.90 元"), texts)
    }

    private fun unescape(attr: String) =
        attr.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    @Test fun skillCoversEveryComponentAndExample() {
        val skill = resource("SKILL.md")
        ComponentLib.TAGS.forEach { assertTrue(it, "<$it" in skill) }
        names.forEach { assertTrue(it, "examples/$it.json" in skill) }
        assertTrue("<script src=\"https://lib.mika.local/${ComponentLib.VERSION}/mika-ui.js\">" in skill)
    }

    @Test fun samplesAreTheExamples() {
        // 三个样板的清单和界面都照抄技能里的例子，哪个都不能走样
        listOf(
            "ledger" to (MiniAppSamples.LEDGER_JSON to MiniAppSamples.LEDGER_HTML),
            "price-watch" to (MiniAppSamples.PRICE_WATCH_JSON to MiniAppSamples.PRICE_WATCH_HTML),
            "parcel-codes" to (MiniAppSamples.PARCEL_JSON to MiniAppSamples.PARCEL_HTML),
        ).forEach { (name, sample) ->
            val e = example(name)
            assertEquals(name, e.getValue("manifest"), Json.parseToJsonElement(sample.first))
            assertEquals(name, files(e).getValue("ui/index.html"), sample.second)
        }
    }
}
