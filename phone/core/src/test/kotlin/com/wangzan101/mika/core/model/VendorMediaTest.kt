package com.wangzan101.mika.core.model

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class VendorMediaTest {
    private val server = MockWebServer().apply { start() }
    private val http = OkHttpClient()
    private val png = Base64.getEncoder().encodeToString(
        Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="),
    )

    @After fun stop() = server.shutdown()

    private fun json(code: Int = 200, body: String) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    private fun sent() = server.takeRequest().let { it.path to Json.parseToJsonElement(it.body.readUtf8()).jsonObject }

    @Test fun eachImageDialectSendsItsOwnShapeAndReadsItsOwnReply() = runBlocking {
        val base = server.url("/v1").toString()
        val cases = listOf(
            ImageDialect.MiniMax to """{"data":{"image_base64":["$png"]},"base_resp":{"status_code":0}}""",
            ImageDialect.Seedream to """{"data":[{"b64_json":"$png"}]}""",
            ImageDialect.Xai to """{"data":[{"b64_json":"$png"}]}""",
        )
        for ((dialect, reply) in cases) {
            server.enqueue(json(body = reply))
            val m = VendorImageModel(dialect, base, "k", "m", dialect.capabilities("m"), http)
            val out = m.generate(ImageRequest("a cat", ImageAspect.Square, 1))
            assertEquals(dialect.name, 1, out.images.size)
            val (path, body) = sent()
            when (dialect) {
                ImageDialect.MiniMax -> { assertEquals("/v1/image_generation", path); assertEquals("\"1:1\"", body["aspect_ratio"].toString()) }
                ImageDialect.Seedream -> { assertEquals("/v1/images/generations", path); assertEquals("false", body["watermark"].toString()) }
                ImageDialect.Xai -> { assertFalse("xAI 不收 size", "size" in body); assertTrue("aspect_ratio" in body) }
                else -> Unit
            }
        }
    }

    @Test fun dashScopeImageGoesToTheNativePathAndDownloadsTheLink() = runBlocking {
        val link = server.url("/img.png").toString()
        server.enqueue(json(body = """{"output":{"choices":[{"message":{"content":[{"image":"$link","type":"image"}]}}]}}"""))
        server.enqueue(MockResponse().setBody(okio.Buffer().write(Base64.getDecoder().decode(png))))
        val m = VendorImageModel(ImageDialect.DashScope, server.url("/compatible-mode/v1").toString(), "k", "wan2.7-image",
            ImageDialect.DashScope.capabilities("wan2.7-image"), http)
        assertEquals(1, m.generate(ImageRequest("a cat", ImageAspect.Wide, 1)).images.size)
        val (path, body) = sent()
        assertEquals("/api/v1/services/aigc/multimodal-generation/generation", path)
        assertTrue(body.toString().contains("\"1920*1080\""))
    }

    @Test fun miniMaxErrorInsideA200IsReported() = runBlocking {
        server.enqueue(json(body = """{"base_resp":{"status_code":1004,"status_msg":"bad key"}}"""))
        val m = VendorImageModel(ImageDialect.MiniMax, server.url("/v1").toString(), "k", "image-01", ImageDialect.MiniMax.capabilities("image-01"), http)
        val e = runCatching { m.generate(ImageRequest("x")) }.exceptionOrNull()
        assertTrue(e is ModelError.BadResponse && e.message.orEmpty().contains("1004"))
    }

    private fun endpoint(path: String, model: String) = VideoEndpoint(server.url(path).toString(), "k", model, http)

    private suspend fun VideoBackend.run(path: String, model: String, request: VideoRequest): VideoOutput {
        val m = create(endpoint(path, model))
        // 不等真实的轮询间隔:换成立刻轮询
        val f = AsyncVideoModel::class.java.getDeclaredField("pollMs").apply { isAccessible = true }
        f.setLong(m, 1)
        return m.generate(request)
    }

    @Test fun unsupportedVideoOptionsNeverSubmitABillableJob() = runBlocking {
        val req = VideoRequest("a cat", 8, "16:9", "1080p")
        val hailuo = MiniMaxHailuo.create(endpoint("/v1", "MiniMax-Hailuo-2.3"))
        val cog = ZhipuCogVideo.create(endpoint("/api/paas/v4", "cogvideox-3"))
        // A request escaping validation should fail immediately instead of waiting for a job.
        server.enqueue(json(400, "{}"))
        for ((model, input) in listOf(
            hailuo to req,
            hailuo to req.copy(durationSec = 10),
            hailuo to req.copy(durationSec = 6, resolution = "720p"),
            cog to req,
        )) {
            val failure = runCatching { model.generate(input) }.exceptionOrNull()
            assertTrue("unexpected result: $failure", failure is VideoModelError.Unsupported)
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun videoBackendsSubmitPollAndReturnTheLink() = runBlocking {
        val req = VideoRequest("a cat", 5, "16:9", "720p")
        // 百炼万相:异步头、任务号在 output 里
        server.enqueue(json(body = """{"output":{"task_id":"t1","task_status":"PENDING"}}"""))
        server.enqueue(json(body = """{"output":{"task_status":"RUNNING"}}"""))
        server.enqueue(json(body = """{"output":{"task_status":"SUCCEEDED","video_url":"https://v/1.mp4"}}"""))
        assertEquals("https://v/1.mp4", DashScopeWan.run("/compatible-mode/v1", "wan2.7-t2v", req).url)
        val submit = server.takeRequest()
        assertEquals("enable", submit.getHeader("X-DashScope-Async"))
        assertEquals("/api/v1/services/aigc/video-generation/video-synthesis", submit.path)
        assertEquals("/api/v1/tasks/t1", server.takeRequest().path)
        server.takeRequest()

        // MiniMax:成功给 file_id,再取下载地址
        server.enqueue(json(body = """{"task_id":"m1","base_resp":{"status_code":0}}"""))
        server.enqueue(json(body = """{"status":"Success","file_id":"42","base_resp":{"status_code":0}}"""))
        server.enqueue(json(body = """{"file":{"download_url":"https://v/2.mp4"},"base_resp":{"status_code":0}}"""))
        val video = MiniMaxHailuo.run("/v1", "MiniMax-Hailuo-2.3", req.copy(durationSec = 10, resolution = "768p"))
        assertEquals("https://v/2.mp4", video.url)
        assertEquals(10_000L, video.durationMs)
        val payload = sent().second
        assertEquals("10", payload["duration"].toString())
        assertEquals("\"768P\"", payload["resolution"].toString())
        server.takeRequest()
        assertEquals("/v1/files/retrieve?file_id=42", server.takeRequest().path)

        // 智谱
        server.enqueue(json(body = """{"id":"z1","task_status":"PROCESSING"}"""))
        server.enqueue(json(body = """{"task_status":"SUCCESS","video_result":[{"url":"https://v/3.mp4"}]}"""))
        assertEquals("https://v/3.mp4", ZhipuCogVideo.run("/api/paas/v4", "cogvideox-3", req).url)
        repeat(2) { server.takeRequest() }

        // 硅基流动:查状态是 POST
        server.enqueue(json(body = """{"requestId":"s1"}"""))
        server.enqueue(json(body = """{"status":"Succeed","results":{"videos":[{"url":"https://v/4.mp4"}]}}"""))
        assertEquals("https://v/4.mp4", SiliconFlowVideo.run("/v1", "Wan-AI/Wan2.2-T2V-A14B", req).url)
        server.takeRequest()
        assertEquals("POST", server.takeRequest().method)

        // 可灵:模型名在路径里
        server.enqueue(json(body = """{"code":0,"data":{"id":"k1","status":"submitted"}}"""))
        server.enqueue(json(body = """{"data":[{"id":"k1","status":"succeeded","outputs":[{"type":"video","url":"https://v/5.mp4"}]}]}"""))
        assertEquals("https://v/5.mp4", KlingVideo.run("/", "kling-4.0", req).url)
        assertEquals("/text-to-video/kling-4.0", server.takeRequest().path)
    }

    @Test fun failedVideoTaskSaysWhy() = runBlocking {
        server.enqueue(json(body = """{"output":{"task_id":"t1","task_status":"PENDING"}}"""))
        server.enqueue(json(body = """{"output":{"task_status":"FAILED","code":"DataInspectionFailed","message":"bad"}}"""))
        val e = runCatching { DashScopeWan.run("/compatible-mode/v1", "wan2.7-t2v", VideoRequest("x", 5, "16:9", "720p")) }.exceptionOrNull()
        assertTrue(e is VideoModelError.Failed && e.message.orEmpty().contains("DataInspectionFailed"))
    }

    @Test fun backendsOnlyServeOfficialHosts() {
        assertTrue(DashScopeWan.serves("https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertFalse(DashScopeWan.serves("https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1"))
        assertTrue(ZhipuCogVideo.serves("https://open.bigmodel.cn/api/paas/v4"))
        assertFalse(ZhipuCogVideo.serves("https://open.bigmodel.cn/api/coding/paas/v4"))
        assertTrue(MiniMaxHailuo.serves("https://api.minimax.cn/v1"))
        assertTrue(SiliconFlowVideo.serves("https://api.siliconflow.cn/v1"))
        assertTrue(KlingVideo.serves("https://api-singapore.klingai.com"))
        assertFalse(KlingVideo.serves("https://relay.example.com/v1"))
    }
}
