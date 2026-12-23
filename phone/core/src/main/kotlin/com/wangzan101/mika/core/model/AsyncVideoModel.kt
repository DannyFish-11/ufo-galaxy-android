package com.wangzan101.mika.core.model

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.Base64

/**
 * 「提交任务 → 轮询 → 拿下载地址」这一类视频接口的共同流程;各家只写怎么提交、怎么读任务号、怎么查、怎么读状态。
 *
 * 计费安全和 [ArkSeedanceModel] 一样:提交不自动重发(连接失败不重试);请求发出后连接断了抛 [VideoModelError.Unconfirmed];
 * 轮询有总时限,偶发的网络 / 5xx / 限流容忍几次。这几家的文档都没有取消任务的接口,本地放弃时任务在服务商那边照样跑完。
 */
abstract class AsyncVideoModel(
    protected val endpoint: VideoEndpoint,
    override val capabilities: VideoCapabilities,
    private val pollMs: Long = 5_000,
    private val timeoutMs: Long = 30 * 60_000,
) : VideoModel {
    override val name: String get() = endpoint.model
    protected val model: String get() = endpoint.model
    protected val json = Json { ignoreUnknownKeys = true }
    private val submitHttp = endpoint.http.newBuilder().retryOnConnectionFailure(false).build()

    /** 轮询读到的一步。 */
    sealed interface Poll {
        data class Done(val url: String) : Poll
        data class Failed(val reason: String) : Poll
        data class Waiting(val stage: VideoJobStage?) : Poll
    }

    /** 提交请求;[key] 已经取好。 */
    protected abstract fun submitRequest(request: VideoRequest, key: String): Request

    /** 从提交的回复里读任务号。 */
    protected abstract fun jobIdOf(body: JsonObject): String?

    /** 查一次任务的请求。 */
    protected abstract fun pollRequest(jobId: String, key: String): Request

    /** 读查询结果;成功后要再查一步才有地址的(MiniMax 的文件)在 [resolve] 里做。 */
    protected abstract fun pollOf(body: JsonObject): Poll

    /** 成功后把服务商给的结果变成能下载的地址;多数家就是它本身。 */
    protected open suspend fun resolve(done: String, key: String): String = done

    /** 回复是 200 但服务商在 body 里报错(MiniMax 的 base_resp):返回错误原因,没有为 null。 */
    protected open fun bodyError(body: JsonObject): String? = null

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        check(request)
        val (jobId, key) = submit(request)
        onProgress(VideoJobStage.Submitted)
        val url = withTimeoutOrNull(timeoutMs) { poll(jobId, key, onProgress) }
            ?: throw VideoModelError.Timeout("video job did not finish within ${timeoutMs / 60_000} minutes")
        return VideoOutput(url = resolve(url, key), jobId = jobId, durationMs = request.durationSec * 1000L)
    }

    private suspend fun submit(request: VideoRequest): Pair<String, String> {
        val supplier = { endpoint.nextKey?.invoke()?.takeIf { it.isNotBlank() } ?: endpoint.apiKey }
        return withKeyRotationOnFailure(supplier, endpoint.keyLedger) { key ->
            val k = key.orEmpty()
            val r = try {
                HttpSupport.execute(submitHttp, submitRequest(request, k))
            } catch (e: ModelError.Network) {
                val c = e.cause
                if (c is UnknownHostException || c is ConnectException || c is NoRouteToHostException) throw e
                throw VideoModelError.Unconfirmed(e)
            }
            if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
            val body = parse(r.body)
            bodyError(body)?.let { throw VideoModelError.Failed(it) }
            val id = jobIdOf(body)?.takeIf { it.isNotBlank() } ?: throw VideoModelError.BadResponse("no task id")
            id to k
        }
    }

    private suspend fun poll(jobId: String, key: String, onProgress: suspend (VideoJobStage) -> Unit): String {
        var last: VideoJobStage = VideoJobStage.Submitted
        var errors = 0
        while (true) {
            delay(pollMs)
            val r = try {
                HttpSupport.execute(endpoint.http, pollRequest(jobId, key))
            } catch (e: ModelError) {
                if (e.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw e
            }
            if (r.status !in 200..299) {
                val error = ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
                if (error.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw error
            }
            errors = 0
            val body = parse(r.body)
            bodyError(body)?.let { throw VideoModelError.Failed(it) }
            when (val p = pollOf(body)) {
                is Poll.Done -> return p.url
                is Poll.Failed -> throw VideoModelError.Failed(p.reason.take(300).ifBlank { "video task failed" })
                is Poll.Waiting -> p.stage?.takeIf { it != last }?.let { last = it; onProgress(it) }
            }
        }
    }

    private fun check(request: VideoRequest) {
        if (request.prompt.isBlank()) throw VideoModelError.Unsupported("prompt is empty")
        if (request.durationSec !in capabilities.durationsFor(request.resolution)) {
            throw VideoModelError.Unsupported("duration ${request.durationSec}s is not supported at ${request.resolution}")
        }
        if (request.aspect !in capabilities.aspects) throw VideoModelError.Unsupported("aspect ${request.aspect} is not supported")
        if (request.resolution !in capabilities.resolutions) throw VideoModelError.Unsupported("resolution ${request.resolution} is not supported")
        if (request.firstFrame != null && !capabilities.supportsFirstFrame) throw VideoModelError.Unsupported("this model does not support a first frame")
    }

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw VideoModelError.BadResponse("bad response") }

    // ---- 各家共用的小工具 ----

    protected fun post(url: String, key: String, body: JsonObject, extra: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(url).apply { extra.forEach { (k, v) -> header(k, v) } }
            .post(body.toString().toRequestBody(JSON_TYPE)).build().withHeaders(endpoint.headers, key)

    protected fun get(url: String, key: String): Request =
        Request.Builder().url(url).get().build().withHeaders(endpoint.headers, key)

    protected fun VideoRequest.firstFrameDataUrl(): String? = firstFrame?.let {
        "data:${(firstFrameMime ?: "image/jpeg").lowercase()};base64,${Base64.getEncoder().encodeToString(it)}"
    }

    companion object {
        private const val MAX_POLL_ERRORS = 5
        private val JSON_TYPE = "application/json".toMediaType()

        private fun ModelError.transient(): Boolean =
            this is ModelError.Network || this is ModelError.RateLimited || (this is ModelError.Server && status >= 500)

        /** 沿 [path] 往下取字符串;数组取第一个。 */
        internal fun JsonElement?.at(vararg path: String): String? {
            var cur: JsonElement? = this
            for (p in path) {
                if (cur is JsonArray) cur = cur.firstOrNull()
                cur = (cur as? JsonObject)?.get(p)
            }
            if (cur is JsonArray) cur = cur.firstOrNull()
            return (cur as? JsonPrimitive)?.contentOrNull
        }

        /** 地址的 scheme + host(+ 端口),各家任务接口挂在根上、不在兼容地址的路径下。 */
        internal fun origin(baseUrl: String): String {
            val u = baseUrl.trim().toHttpUrlOrNull() ?: return baseUrl.trimEnd('/')
            return u.newBuilder().encodedPath("/").query(null).build().toString().trimEnd('/')
        }
    }
}
