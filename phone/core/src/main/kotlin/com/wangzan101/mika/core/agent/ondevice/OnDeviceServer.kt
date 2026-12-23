package com.wangzan101.mika.core.agent.ondevice

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.awaitBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** 问手机上那个小模型一次。回答一定按 [schema] 约束,调用方仍要容忍围栏和闲话(见 [jsonObjectIn])。 */
interface OnDeviceServer {
    /** 服务的真实上下文窗口(llama-server 的 `-c`);提示词由 [OnDeviceModel] 自己压到这以内。 */
    val contextTokens: Int

    /** 失败时抛 [ModelError]。 */
    suspend fun ask(messages: List<Ask>, schema: JsonObject, maxTokens: Int, temperature: Double): String

    /** 一条消息;[jpegBase64] 是随它一起给的画面。 */
    data class Ask(val role: String, val text: String, val jpegBase64: String? = null)
}

/**
 * 本机 `llama-server`(只听 127.0.0.1)的客户端。结构化回答带 JSON schema:llama.cpp 把它转成文法约束采样,
 * 2B 的小模型也不会答出一段解析不了的话。[ready] 在每次问之前调:进程没起就拉起、等模型装进内存,给出地址和口令。
 */
class LlamaServer(
    private val http: OkHttpClient,
    override val contextTokens: Int,
    private val ready: suspend () -> Endpoint,
) : OnDeviceServer {
    override suspend fun ask(messages: List<OnDeviceServer.Ask>, schema: JsonObject, maxTokens: Int, temperature: Double): String {
        val at = ready()
        val body = buildJsonObject {
            putJsonArray("messages") {
                messages.forEach { m ->
                    addJsonObject {
                        put("role", m.role)
                        if (m.jpegBase64 == null) put("content", m.text) else putJsonArray("content") {
                            addJsonObject { put("type", "text"); put("text", m.text) }
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") { put("url", "data:image/jpeg;base64,${m.jpegBase64}") }
                            }
                        }
                    }
                }
            }
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            putJsonObject("response_format") {
                put("type", "json_schema")
                putJsonObject("json_schema") { put("name", "reply"); put("schema", schema) }
            }
        }
        val request = Request.Builder().url("${at.url}/v1/chat/completions").header("Authorization", "Bearer ${at.key}")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val (code, text) = try {
            http.newCall(request).awaitBody(TIMEOUT_SEC) { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            // 进程刚被系统收走、正在重启:当一时的故障,重试时 [ready] 会把它拉起来
            throw ModelError.Server(503, "on-device model did not answer: ${e.message}")
        }
        if (code != 200) throw ModelError.Server(code, text.take(200))
        return runCatching {
            Json.parseToJsonElement(text).jsonObject.getValue("choices").jsonArray[0].jsonObject
                .getValue("message").jsonObject.getValue("content").let { (it as JsonPrimitive).content }
        }.getOrElse { throw ModelError.BadResponse("on-device reply without content", inStream = true) }
    }

    /** 一次启动的地址和口令;手机上别的 App 也连得到本机端口,没有口令的一律不答。 */
    data class Endpoint(val url: String, val key: String)

    companion object {
        /** 手机上吞两千多个 token 的提示要十几秒,慢的机器更久。 */
        const val TIMEOUT_SEC = 180
    }
}

/** 回答里的那个 JSON 对象;容忍 markdown 围栏和前后的闲话,没有就是 null。 */
internal fun jsonObjectIn(text: String): JsonObject? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    return runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) as JsonObject }.getOrNull()
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.items(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
