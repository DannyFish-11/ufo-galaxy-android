package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

/**
 * 各家自己写法的出图接口(都是一次请求直接回图),照官方文档(2026-12 核对):
 * - [DashScope] 百炼:万相 2.7 / 2.6、千问图像,POST `/api/v1/services/aigc/multimodal-generation/generation`,图在 `output.choices[].message.content[].image`。
 * - [Seedream] 火山方舟:`/images/generations`,和 OpenAI 相近,`size` 写「宽x高」、带 `watermark:false`,参考图放 `image`。
 * - [Zhipu] 智谱:`/images/generations`,一次一张,回 `data[].url`。
 * - [SiliconFlow] 硅基流动:`/images/generations`,但字段是 `image_size`,回 `images[].url`(1 小时有效)。
 * - [MiniMax]:`/image_generation`,`aspect_ratio` + `n`,要 base64,错误在 `base_resp`。
 * - [Xai]:`/images/generations` 和 `/images/edits` 都是 JSON,比例用 `aspect_ratio`,不收 `size`。
 */
enum class ImageDialect {
    DashScope, Seedream, Zhipu, SiliconFlow, MiniMax, Xai;

    /** 这一家这个模型能做什么。认不出的模型给各模型都支持的那部分。 */
    fun capabilities(model: String): ImageCapabilities {
        val m = model.lowercase()
        return when (this) {
            DashScope -> if (m.startsWith("wan2.7")) ImageCapabilities(true, 9, 4, ImageAspect.entries.toSet())
            else ImageCapabilities(false, 0, 4, ImageAspect.entries.toSet())
            Seedream -> ImageCapabilities(true, 10, 1, ImageAspect.entries.toSet())
            Zhipu -> ImageCapabilities(false, 0, 1, ImageAspect.entries.toSet())
            SiliconFlow -> if ("edit" in m) ImageCapabilities(true, 1, 1, setOf(ImageAspect.Square))
            else ImageCapabilities(false, 0, 1, ImageAspect.entries.toSet())
            MiniMax -> ImageCapabilities(false, 0, 4, ImageAspect.entries.toSet())
            Xai -> ImageCapabilities(true, 5, 4, ImageAspect.entries.toSet())
        }
    }
}

class VendorImageModel(
    private val dialect: ImageDialect,
    baseUrl: String,
    private val apiKey: String?,
    private val model: String,
    override val capabilities: ImageCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val keySupplier: (() -> String?)? = null,
    private val keyLedger: KeyLedger? = null,
) : ImageModel {
    override val name: String get() = model
    private val root = baseUrl.trim().trimEnd('/')
    private val origin = root.toHttpUrlOrNull()?.newBuilder()?.encodedPath("/")?.build()?.toString()?.trimEnd('/') ?: root
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(request: ImageRequest): ImageResponse {
        if (request.prompt.isBlank()) throw ImageError.Unsupported("prompt is empty")
        if (request.count !in 1..capabilities.maxCount) throw ImageError.Unsupported("count must be 1-${capabilities.maxCount}")
        if (request.aspect !in capabilities.aspects) throw ImageError.Unsupported("aspect ${request.aspect.wire} is not supported by this model")
        if (request.references.size > capabilities.maxReferences) throw ImageError.Unsupported("at most ${capabilities.maxReferences} reference image(s)")
        val supplier = { keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey }
        return withKeyRotationOnFailure(supplier, keyLedger) { key ->
            val (url, body) = build(request)
            val req = Request.Builder().url(url)
                .post(body.toString().toRequestBody(JSON_TYPE)).build().withHeaders(headers, key)
            val r = HttpSupport.execute(http, req)
            if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
            val root = runCatching { json.parseToJsonElement(r.body).jsonObject }.getOrElse { throw ModelError.BadResponse("bad image response") }
            val images = images(root)
            if (images.isEmpty()) throw ModelError.BadResponse("no image in response")
            ImageResponse(images)
        }
    }

    private fun ImageReference.dataUrl() = "data:$mime;base64,${Base64.getEncoder().encodeToString(bytes)}"

    /** 各家要的尺寸:都在官方文档允许的范围里(像素总数、边长倍数)。 */
    private fun size(aspect: ImageAspect, sep: String = "x"): String {
        val (w, h) = when (dialect) {
            ImageDialect.DashScope -> when (aspect) {
                ImageAspect.Square -> 1280 to 1280; ImageAspect.Portrait -> 1104 to 1656; ImageAspect.Landscape -> 1656 to 1104
                ImageAspect.Tall -> 1080 to 1920; ImageAspect.Wide -> 1920 to 1080
            }
            ImageDialect.Seedream -> when (aspect) {
                ImageAspect.Square -> 2048 to 2048; ImageAspect.Portrait -> 1664 to 2496; ImageAspect.Landscape -> 2496 to 1664
                ImageAspect.Tall -> 1440 to 2560; ImageAspect.Wide -> 2560 to 1440
            }
            ImageDialect.Zhipu -> when (aspect) {
                ImageAspect.Square -> 1280 to 1280; ImageAspect.Portrait -> 1056 to 1568; ImageAspect.Landscape -> 1568 to 1056
                ImageAspect.Tall -> 960 to 1728; ImageAspect.Wide -> 1728 to 960
            }
            else -> when (aspect) {
                ImageAspect.Square -> 1328 to 1328; ImageAspect.Portrait -> 1056 to 1584; ImageAspect.Landscape -> 1584 to 1056
                ImageAspect.Tall -> 928 to 1664; ImageAspect.Wide -> 1664 to 928
            }
        }
        return "$w$sep$h"
    }

    private fun build(request: ImageRequest): Pair<String, JsonObject> = when (dialect) {
        ImageDialect.DashScope -> "$origin/api/v1/services/aigc/multimodal-generation/generation" to buildJsonObject {
            put("model", model)
            putJsonObject("input") {
                putJsonArray("messages") {
                    add(buildJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            add(buildJsonObject { put("text", request.prompt) })
                            request.references.forEach { ref -> add(buildJsonObject { put("image", ref.dataUrl()) }) }
                        }
                    })
                }
            }
            putJsonObject("parameters") {
                put("size", size(request.aspect, "*"))
                put("n", request.count)
                put("watermark", false)
            }
        }
        ImageDialect.Seedream -> "$root/images/generations" to buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("size", size(request.aspect))
            put("response_format", "b64_json")
            put("watermark", false)
            if (request.references.isNotEmpty()) putJsonArray("image") { request.references.forEach { add(JsonPrimitive(it.dataUrl())) } }
        }
        ImageDialect.Zhipu -> "$root/images/generations" to buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("size", size(request.aspect))
        }
        ImageDialect.SiliconFlow -> "$root/images/generations" to buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("image_size", size(request.aspect))
            request.references.firstOrNull()?.let { put("image", it.dataUrl()) }
        }
        ImageDialect.MiniMax -> "$root/image_generation" to buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("aspect_ratio", request.aspect.wire)
            put("n", request.count)
            put("response_format", "base64")
        }
        ImageDialect.Xai -> (if (request.references.isEmpty()) "$root/images/generations" else "$root/images/edits") to buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("n", request.count)
            put("response_format", "b64_json")
            put("aspect_ratio", request.aspect.wire)
            when (request.references.size) {
                0 -> Unit
                1 -> putJsonObject("image") { put("type", "image_url"); put("url", request.references[0].dataUrl()) }
                else -> putJsonArray("images") {
                    request.references.forEach { ref -> add(buildJsonObject { put("type", "image_url"); put("url", ref.dataUrl()) }) }
                }
            }
        }
    }

    private suspend fun images(root: JsonObject): List<GeneratedImage> {
        fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        suspend fun fromUrl(u: String) = downloadImageUrl(http, u)
        return when (dialect) {
            ImageDialect.DashScope -> {
                val choices = ((root["output"] as? JsonObject)?.get("choices") as? JsonArray).orEmpty()
                choices.flatMap { c ->
                    ((c as? JsonObject)?.get("message") as? JsonObject)?.get("content") as? JsonArray ?: JsonArray(emptyList())
                }.mapNotNull { (it as? JsonObject)?.get("image").str() }.map { fromUrl(it) }
                    .ifEmpty { throw ModelError.BadResponse(listOfNotNull(root["code"].str(), root["message"].str()).joinToString(": ").ifBlank { "no image" }) }
            }
            ImageDialect.SiliconFlow -> (root["images"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("url").str() }.map { fromUrl(it) }
            ImageDialect.MiniMax -> {
                val base = root["base_resp"] as? JsonObject
                val code = (base?.get("status_code") as? JsonPrimitive)?.intOrNull ?: 0
                if (code != 0) throw ModelError.BadResponse("$code: ${base?.get("status_msg").str().orEmpty()}")
                val data = root["data"] as? JsonObject
                (data?.get("image_base64") as? JsonArray).orEmpty().mapNotNull { it.str() }.map { decodeBase64Image(it) } +
                    (data?.get("image_urls") as? JsonArray).orEmpty().mapNotNull { it.str() }.map { fromUrl(it) }
            }
            else -> (root["data"] as? JsonArray).orEmpty().mapNotNull { el ->
                val item = el as? JsonObject ?: return@mapNotNull null
                item["b64_json"].str()?.let { decodeBase64Image(it) } ?: item["url"].str()?.let { fromUrl(it) }
            }
        }
    }

    private companion object {
        val JSON_TYPE = "application/json".toMediaType()
    }
}
