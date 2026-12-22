package com.ufo.galaxy.inference

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * 手机本地模型服务(`llama-server`,127.0.0.1)的客户端:规划、下一步、本地对话都从这里问。
 *
 * 需要结构化回答时带上 JSON schema:服务端按它约束采样(llama.cpp 把 schema 转成文法),2B 的小模型
 * 也不会答出一段解析不了的话。不认 `response_format` 的服务端会忽略它,所以调用方仍然要能容忍围栏与闲话
 * ([jsonObjectIn])。
 *
 * 阻塞式,调用方在 IO 线程上用。
 */
class LocalModelClient(
    private val endpointUrl: String = "http://127.0.0.1:$PORT",
    private val timeoutMs: Int = 30_000,
    private val model: String = MODEL_NAME,
) {
    /** 一条消息;[imageBase64] 是 JPEG,只有带视觉投影的服务端认。 */
    data class Message(val role: String, val text: String, val imageBase64: String? = null)

    /**
     * 问一次,返回模型说的话。
     *
     * @throws IOException 服务没起来、超时、非 200,或回的不是一份对话补全
     */
    fun complete(messages: List<Message>, maxTokens: Int, temperature: Double, schema: JsonObject? = null): String {
        val request = JsonObject().apply {
            addProperty("model", model)
            add("messages", JsonArray().apply { messages.forEach { add(wire(it)) } })
            addProperty("max_tokens", maxTokens)
            addProperty("temperature", temperature)
            if (schema != null) {
                add("response_format", JsonObject().apply {
                    addProperty("type", "json_schema")
                    add("json_schema", JsonObject().apply {
                        addProperty("name", "reply")
                        add("schema", schema)
                    })
                })
            }
        }
        val body = post(gson.toJson(request))
        return contentOf(body) ?: throw IOException("missing choices[0].message.content")
    }

    /** `/health` 答 2xx:服务在、模型已经装进内存(装载中 llama-server 答 503)。 */
    fun healthy(): Boolean = try {
        val conn = URL("$endpointUrl/health").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 3_000
            conn.readTimeout = 3_000
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        false
    }

    private fun wire(m: Message): JsonObject = JsonObject().apply {
        addProperty("role", m.role)
        val content: JsonElement = if (m.imageBase64 == null) {
            JsonPrimitive(m.text)
        } else {
            JsonArray().apply {
                add(JsonObject().apply { addProperty("type", "text"); addProperty("text", m.text) })
                add(JsonObject().apply {
                    addProperty("type", "image_url")
                    add("image_url", JsonObject().apply {
                        addProperty("url", "data:image/jpeg;base64,${m.imageBase64}")
                    })
                })
            }
        }
        add("content", content)
    }

    private fun post(json: String): String {
        val conn = URL("$endpointUrl/v1/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            conn.outputStream.use { it.write(json.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code from local model server")
            return conn.inputStream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val MODEL_NAME = "mai-ui-2b"

        /** 本地服务的端口;拉起它的 [LlamaServerController] 用同一个。 */
        const val PORT = 8080
        private val gson = Gson()

        private fun contentOf(body: String): String? = runCatching {
            JsonParser.parseString(body).asJsonObject.getAsJsonArray("choices")[0].asJsonObject
                .getAsJsonObject("message").get("content").asString
        }.getOrNull()

        /** 模型回答里的那个 JSON 对象;容忍 markdown 围栏和前后的闲话,没有就是 null。 */
        fun jsonObjectIn(text: String): JsonObject? {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching { JsonParser.parseString(text.substring(start, end + 1)).asJsonObject }.getOrNull()
        }

        /** 由写在代码里的字面量得到 schema;写错了在单测里就会抛。 */
        fun schema(json: String): JsonObject = JsonParser.parseString(json).asJsonObject
    }
}
