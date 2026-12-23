package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.voice.vendors.VendorHttp.path
import com.wangzan101.mika.voice.vendors.VendorHttp.string
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QwenAsrTest {
    private val wav = Pcm16.wav(ByteArray(320), 16_000)

    @Test fun `qwen-audio asr posts input_audio data uri with wav format to the token plan endpoint`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"output":{"sentence":{"text":"你好"},"text":"你好。"},"request_id":"r"}"""))
        server.start()
        try {
            val text = VendorStt.qwenAsr(server.url("/").toString(), "qwen-audio-3.0-asr-flash", "sk-sp-x")
                .recognize(wav, "zh-CN")
            assertEquals("你好。", text)
            val request = server.takeRequest()
            assertEquals("/api/v1/services/aigc/multimodal-generation/generation", request.path)
            assertEquals("Bearer sk-sp-x", request.getHeader("Authorization"))
            val body = VendorHttp.json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("qwen-audio-3.0-asr-flash", body.path("model").string())
            val content = body.path("input", "messages", 0, "content", 0)!!
            assertEquals("input_audio", content.path("type").string())
            assertTrue(content.path("input_audio", "data").string()!!.startsWith("data:audio/wav;base64,"))
            assertEquals("wav", body.path("parameters", "format").string())
            assertEquals("16000", body.path("parameters", "sample_rate").string())
            assertEquals("zh", body.path("parameters", "language_hints", 0).string())
        } finally {
            server.shutdown()
        }
    }

    @Test fun `qwen3 asr uses the audio field and asr_options, and reads choices`() {
        val body = VendorHttp.json.parseToJsonElement(VendorStt.qwenAsrBody("qwen3-asr-flash", wav, "en-US")).jsonObject
        assertTrue(body.path("input", "messages", 0, "content", 0, "audio").string()!!.startsWith("data:audio/wav;base64,"))
        assertEquals("en", body.path("parameters", "asr_options", "language").string())
        val reply = """{"output":{"choices":[{"finish_reason":"stop","message":{"content":[{"text":"欢迎使用阿里云。"}],"role":"assistant"}}]}}"""
        assertEquals("欢迎使用阿里云。", VendorStt.parseQwenAsr(VendorHttp.json.parseToJsonElement(reply).jsonObject))
    }

    @Test fun `full generation url is kept as given`() {
        val url = "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation"
        assertEquals(url, VendorStt.qwenAsrUrl(url))
        assertEquals(url, VendorStt.qwenAsrUrl("https://dashscope.aliyuncs.com/api/v1/"))
    }
}
