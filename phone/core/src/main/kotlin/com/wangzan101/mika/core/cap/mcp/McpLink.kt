package com.wangzan101.mika.core.cap.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.IOException

/** 会话失效或连接已断,请求没有送到服务端:重连握手后可以安全重发一次。 */
class McpSessionLostException(message: String) : IOException(message)

/**
 * 一条连接的「已断」状态,三种传输共用:读循环结束(SSE 流断开、stdio 进程退出)或会话失效(HTTP 404)时标记。
 * 先标记再让挂起中的请求失败;新请求挂进等待表之后、发出之前查一次,已断就不发,也不会干等到超时。
 */
internal class McpLinkState {
    @Volatile var lost: Throwable? = null
        private set
    val alive: Boolean get() = lost == null

    fun markLost(cause: Throwable) {
        if (lost == null) lost = cause
    }

    fun ensureAlive() {
        lost?.let { throw McpSessionLostException("MCP connection lost: ${it.message ?: it.javaClass.simpleName}") }
    }
}

/** 能直接发 JSON-RPC、报告连接是否还活着的传输;[ResilientMcpEndpoint] 靠它判断何时重连。 */
interface McpRpcEndpoint : McpEndpoint, Closeable {
    val alive: Boolean
    suspend fun rpc(method: String, params: JsonObject): JsonObject

    override suspend fun call(name: String, arguments: JsonObject): McpResult = mcpCallTool(tools(), name, arguments, ::rpc)
    override suspend fun readResource(uri: String): McpResult = mcpRpcResult({ rpc("resources/read", buildJsonObject { put("uri", uri) }) }, ::mcpResourceResult)
    override suspend fun getPrompt(name: String, arguments: JsonObject): McpResult = mcpRpcResult({
        rpc("prompts/get", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
    }, ::mcpPromptResult)
}

/**
 * 任务期间保持连接可用:当前连接已断(读循环结束、会话失效)时先重新连接握手再发;
 * 请求在发出前就发现连接已断([McpSessionLostException])时,重连后重发一次。
 * 已经发出去、等回复时断开的请求直接失败,不重发(结果未知,避免重复副作用)。
 * 目录(tools/resources/prompts)沿用第一次连接时的,和 [McpEndpoint] 的约定一致。
 */
class ResilientMcpEndpoint(
    first: McpRpcEndpoint,
    private val reconnect: suspend () -> McpRpcEndpoint,
) : McpRpcEndpoint {
    override val serverId: String = first.serverId
    override val instructions: String? = first.instructions
    private val tools = first.tools()
    private val resources = first.resources()
    private val prompts = first.prompts()
    private val mutex = Mutex()
    @Volatile private var current: McpRpcEndpoint = first
    @Volatile private var closed = false

    override val alive: Boolean get() = !closed
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val endpoint = current.let { if (it.alive) it else renew(it) }
        return try {
            endpoint.rpc(method, params)
        } catch (e: McpSessionLostException) {
            renew(endpoint).rpc(method, params)
        }
    }

    private suspend fun renew(stale: McpRpcEndpoint): McpRpcEndpoint = mutex.withLock {
        if (closed) throw McpClientException("MCP connection closed")
        if (current !== stale) return@withLock current
        runCatching { stale.close() }
        val fresh = try {
            reconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw McpClientException("MCP server reconnect failed: ${e.message ?: e.javaClass.simpleName}", e)
        }
        current = fresh
        fresh
    }

    override fun close() {
        closed = true
        current.close()
    }
}

/** tools/call:三种传输和 [ResilientMcpEndpoint] 共用;网络、协议错误变成 isError 结果,不抛到任务循环。 */
internal suspend fun mcpCallTool(
    tools: List<McpToolDescriptor>,
    name: String,
    arguments: JsonObject,
    rpc: suspend (String, JsonObject) -> JsonObject,
): McpResult {
    if (tools.none { it.name == name }) return McpResult("unknown MCP tool: $name", isError = true)
    return mcpRpcResult({
        rpc("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
    }, ::mcpToolResult)
}

internal suspend fun mcpRpcResult(request: suspend () -> JsonObject, parse: (JsonObject) -> McpResult): McpResult {
    val result = try {
        request()
    } catch (e: McpClientException) {
        return McpResult(e.message.orEmpty(), isError = true)
    } catch (e: IOException) {
        return McpResult("MCP server request failed: ${e.message ?: e.javaClass.simpleName}", isError = true)
    }
    return try {
        parse(result)
    } catch (e: Exception) {
        McpResult("MCP server returned an unreadable result: ${e.message ?: e.javaClass.simpleName}", isError = true)
    }
}
