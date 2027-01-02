package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ImageCapabilities
import com.wangzan101.mika.core.model.KeyPoolManager
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.TtsCapabilities
import com.wangzan101.mika.core.model.decision.DecisionConfig
import com.wangzan101.mika.core.model.decision.DecisionProtocol
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

/**
 * 服务商存着多把 Key(逗号/换行连起来)时,借它密钥的每条路都只发池里的一把,
 * 绝不把整串当成一把放进请求头;被拒的那把记账,下次请求换下一把。
 */
class KeyPoolSingleKeyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** 一段最短的 RIFF/WAVE(44 字节头 + 4 字节采样),朗读适配器按文件头认音频。 */
    private val WAV = buildString {
        append("RIFF")
        append(0x2C.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append("WAVEfmt ")
        append(0x10.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x01.toChar()); append(0x00.toChar()); append(0x01.toChar()); append(0x00.toChar())
        append(0xC0.toChar()); append(0x5D.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x80.toChar()); append(0xBB.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x02.toChar()); append(0x00.toChar()); append(0x10.toChar()); append(0x00.toChar())
        append("data")
        append(0x04.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x01.toChar()); append(0x00.toChar()); append(0x02.toChar()); append(0x00.toChar())
    }.toByteArray(Charsets.ISO_8859_1)
    private val none = com.wangzan101.mika.core.model.Capabilities(
        toolCalls = false, vision = false, contextTokens = 64_000, reasoning = false,
    )

    /** 每个用例一个独立的目录:ProviderStore 会把服务商和用途写进文件,共用目录会让上一个用例的选择漏到下一个。 */
    private fun store() = ProviderStore(tmp.newFolder(), AesGcmKeyCipher { aes }, userAgent = "Galaxy/1.2.3")

    private fun connected(
        s: ProviderStore, name: String, kind: ProviderConfig.Kind, baseUrl: String, keys: String,
        models: List<ListedModel> = emptyList(),
    ): Provider {
        val p = s.connect(name, kind, baseUrl, keys, models)
        KeyPoolManager.shared.reset(p.id)
        return p
    }

    /** 每次请求前现取的那把密钥:只可能是池里的一把,不是连起来的整串。 */
    @Test fun keyRotationHandsOutOnePooledKeyAtATime() {
        val s = store()
        val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k1, k2\nk3")
        val pool = s.keyRotation(p.id)!!

        val handed = (1..6).map { pool.nextKey() }
        assertEquals(setOf("k1", "k2", "k3"), handed.toSet())
        assertFalse(handed.any { ',' in it!! || '\n' in it })

        // 被拒的密钥记进池里,后面不会再轮到它
        pool.keyLedger.rejected("k1", null, 401)
        pool.keyLedger.rejected("k2", 60_000L, 429)
        assertEquals("k3", pool.nextKey())
        assertEquals(setOf("k3"), (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet())
    }

    @Test fun keyRotationIsNullWithoutAStoredKey() {
        val s = store()
        val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "")
        assertNull(s.keyRotation(p.id))
    }

    /** 图片、朗读建出来的模型真发一次请求:请求头里只放池里的一把,不是逗号连起来的整串。 */
    @Test fun providerBackedModelsNeverPutTheJoinedKeyListOnTheWire() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = store()
            val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString().trimEnd('/'), "k1, k2")
            val png = java.util.Base64.getEncoder().encodeToString(java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
            ))

            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"b64_json":"$png"}]}"""))
            s.imageModel(ImageChoice(p.id, "image-model", ImageProtocol.OpenAiImages), ImageCapabilities(true))!!
                .generate(com.wangzan101.mika.core.model.ImageRequest("a cat"))
            val imageKey = server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            assertTrue(imageKey, imageKey in listOf("Bearer k1", "Bearer k2"))

            server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(WAV)))
            s.ttsModel(VoiceChoice(p.id, "tts-1", TtsProtocol.OpenAiSpeech), TtsCapabilities(voices = setOf("alloy")))!!
                .synthesize(com.wangzan101.mika.core.model.TtsRequest("hi", "alloy"))
            val ttsKey = server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            assertTrue(ttsKey, ttsKey in listOf("Bearer k1", "Bearer k2"))
        } finally { server.shutdown() }
    }

    /** 额度查询、列模型、试调用、决策模型借用的 Key 都只取一把。 */
    @Test fun singleKeySitesNeverReturnTheJoinedKeyList() {
        val s = store()
        val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1,AIza-2", listOf(ListedModel("gemini-2.5-flash")))
        assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

        assertEquals("AIza-1", s.geminiDeveloperApiKey())
        val revision = s.providerKeyRevisions.value.getValue(p.id)
        assertEquals("AIza-1", s.allowanceKey(s.provider(p.id)!!, revision))
        assertEquals(listOf("AIza-1", "AIza-2"), s.providerKeys(p.id))
    }

    /** 搜索接地的请求头里只放池里的一把,被拒的那把记账后换下一把。 */
    @Test fun groundingSearchSendsOneKeyAndRotatesOnRejection() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = store()
            val base = server.url("/").toString().trimEnd('/')
            val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, base, "gk1,gk2", listOf(ListedModel("gemini-2.5-flash")))
            assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))
            s.setProviderHeaders(p.id, listOf(ProviderHttpHeader("X-Gateway", "Key {{apiKey}}")))

            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"text":"Sunny."}]},"groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/wx","title":"Tokyo"}}]}}]}""",
            ))

            val search = s.googleGroundingSearch()
            assertNotNull("搜索接地没建出来", search)
            val result = search!!.search("tokyo weather", 3)

            assertTrue("期望成功,实际 $result", result is com.wangzan101.mika.core.search.WebSearchResult.Success)
            // 先取到哪一把看池里的轮询,不在本用例里钉死顺序:要的是两次请求各用池里不同的一把,而不是整串
            val sent = (1..2).map {
                val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                val key = request.getHeader("x-goog-api-key")
                assertEquals("Key $key", request.getHeader("X-Gateway"))
                key
            }
            assertTrue("请求头里出现了连起来的整串:$sent", sent.all { it == "gk1" || it == "gk2" })
            assertEquals("两次请求用了同一把:$sent", 2, sent.distinct().size)
            // 429 是限流:被拒的那把进冷却,池里只剩另一把
            assertEquals(1, (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet().size)
        } finally { server.shutdown() }
    }

    /** 决策模型没自己填 Key 时借用 Gemini 服务商的密钥池:每次现取一把,不会把整串发出去。 */
    @Test fun decisionModelBorrowsOneKeyFromTheGeminiPool() {
        val s = store()
        val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1,AIza-2", listOf(ListedModel("gemini-2.5-flash")))
        assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

        val pool = s.geminiDeveloperKeyRotation()!!
        assertEquals(setOf("AIza-1", "AIza-2"), (1..4).map { pool.nextKey() }.toSet())
    }

    /** 决策模型自己填的 Key 也可能是逗号连起来的几把:每次只发一把,被拒的那把记账后换下一把。 */
    @Test fun decisionModelSendsOneExplicitKeyAndRotatesOnRejection() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            val s = DecisionSettings(tmp.newFolder(), AesGcmKeyCipher { aes })
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
                protocol = DecisionProtocol.Google,
            )
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":401}}"""))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"model":"gemini-decision-1","answers":{"choice":{"type":"choice","choice":"a","probabilities":{"a":0.9,"b":0.1}}}}""",
            ))

            s.testModel(cfg, "AIza-e1,AIza-e2").choose(JsonPrimitive("hi"), "Pick", mapOf("a" to "A", "b" to "B"), null)

            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertTrue("请求头里出现了连起来的整串:$sent", sent.all { it == "AIza-e1" || it == "AIza-e2" })
            assertEquals("两次请求用了同一把:$sent", 2, sent.distinct().size)
        } finally { server.shutdown() }
    }
}
