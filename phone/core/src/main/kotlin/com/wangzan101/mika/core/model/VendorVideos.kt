package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.model.AsyncVideoModel.Companion.at
import com.wangzan101.mika.core.model.AsyncVideoModel.Companion.origin
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/*
 * 各家「提交 → 轮询」视频接口,照官方文档(2026-12 核对)写。流程和计费安全在 [AsyncVideoModel]。
 * 只认官方地址:聊天预设的地址(兼容模式路径)或文档写明的主机;中转、自定义地址不认。
 */

private fun hostOf(baseUrl: String) = baseUrl.trim().toHttpUrlOrNull()?.takeIf { it.isHttps && it.port == 443 }

/** 比例 → 「宽x高」,按清晰度挑尺寸。 */
private fun sizeOf(aspect: String, resolution: String, sep: String = "x"): String {
    val hd = resolution == "1080p"
    val (w, h) = when (aspect) {
        "9:16" -> if (hd) 1080 to 1920 else 720 to 1280
        "1:1" -> if (hd) 1024 to 1024 else 960 to 960
        else -> if (hd) 1920 to 1080 else 1280 to 720
    }
    return "$w$sep$h"
}

// ───────────── 阿里云百炼 · 通义万相 ─────────────

/**
 * 百炼万相:POST `/api/v1/services/aigc/video-generation/video-synthesis`(必须带 `X-DashScope-Async: enable`),
 * GET `/api/v1/tasks/{id}`,状态 PENDING / RUNNING / SUCCEEDED / FAILED / CANCELED / UNKNOWN,成功后 `output.video_url`(24 小时有效)。
 * 文生视频(t2v)发 `input.prompt` 和 `parameters.ratio`;图生视频(i2v)比例跟首帧图,2.7 用 `input.media`,更早的用 `input.img_url`。
 */
object DashScopeWan : VideoBackend {
    override val id = "dashscope-wan"
    override val modelHint = "wan2.7-t2v"
    override val models = listOf("wan2.7-t2v", "wan2.7-i2v")
    private val HOSTS = setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com")

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities {
        val i2v = "i2v" in model.lowercase()
        return VideoCapabilities(
            durations = 2..15, aspects = if (i2v) setOf("16:9", "9:16", "1:1") else setOf("16:9", "9:16", "1:1", "4:3", "3:4"),
            resolutions = setOf("720p", "1080p"), supportsFirstFrame = i2v, firstFrameKeepsAspect = i2v, supportsAudio = "wan2.7" in model,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl)

        override fun submitRequest(request: VideoRequest, key: String): Request = post(
            "$root/api/v1/services/aigc/video-generation/video-synthesis", key,
            buildJsonObject {
                put("model", model)
                putJsonObject("input") {
                    put("prompt", request.prompt)
                    request.firstFrameDataUrl()?.let { image ->
                        if ("wan2.7" in model) putJsonArray("media") {
                            add(buildJsonObject { put("type", "first_frame"); put("url", image) })
                        } else put("img_url", image)
                    }
                }
                putJsonObject("parameters") {
                    put("resolution", request.resolution.uppercase())
                    put("duration", request.durationSec)
                    if (!capabilities.firstFrameKeepsAspect) put("ratio", request.aspect)
                    put("watermark", false)
                }
            },
            mapOf("X-DashScope-Async" to "enable"),
        )

        override fun jobIdOf(body: JsonObject) = body.at("output", "task_id")
        override fun pollRequest(jobId: String, key: String) = get("$root/api/v1/tasks/$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("output", "task_status")) {
            "SUCCEEDED" -> body.at("output", "video_url")?.let { Poll.Done(it) } ?: Poll.Failed("no output.video_url")
            "FAILED", "CANCELED", "UNKNOWN" -> Poll.Failed(listOfNotNull(body.at("output", "code"), body.at("output", "message")).joinToString(": "))
            "RUNNING" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}

// ───────────── MiniMax · 海螺 ─────────────

/**
 * MiniMax 海螺:POST `/v1/video_generation` → `task_id`;GET `/v1/query/video_generation?task_id=`,
 * 状态 Preparing / Queueing / Processing / Success / Fail,成功给 `file_id`;再 GET `/v1/files/retrieve?file_id=` 取 `file.download_url`。
 * 时长只有 6 秒和 10 秒(10 秒只有 768P);文生视频不能选比例(按服务商默认 16:9),图生视频跟首帧图。错误在 `base_resp` 里。
 */
object MiniMaxHailuo : VideoBackend {
    override val id = "minimax-hailuo"
    override val modelHint = "MiniMax-Hailuo-2.3"
    override val models = listOf("MiniMax-Hailuo-2.3", "MiniMax-Hailuo-02")
    private val HOSTS = setOf("api.minimax.cn", "api.minimaxi.com", "api.minimax.io", "api.minimax.chat")

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities {
        val old = model.startsWith("T2V-01") || model.startsWith("I2V-01")
        val options = if (old) mapOf("720p" to setOf(6))
            else mapOf("768p" to setOf(6, 10), "1080p" to setOf(6))
        return VideoCapabilities(
            durations = if (old) 6..6 else 6..10, aspects = setOf("16:9"), resolutions = options.keys,
            supportsFirstFrame = true, firstFrameKeepsAspect = true, durationsByResolution = options,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl) + "/v1"

        override fun submitRequest(request: VideoRequest, key: String): Request {
            return post("$root/video_generation", key, buildJsonObject {
                put("model", model)
                put("prompt", request.prompt)
                put("duration", request.durationSec)
                put("resolution", request.resolution.uppercase())
                request.firstFrameDataUrl()?.let { put("first_frame_image", it) }
            })
        }

        override fun bodyError(body: JsonObject): String? {
            val code = ((body["base_resp"] as? JsonObject)?.get("status_code") as? JsonPrimitive)?.intOrNull ?: return null
            return if (code == 0) null else "$code: ${body.at("base_resp", "status_msg").orEmpty()}"
        }

        override fun jobIdOf(body: JsonObject) = body.at("task_id")
        override fun pollRequest(jobId: String, key: String) = get("$root/query/video_generation?task_id=$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("status")) {
            "Success" -> body.at("file_id")?.let { Poll.Done(it) } ?: Poll.Failed("no file_id")
            "Fail" -> Poll.Failed(body.at("base_resp", "status_msg").orEmpty())
            "Processing" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }

        override suspend fun resolve(done: String, key: String): String {
            val r = HttpSupport.execute(endpoint.http, get("$root/files/retrieve?file_id=$done", key))
            if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
            val body = runCatching { json.parseToJsonElement(r.body) as JsonObject }.getOrNull()
            return body.at("file", "download_url") ?: throw VideoModelError.BadResponse("no file.download_url")
        }
    }
}

// ───────────── 智谱 · CogVideoX ─────────────

/**
 * 智谱:POST `/api/paas/v4/videos/generations` → `id`;GET `/api/paas/v4/async-result/{id}`,
 * 状态 PROCESSING / SUCCESS / FAIL,成功后 `video_result[0].url`。cogvideox-3 能选 5 或 10 秒;flash 和更早的不收时长。
 */
object ZhipuCogVideo : VideoBackend {
    override val id = "zhipu-cogvideo"
    override val modelHint = "cogvideox-3"
    override val models = listOf("cogvideox-3", "cogvideox-flash")

    override fun serves(baseUrl: String): Boolean {
        val u = hostOf(baseUrl) ?: return false
        return (u.host == "open.bigmodel.cn" || u.host == "api.z.ai") && u.encodedPath.startsWith("/api/paas/")
    }

    override fun capabilities(model: String): VideoCapabilities {
        val v3 = model.lowercase() == "cogvideox-3"
        return VideoCapabilities(
            durations = if (v3) 5..10 else 5..6, aspects = setOf("16:9", "9:16", "1:1"),
            resolutions = if (v3) setOf("720p", "1080p") else setOf("720p"),
            supportsFirstFrame = true, firstFrameKeepsAspect = false, supportsAudio = v3,
            durationsByResolution = if (v3) mapOf("720p" to setOf(5, 10), "1080p" to setOf(5, 10)) else emptyMap(),
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps) {
        private val root = origin(e.baseUrl) + "/api/paas/v4"

        override fun submitRequest(request: VideoRequest, key: String) = post("$root/videos/generations", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("size", sizeOf(request.aspect, request.resolution))
            if (capabilities.supportsAudio) {
                put("duration", request.durationSec)
                put("with_audio", true)
            }
            request.firstFrameDataUrl()?.let { put("image_url", it) }
        })

        override fun jobIdOf(body: JsonObject) = body.at("id")
        override fun pollRequest(jobId: String, key: String) = get("$root/async-result/$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("task_status")) {
            "SUCCESS" -> body.at("video_result", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no video_result.url")
            "FAIL" -> Poll.Failed(body.at("error", "message") ?: "video task failed")
            else -> Poll.Waiting(VideoJobStage.Running)
        }
    }
}

// ───────────── 硅基流动 ─────────────

/**
 * 硅基流动:POST `/v1/video/submit` → `requestId`;POST `/v1/video/status`(body 带 requestId),
 * 状态 InQueue / InProgress / Succeed / Failed,成功后 `results.videos[0].url`(1 小时内有效,调用方立即下载)。
 * 只出 720P(1280x720、720x1280、960x960),一段约 5 秒;图生视频的首帧只收 base64。
 */
object SiliconFlowVideo : VideoBackend {
    override val id = "siliconflow-video"
    override val modelHint = "Wan-AI/Wan2.2-T2V-A14B"
    override val models = listOf("Wan-AI/Wan2.2-T2V-A14B", "Wan-AI/Wan2.2-I2V-A14B")

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host in setOf("api.siliconflow.cn", "api.siliconflow.com")

    override fun capabilities(model: String): VideoCapabilities {
        val i2v = "I2V" in model
        return VideoCapabilities(
            durations = 5..5, aspects = setOf("16:9", "9:16", "1:1"), resolutions = setOf("720p"),
            supportsFirstFrame = i2v, firstFrameKeepsAspect = false, supportsAudio = false,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps) {
        private val root = origin(e.baseUrl) + "/v1"

        override fun submitRequest(request: VideoRequest, key: String) = post("$root/video/submit", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("image_size", sizeOf(request.aspect, "720p"))
            request.firstFrameDataUrl()?.let { put("image", it) }
        })

        override fun jobIdOf(body: JsonObject) = body.at("requestId")
        override fun pollRequest(jobId: String, key: String) =
            post("$root/video/status", key, buildJsonObject { put("requestId", jobId) })
        override fun pollOf(body: JsonObject) = when (body.at("status")) {
            "Succeed" -> body.at("results", "videos", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no results.videos.url")
            "Failed" -> Poll.Failed(body.at("reason").orEmpty())
            "InProgress" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}

// ───────────── 可灵 ─────────────

/**
 * 可灵新版接口(API Key 直接作 Bearer):POST `/text-to-video/{模型}` 或 `/image-to-video/{模型}`,
 * GET `/tasks?task_ids=`,状态 submitted / processing / succeeded / failed,成功后 `outputs[0].url`。
 * 文档只写了 `api-singapore.klingai.com` 一个地址;可灵没有聊天接口,在目录或视频页点它,进它自己的填 Key 页。
 */
object KlingVideo : VideoBackend {
    override val id = "kling"
    override val modelHint = "kling-4.0"
    override val models = listOf("kling-4.0", "kling-4.0-flash")
    override val defaultBaseUrl = "https://api-singapore.klingai.com"

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host?.endsWith(".klingai.com") == true

    override fun capabilities(model: String): VideoCapabilities {
        val flash = "flash" in model.lowercase()
        return VideoCapabilities(
            durations = if (flash) 3..20 else 3..30, aspects = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "21:9"),
            resolutions = if (flash) setOf("720p") else setOf("720p", "1080p"),
            supportsFirstFrame = true, firstFrameKeepsAspect = true, supportsAudio = false,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl)

        override fun submitRequest(request: VideoRequest, key: String): Request {
            val image = request.firstFrame?.let { java.util.Base64.getEncoder().encodeToString(it) }
            val settings = buildJsonObject {
                put("resolution", request.resolution)
                put("duration", request.durationSec)
                if (image == null) put("aspect_ratio", request.aspect)
            }
            val body = buildJsonObject {
                if (image == null) put("prompt", request.prompt)
                else putJsonArray("contents") {
                    add(buildJsonObject { put("type", "prompt"); put("text", request.prompt) })
                    add(buildJsonObject { put("type", "first_frame"); put("url", image) })
                }
                put("settings", settings)
                putJsonObject("options") { putJsonObject("watermark_info") { put("enabled", false) } }
            }
            val path = if (image == null) "text-to-video" else "image-to-video"
            return post("$root/$path/$model", key, body)
        }

        override fun jobIdOf(body: JsonObject) = body.at("data", "id")
        override fun pollRequest(jobId: String, key: String) = get("$root/tasks?task_ids=$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("data", "status")) {
            "succeeded" -> body.at("data", "outputs", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no outputs.url")
            "failed" -> Poll.Failed(body.at("data", "message").orEmpty())
            "processing" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}
