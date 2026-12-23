package com.wangzan101.mika.voice.model

import android.content.ContextWrapper
import com.wangzan101.mika.core.model.TtsCapabilities
import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.voice.model.adapters.VendorTtsAdapter
import com.wangzan101.mika.voice.vendors.VendorHttp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ChatCompletionsAudioTtsTest {
    private val server = MockWebServer().apply { start() }
    private val samples = ShortArray(240) { (it * 100 - 12_000).toShort() }

    @After fun stop() = server.shutdown()

    private fun audioReply() = MockResponse().setHeader("Content-Type", "application/json").setBody(
        """{"choices":[{"index":0,"message":{"role":"assistant","content":"",""" +
            """"audio":{"data":"${Base64.getEncoder().encodeToString(Pcm16.wav(Pcm16.toBytes(samples), 24_000))}"}}}]}""",
    )

    private fun resolved(binding: TtsBinding, account: ResolvedAccount) = ResolvedVoiceModel(
        service = VoiceService("mimo", "Xiaomi MiMo", VoiceAccount.None),
        model = VoiceModel("mimo", VoiceVendors.MIMO_TTS, "MiMo", tts = binding),
        account = account,
        configurationFingerprint = "test",
    )

    private fun speak(model: ResolvedVoiceModel, request: TtsRequest) = runBlocking {
        VendorTtsAdapter(TtsProtocol.ChatCompletionsAudio).create(ContextWrapper(null), model, TtsCapabilities()).synthesize(request)
    }

    @Test fun `text goes in an assistant message with voice and wav format, base64 reply decodes to audio`() {
        server.enqueue(audioReply())
        val binding = TtsBinding(TtsProtocol.ChatCompletionsAudio, server.url("/v1").toString(), voice = "冰糖")
        val response = speak(resolved(binding, ResolvedAccount.VoiceOwned("s", VoiceCredentials(apiKey = "mimo-key"))), TtsRequest("你好"))

        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer mimo-key", request.getHeader("Authorization"))
        val body = VendorHttp.json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(VoiceVendors.MIMO_TTS, body["model"]!!.jsonPrimitive.content)
        val message = body["messages"]!!.jsonArray.single().jsonObject
        assertEquals("assistant", message["role"]!!.jsonPrimitive.content)
        assertEquals("你好", message["content"]!!.jsonPrimitive.content)
        val audio = body["audio"]!!.jsonObject
        assertEquals("wav", audio["format"]!!.jsonPrimitive.content)
        assertEquals("冰糖", audio["voice"]!!.jsonPrimitive.content)

        assertEquals("audio/wav", response.mime)
        val decoded = Pcm16.parseWav(response.bytes)!!
        assertEquals(24_000, decoded.sampleRate)
        assertArrayEquals(samples, decoded.samples)
    }

    @Test fun `a borrowed chat account supplies the address and key, the picked voice wins`() {
        server.enqueue(audioReply())
        val provider = Provider("p1", "MiMo", ProviderConfig.Kind.OpenAiCompat, server.url("/v1/").toString())
        val account = ResolvedAccount.ExistingProvider(provider, VoiceCredentials(apiKey = "chat-key"), emptyMap(), 0L)
        speak(resolved(TtsBinding(TtsProtocol.ChatCompletionsAudio, voice = "mimo_default"), account), TtsRequest("hi", voice = "Chloe"))

        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer chat-key", request.getHeader("Authorization"))
        assertTrue(request.body.readUtf8().contains("\"voice\":\"Chloe\""))
    }

    @Test fun `a reply without audio is an error`() {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"hi"}}]}"""))
        val binding = TtsBinding(TtsProtocol.ChatCompletionsAudio, server.url("/v1/chat/completions").toString())
        assertThrows(VoiceModelError::class.java) {
            speak(resolved(binding, ResolvedAccount.VoiceOwned("s", VoiceCredentials(apiKey = "k"))), TtsRequest("hi"))
        }
        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test fun `mimo chat account and vendor preset both offer the chat completions voice`() {
        val offers = ProviderVoiceOffers.offers(Provider("p1", "MiMo", ProviderConfig.Kind.OpenAiCompat, "https://api.xiaomimimo.com/v1"))
        assertEquals(TtsProtocol.ChatCompletionsAudio, offers.single().tts?.protocol)
        val preset = VoiceVendors.byId("mimo")!!.plan(mapOf(VoiceVendors.F_API_KEY to "k")).models.single()
        assertEquals(TtsProtocol.ChatCompletionsAudio, preset.tts?.protocol)
        assertEquals(VoiceVendors.MIMO_BASE, preset.tts?.endpoint)
    }
}
