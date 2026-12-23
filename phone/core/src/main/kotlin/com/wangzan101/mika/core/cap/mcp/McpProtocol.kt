package com.wangzan101.mika.core.cap.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 作为 MCP 客户端请求的协议版本:Streamable HTTP 与 stdio 共用。 */
internal const val MCP_PROTOCOL_VERSION = "2025-03-26"

/** 旧版 HTTP+SSE 传输只有这一代协议。 */
internal const val MCP_LEGACY_SSE_PROTOCOL_VERSION = "2024-11-05"

/** 服务端工具描述的统一解析;HTTP/SSE 两种传输共用同一套风险注解读取。 */
internal fun mcpToolDescriptor(o: JsonObject): McpToolDescriptor {
    val annotations = o["annotations"] as? JsonObject
    return McpToolDescriptor(
        name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        inputSchema = o["inputSchema"] as? JsonObject ?: JsonObject(emptyMap()),
        annotations = McpAnnotations(
            readOnlyHint = (annotations?.get("readOnlyHint") as? JsonPrimitive)?.booleanOrNull,
            destructiveHint = (annotations?.get("destructiveHint") as? JsonPrimitive)?.booleanOrNull,
            openWorldHint = (annotations?.get("openWorldHint") as? JsonPrimitive)?.booleanOrNull,
        ),
        estimatedCostUnits = (o["estimatedCostUnits"] as? JsonPrimitive)?.longOrNull ?: 0,
    )
}

/** JSON-RPC error 的文字;只取服务端 message,不含正文。 */
internal fun mcpErrorMessage(error: kotlinx.serialization.json.JsonElement?, fallback: String = "JSON-RPC error"): String =
    (error as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.contentOrNull } ?: fallback

internal fun mcpResourceDescriptor(o: JsonObject): McpResourceDescriptor = McpResourceDescriptor(
    uri = (o["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    mimeType = (o["mimeType"] as? JsonPrimitive)?.contentOrNull,
)

internal fun mcpPromptDescriptor(o: JsonObject): McpPromptDescriptor = McpPromptDescriptor(
    name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    arguments = (o["arguments"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { element ->
        (element as? JsonObject)?.let { arg ->
            McpPromptArgument(
                name = (arg["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                description = (arg["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                required = (arg["required"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    }.orEmpty(),
)

/**
 * 结果里的二进制(图片、音频、资源 blob)统一收集成附件,文字里只留带编号的占位;
 * 落盘、给模型看图由 mcpExecution 统一处理,不把 base64 塞进上下文。
 */
internal class McpAttachments {
    val list = mutableListOf<McpAttachment>()

    /** 解出 base64 就登记一个附件并返回占位;没有数据或解不开返回 null,由调用方退回旧占位。 */
    fun add(kind: String, mime: String?, base64: String?): String? {
        val bytes = base64?.let { runCatching { java.util.Base64.getMimeDecoder().decode(it) }.getOrNull() } ?: return null
        val type = mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        list += McpAttachment(kind, type, bytes)
        return "[$kind: $type, attachment ${list.size}]"
    }

    /** 嵌入资源:有 text 给文字,有 blob 按 mime 归成图片/音频/文件附件。 */
    fun resource(resource: JsonObject?): String? {
        (resource?.get("text") as? JsonPrimitive)?.contentOrNull?.let { return it }
        val mime = (resource?.get("mimeType") as? JsonPrimitive)?.contentOrNull
        val blob = (resource?.get("blob") as? JsonPrimitive)?.contentOrNull
        if (blob != null) add(mcpAttachmentKind(mime), mime, blob)?.let { return it }
        return (resource?.get("uri") as? JsonPrimitive)?.contentOrNull
    }
}

/** MIME 的类型部分(去掉 `; charset=…` 这类参数、去空白、转小写),和落盘时的扩展名解析同一个口径。 */
internal fun mcpMediaType(mime: String): String = mime.substringBefore(';').trim().lowercase()

internal fun mcpAttachmentKind(mime: String?): String {
    val type = mime?.let(::mcpMediaType) ?: return "file"
    return when {
        type.startsWith("image/") -> "image"
        type.startsWith("audio/") -> "audio"
        else -> "file"
    }
}

/** resources/read 的 contents[];blob 变成附件。 */
internal fun mcpResourceResult(result: JsonObject): McpResult {
    val contents = result["contents"] as? kotlinx.serialization.json.JsonArray
    val attachments = McpAttachments()
    val text = contents?.mapNotNull { element -> attachments.resource(element as? JsonObject) }?.joinToString("\n").orEmpty()
    return McpResult(text.ifEmpty { result.toString() }, attachments = attachments.list)
}

/** prompts/get 的 description + messages[];角色和文本拼成可读的一段。 */
internal fun mcpPromptResult(result: JsonObject): McpResult {
    val description = (result["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val messages = result["messages"] as? kotlinx.serialization.json.JsonArray
    val attachments = McpAttachments()
    val body = messages?.mapNotNull { element ->
        val message = element as? JsonObject ?: return@mapNotNull null
        val role = (message["role"] as? JsonPrimitive)?.contentOrNull ?: "message"
        val content = message["content"] as? JsonObject ?: return@mapNotNull null
        when ((content["type"] as? JsonPrimitive)?.contentOrNull) {
            "text" -> "$role: " + (content["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            "resource" -> "$role: " + attachments.resource(content["resource"] as? JsonObject).orEmpty()
            "image", "audio" -> {
                val kind = (content["type"] as JsonPrimitive).content
                val mime = (content["mimeType"] as? JsonPrimitive)?.contentOrNull
                "$role: " + (attachments.add(kind, mime, (content["data"] as? JsonPrimitive)?.contentOrNull)
                    ?: "[$kind: ${mime.orEmpty()}]")
            }
            else -> null
        }
    }?.joinToString("\n").orEmpty()
    return McpResult(listOfNotNull(description.takeIf { it.isNotBlank() }, body.takeIf { it.isNotBlank() })
        .joinToString("\n"), attachments = attachments.list)
}

/** tools/call 的 content[]、structuredContent 和成本;三种传输共用。 */
internal fun mcpToolResult(result: JsonObject): McpResult {
    val isError = (result["isError"] as? JsonPrimitive)?.booleanOrNull == true
    val content = result["content"] as? kotlinx.serialization.json.JsonArray
    var hasText = false
    val attachments = McpAttachments()
    val text = content?.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        when ((item["type"] as? JsonPrimitive)?.contentOrNull) {
            "text" -> (item["text"] as? JsonPrimitive)?.contentOrNull?.also { hasText = true }
            "resource" -> {
                val resource = item["resource"] as? JsonObject
                attachments.resource(resource)?.also { if ((resource?.get("blob") as? JsonPrimitive) == null) hasText = true }
            }
            "image", "audio" -> {
                val kind = (item["type"] as JsonPrimitive).content
                val mime = (item["mimeType"] as? JsonPrimitive)?.contentOrNull
                attachments.add(kind, mime, (item["data"] as? JsonPrimitive)?.contentOrNull)
                    ?: mime?.let { "[$kind: $it]" } ?: "[$kind]"
            }
            "resource_link" -> (item["uri"] as? JsonPrimitive)?.contentOrNull?.let { "[resource_link: $it]" } ?: "[resource_link]"
            else -> null
        }
    }?.joinToString("\n").orEmpty()
    val structured = result["structuredContent"]
    // 只有占位说明(图片、音频、资源链接)时,structuredContent 也一并给模型
    val full = when {
        text.isEmpty() -> structured?.toString().orEmpty()
        hasText || structured == null -> text
        else -> text + "\n" + structured
    }
    val cost = (result["_meta"] as? JsonObject)?.get("costUnits")?.jsonPrimitive?.longOrNull ?: 0L
    return McpResult(full, isError = isError, costUnits = cost, attachments = attachments.list)
}
