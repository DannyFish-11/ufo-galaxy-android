package com.wangzan101.mika.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/**
 * OpenAI 的视频接口(`POST /v1/videos`,Sora 2 同款)。依据 OpenAI 文档(Video generation / Videos API):
 * - 提交:`model`、`prompt`、`seconds`("4" / "8" / "12")、`size`(宽x高:720x1280、1280x720;sora-2-pro 另有 1024x1792、1792x1024);
 *   带首帧时用 multipart,文件放 `input_reference`(图要和 size 同尺寸,服务商不合就拒,Mika 不裁)。
 * - 轮询 `GET /videos/{id}`:queued / in_progress / completed / failed;完成后 `GET /videos/{id}/content` 取 MP4。放弃时 `DELETE /videos/{id}`。
 * 认地址:只认 OpenAI 官方 `https://api.openai.com`。地址以 `/v1` 结尾的「OpenAI 兼容」服务商(Moonshot、Groq、Mistral、
 * xAI、OpenRouter 等)大多没有 `/videos`,按路径认会把它们都列成能生成视频、选了就 404;兼容网关要用,以后另加显式开关。
 */
object OpenAiVideos : VideoBackend {
    override val id = "openai-videos"
    override val modelHint = "sora-2"
    override val models = listOf("sora-2", "sora-2-pro")

    /** 文档只收这三个时长;工具给的秒数按最近的一档发。 */
    internal val SECONDS = listOf(4, 8, 12)

    override fun serves(baseUrl: String): Boolean {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
        if (!url.isHttps) return false
        return url.host == "api.openai.com" && url.port == 443
    }

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = SECONDS.first()..SECONDS.last(),
        aspects = setOf("16:9", "9:16"),
        resolutions = if ("pro" in model.trim().lowercase()) setOf("720p", "1080p") else setOf("720p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = false,
        supportsAudio = false,
    )

    /** 最近的一档时长;一样近取长的。 */
    internal fun seconds(requested: Int): Int = SECONDS.minByOrNull { kotlin.math.abs(it - requested) * 2 - (if (it > requested) 1 else 0) }!!

    /** 「1080p」只对 pro 有,对应文档里的 1792x1024 / 1024x1792。 */
    internal fun size(aspect: String, resolution: String): String {
        val portrait = aspect == "9:16"
        return if (resolution == "1080p") (if (portrait) "1024x1792" else "1792x1024") else (if (portrait) "720x1280" else "1280x720")
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = OpenAiVideosModel(
        endpoint.baseUrl, endpoint.apiKey, endpoint.model, capabilities(endpoint.model), endpoint.http, endpoint.headers,
        keySupplier = endpoint.nextKey, keyLedger = endpoint.keyLedger,
    )
}

/**
 * 计费安全照 [ArkSeedanceModel]:提交不自动重发,断线抛 [VideoModelError.Unconfirmed];放弃时尽力 DELETE。
 * 完成后返回里带链接(部分网关给 url / video_url)且不在同一主机时直接交给调用方下载,否则带 Key 取 `/videos/{id}/content`。
 */
class OpenAiVideosModel(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    override val capabilities: VideoCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val pollMs: Long = 5_000,
    private val timeoutMs: Long = 30 * 60_000,
    private val keySupplier: (() -> String?)? = null,
    /** 每把密钥的结果交给密钥池记账:被拒(429/401/403)带上 HTTP 状态码,用成功了报一声(见 [KeyLedger])。 */
    private val keyLedger: KeyLedger? = null,
) : VideoModel {
    override val name: String get() = model
    private fun resolveKey(): String = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey
    private val root = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()
    private val submitHttp = http.newBuilder().retryOnConnectionFailure(false).build()

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        if (request.prompt.isBlank()) throw VideoModelError.Unsupported("prompt is empty")
        val seconds = OpenAiVideos.seconds(request.durationSec)
        // 任务建好之后查询、下载、取消都用提交时那把密钥:换一把去查,服务商认的不是同一个任务
        val submitted = submit(request, seconds)
        val jobId = submitted.jobId
        val done = try {
            onProgress(VideoJobStage.Submitted)
            withTimeoutOrNull(timeoutMs) { poll(jobId, submitted.key, onProgress) }
        } catch (e: CancellationException) {
            abandon(jobId, submitted.key); throw e
        } catch (e: Exception) {
            if (e !is VideoModelError.Failed && e !is VideoModelError.Timeout) abandon(jobId, submitted.key)
            throw e
        }
        if (done == null) {
            abandon(jobId, submitted.key)
            throw VideoModelError.Timeout("video job did not finish within ${timeoutMs / 60_000} minutes")
        }
        val durationMs = seconds * 1000L
        val link = done.url?.let { absolute(it) }
        if (link != null && link.host != root.toHttpUrlOrNull()?.host) return VideoOutput(url = link.toString(), jobId = jobId, durationMs = durationMs)
        // 同一网关的链接可能要鉴权:带 Key 自己下
        return VideoOutput(bytes = download(link?.toString() ?: "$root/videos/$jobId/content", submitted.key), jobId = jobId, durationMs = durationMs)
    }

    /**
     * 提交:密钥池里的一把被拒(429/401/403)时记账并换下一把重发;网络断开、提交结果不确定([VideoModelError.Unconfirmed])
     * 不是密钥的事,照旧抛,不让上层当作没提交而重发。
     */
    private suspend fun submit(request: VideoRequest, seconds: Int): Submitted = withKeyRotationOnFailure(::resolveKey, keyLedger) { key ->
        val size = OpenAiVideos.size(request.aspect, request.resolution)
        val first = request.firstFrame
        val body = if (first == null) buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("seconds", seconds.toString())
            put("size", size)
        }.toString().toRequestBody(jsonType) else {
            val mime = (request.firstFrameMime ?: "image/jpeg").lowercase()
            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("prompt", request.prompt)
                .addFormDataPart("seconds", seconds.toString())
                .addFormDataPart("size", size)
                .addFormDataPart("input_reference", "first_frame.$ext", first.toRequestBody(mime.toMediaType()))
                .build()
        }
        val req = Request.Builder().url("$root/videos")
            .post(body).build().withHeaders(headers, key)
        val r = try {
            HttpSupport.execute(submitHttp, req)
        } catch (e: ModelError.Network) {
            val c = e.cause
            if (c is UnknownHostException || c is ConnectException || c is NoRouteToHostException) throw e
            throw VideoModelError.Unconfirmed(e)
        }
        if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
        val o = parse(r.body)
        Submitted(str(o, "id") ?: throw VideoModelError.BadResponse("no video id"), key.orEmpty())
    }

    /** 建好的任务和建它用的那把密钥。 */
    private class Submitted(val jobId: String, val key: String)

    private class Done(val url: String?)

    private suspend fun poll(jobId: String, key: String, onProgress: suspend (VideoJobStage) -> Unit): Done {
        var last = VideoJobStage.Submitted
        var errors = 0
        while (true) {
            delay(pollMs)
            val r = try {
                HttpSupport.execute(http, video(jobId).get().build().withHeaders(headers, key))
            } catch (e: ModelError) {
                if (e.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw e
            }
            if (r.status !in 200..299) {
                val err = ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
                if (err.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw err
            }
            errors = 0
            val o = parse(r.body)
            when (str(o, "status")?.lowercase()) {
                "completed", "succeeded", "success" -> return Done(str(o, "url") ?: str(o, "video_url")
                    ?: listOf("result", "content", "data", "output").firstNotNullOfOrNull { k ->
                        (o[k] as? JsonObject)?.let { str(it, "url") ?: str(it, "video_url") }
                    })
                "failed", "error" -> {
                    val err = o["error"] as? JsonObject
                    throw VideoModelError.Failed((err?.let { str(it, "message") } ?: "video task failed").take(300))
                }
                "cancelled", "canceled" -> throw VideoModelError.Failed("video task was cancelled")
                "expired" -> throw VideoModelError.Timeout("video task expired")
                "queued", "pending", "submitted" -> if (last != VideoJobStage.Queued && last != VideoJobStage.Running) {
                    last = VideoJobStage.Queued; onProgress(last)
                }
                else -> if (last != VideoJobStage.Running) { last = VideoJobStage.Running; onProgress(last) }
            }
        }
    }

    private fun absolute(link: String): okhttp3.HttpUrl? {
        val base = root.toHttpUrlOrNull() ?: return link.toHttpUrlOrNull()
        return link.toHttpUrlOrNull() ?: base.resolve(link)
    }

    private suspend fun download(url: String, key: String): ByteArray {
        val req = Request.Builder().url(url)
            .get().build().withHeaders(headers, key)
        return try {
            withContext(Dispatchers.IO) {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw ModelError.Server(resp.code, resp.body?.string()?.take(200))
                    val body = resp.body ?: throw VideoModelError.BadResponse("empty video content")
                    val out = ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_VIDEO_BYTES) throw VideoModelError.BadResponse("video larger than ${MAX_VIDEO_BYTES / 1_000_000} MB")
                            out.write(buf, 0, n)
                        }
                    }
                    out.toByteArray()
                }
            }
        } catch (e: IOException) {
            throw HttpSupport.networkError(http, req, e)
        }
    }

    private suspend fun abandon(jobId: String, key: String) {
        withContext(NonCancellable) {
            withTimeoutOrNull(5_000L) { runCatching { HttpSupport.execute(http, video(jobId).delete().build().withHeaders(headers, key)) } }
        }
    }

    private fun video(jobId: String): Request.Builder = Request.Builder().url("$root/videos/$jobId")

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw VideoModelError.BadResponse("bad video response") }

    private fun str(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun ModelError.transient(): Boolean =
        this is ModelError.Network || this is ModelError.RateLimited || (this is ModelError.Server && status >= 500)

    companion object {
        private const val MAX_POLL_ERRORS = 5
        private const val MAX_VIDEO_BYTES = 300_000_000L
    }
}
