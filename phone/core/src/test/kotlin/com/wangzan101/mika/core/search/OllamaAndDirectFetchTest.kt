package com.wangzan101.mika.core.search

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ollama 的搜索、抓取的请求形状和解析;直接取一页读成文字;取不到时说清楚原因。 */
class OllamaAndDirectFetchTest {
    private val client = OkHttpClient()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    private fun html(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "text/html; charset=utf-8").setBody(body)

    private fun withServer(vararg responses: MockResponse, block: suspend (MockWebServer) -> Unit) = runTest {
        val server = MockWebServer()
        responses.forEach(server::enqueue)
        server.start()
        try { block(server) } finally { server.shutdown() }
    }

    private val article = "<p>" + "Galaxy reads pages without opening the browser. ".repeat(10) + "</p>"

    // ---------- Ollama 搜索 ----------

    @Test fun ollamaSearchIsABearerPostWithQueryAndMaxResults() = withServer(json("""{"results":[
        {"title":"Ollama","url":"https://ollama.com/","content":"Cloud models are now available"},
        {"title":"","url":"","content":"no url"},
        {"title":"Docs","url":"https://docs.ollama.com/","content":"Docs"}]}""")) { server ->
        val result = OllamaSearch(" ollama-key ", client, server.url("/api/web_search")).search("what is ollama?", 3)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/web_search", request.path)
        assertEquals("Bearer ollama-key", request.getHeader("Authorization"))
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("what is ollama?", sent["query"]!!.jsonPrimitive.content)
        assertEquals(3, sent["max_results"]!!.jsonPrimitive.int)
        assertEquals(
            listOf(WebSearchHit("Ollama", "https://ollama.com/", "Cloud models are now available"), WebSearchHit("Docs", "https://docs.ollama.com/", "Docs")),
            (result as WebSearchResult.Success).hits,
        )
    }

    @Test fun ollamaSearchAsksForAtMostTen() = withServer(json("""{"results":[]}""")) { server ->
        OllamaSearch("k", client, server.url("/")).search("q", 50)
        assertEquals(10, Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["max_results"]!!.jsonPrimitive.int)
    }

    @Test fun ollamaSearchErrorsAreReported() = withServer(json("{}", 401), json("""{"ok":true}""")) { server ->
        assertEquals("authentication_failed", (OllamaSearch("bad", client, server.url("/")).search("q", 5) as WebSearchResult.Failure).code)
        assertEquals("invalid_response", (OllamaSearch("k", client, server.url("/")).search("q", 5) as WebSearchResult.Failure).code)
    }

    @Test fun ollamaNeedsAKey() {
        assertEquals(WebSearchProvider.Problem.Key, WebSearchProvider.Ollama.problem("", " "))
        assertEquals(null, WebSearchProvider.Ollama.problem("", "k"))
        assertEquals(WebSearchProvider.Ollama, WebSearchProvider.of("ollama"))
    }

    // ---------- Ollama 抓取 ----------

    @Test fun ollamaFetchPostsTheUrlAndReadsTitleContentLinks() = withServer(json("""{"title":"Ollama",
        "content":"[Cloud models](https://ollama.com/blog/cloud-models) are now available",
        "links":["http://ollama.com/","http://ollama.com/models"]}""")) { server ->
        val result = OllamaFetch("k", client, server.url("/api/web_fetch")).fetch("https://ollama.com/")
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("Bearer k", request.getHeader("Authorization"))
        assertEquals("https://ollama.com/", Json.parseToJsonElement(request.body.readUtf8()).jsonObject["url"]!!.jsonPrimitive.content)
        val page = (result as WebFetchResult.Success).page
        assertEquals("Ollama", page.title)
        assertTrue(page.text.startsWith("[Cloud models]"))
        assertEquals(listOf("http://ollama.com/", "http://ollama.com/models"), page.links)
    }

    // ---------- 直接取 ----------

    @Test fun directFetchReadsTheMainTextOfAnHtmlPage() = withServer(html("""<html><head><title>Example</title>
        <script>var x = "do not show";</script><style>p{}</style></head><body>
        <nav><a href="/home">Home</a> <a href="/about">About</a></nav>
        <main><h1>Heading</h1>$article<ul><li>First</li><li>Second</li></ul><a href="/next">Next page</a></main>
        <footer>Copyright footer</footer></body></html>""")) { server ->
        val result = DirectFetch(client).fetch(server.url("/a").toString())
        val page = (result as WebFetchResult.Success).page
        assertEquals("Example", page.title)
        assertTrue(page.text.startsWith("# Heading"))
        assertTrue(page.text.contains("Galaxy reads pages"))
        assertTrue(page.text.contains("- First\n- Second"))
        assertFalse(page.text.contains("do not show"))
        assertFalse(page.text.contains("Home"))
        assertFalse(page.text.contains("Copyright footer"))
        assertEquals(listOf(server.url("/next").toString()), page.links)
    }

    @Test fun directFetchPreservesPreformattedTextAndNormalizesProse() = withServer(
        html(
            "<p>Before   example</p>" +
                "<pre><code>if ready:\n    print('two  spaces')\n\tprint('tab')</code></pre>" +
                "<pre>    first_column  second_column</pre>" +
                "<p>After   example</p>",
        ),
    ) { server ->
        val page = (DirectFetch(client).fetch(server.url("/code").toString()) as WebFetchResult.Success).page
        assertEquals(
            "Before example\n\nif ready:\n    print('two  spaces')\n\tprint('tab')\n\n" +
                "    first_column  second_column\n\nAfter example",
            page.text,
        )
    }

    @Test fun directFetchFollowsRedirectsAndReportsTheFinalAddress() = withServer(
        MockResponse().setResponseCode(302).setHeader("Location", "/b"),
        html("<html><body>$article</body></html>"),
    ) { server ->
        val page = (DirectFetch(client).fetch(server.url("/a").toString()) as WebFetchResult.Success).page
        assertEquals(server.url("/a").toString(), page.url)
        assertEquals(server.url("/b").toString(), page.finalUrl)
    }

    @Test fun directFetchGivesPlainTextAsIs() = withServer(
        MockResponse().setHeader("Content-Type", "text/plain; charset=utf-8").setBody("just text"),
    ) { server ->
        assertEquals("just text", (DirectFetch(client).fetch(server.url("/t.txt").toString()) as WebFetchResult.Success).page.text)
    }

    /** 超过读取上限的响应照常给前面那部分,并标明没读完;正好等于上限的不算。没有 Content-Length 的分块响应也一样。 */
    @Test fun directFetchKeepsTheBeginningOfOversizedBodiesAndSaysSo() = runTest {
        val atLimit = "x".repeat(3 * 1024 * 1024)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/plain").setBody(atLimit))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/plain").setChunkedBody(atLimit + "y", 8192))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setChunkedBody("<p>${"word ".repeat(700_000)}</p><p>tail</p>", 8192))
            val fetch = DirectFetch(client)
            val exact = (fetch.fetch(server.url("/exact").toString()) as WebFetchResult.Success).page
            assertEquals(atLimit.length, exact.text.length)
            assertFalse(exact.cut)
            val oversized = (fetch.fetch(server.url("/oversized").toString()) as WebFetchResult.Success).page
            assertEquals(atLimit, oversized.text)
            assertTrue(oversized.cut)
            val html = (fetch.fetch(server.url("/long.html").toString()) as WebFetchResult.Success).page
            assertTrue(html.text.startsWith("word word"))
            assertFalse(html.text.contains("tail"))
            assertTrue(html.cut)
        }
    }

    @Test fun directFetchFailsWhereOnlyTheBrowserCanRead() = withServer(
        html("Forbidden", 403),
        html("""<html><body><div id="app"></div><script src="/app.js"></script><noscript>Enable JavaScript</noscript></body></html>"""),
        MockResponse().setHeader("Content-Type", "application/pdf").setBody("%PDF-1.7"),
    ) { server ->
        val fetch = DirectFetch(client)
        val http = fetch.fetch(server.url("/").toString()) as WebFetchResult.Failure
        assertEquals("http_error", http.code)
        assertTrue(http.message.contains("403"))
        assertEquals("no_text", (fetch.fetch(server.url("/spa").toString()) as WebFetchResult.Failure).code)
        assertEquals("unsupported_content", (fetch.fetch(server.url("/a.pdf").toString()) as WebFetchResult.Failure).code)
        assertEquals("invalid_url", (fetch.fetch("ftp://example.com/") as WebFetchResult.Failure).code)
    }

    @Test fun directFetchGivesShortStaticPagesAndRefusesScriptShells() = withServer(
        // 本来就短的静态页:字少,但没有要靠脚本的迹象(外链脚本不算)
        html("""<html><head><title>Example Domain</title></head><body><p>This domain is for use in documentation examples.</p>
            <script src="/s.js"></script></body></html>"""),
        // 人机验证页:字少,内联脚本比正文长
        html("""<html><head><title>Just a moment...</title></head><body><p>Checking your browser.</p>
            <script>${"window._cf_chl_opt={cvId:'3',cType:'managed'};".repeat(10)}</script></body></html>"""),
        // 单页应用的壳:一个字没有
        html("""<html><body><div id="root"></div><script src="/bundle.js"></script></body></html>"""),
    ) { server ->
        val fetch = DirectFetch(client)
        val short = (fetch.fetch(server.url("/short").toString()) as WebFetchResult.Success).page
        assertEquals("Example Domain", short.title)
        assertTrue(short.text.contains("documentation examples"))
        assertEquals("no_text", (fetch.fetch(server.url("/challenge").toString()) as WebFetchResult.Failure).code)
        assertEquals("no_text", (fetch.fetch(server.url("/shell").toString()) as WebFetchResult.Failure).code)
    }

    // ---------- 先经服务、没取到再直接取 ----------

    private class Fixed(val result: WebFetchResult) : WebFetch {
        val calls = mutableListOf<String>()
        override suspend fun fetch(url: String): WebFetchResult = result.also { calls += url }
    }

    @Test fun fallbackUsesTheServiceFirstAndTheDirectFetchWhenItFails() = runTest {
        val page = WebFetchResult.Success(WebPage("https://example.com/", "https://example.com/", "T", "service"))
        val direct = Fixed(WebFetchResult.Success(WebPage("https://example.com/", "https://example.com/", "T", "direct")))
        assertEquals(page, FallbackFetch(Fixed(page), direct).fetch("https://example.com/"))
        assertTrue(direct.calls.isEmpty())
        val failed = Fixed(WebFetchResult.Failure("rate_limited", "slow down"))
        assertEquals("direct", (FallbackFetch(failed, direct).fetch("https://example.com/") as WebFetchResult.Success).page.text)
        // 局域网的地址外部服务够不着:直接取
        val service = Fixed(page)
        FallbackFetch(service, direct).fetch("http://192.168.1.10/status")
        assertTrue(service.calls.isEmpty())
    }
}
