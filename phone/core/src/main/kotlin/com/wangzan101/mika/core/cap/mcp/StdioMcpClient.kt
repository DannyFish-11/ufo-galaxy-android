package com.wangzan101.mika.core.cap.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** 一条长驻的 stdio 进程;由宿主(手机的 Linux 沙箱)启动,不是 App 直接 exec。 */
interface McpStdioProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream
}

/** 启动 stdio server;[workspace] 是沙箱里的对话工作区,[environment] 是解析出的显式环境(秘密经这里进进程,不进 argv)。 */
fun interface McpStdioLauncher {
    suspend fun launch(workspace: String, argv: List<String>, environment: Map<String, String>): McpStdioProcess
}

/**
 * MCP 的 stdio 传输(换行分隔的 JSON-RPC):stdin 写请求,stdout 读响应,stderr 只读不解析。
 *
 * 进程必须在 Linux 沙箱里启动,而不是 App 进程直接 exec:stdio server 是用户装的第三方程序,
 * 不应该拿到 App 私有目录(令牌、对话)的读取权限。这里的 [McpStdioLauncher] 由 App 的沙箱实现。
 *
 * 和别的传输一样:目录在连接时冻结,已送达的 `tools/call` 不自动重试,关闭时杀掉整条进程树。
 * 进程输出关闭后记成已断([McpLinkState]),之后的请求立即抛 [McpSessionLostException],由 [ResilientMcpEndpoint] 重连。
 */
class StdioMcpEndpoint private constructor(
    override val serverId: String,
    private val process: McpStdioProcess,
    private val pending: ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>,
    private val ids: AtomicLong,
    private val scope: CoroutineScope,
    private val link: McpLinkState,
    private val tools: List<McpToolDescriptor>,
    private val resources: List<McpResourceDescriptor>,
    private val prompts: List<McpPromptDescriptor>,
    private val timeoutSec: Int,
    val serverName: String?,
    override val instructions: String?,
) : McpRpcEndpoint {

    override val alive: Boolean get() = link.alive
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val id = ids.incrementAndGet()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        try {
            // 进程输出已关(进程退出)就不发:回复永远回不来,干等只会等满超时
            link.ensureAlive()
            write(buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                put("params", params)
            }.toString())
            val message = withTimeoutOrNull(timeoutSec * 1000L) { deferred.await() }
                ?: throw McpClientException("MCP server did not answer $method in time")
            message["error"]?.let { throw McpClientException("MCP server rejected $method: ${mcpErrorMessage(it)}") }
            return message["result"] as? JsonObject ?: throw McpClientException("MCP server returned no result for $method")
        } finally {
            pending.remove(id)
        }
    }

    private fun write(text: String) {
        try {
            synchronized(process.stdin) {
                process.stdin.write((text + "\n").toByteArray(Charsets.UTF_8))
                process.stdin.flush()
            }
        } catch (e: IOException) {
            throw McpClientException("MCP stdio process is not accepting input: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun close() {
        val error = IOException("MCP stdio connection closed")
        link.markLost(error)
        scope.cancel()
        runCatching { process.close() }
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
    }

    companion object {
        private const val MAX_LINE_CHARS = 4 * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * 启动并完成 initialize / tools/list 等握手。命令按 argv 直接执行(不经过 shell),
         * 由 [launcher] 在沙箱里启动;[workspace] 是沙箱里的对话 ID。
         */
        suspend fun connect(
            serverId: String,
            command: List<String>,
            launcher: McpStdioLauncher,
            workspace: String,
            environment: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Galaxy",
            clientVersion: String = "1",
            protocolVersion: String = MCP_PROTOCOL_VERSION,
        ): Result<StdioMcpEndpoint> {
            require(command.isNotEmpty()) { "stdio command is empty" }
            require(timeoutSec in 1..3600) { "timeoutSec must be 1..3600" }
            return try {
                Result.success(connectUnsafe(serverId, command, launcher, workspace, environment, timeoutSec, clientName, clientVersion, protocolVersion))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        private suspend fun connectUnsafe(
            serverId: String,
            command: List<String>,
            launcher: McpStdioLauncher,
            workspace: String,
            environment: Map<String, String>,
            timeoutSec: Int,
            clientName: String,
            clientVersion: String,
            protocolVersion: String,
        ): StdioMcpEndpoint {
            val process = launcher.launch(workspace, command, environment)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
            val link = McpLinkState()
            scope.launch { readMessages(process.stdout, pending, link) }
            scope.launch { drainQuietly(process.stderr) }
            try {
                val ids = AtomicLong(0)
                suspend fun write(text: String) {
                    try {
                        synchronized(process.stdin) {
                            process.stdin.write((text + "\n").toByteArray(Charsets.UTF_8))
                            process.stdin.flush()
                        }
                    } catch (e: IOException) {
                        throw McpClientException("MCP stdio process is not accepting input: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
                suspend fun request(method: String, params: JsonObject): JsonObject {
                    val id = ids.incrementAndGet()
                    val deferred = CompletableDeferred<JsonObject>()
                    pending[id] = deferred
                    try {
                        link.ensureAlive()
                        write(buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("method", method)
                            put("params", params)
                        }.toString())
                        val message = withTimeoutOrNull(timeoutSec * 1000L) { deferred.await() }
                            ?: throw McpClientException("MCP server did not answer $method in time")
                        message["error"]?.let { throw McpClientException("MCP server rejected $method: ${mcpErrorMessage(it)}") }
                        return message["result"] as? JsonObject
                            ?: throw McpClientException("MCP server returned no result for $method")
                    } finally {
                        pending.remove(id)
                    }
                }
                suspend fun notify(method: String) {
                    write(buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("method", method)
                        putJsonObject("params") {}
                    }.toString())
                }

                val handshake = mcpHandshake(
                    requestedProtocol = protocolVersion,
                    clientName = clientName,
                    clientVersion = clientVersion,
                    request = { method, params -> request(method, params) },
                    notify = { method -> notify(method) },
                )
                return StdioMcpEndpoint(
                    serverId = serverId,
                    process = process,
                    pending = pending,
                    ids = ids,
                    scope = scope,
                    link = link,
                    tools = handshake.tools,
                    resources = handshake.resources,
                    prompts = handshake.prompts,
                    timeoutSec = timeoutSec,
                    serverName = handshake.serverName,
                    instructions = handshake.instructions,
                )
            } catch (e: Throwable) {
                scope.cancel()
                runCatching { process.close() }
                throw e
            }
        }

        private suspend fun readMessages(
            input: InputStream,
            pending: ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>,
            link: McpLinkState,
        ) {
            try {
                val reader = input.bufferedReader(Charsets.UTF_8)
                while (true) {
                    val line = readLine(reader) ?: break
                    if (line.isBlank()) continue
                    val message = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
                    // 带 method 的是服务端发来的请求,id 可能和我们待回复的请求相同;既没有 result 也没有 error 的也不是回复
                    if ("method" in message || ("result" !in message && "error" !in message)) continue
                    val id = (message["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: continue
                    pending.remove(id)?.complete(message)
                }
                throw McpClientException("MCP stdio server closed its output")
            } catch (e: Throwable) {
                // 先记「已断」再让挂起中的请求失败:之后的请求不会再挂上去干等
                link.markLost(e)
                pending.values.forEach { it.completeExceptionally(e) }
                pending.clear()
            }
        }

        private suspend fun drainQuietly(input: InputStream) {
            runCatching {
                val reader = input.bufferedReader(Charsets.UTF_8)
                while (readLine(reader) != null) Unit
            }
        }

        /** 读一行,最多 [MAX_LINE_CHARS];超过就报错,避免恶意 server 用一条超长行撑爆内存。 */
        private fun readLine(reader: Reader): String? {
            val out = StringBuilder()
            var any = false
            while (true) {
                val c = reader.read()
                if (c < 0) return if (any) out.toString() else null
                any = true
                if (c == '\n'.code) return out.toString()
                if (c != '\r'.code) {
                    if (out.length >= MAX_LINE_CHARS) throw IOException("MCP stdio line too long")
                    out.append(c.toChar())
                }
            }
        }
    }
}

/**
 * 把命令字符串拆成 argv:支持单/双引号与反斜杠转义,不做变量展开,也不经过 shell。
 * 引号没闭合时抛 [McpClientException]。
 */
fun parseStdioCommand(line: String): List<String> {
    val out = mutableListOf<String>()
    val token = StringBuilder()
    var quote: Char? = null
    var escaped = false
    var started = false
    fun flush() {
        if (started || token.isNotEmpty()) {
            out += token.toString()
            token.clear()
            started = false
        }
    }
    for (c in line) {
        when {
            escaped -> {
                token.append(c)
                started = true
                escaped = false
            }
            c == '\\' && quote != '\'' -> {
                escaped = true
                started = true
            }
            quote != null -> {
                if (c == quote) quote = null else token.append(c)
                started = true
            }
            c == '\'' || c == '"' -> {
                quote = c
                started = true
            }
            c.isWhitespace() -> flush()
            else -> {
                token.append(c)
                started = true
            }
        }
    }
    if (escaped) token.append('\\')
    if (quote != null) throw McpClientException("unclosed quote in stdio command")
    flush()
    return out
}
