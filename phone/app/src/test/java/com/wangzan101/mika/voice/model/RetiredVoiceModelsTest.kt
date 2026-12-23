package com.wangzan101.mika.voice.model

import com.wangzan101.mika.calls.OpenAiCallProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RetiredVoiceModelsTest {
    private val openAi = RetiredVoiceModels.OPENAI_HOST

    @Test
    fun `retired OpenAI ids map to their replacement and everything else stays`() {
        for (old in listOf("gpt-4o-transcribe", "gpt-4o-mini-transcribe", "whisper-1")) {
            assertEquals("gpt-transcribe", RetiredVoiceModels.current(openAi, VoiceCapability.STT, old))
        }
        assertEquals("gpt-realtime-2.1", RetiredVoiceModels.current(openAi, VoiceCapability.REALTIME, "gpt-realtime"))
        assertEquals("gpt-realtime-2.1-mini", RetiredVoiceModels.current(openAi, VoiceCapability.REALTIME, "gpt-realtime-mini"))
        // /audio/speech 的朗读模型换到 Realtime 朗读
        for (old in listOf("gpt-4o-mini-tts", "tts-1", "tts-1-hd")) {
            val retirement = RetiredVoiceModels.retirement(openAi, VoiceCapability.TTS, old)!!
            assertEquals("gpt-realtime-2.1-mini", retirement.to)
            assertEquals(TtsProtocol.OpenAiRealtimeSpeech, retirement.ttsProtocol)
        }
        // 不认识的 id、别家主机:原样
        assertEquals("my-asr", RetiredVoiceModels.current(openAi, VoiceCapability.STT, "my-asr"))
        assertEquals("whisper-1", RetiredVoiceModels.current("localhost", VoiceCapability.STT, "whisper-1"))
        assertNull(RetiredVoiceModels.replacement("relay.example.com", VoiceCapability.TTS, "tts-1"))
    }

    @Test
    fun `realtime url swaps a retired model only on the OpenAI host`() {
        assertEquals("https://api.openai.com/v1/realtime?model=gpt-realtime-2.1",
            OpenAiCallProtocol.url(OpenAiCallProtocol.ENDPOINT, "gpt-realtime").toString())
        assertEquals("https://relay.example.com/v1/realtime?model=gpt-realtime",
            OpenAiCallProtocol.url("wss://relay.example.com/v1/realtime", "gpt-realtime").toString())
    }

    @Test
    fun `catalog load renames retired OpenAI models with their selections and keeps the rest`() {
        val backend = object : VoiceCatalogBackend {
            var value: String? = null
            override fun read() = value
            override fun write(value: String): Boolean { this.value = value; return true }
        }
        val store = VoiceCatalogStore(backend)
        val preset = VoiceService("openai", "OpenAI", VoiceAccount.VoiceOwned("preset:openai"))
        val account = VoiceService("provider:p1", "OpenAI chat", VoiceAccount.ExistingProvider("p1"))
        val relay = VoiceService("provider:p2", "Relay", VoiceAccount.ExistingProvider("p2"))
        listOf(preset, account, relay).forEach(store::upsertService)
        val stt = SttBinding(SttProtocol.AudioTranscriptions, endpoint = "https://api.openai.com/v1")
        store.upsertModel(VoiceModel("openai", "whisper-1", "whisper-1", stt = stt))
        store.upsertModel(VoiceModel("openai", "gpt-4o-mini-transcribe", "gpt-4o-mini-transcribe", stt = stt))
        store.upsertModel(VoiceModel("openai", "gpt-4o-mini-tts", "gpt-4o-mini-tts", tts = TtsBinding(TtsProtocol.OpenAiSpeech)))
        store.upsertModel(VoiceModel("provider:p1", "gpt-4o-transcribe", "My listen", stt = SttBinding(SttProtocol.AudioTranscriptions)))
        store.upsertModel(VoiceModel("provider:p1", "gpt-realtime", "gpt-realtime", realtime = RealtimeBinding(RealtimeProtocol.OpenAiRealtime)))
        store.upsertModel(VoiceModel("provider:p2", "whisper-1", "whisper-1", stt = SttBinding(SttProtocol.AudioTranscriptions)))
        val oldStt = VoiceModelRef("provider:p1", "gpt-4o-transcribe", VoiceCapability.STT)
        val oldRt = VoiceModelRef("provider:p1", "gpt-realtime", VoiceCapability.REALTIME)
        store.setSttSelection(SttSelection.Model(oldStt))
        store.setFallback(VoiceCapability.STT, 0, VoiceModelRef("openai", "whisper-1", VoiceCapability.STT))
        store.setRealtimeSelection(oldRt)
        store.markVerification(oldRt, VoiceVerification.Verified)

        val bases = mapOf("p1" to "https://api.openai.com/v1", "p2" to "https://relay.example.com/v1")
        store.retireModels(bases::get)

        val ids = store.state.value.models.map { it.serviceId to it.id }
        assertEquals(listOf(
            "openai" to "gpt-transcribe", "openai" to "gpt-4o-mini-tts",
            "provider:p1" to "gpt-transcribe", "provider:p1" to "gpt-realtime-2.1",
            "provider:p2" to "whisper-1",
        ), ids)
        assertEquals("My listen", store.state.value.models[2].displayName)
        assertEquals("gpt-transcribe", store.state.value.models[0].displayName)
        val newRt = oldRt.copy(modelId = "gpt-realtime-2.1")
        val s = store.state.value.selections
        assertEquals(SttSelection.Model(oldStt.copy(modelId = "gpt-transcribe")), s.stt)
        assertEquals(listOf(VoiceModelRef("openai", "gpt-transcribe", VoiceCapability.STT)), s.sttFallbacks)
        assertEquals(newRt, s.realtime)
        assertEquals(VoiceVerification.Verified, store.verification(newRt))
        // 存下来了:重新打开还是新 id
        assertEquals(ids, VoiceCatalogStore(backend).state.value.models.map { it.serviceId to it.id })
    }

    @Test
    fun `saved OpenAI speech models move to realtime read-aloud and merge into an existing realtime model`() {
        val backend = memoryBackend()
        val store = VoiceCatalogStore(backend)
        store.upsertService(VoiceService("openai", "OpenAI", VoiceAccount.VoiceOwned("preset:openai")))
        store.upsertService(VoiceService("provider:p1", "OpenAI chat", VoiceAccount.ExistingProvider("p1")))
        store.upsertService(VoiceService("provider:p2", "Relay", VoiceAccount.ExistingProvider("p2")))
        val speech = TtsBinding(TtsProtocol.OpenAiSpeech, "https://api.openai.com/v1", voice = "nova",
            voices = VoiceVoices.tts(TtsProtocol.OpenAiSpeech))
        store.upsertModel(VoiceModel("openai", "gpt-4o-mini-tts", "gpt-4o-mini-tts", tts = speech))
        store.upsertModel(VoiceModel("openai", "tts-1", "tts-1", tts = speech.copy(voice = "coral")))
        // 聊天账号下已有实时模型 gpt-realtime-mini(也要换成 gpt-realtime-2.1-mini),朗读模型并进去
        store.upsertModel(VoiceModel("provider:p1", "gpt-realtime-mini", "gpt-realtime-mini",
            realtime = RealtimeBinding(RealtimeProtocol.OpenAiRealtime)))
        store.upsertModel(VoiceModel("provider:p1", "gpt-4o-mini-tts", "gpt-4o-mini-tts", tts = TtsBinding(TtsProtocol.OpenAiSpeech)))
        store.upsertModel(VoiceModel("provider:p2", "tts-1", "tts-1", tts = TtsBinding(TtsProtocol.OpenAiSpeech)))
        val picked = VoiceModelRef("openai", "gpt-4o-mini-tts", VoiceCapability.TTS)
        store.setTtsSelection(picked)
        store.setFallback(VoiceCapability.TTS, 0, VoiceModelRef("provider:p1", "gpt-4o-mini-tts", VoiceCapability.TTS))
        val bases = mapOf("p1" to "https://api.openai.com/v1", "p2" to "https://relay.example.com/v1")

        store.retireModels(bases::get)

        val state = store.state.value
        assertEquals(listOf(
            "openai" to "gpt-realtime-2.1-mini",
            "provider:p1" to "gpt-realtime-2.1-mini",
            "provider:p2" to "tts-1",
        ), state.models.map { it.serviceId to it.id })
        val moved = state.models[0].tts!!
        assertEquals(TtsProtocol.OpenAiRealtimeSpeech, moved.protocol)
        assertEquals(OpenAiCallProtocol.ENDPOINT, moved.endpoint)
        // nova 只有 /audio/speech 有,换成 Realtime 的默认声音
        assertEquals(OpenAiCallProtocol.VOICE, moved.voice)
        assertEquals(OpenAiCallProtocol.SPEECH_VOICES, moved.voices)
        val merged = state.models[1]
        assertEquals(RealtimeProtocol.OpenAiRealtime, merged.realtime?.protocol)
        assertEquals(TtsProtocol.OpenAiRealtimeSpeech, merged.tts?.protocol)
        assertEquals(picked.copy(modelId = "gpt-realtime-2.1-mini"), state.selections.tts)
        assertEquals(listOf(VoiceModelRef("provider:p1", "gpt-realtime-2.1-mini", VoiceCapability.TTS)), state.selections.ttsFallbacks)
        // 中转站上同名模型不动;存下来了
        assertEquals(TtsProtocol.OpenAiSpeech, state.models[2].tts?.protocol)
        assertEquals(state.models, VoiceCatalogStore(backend).state.value.models)
        assertTrue(state.shutDownNotice.isEmpty())
    }

    @Test
    fun `a shut-down model without a replacement leaves the catalog on its date and read-aloud falls back to system`() {
        val backend = memoryBackend()
        val store = VoiceCatalogStore(backend)
        store.upsertService(VoiceService("openai", "OpenAI", VoiceAccount.VoiceOwned("preset:openai")))
        store.upsertService(VoiceService("provider:p2", "Relay", VoiceAccount.ExistingProvider("p2")))
        val binding = TtsBinding(TtsProtocol.OpenAiSpeech, "https://api.openai.com/v1")
        store.upsertModel(VoiceModel("openai", "old-tts", "old-tts", tts = binding))
        store.upsertModel(VoiceModel("provider:p2", "old-tts", "old-tts", tts = TtsBinding(TtsProtocol.OpenAiSpeech)))
        val picked = VoiceModelRef("openai", "old-tts", VoiceCapability.TTS)
        store.setTtsSelection(picked)
        val bases = mapOf("p2" to "https://relay.example.com/v1")
        val shutdowns = listOf(RetiredVoiceModels.Shutdown(openAi, VoiceCapability.TTS, setOf("old-tts"), SHUTDOWN))

        // 下线日之前什么都不动
        store.retireModels(bases::get, today = SHUTDOWN.minusDays(1), shutdowns = shutdowns)
        assertEquals(picked, store.state.value.selections.tts)
        assertEquals(2, store.state.value.models.size)

        store.retireModels(bases::get, today = SHUTDOWN, shutdowns = shutdowns)
        val state = store.state.value
        // 只去掉 OpenAI 主机上的;中转站上同名模型照常
        assertEquals(listOf("provider:p2" to "old-tts"), state.models.map { it.serviceId to it.id })
        assertEquals(TtsSelectionController.SYSTEM_TTS_REF, state.selections.tts)
        assertEquals(listOf("old-tts"), state.shutDownNotice)
        store.clearShutDownNotice()
        assertTrue(VoiceCatalogStore(backend).state.value.shutDownNotice.isEmpty())
    }

    @Test
    fun `OpenAI presets and chat-account offers read aloud through realtime`() {
        val tts = VoiceVendors.byId("openai")!!.models("openai").single { it.tts != null }
        assertEquals("gpt-realtime-2.1-mini", tts.id)
        assertEquals(TtsProtocol.OpenAiRealtimeSpeech, tts.tts?.protocol)
    }

    private fun memoryBackend() = object : VoiceCatalogBackend {
        var value: String? = null
        override fun read() = value
        override fun write(value: String): Boolean { this.value = value; return true }
    }

    private companion object {
        val SHUTDOWN: LocalDate = LocalDate.of(2027, 1, 6)
    }
}
