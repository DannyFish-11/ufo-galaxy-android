package com.wangzan101.mika.core.model

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Anthropic、Responses 和不接池的能力(图片、朗读、决策、视频、搜索接地)也按密钥池轮换:
 * 每次请求现取一把,被拒(429/401/403)记账换下一把,每把最多试一次;不会把连起来的整串密钥当成一把发出去。
 */
class KeyPoolCoverageTest {
    private val caps = Capabilities(true, false, 32000, false)

    /** 一张 1x1 的 PNG,图片适配器按文件头认格式,随便几个字节过不了。 */
    private val png = Base64.getEncoder().encodeToString(
        Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        ),
    )

    /** 记下每次被拒的密钥和状态、用成功的密钥;池按被拒的密钥返回下一把,和 [KeyPoolManager] 同一套记账。 */
    private class Pool(vararg poolKeys: String) {
        val keys = poolKeys.toMutableList()
        val rejected = mutableListOf<Pair<String, Int>>()
        val accepted = mutableListOf<String>()
        val next = { keys.firstOrNull() }
        val reject = object : KeyLedger {
            override fun rejected(key: String, retryAfterMs: Long?, status: Int) {
                this@Pool.rejected += key to status
                keys.remove(key)
            }
            override fun accepted(key: String) { this@Pool.accepted += key }
        }
    }

    @Test fun `anthropic rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val pool = Pool("k1", "k2", "k3")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401, "k2" to 429), pool.rejected)
            assertEquals(listOf("k3"), pool.accepted)
            assertEquals(listOf("k1", "k2", "k3"), (1..3).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `anthropic streaming rotates before any event is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{}}\n\n" +
                    "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0," +
                    "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n" +
                    "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0," +
                    "\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\n" +
                    "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n" +
                    "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val chunks = mutableListOf<String>()
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val reply = model.completeStreaming("s", emptyList(), emptyList(), chunks::add)

            assertEquals(listOf(Part.Text("ok")), reply.parts)
            assertEquals("ok", chunks.last())
            assertEquals(listOf("k1" to 403), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `responses with a fixed key rotates when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** 订阅登录、账号登录的 Responses 不接密钥池:令牌被拒照旧报错,不换密钥。 */
    @Test fun `responses without a pool does not rotate`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("fixed"), "m", caps, OkHttpClient())

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
            assertEquals("Bearer fixed", server.takeRequest().getHeader("Authorization"))
        } finally { server.shutdown() }
    }

    @Test fun `openai images rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"b64_json":"$png"}]}"""))
            val pool = Pool("k1", "k2")
            val model = OpenAiImagesModel(server.url("/v1").toString(), null, "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(1, model.generate(ImageRequest("a cat")).images.size)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    @Test fun `gemini image rotates to the next key when one is rejected`() = runTest {
        val image = MockWebServer().also { it.start() }
        try {
            image.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            image.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiImageModel(image.url("/").toString(), "", "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(1, model.generate(ImageRequest("a cat")).images.size)
            // 403 和 401 在适配器里都归 ModelError.Auth,池对两者一样标耗尽;这里只认「换的是这把、换成了」
            assertEquals(listOf("k1"), pool.rejected.map { it.first })
            assertEquals(listOf("k1", "k2"), (1..2).map { image.takeRequest().getHeader("x-goog-api-key") })
        } finally { image.shutdown() }
    }

    @Test fun `gemini tts rotates to the next key when one is rejected`() = runTest {
        val tts = MockWebServer().also { it.start() }
        try {
            tts.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            tts.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"aGVsbG8="}}]}}]}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiTtsModel(tts.url("/").toString(), "", "m", TtsCapabilities(), OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            model.synthesize(TtsRequest("hi", "Kore"))

            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { tts.takeRequest().getHeader("x-goog-api-key") })
        } finally { tts.shutdown() }
    }

    @Test fun `openai speech rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav")
                .setBody(Buffer().write(Pcm16.wav(byteArrayOf(1, 2, 3, 4), 24_000))))
            val pool = Pool("k1", "k2")
            val model = OpenAiSpeechModel(server.url("/v1").toString(), null, "tts-1", TtsCapabilities(voices = setOf("alloy")),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            model.synthesize(TtsRequest("hi", "alloy"))

            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** 流式朗读:密钥被拒时换下一把重发;换成的那把也被拒才照常报错,不会把同一把试两次。 */
    @Test fun `streaming speech rotates before any audio is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = OpenAiSpeechModel(server.url("/v1").toString(), null, "tts-1",
                TtsCapabilities(voices = setOf("alloy"), formats = setOf("wav", "pcm")), OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching {
                model.streamAudio(TtsRequest("hi", "alloy", format = "pcm")).toList()
            }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 429, "k2" to 401), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun `a pool with one rejected key reports the failure without retrying it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("only")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("only" to 401), pool.rejected)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** 不接池的适配器照旧用构造时给的那把;没给就不发 Key 的头。 */
    @Test fun `adapters without a pool keep sending the single configured key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val model = AnthropicModel(server.url("/").toString(), "single", "m", caps, OkHttpClient())

            model.complete("s", emptyList(), emptyList())

            assertEquals("single", server.takeRequest().getHeader("x-api-key"))
        } finally { server.shutdown() }
    }

    @Test fun `failures that are not key rejections are rethrown without rotating`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Server)
            assertTrue(pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** 视频:提交被拒时换下一把密钥重发;任务建好后的查询、取消都用提交时那把。 */
    @Test fun `video submit rotates and later polls keep the submitting key`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setBody("""{"id":"job-1"}"""))
            server.enqueue(MockResponse().setBody("""{"status":"succeeded","content":{"video_url":"http://cdn/v.mp4"}}"""))
            val pool = Pool("k1", "k2")
            val model = ArkSeedanceModel(server.url("/api/v3").toString().trimEnd('/'), "", "m",
                ArkSeedance.COMMON, OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val out = model.generate(VideoRequest("a cat", 5, "16:9", "720p"))

            assertEquals("http://cdn/v.mp4", out.url)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2", "Bearer k2"),
                (1..3).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** OpenAI 视频(和上一条同构):提交被拒时换下一把密钥重发;任务建好后的查询、下载都用提交时那把。 */
    @Test fun `openai video submit rotates and later polls and downloads keep the submitting key`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"slow down","type":"rate_limit_exceeded"}}"""))
            server.enqueue(MockResponse().setBody("""{"id":"video_1","status":"queued"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"video_1","status":"completed"}"""))
            server.enqueue(MockResponse().setBody("mp4"))
            val pool = Pool("k1", "k2")
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val out = model.generate(VideoRequest("a cat", 5, "16:9", "720p"))

            assertEquals("video_1", out.jobId)
            assertEquals("mp4", out.bytes?.decodeToString())
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2", "Bearer k2", "Bearer k2"),
                (1..4).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    @Test fun `openai video submit rotates on an invalid key and rethrows when the pool runs out`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            fun rejected() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}""")
            server.enqueue(rejected())
            server.enqueue(rejected())
            val pool = Pool("k1", "k2")
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** 没有池就照旧:一把 Key、被拒就抛,不重发。 */
    @Test fun `openai video submit without a pool does not rotate`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}"""))
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000)

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** 接线处把池放在 VideoEndpoint 里:后端要把它交到适配器手上。 */
    @Test fun `openai video backend hands the pool to the adapter`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            fun rejected() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}""")
            server.enqueue(rejected())
            server.enqueue(rejected())
            val pool = Pool("k1", "k2")
            val model = OpenAiVideos.create(VideoEndpoint(server.url("/v1").toString().trimEnd('/'), "", "sora-2", OkHttpClient(),
                nextKey = pool.next, keyLedger = pool.reject))

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** 直接把失败抛出来的调用:每把密钥最多试一次,池里没有别的可用密钥就把最后一次的异常原样抛回。 */
    @Test fun `failure based rotation tries each key once and rethrows the last failure`() = runTest {
        val pool = Pool("k1", "k2")
        val sent = mutableListOf<String?>()
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject) { key ->
                sent += key
                throw ModelError.Auth()
            }
        }.exceptionOrNull()

        assertTrue(error is ModelError.Auth)
        assertEquals(listOf("k1", "k2"), sent)
        assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
    }

    @Test fun `failure based rotation stops when retrying is no longer allowed`() = runTest {
        val pool = Pool("k1", "k2")
        var retried = false
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject, mayRetry = { retried }) { throw ModelError.RateLimited(null) }
        }.exceptionOrNull()

        assertTrue(error is ModelError.RateLimited)
        assertTrue(pool.rejected.isEmpty())
    }

    /**
     * 403 说「这个账号用不了这个模型」:多把 Key 常来自不同账号,这次请求换下一把(另一个账号可能开通了)就成功;
     * 第一把在池里不记账——它对别的模型照样能用。
     */
    @Test fun `403 model not available switches key for this request without marking it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody(
                """{"type":"error","error":{"type":"permission_error","message":"Request denied. Model not available for this organization."}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}""",
            ))
            // 和真池一样轮询:没被记账的那把还在池里
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = AnthropicModel(server.url("/").toString(), "", "claude-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertTrue("不该记账:$rejected", rejected.isEmpty())
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    /** 池里每把都没开通这个模型:每把试一次,报最后一个错误,都不记账。 */
    @Test fun `403 model not available on every key reports the last error without marking any`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(403).setBody(
                    """{"error":{"code":403,"message":"Your project does not have access to the model gemini-x.","status":"PERMISSION_DENIED"}}""",
                ))
            }
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 ModelNotAvailable,实际 $error", error is ModelError.ModelNotAvailable)
            assertTrue("不该记账:$rejected", rejected.isEmpty())
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Responses 的 429 说 `insufficient_quota` 是这把 Key 所属账号余额用完:冷却这把,换下一把重发。 */
    @Test fun `responses 429 insufficient quota cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody(
                """{"error":{"message":"You exceeded your current quota, please check your plan and billing details.","type":"insufficient_quota","code":"insufficient_quota"}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /**
     * Gemini 的 429 说这个账号在这个模型上的额度是零(limit: 0):额度按账号算,冷却这把换下一把;
     * 池里都一样时如实报成这个模型用不了,交给备援换模型。
     */
    @Test fun `gemini 429 zero quota for the model cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(429).setBody(
                    """{"error":{"code":429,"message":"Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-x","status":"RESOURCE_EXHAUSTED"}}""",
                ))
            }
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 ModelNotAvailable,实际 $error", error is ModelError.ModelNotAvailable)
            assertEquals(listOf("k1" to 429, "k2" to 429), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini 对失效 Key 回 HTTP 400 + API_KEY_INVALID:坏 Key 耗尽,换下一把健康 Key 重发并成功。 */
    @Test fun `gemini http 400 api key invalid exhausts that key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""))
            val pool = Pool("bad", "good")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            // 记账带上游原样的 400:池按 429 之外的状态同样把坏密钥标耗尽
            assertEquals(listOf("bad" to 400), pool.rejected)
            assertEquals(listOf("bad", "good"), (1..2).map { server.takeRequest().getHeader("x-goog-api-key") })
        } finally { server.shutdown() }
    }

    /** 普通的 400(参数写错)不是 Key 的事:立刻失败,既不耗尽 Key 也不换 Key 重发。 */
    @Test fun `gemini plain 400 fails without burning or rotating the key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"Invalid JSON payload received. Unknown name at 'contents'.","status":"INVALID_ARGUMENT"}}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 400 的失败,实际 $error", error is ModelError.Server && error.status == 400)
            assertTrue("不该记账:${pool.rejected}", pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini 图像、朗读共用同一套 400 API_KEY_INVALID 判定:坏 Key 耗尽,换下一把健康 Key 成功。 */
    @Test fun `gemini image and tts also treat http 400 api key invalid as a rejected key`() = runTest {
        val image = MockWebServer().also { it.start() }
        val tts = MockWebServer().also { it.start() }
        try {
            val invalidKey = {
                MockResponse().setResponseCode(400).setBody(
                    """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}""",
                )
            }
            val pool = Pool("bad", "good")
            image.enqueue(invalidKey())
            image.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
            ))
            GeminiImageModel(image.url("/").toString(), "", "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)
                .generate(ImageRequest("a cat"))

            val ttsPool = Pool("bad", "good")
            tts.enqueue(invalidKey())
            tts.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"aGVsbG8="}}]}}]}""",
            ))
            GeminiTtsModel(tts.url("/").toString(), "", "m", TtsCapabilities(), OkHttpClient(),
                keySupplier = ttsPool.next, keyLedger = ttsPool.reject)
                .synthesize(TtsRequest("hi", "Kore"))

            // 失败式轮换把 Auth 报成 401(池按它标耗尽),坏的那把换掉、好的一把成功
            assertEquals(listOf("bad" to 401), pool.rejected)
            assertEquals(listOf("bad" to 401), ttsPool.rejected)
            assertEquals(2, image.requestCount)
            assertEquals(2, tts.requestCount)
        } finally {
            image.shutdown()
            tts.shutdown()
        }
    }
}
