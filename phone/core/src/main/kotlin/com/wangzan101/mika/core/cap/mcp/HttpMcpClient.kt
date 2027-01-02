package com.wangzan101.mika.core.cap.mcp

import com.wangzan101.mika.core.net.awaitBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 连接外部 MCP server 失败(网络、HTTP、JSON-RPC 或协议不匹配)。消息不包含令牌/请求头。 */
class McpClientException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 外部 MCP server 的最小 Streamable HTTP 客户端(2025-03-26)。
 *
 * [connect] 完成 initialize / notifications/initialized / tools/list,之后 [tools] 返回开局时的目录,
 * [call] 只发 tools/call。目录在连接时冻结,和 [McpEndpoint] 的约定一致。
 *
 * 不自动重试已送达的 tools/call(结果未知,避免重复副作用);会话失效(404)时抛 [McpSessionLostException],
 * 由 [ResilientMcpEndpoint] 重新握手后重发。网络、HTTP 非 2xx、JSON-RPC error 都转成
 * [McpResult.isError] 或 [McpClientException],不抛到任务循环外。
 * 令牌等自定义头只放在请求里,不写日志。
 */
class HttpMcpEndpoint private constructor(
    override val serverId: String,
    private val url: HttpUrl,
    private val http: OkHttpClient,
    private val headers: suspend () -> Map<String, String>,
    private val protocolVersion: String,
    private val sessionId: String?,
    private val ids: AtomicLong,
    private val tools: List<McpToolDescriptor>,
    private val resources: List<McpResourceDescriptor>,
    private val prompts: List<McpPromptDescriptor>,
    private val timeoutSec: Int,
    val serverName: String?,
    override val instructions: String?,
    @Volatile private var lastHeaders: Map<String, String>,
) : McpRpcEndpoint {
    private val json = Json { ignoreUnknownKeys = true }
    // MCP 端点不应该靠重定向跳转;禁止重定向,避免把请求(含认证头)带去别的主机。
    // 读超时跟随 server 的 timeoutSec,不沿用共享客户端的读超时,否则慢工具会提前失败
    private val client = http.newBuilder().readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val link = McpLinkState()

    override val alive: Boolean get() = link.alive
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    /** 关闭会话(如果服务端给了会话编号);失败忽略。 */
    override fun close() {
        link.markLost(IOException("MCP connection closed"))
        val sid = sessionId ?: return
        runCatching {
            val request = Request.Builder().url(url).delete()
                .apply { lastHeaders.forEach { (k, v) -> header(k, v) } }
                .header("MCP-Session-Id", sid)
                .header("MCP-Protocol-Version", protocolVersion)
                .build()
            // 关闭不阻塞调用方(设置页/任务收尾);失败忽略
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            })
        }
    }

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        link.ensureAlive()
        val id = ids.incrementAndGet()
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val response = post(body.toString())
        // 带会话编号的请求回 404 = 服务端已丢掉这个会话,请求没被处理;标记已断,交给上层重新握手后重发
        if (response.code == 404 && sessionId != null) {
            link.markLost(IOException("MCP session expired"))
            throw McpSessionLostException("MCP session expired (HTTP 404) for $method")
        }
        if (response.code !in 200..299) throw McpClientException("MCP server returned HTTP ${response.code} for $method")
        val message = parseMessages(response.body).firstOrNull { it.matchesId(id) }
            ?: throw McpClientException("MCP server returned no response for $method")
        val error = message["error"]
        if (error != null) {
            val msg = (error as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: "JSON-RPC error"
            throw McpClientException("MCP server rejected $method: $msg")
        }
        return message["result"] as? JsonObject ?: throw McpClientException("MCP server returned no result for $method")
    }

    private suspend fun post(body: String): RawResponse {
        val builder = Request.Builder().url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", protocolVersion)
        sessionId?.let { builder.header("MCP-Session-Id", it) }
        // 请求头(含 OAuth 令牌)每次现取:任务很长时令牌过期,由宿主按已有逻辑刷新
        val current = headers().also { lastHeaders = it }
        current.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Accept", true)) builder.header(k, v) }
        val request = builder.post(body.toRequestBody(JSON_MEDIA)).build()
        return client.newCall(request).awaitBody(timeoutSec) { response ->
            RawResponse(response.code, response.header("Mcp-Session-Id"), response.body?.string().orEmpty())
        }
    }

    private fun sseMessages(body: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        val data = StringBuilder()
        fun flush() {
            if (data.isNotEmpty()) {
                runCatching { json.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()?.let(out::add)
                data.clear()
            }
        }
        for (line in body.lineSequence()) {
            when {
                line.isBlank() -> flush()
                line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
            }
        }
        flush()
        return out
    }

    private fun parseMessages(body: String): List<JsonObject> {
        if (body.trimStart().startsWith("{")) {
            return listOfNotNull(runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
        }
        return sseMessages(body)
    }

    // 带 method 的是服务端发来的请求,它的 id 和我们的请求编号各自独立;既没有 result 也没有 error 的也不是回复
    private fun JsonObject.matchesId(id: Long): Boolean =
        "method" !in this && ("result" in this || "error" in this) &&
            (this["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() == id

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * 连接并读取工具目录。返回的 endpoint 已经初始化;失败时 [Result.failure] 里是 [McpClientException]。
         * [clientInfo] 里的 name/version 只用于 initialize,不参与认证。
         */
        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Galaxy",
            clientVersion: String = "1",
            protocolVersion: String = MCP_PROTOCOL_VERSION,
            headerSource: (suspend () -> Map<String, String>)? = null,
        ): Result<HttpMcpEndpoint> = runCatching {
            val parsed = url.toHttpUrlOrNull() ?: throw McpClientException("invalid MCP server URL")
            require(timeoutSec in 1..600) { "timeoutSec must be 1..600" }
            // 每次请求现取请求头;握手用这一刻的
            val source: suspend () -> Map<String, String> = headerSource ?: { headers }
            @Suppress("NAME_SHADOWING") val headers = source()
            val ids = AtomicLong(0)
            // initialize 不带会话和版本头;它的回复给出会话编号和协商好的版本,之后每个请求都带上
            var session: String? = null
            var negotiated: String? = null
            val request: suspend (String, JsonObject) -> JsonObject = { method, params ->
                val id = ids.incrementAndGet()
                val body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                }
                val response = postRaw(parsed, body.toString(), headers, timeoutSec, http, session, negotiated)
                if (response.code !in 200..299) throw McpClientException("MCP $method returned HTTP ${response.code}")
                val message = parseMessages(response.body).firstOrNull { it.matchesId(id) }
                    ?: throw McpClientException("MCP $method returned no response")
                message["error"]?.let { throw McpClientException("MCP $method rejected: ${mcpErrorMessage(it)}") }
                val result = message["result"] as? JsonObject ?: throw McpClientException("MCP $method returned no result")
                if (method == "initialize") {
                    session = response.sessionId
                    negotiated = (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull ?: protocolVersion
                }
                result
            }
            val notify: suspend (String) -> Unit = { method ->
                val body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    putJsonObject("params") {}
                }
                runCatching { postRaw(parsed, body.toString(), headers, timeoutSec, http, session, negotiated) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            val handshake = mcpHandshake(protocolVersion, clientName, clientVersion, request, notify)

            HttpMcpEndpoint(
                serverId = serverId,
                url = parsed,
                http = http,
                headers = source,
                protocolVersion = handshake.protocolVersion,
                sessionId = session,
                ids = ids,
                tools = handshake.tools,
                resources = handshake.resources,
                prompts = handshake.prompts,
                timeoutSec = timeoutSec,
                serverName = handshake.serverName,
                instructions = handshake.instructions,
                lastHeaders = headers,
            )
        }.onFailure { if (it is CancellationException) throw it }

        private fun JsonObject.matchesId(id: Long): Boolean =
            "method" !in this && ("result" in this || "error" in this) &&
                (this["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() == id

        private fun parseMessages(body: String): List<JsonObject> {
            if (body.trimStart().startsWith("{")) {
                return listOfNotNull(runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
            }
            val out = mutableListOf<JsonObject>()
            val data = StringBuilder()
            fun flush() {
                if (data.isNotEmpty()) {
                    runCatching { json.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()?.let(out::add)
                    data.clear()
                }
            }
            for (line in body.lineSequence()) {
                when {
                    line.isBlank() -> flush()
                    line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
                }
            }
            flush()
            return out
        }

        private suspend fun postRaw(
            url: HttpUrl,
            body: String,
            headers: Map<String, String>,
            timeoutSec: Int,
            http: OkHttpClient,
            session: String? = null,
            protocolVersion: String? = null,
        ): RawResponse {
            val builder = Request.Builder().url(url)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
            if (protocolVersion != null) builder.header("MCP-Protocol-Version", protocolVersion)
            if (session != null) builder.header("MCP-Session-Id", session)
            headers.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Accept", true)) builder.header(k, v) }
            val request = builder.post(body.toRequestBody(JSON_MEDIA)).build()
            val client = http.newBuilder().callTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).build()
            return client.newCall(request).awaitBody(timeoutSec) { response ->
                RawResponse(response.code, response.header("Mcp-Session-Id"), response.body?.string().orEmpty())
            }
        }

        private data class RawResponse(val code: Int, val sessionId: String?, val body: String)
    }
}

private val JSON_MEDIA = "application/json".toMediaType()

/** OkHttp 的异步调用包成可取消的 suspend;取消时取消底层 call。 */
internal suspend fun Call.await(timeoutSec: Int): Response = suspendCancellableCoroutine { continuation ->
    timeout()?.timeout(timeoutSec.toLong(), TimeUnit.SECONDS)
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}

/** SSE 长连接不能设整次调用超时(会在一段时间后掐断流);只等响应头,之后的超时由协议层控制。 */
internal suspend fun Call.awaitStream(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}
