package com.wangzan101.mika.voice

import com.wangzan101.mika.core.model.ProviderRequestHeaders
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranscriberTest {
    private val server = MockWebServer().apply { start() }
    private val t = Transcriber(OkHttpClient())

    @After fun stop() = server.shutdown()

    private fun provider(kind: ProviderConfig.Kind, suffix: String) =
        Provider("p", "P", kind, server.url(suffix).toString().trimEnd('/'))

    private val wav = Wav.silence(100)

    @Test fun transcriberStripsCustomHeadersOnlyWhenLeavingOrigin() = runBlocking {
        val p = provider(ProviderConfig.Kind.OpenAiCompat, "/v1")
        MockWebServer().use { other ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/same")))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/next")))
            other.enqueue(MockResponse().setBody("""{"text":"ok"}"""))
            val headers = ProviderRequestHeaders(p.baseUrl, emptyMap(), mapOf(
                "user-agent" to "private-agent", "X-Private" to "{{apiKey}}", "authorization" to "Custom {{apiKey}}",
            ))
            Transcriber(ProviderStore.modelHttp, headers).transcribe(
                p, "secret", "whisper-1", TranscribeMethod.AudioTranscriptions, wav, null,
            )
            repeat(2) {
                val request = server.takeRequest()
                assertEquals("secret", request.getHeader("X-Private"))
                assertEquals(listOf("Custom secret"), request.headers.values("Authorization"))
            }
            val redirected = other.takeRequest()
            assertEquals(null, redirected.getHeader("X-Private"))
            assertEquals(null, redirected.getHeader("Authorization"))
            assertFalse(redirected.getHeader("User-Agent") == "private-agent")
        }
    }

    /** 转写不再按 ttsModels 标记或模型名拒绝:旧标记只作为序列化遗留数据保留,不影响运行时。 */
    @Test fun transcriptionHonorsNoTtsMarkingOrNameFilter() = runBlocking {
        val p = provider(ProviderConfig.Kind.OpenAiCompat, "/v1").copy(ttsModels = setOf("custom"))
        server.enqueue(MockResponse().setBody("""{"text":"识别成功"}"""))
        val out = t.transcribe(p, null, "custom", TranscribeMethod.AudioTranscriptions, wav, null)
        assertEquals("识别成功", out)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun audioTranscriptionsSendsMultipart() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"你好"}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "whisper-1", TranscribeMethod.AudioTranscriptions, wav, "zh")
        val r = server.takeRequest()
        assertEquals("/v1/audio/transcriptions", r.path)
        assertEquals("Bearer k", r.getHeader("Authorization"))
        val body = r.body.readUtf8()
        assertTrue(body.contains("name=\"model\""))
        assertTrue(body.contains("whisper-1"))
        assertTrue(body.contains("name=\"language\""))
        assertEquals("你好", out)
    }

    @Test
    fun languageFieldFollowsTheModelFamily() {
        assertEquals("languages[]", Transcriber.languageField("gpt-transcribe"))
        assertEquals("languages[]", Transcriber.languageField("gpt-transcribe-2027-01-01"))
        assertEquals("language", Transcriber.languageField("whisper-1"))
        assertEquals("language", Transcriber.languageField("FunAudioLLM/SenseVoiceSmall"))
    }

    @Test
    fun gptTranscribeSendsLanguagesInsteadOfLanguage() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"你好"}"""))
        t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "gpt-transcribe", TranscribeMethod.AudioTranscriptions, wav, "zh")
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("name=\"languages[]\""))
        assertTrue(!body.contains("name=\"language\""))
    }

    @Test
    fun chatInputAudioParsesChoice() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"今天下雨"}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudio, wav, null)
        val r = server.takeRequest()
        assertEquals("/v1/chat/completions", r.path)
        assertTrue(r.body.readUtf8().contains("input_audio"))
        assertEquals("今天下雨", out)
    }

    @Test
    fun geminiInlineParses() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.Gemini, ""), "k", "gemini-x", TranscribeMethod.GeminiInline, wav, null)
        val r = server.takeRequest()
        assertEquals("/v1beta/models/gemini-x:generateContent", r.path)
        assertEquals("k", r.getHeader("x-goog-api-key"))
        assertTrue(r.body.readUtf8().contains("inline_data"))
        assertEquals("hello", out)
    }

    @Test
    fun geminiInlineBaseUrlEndingInV1betaIsNotDoubled() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.Gemini, "/v1beta"), "k", "gemini-x", TranscribeMethod.GeminiInline, wav, null)
        assertEquals("/v1beta/models/gemini-x:generateContent", server.takeRequest().path)
        assertEquals("hello", out)
    }

    @Test
    fun chatInputAudioUriSendsDataUri() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"明天晴"}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudioUri, wav, null)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("\"data\":\"data:audio/wav;base64,"))
        assertTrue(body, body.contains("\"format\":\"wav\""))
        assertEquals("明天晴", out)
    }

    @Test
    fun chatInputAudioOnlySendsNoInstruction() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"明天晴"}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudioOnly, wav, null)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("data:audio/wav;base64,"))
        assertFalse(body, body.contains("\"type\":\"text\""))
        assertEquals("明天晴", out)
    }

    @Test
    fun chatInputAudioSendsRawBase64() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"x"}}]}"""))
        t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudio, wav, null)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, "\"input_audio\"" in body)
        assertFalse(body, body.contains("data:audio"))
    }

    @Test
    fun unauthorizedMapsToKey() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        try {
            t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.AudioTranscriptions, wav, null)
            fail()
        } catch (e: ModelError) {
            assertTrue(e is ModelError.Auth)
        }
    }
}
