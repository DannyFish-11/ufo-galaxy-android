package com.wangzan101.mika.core.search

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GoogleGroundingSearchTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')
    private fun ok(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun geminiGroundingSendsExpectedRequestAndParsesChunksAndSupports() = runTest {
        server.enqueue(
            ok(
                """{
                    "candidates": [{
                        "content": {
                            "role": "model",
                            "parts": [
                                {"text": "internal reasoning", "thought": true},
                                {"text": "Kotlin 2.1.0 is released. It adds guard conditions."}
                            ]
                        },
                        "finishReason": "STOP",
                        "groundingMetadata": {
                            "groundingChunks": [
                                {"web": {"uri": "https://kotlinlang.org/docs/releases.html", "title": "Kotlin releases"}},
                                {"web": {"uri": "https://github.com/JetBrains/kotlin", "title": "JetBrains Kotlin"}},
                                {"web": {"uri": "https://example.org/extra", "title": "Extra source"}}
                            ],
                            "groundingSupports": [
                                {"segment": {"text": "Kotlin 2.1.0 is released."}, "groundingChunkIndices": [0]},
                                {"segment": {"text": "It adds guard conditions."}, "groundingChunkIndices": [1]}
                            ]
                        }
                    }]
                }""",
            ),
        )

        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = " gk-test ",
            model = "models/gemini-2.5-flash",
            client = client,
            headers = mapOf("User-Agent" to "MikaTest/1.0"),
        )
        val result = search.search("latest kotlin release", count = 2) as WebSearchResult.Success

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", req.path)
        assertEquals("gk-test", req.getHeader("x-goog-api-key"))
        assertEquals("MikaTest/1.0", req.getHeader("User-Agent"))
        assertNull(req.getHeader("Authorization"))

        val sent = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        val tools = sent["tools"]!!.jsonArray
        assertEquals(1, tools.size)
        assertEquals(JsonObject(emptyMap()), tools[0].jsonObject["googleSearch"]!!.jsonObject)
        assertTrue(
            sent["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content.isNotBlank(),
        )
        assertEquals(
            "latest kotlin release",
            sent["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )

        assertEquals(2, result.hits.size)
        assertEquals("Kotlin releases", result.hits[0].title)
        assertEquals("https://kotlinlang.org/docs/releases.html", result.hits[0].url)
        assertTrue(result.hits[0].snippet.contains("Kotlin 2.1.0 is released."))
        assertTrue(result.hits[0].snippet.contains("It adds guard conditions."))
        assertEquals("JetBrains Kotlin", result.hits[1].title)
        assertEquals("https://github.com/JetBrains/kotlin", result.hits[1].url)
        assertEquals("It adds guard conditions.", result.hits[1].snippet)
    }

    @Test
    fun baseUrlEndingInV1betaIsNotDoubled() = runTest {
        server.enqueue(ok("""{"candidates":[{"content":{"role":"model","parts":[{"text":"answer"}]},"finishReason":"STOP"}]}"""))
        GoogleGroundingSearch.forGemini(baseUrl = baseUrl() + "/v1beta/", apiKey = "gk", model = "search-x", client = client)
            .search("q", count = 1)
        assertEquals("/v1beta/models/search-x:generateContent", server.takeRequest().path)
    }

    @Test
    fun parsesByteOffsetSegmentsWithoutExplicitSegmentText() = runTest {
        server.enqueue(
            ok(
                """{
                    "candidates": [{
                        "content": {
                            "role": "model",
                            "parts": [{"text": "Gemini grounded summary."}]
                        },
                        "finishReason": "STOP",
                        "groundingMetadata": {
                            "groundingChunks": [
                                {"web": {"uri": "https://ai.google.dev/gemini-api/docs/grounding", "title": "Google Search Grounding"}}
                            ],
                            "groundingSupports": [
                                {"segment": {"startIndex": 0, "endIndex": 24}, "groundingChunkIndices": [0]}
                            ]
                        }
                    }]
                }""",
            ),
        )

        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-test",
            model = "gemini-2.5-flash",
            client = client,
        )
        val result = search.search("gemini grounding", count = 5) as WebSearchResult.Success
        assertEquals(1, result.hits.size)
        assertEquals("Google Search Grounding", result.hits[0].title)
        assertEquals("https://ai.google.dev/gemini-api/docs/grounding", result.hits[0].url)
        assertEquals("Gemini grounded summary.", result.hits[0].snippet)
    }

    @Test
    fun emitsSingleGoogleSearchHitWhenChunksAbsentButAnswerPresent() = runTest {
        server.enqueue(
            ok(
                """{
                    "candidates": [{
                        "content": {
                            "role": "model",
                            "parts": [{"text": "Grounded answer without web chunk citations."}]
                        },
                        "finishReason": "STOP"
                    }]
                }""",
            ),
        )

        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-test",
            model = "gemini-2.5-flash",
            client = client,
        )
        val result = search.search("mika android", count = 5) as WebSearchResult.Success
        assertEquals(1, result.hits.size)
        val hit = result.hits[0]
        assertEquals("https://www.google.com/search?q=mika%20android", hit.url)
        assertEquals("Grounded answer without web chunk citations.", hit.snippet)
    }

    @Test
    fun mapsAuthRateLimitBlockedAndIllegalHeaderFailures() = runTest {
        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-test",
            model = "gemini-2.5-flash",
            client = client,
        )

        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":401}}"""))
        assertEquals("authentication_failed", (search.search("q", 5) as WebSearchResult.Failure).code)

        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"code":403}}"""))
        assertEquals("authentication_failed", (search.search("q", 5) as WebSearchResult.Failure).code)

        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"API key not valid."}}"""))
        assertEquals("authentication_failed", (search.search("q", 5) as WebSearchResult.Failure).code)

        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "12").setBody("{}"))
        val rateLimited = search.search("q", 5) as WebSearchResult.Failure
        assertEquals("rate_limited", rateLimited.code)
        assertEquals(12L, rateLimited.retryAfterSeconds)

        server.enqueue(ok("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertEquals("content_refused", (search.search("q", 5) as WebSearchResult.Failure).code)

        val countBefore = server.requestCount
        val illegal = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-\nbad",
            model = "gemini-2.5-flash",
            client = client,
        )
        assertEquals("authentication_failed", (illegal.search("q", 5) as WebSearchResult.Failure).code)
        assertEquals(countBefore, server.requestCount)
    }

    /** 池里只有一把、而且它被拒了:只发一次请求就交回那次失败,不再用同一把重发。 */
    @Test
    fun exhaustedSingleKeyPoolSendsExactlyOneRequest() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
        val rejected = mutableListOf<Pair<String, Int>>()
        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-test",
            model = "gemini-2.5-flash",
            client = client,
            keySupplier = { "gk-only" },
            keyLedger = { key, _, status -> rejected += key to status },
        )

        val result = search.search("q", 5) as WebSearchResult.Failure

        assertEquals("rate_limited", result.code)
        assertEquals(listOf("gk-only" to 429), rejected)
        assertEquals("同一把 Key 被重发了", 1, server.requestCount)
    }

    /** 池里几把全被拒、末尾落回第一把时,也不再发重复请求。 */
    @Test
    fun exhaustedMultiKeyPoolDoesNotResendTheFirstKeyAgain() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
        val keys = ArrayDeque(listOf("gk-1", "gk-2"))
        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-1",
            model = "gemini-2.5-flash",
            client = client,
            keySupplier = { keys.removeFirstOrNull() ?: "gk-1" },
            keyLedger = { _, _, _ -> },
        )

        val result = search.search("q", 5) as WebSearchResult.Failure

        // 交回的是最近一次真实失败(第二把的 403),不是新造的
        assertEquals("authentication_failed", result.code)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun mapsGeminiHttp400ApiKeyInvalidToAuthAndRotates() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""),
        )
        server.enqueue(
            ok(
                """{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP","groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/a","title":"A"}}]}}]}""",
            ),
        )
        val rejected = mutableListOf<Pair<String, Int>>()
        val keys = ArrayDeque(listOf("gk-bad", "gk-good"))
        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-test",
            model = "gemini-2.5-flash",
            client = client,
            keySupplier = { keys.removeFirstOrNull() },
            keyLedger = { key, _, status -> rejected += key to status },
        )

        assertTrue(search.search("q", 5) is WebSearchResult.Success)
        // 400 API_KEY_INVALID 归成 authentication_failed,池按 401 记账并换下一把
        assertEquals(listOf("gk-bad" to 401), rejected)
        assertEquals(2, server.requestCount)
    }

    /**
     * 和对话路径同一套判定:403 说的是这个账号用不了该模型,不是 Key 坏了:这次换下一把(别的账号)重发,
     * 不把共享池里的 Key 记耗尽。
     */
    @Test
    fun forbiddenModelAccessSwitchesKeyWithoutBurningIt() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setBody("""{"error":{"code":403,"message":"Your project does not have access to the model gemini-2.5-flash.","status":"PERMISSION_DENIED"}}"""),
        )
        server.enqueue(
            ok(
                """{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP","groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/a","title":"A"}}]}}]}""",
            ),
        )
        val rejected = mutableListOf<Pair<String, Int>>()
        val keys = ArrayDeque(listOf("gk-1", "gk-2"))
        val search = GoogleGroundingSearch.forGemini(
            baseUrl = baseUrl(),
            apiKey = "gk-1",
            model = "gemini-2.5-flash",
            client = client,
            keySupplier = { keys.removeFirstOrNull() },
            keyLedger = { key, _, status -> rejected += key to status },
        )

        assertTrue(search.search("q", 5) is WebSearchResult.Success)
        assertTrue("不该记账:$rejected", rejected.isEmpty())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun providerMarksUnsupportedWhenGroundingUnavailable() {
        assertEquals(null, WebSearchProvider.Google.problem("", "", groundingAvailable = true))
        assertEquals(
            WebSearchProvider.Problem.UnsupportedProvider,
            WebSearchProvider.Google.problem("", "", groundingAvailable = false),
        )
    }
}
