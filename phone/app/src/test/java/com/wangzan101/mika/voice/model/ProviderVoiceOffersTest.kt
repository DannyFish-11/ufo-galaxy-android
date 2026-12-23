package com.wangzan101.mika.voice.model

import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderVoiceOffersTest {
    private fun provider(kind: ProviderConfig.Kind, baseUrl: String, id: String = "p1") =
        Provider(id = id, name = "Acct", kind = kind, baseUrl = baseUrl)

    @Test fun `official openai account offers transcription, speech and realtime`() {
        val offers = ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1"))
        assertEquals(setOf(VoiceCapability.STT, VoiceCapability.TTS, VoiceCapability.REALTIME), offers.flatMap { it.capabilities }.toSet())
        assertTrue(offers.all { it.serviceId == "provider:p1" })
        assertEquals(SttProtocol.AudioTranscriptions, offers.single { it.stt != null }.stt?.protocol)
        assertEquals(TtsProtocol.OpenAiRealtimeSpeech, offers.single { it.tts != null }.tts?.protocol)
        assertEquals(RealtimeProtocol.OpenAiRealtime, offers.single { it.realtime != null }.realtime?.protocol)
    }

    @Test fun `gemini account offers inline recognition, tts and live realtime`() {
        val offers = ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com"))
        assertEquals(SttProtocol.GeminiInline, offers.single { it.stt != null }.stt?.protocol)
        assertEquals("gemini-flash-latest", offers.single { it.stt != null }.id)
        assertTrue(offers.filter { it.tts != null }.all { it.tts?.protocol == TtsProtocol.GeminiTts })
        assertEquals(RealtimeProtocol.GeminiLive, offers.single { it.realtime != null }.realtime?.protocol)
        assertEquals("gemini-3.8-live", offers.single { it.realtime != null }.id)
    }

    @Test fun `unknown hosts and chat-only kinds offer nothing`() {
        assertEquals(emptyList<VoiceModel>(), ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://relay.example.com/v1")))
        assertEquals(emptyList<VoiceModel>(), ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.Anthropic, "https://api.anthropic.com")))
        assertEquals(emptyList<VoiceModel>(), ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.ChatGpt, "https://api.openai.com/v1")))
        assertEquals(emptyList<VoiceModel>(), ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "http://api.openai.com/v1")))
    }

    @Test fun `every vendor declaring a chat account is offered on that account`() {
        val kinds = mapOf("generativelanguage.googleapis.com" to ProviderConfig.Kind.Gemini)
        VoiceVendors.all.forEach { vendor ->
            vendor.chatAccounts.forEach { link ->
                val p = provider(kinds[link.host] ?: ProviderConfig.Kind.OpenAiCompat, "https://${link.host}${link.pathPrefix.ifEmpty { "/" }}v1")
                val expected = vendor.models(link.variant ?: vendor.id).map { it.id }
                assertTrue("${vendor.id} @ ${link.host}", ProviderVoiceOffers.offers(p).map { it.id }.containsAll(expected))
            }
        }
    }

    @Test fun `text presets sharing a key with a voice vendor offer its voice models`() {
        val bailian = ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertTrue(bailian.any { it.stt?.protocol == SttProtocol.BailianStreaming && it.stt?.region == "Beijing" })
        assertTrue(bailian.any { it.tts?.protocol == TtsProtocol.BailianQwenTts && it.tts?.endpoint == VoiceVendors.QWEN_TTS_BEIJING })
        val intl = ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"))
        assertTrue(intl.any { it.tts?.endpoint == VoiceVendors.QWEN_TTS_SINGAPORE })
        val tokenPlan = ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1"))
        assertEquals(VoiceVendors.TOKEN_PLAN_ASR, tokenPlan.single().id)
        assertEquals(SttProtocol.BailianQwenAsr, tokenPlan.single().stt?.protocol)
        val siliconFlow = ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://api.siliconflow.cn/v1"))
        assertEquals(setOf(VoiceCapability.STT, VoiceCapability.TTS), siliconFlow.flatMap { it.capabilities }.toSet())
        assertTrue(ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/paas/v4")).isNotEmpty())
        assertTrue(ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://api.minimax.cn/v1")).any { it.tts?.endpoint == VoiceVendors.MINIMAX_CN })
        // 同一主机的另一套 Key(智谱 Coding Plan)、Key 不通用的(火山方舟)不借
        assertTrue(ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/coding/paas/v4")).isEmpty())
        assertTrue(ProviderVoiceOffers.offers(provider(ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/v3")).isEmpty())
    }

    @Test fun `an adopted offer uses the chat account key without configuring it again`() {
        val store = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val p = provider(ProviderConfig.Kind.OpenAiCompat, "https://dashscope.aliyuncs.com/compatible-mode/v1")
        val offer = ProviderVoiceOffers.offers(p).first { it.tts != null }
        val ref = ProviderVoiceOffers.adopt(store, p, offer, VoiceCapability.TTS)
        val source = object : VoiceProviderAccountSource {
            override fun provider(id: String) = p.takeIf { it.id == id }
            override fun activeApiKey(id: String) = "sk-text"
            override fun hasKey(id: String) = true
            override fun keyRevision(id: String) = 0L
            override fun headers(provider: Provider) = emptyMap<String, String>()
        }
        val owned = object : VoiceOwnedAccountSource {
            override fun read(secretId: String): VoiceCredentials? = null
            override fun credentialsConfigured(secretId: String) = false
            override fun configurationToken(secretId: String) = ""
        }
        val snapshot = store.state.value
        val service = snapshot.services.single { it.id == ref.serviceId }
        val resolved = VoiceAccountResolver(source, owned).resolve(service, snapshot.models.single { it.serviceId == ref.serviceId && it.id == ref.modelId })
        assertEquals("sk-text", resolved.account.credentials.apiKey)
        assertEquals(TtsProtocol.BailianQwenTts, resolved.model.tts?.protocol)
    }

    @Test fun `adopt adds the provider service and model once and keeps existing bindings`() {
        val store = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val p = provider(ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1")
        val offer = ProviderVoiceOffers.offers(p).first { it.tts != null }
        val ref = ProviderVoiceOffers.adopt(store, p, offer, VoiceCapability.TTS)
        assertEquals(VoiceModelRef("provider:p1", offer.id, VoiceCapability.TTS), ref)
        val service = store.state.value.services.single { it.id == "provider:p1" }
        assertEquals(VoiceAccount.ExistingProvider("p1"), service.account)
        assertEquals("Acct", service.name)
        ProviderVoiceOffers.adopt(store, p, offer, VoiceCapability.TTS)
        assertEquals(1, store.state.value.models.count { it.serviceId == "provider:p1" && it.id == offer.id })
    }

    @Test fun `offers already in the catalog are not offered again`() {
        val store = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val p = provider(ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com")
        val stt = ProviderVoiceOffers.offers(p).single { it.stt != null }
        ProviderVoiceOffers.adopt(store, p, stt, VoiceCapability.STT)
        val pending = ProviderVoiceOffers.pending(listOf(p), store.state.value)
        assertTrue(pending.none { it.model.id == stt.id && it.model.stt != null })
        assertTrue(pending.any { it.model.tts != null && it.provider.id == "p1" })
    }

    @Test fun `deleting owned service preserves adopted provider offers`() {
        val store = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val p = provider(ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1")
        val offer = ProviderVoiceOffers.offers(p).first { it.tts != null }
        ProviderVoiceOffers.adopt(store, p, offer, VoiceCapability.TTS)
        val providerModels = store.state.value.models.filter { it.serviceId == "provider:p1" }
        store.upsertService(VoiceService("owned", "Owned", VoiceAccount.VoiceOwned("owned-secret")))

        assertTrue(VoiceAccountManager(store, testCredentialStore()).deleteVoiceService("owned"))
        assertTrue(store.state.value.services.any { it.id == "provider:p1" })
        assertEquals(providerModels, store.state.value.models.filter { it.serviceId == "provider:p1" })
        val pending = ProviderVoiceOffers.pending(listOf(p), store.state.value)
        assertTrue(pending.none { it.model.id == offer.id && it.model.tts != null })
    }
}
