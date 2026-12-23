package com.wangzan101.mika.ui

import com.wangzan101.mika.core.model.decision.DecisionChoice
import com.wangzan101.mika.core.model.decision.DecisionConfig
import com.wangzan101.mika.core.model.decision.DecisionModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import com.wangzan101.mika.settings.AesGcmKeyCipher
import com.wangzan101.mika.settings.DecisionSettings
import com.wangzan101.mika.settings.ProviderKeyRotation
import com.wangzan101.mika.settings.ui.JevKeyInput
import com.wangzan101.mika.settings.ui.JevPreset
import com.wangzan101.mika.settings.ui.testDecisionConnection

class JevSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun connectionProbeOnlySendsTheFixedSyntheticInputAndChecksItsAnswer() = runTest {
        var called = false
        val model = DecisionModel { state, instructions, options, applicability ->
            called = true
            assertEquals(JsonPrimitive("Hello!"), state)
            assertEquals("Classify this synthetic test message.", instructions)
            assertEquals(mapOf("greeting" to "A greeting", "other" to "Anything else"), options)
            assertNull(applicability)
            DecisionChoice("greeting", 0.9)
        }
        assertTrue(testDecisionConnection(model))
        assertTrue(called)
        assertFalse(testDecisionConnection(DecisionModel { _, _, _, _ -> DecisionChoice("other", 0.9) }))
    }

    @Test fun presetsKeepExactProviderModelIdentifiersAndRecognizeCustomConfiguration() {
        assertEquals(JevPreset.Google, JevPreset.entries.first())
        assertEquals(JevPreset.Google, JevPreset.of(DecisionConfig()))
        assertEquals(JevPreset.TypeSafe, JevPreset.of(DecisionConfig(endpoint = DecisionConfig.TYPE_SAFE_ENDPOINT,
            model = DecisionConfig.TYPE_SAFE_MODEL)))
        assertEquals(JevPreset.OpenRouter, JevPreset.of(DecisionConfig(endpoint = DecisionConfig.OPEN_ROUTER_ENDPOINT,
            model = DecisionConfig.OPEN_ROUTER_MODEL)))
        // 双字段都匹配 → 命中新预设
        assertEquals(JevPreset.AliyunTokenPlan, JevPreset.of(DecisionConfig(
            endpoint = DecisionConfig.ALIYUN_TOKEN_PLAN_ENDPOINT,
            model = DecisionConfig.ALIYUN_TOKEN_PLAN_MODEL)))
        // 只换端点（模型仍为默认 Google 模型）→ 回落 Custom
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(
            endpoint = DecisionConfig.ALIYUN_TOKEN_PLAN_ENDPOINT)))
        // 只换模型（端点仍为默认 Google 端点）→ 回落 Custom
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(
            model = DecisionConfig.ALIYUN_TOKEN_PLAN_MODEL)))
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(endpoint = "https://example.com/v1/systemone")))
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(model = "custom-model")))
    }

    @Test fun aliyunTokenPlanSitsBeforeCustomAndHasValidEndpoint() {
        assertEquals(
            listOf(JevPreset.Google, JevPreset.TypeSafe, JevPreset.OpenRouter, JevPreset.AliyunTokenPlan, JevPreset.Custom),
            JevPreset.entries,
        )
        assertTrue(DecisionConfig.isValidEndpoint(DecisionConfig.ALIYUN_TOKEN_PLAN_ENDPOINT))
    }

    /**
     * Google 预设下没存显式 Key:框里展示的是从 Gemini 服务商借来的 Key,但点保存/测试交出去的是空串,
     * 这样存的才是「空显式 Key + 运行时按密钥池轮换」;用户一改输入框就变成显式 Key。
     */
    @Test fun borrowedGeminiKeyIsShownButOnlyAnExplicitKeyIsSubmitted() {
        // storedGeminiApiKey 给的是服务商存的那一把(和服务商池里现取的同一把)
        val s = DecisionSettings(tmp.root, AesGcmKeyCipher { aes }) { " AIza-1 " }
        val start = JevKeyInput.atStart(s)
        assertTrue(start.borrowed)
        assertEquals("AIza-1", start.text)
        assertEquals("", start.explicit)

        // 借用态下 canTest / canSave 都允许(空显式 Key 由服务商的 Key 兜底)
        val google = DecisionConfig(enabled = true)
        assertTrue(s.canTest(google, start.explicit))
        assertTrue(s.canSave(google, start.explicit))

        // 用户手填就转成显式 Key
        val typed = start.typed("AIza-explicit")
        assertFalse(typed.borrowed)
        assertEquals("AIza-explicit", typed.explicit)

        // 切走再切回 Google:清空过就重新借用
        assertEquals("", start.endpointChanged().explicit)
        val back = JevKeyInput.onGooglePreset(start.endpointChanged(), "AIza-1", endpointChanged = true)
        assertTrue(back.borrowed)
        assertEquals("AIza-1", back.text)

        // 换别的预设清空
        val other = JevKeyInput.onOtherPreset(start, endpointChanged = true)
        assertEquals("", other.text)
        assertFalse(other.borrowed)

        // 存完后:存的是空显式 Key 的 Google 预设 → 仍借用
        assertTrue(JevKeyInput.afterSave("", savedIsGoogle = true, storedGemini = "AIza-1").borrowed)
        assertFalse(JevKeyInput.afterSave("AIza-explicit", savedIsGoogle = true, storedGemini = "x").borrowed)
    }

    /**
     * 借用态下点保存存的是空显式 Key:重新载入后仍能从服务商的多个 Key 轮换,
     * 建出来的模型按池里每次现取一把,不会把连起来的整串当成一把。
     */
    @Test fun borrowedGeminiSaveRoundTripsToARotatingKeyPool() = runBlocking {
        MockWebServer().use { server ->
            val s = DecisionSettings(
                tmp.root, AesGcmKeyCipher { aes },
                geminiKeyProvider = { "AIza-1" },
            )
            val start = JevKeyInput.atStart(s)
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
            )
            assertTrue(JevKeyInput.atStart(s).borrowed)

            // 页面存的是空显式 Key
            s.save(cfg, start.explicit)
            assertEquals("", s.apiKey())
            assertTrue(s.canSave(cfg.copy(enabled = false), ""))

            // 运行时按池轮换:两个请求各用池里不同的一把
            val keys = ArrayDeque(listOf("AIza-1", "AIza-2"))
            val rotation = ProviderKeyRotation(nextKey = { keys.removeFirstOrNull() }, keyLedger = { _, _, _ -> })
            val runtime = DecisionSettings(
                tmp.root, AesGcmKeyCipher { aes },
                geminiKeyRotation = { rotation },
                geminiKeyProvider = { "AIza-1" },
            )
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                    """{"answers":{"choice":{"type":"choice","choice":"greeting","probabilities":{"greeting":0.9,"other":0.1}}}}""",
                ))
                runtime.testModel(cfg, "").choose(
                    JsonPrimitive("Hello!"), "Classify", mapOf("greeting" to "g", "other" to "o"), null,
                )
            }
            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertEquals(listOf("AIza-1", "AIza-2"), sent)
        }
    }

    /**
     * 自己填的几把 Key(两种协议都一样)按池轮换,和服务商的池同一套状态:被拒的那把报给设置页,
     * 「重新启用」放回;用成功的那把不算被拒绝。
     */
    @Test fun explicitKeysShareThePoolStateAndCanBeEnabledAgain() = runBlocking {
        MockWebServer().use { server ->
            val s = DecisionSettings(tmp.root, AesGcmKeyCipher { aes })
            val cfg = DecisionConfig(enabled = true, endpoint = server.url("/v1/systemone").toString(), model = "jev-1.14.0")
            s.save(cfg, "jev-bad,jev-good")
            assertEquals(listOf("jev-bad", "jev-good"), s.explicitKeys())

            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                """{"answers":{"choice":{"type":"choice","choice":"greeting","probabilities":{"greeting":0.9,"other":0.1}}}}""",
            ))
            val choice = s.createModel()!!.choose(JsonPrimitive("Hello!"), "Classify", mapOf("greeting" to "g", "other" to "o"), null)
            assertEquals("greeting", choice.choice)
            assertEquals(listOf("Bearer jev-bad", "Bearer jev-good"), (1..2).map {
                server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            })
            assertEquals(setOf("jev-bad"), s.rejectedKeys.first())

            s.reactivateKeys()
            assertEquals(emptySet<String>(), s.rejectedKeys.first())
        }
    }
}
