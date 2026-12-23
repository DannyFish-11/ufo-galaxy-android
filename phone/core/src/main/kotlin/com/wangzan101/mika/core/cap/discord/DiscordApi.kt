package com.wangzan101.mika.core.cap.discord

import com.wangzan101.mika.core.run.ChannelMarkup
import com.wangzan101.mika.core.run.ChannelText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable
data class DiscordUser(
    val id: String,
    val username: String,
    @SerialName("global_name") val globalName: String? = null,
    val bot: Boolean = false,
) {
    fun displayLabel(): String = globalName?.takeIf { it.isNotBlank() } ?: "@$username"
}

@Serializable
data class DiscordApplication(
    val id: String,
    val name: String = "",
    val flags: Long = 0L,
)

@Serializable
data class DiscordAttachment(
    val id: String,
    val filename: String,
    val size: Long = 0L,
    val url: String,
    @SerialName("proxy_url") val proxyUrl: String? = null,
    @SerialName("content_type") val contentType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
) {
    fun isImage(): Boolean {
        val ct = contentType?.lowercase().orEmpty()
        if (ct.startsWith("image/")) return true
        val lower = filename.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".gif")
    }
}

@Serializable
data class DiscordReferencedMessage(
    val id: String,
    val content: String = "",
    val author: DiscordUser? = null,
    val attachments: List<DiscordAttachment> = emptyList(),
)

@Serializable
data class DiscordMessage(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("guild_id") val guildId: String? = null,
    val author: DiscordUser,
    val content: String = "",
    val attachments: List<DiscordAttachment> = emptyList(),
    @SerialName("referenced_message") val referencedMessage: DiscordReferencedMessage? = null,
)

@Serializable
private data class GatewayResponse(
    val url: String,
)

@Serializable
private data class RateLimitResponse(
    @SerialName("retry_after") val retryAfter: Double = 1.0,
)

@Serializable
private data class SentMessageId(
    val id: String? = null,
)

class DiscordApiException(
    val httpCode: Int,
    val apiCode: Int? = null,
    override val message: String,
) : IOException(message), com.wangzan101.mika.core.run.ChannelRejection

class DiscordAuthException(message: String) : IOException(message), com.wangzan101.mika.core.run.ChannelRejection

data class DiscordBotIdentity(
    val user: DiscordUser,
    val application: DiscordApplication,
)

class DiscordApi(
    private val http: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyBot(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val user = getCurrentUser(token)
        val app = getCurrentApplication(token)
        DiscordBotIdentity(user, app)
    }

    suspend fun getCurrentUser(rawToken: String): DiscordUser = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val body = executeJson(
            Request.Builder()
                .url("$baseUrl/users/@me")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build(),
        )
        json.decodeFromString(DiscordUser.serializer(), body)
    }

    suspend fun getCurrentApplication(rawToken: String): DiscordApplication = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val body = executeJson(
            Request.Builder()
                .url("$baseUrl/oauth2/applications/@me")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build(),
        )
        json.decodeFromString(DiscordApplication.serializer(), body)
    }

    suspend fun getGatewayUrl(rawToken: String): String = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val body = executeJson(
            Request.Builder()
                .url("$baseUrl/gateway/bot")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build(),
        )
        val raw = json.decodeFromString(GatewayResponse.serializer(), body).url.trimEnd('/')
        "$raw/?v=10&encoding=json"
    }

    /**
     * 私信 [channelId] 里 [afterId] 之后的消息,按时间从旧到新。离线期间漏掉的消息靠它补。
     * 接口带 `after` 时给紧挨着它之后的最多 [limit] 条(数组从新到旧);给满一页时用这一页最新那条接着 `after=` 往后翻,
     * 翻到不满一页为止。先取完再按从旧到新交给调用方,任务照用户发的先后起。
     */
    suspend fun messagesAfter(rawToken: String, channelId: String, afterId: String, limit: Int = 100): List<DiscordMessage> =
        withContext(Dispatchers.IO) {
            val token = sanitizeToken(rawToken)
            val collected = mutableListOf<DiscordMessage>()
            var cursor = afterId
            while (true) {
                val page = channelMessages(token, channelId, "after=$cursor", limit)
                val fresh = page.filter { snowflakeAfter(it.id, cursor) }
                collected += fresh
                // 游标每页严格往后走(只取比它新的),循环一定停得下来
                val newest = fresh.maxWithOrNull(SNOWFLAKE_ORDER)?.id ?: break
                if (page.size < limit) break
                cursor = newest
            }
            collected.sortedWith(SNOWFLAKE_ORDER)
        }

    /** 私信历史的一页,接口按从新到旧给。[query] 是 `after=`。 */
    private suspend fun channelMessages(token: String, channelId: String, query: String, limit: Int): List<DiscordMessage> =
        json.decodeFromString(
            ListSerializer(DiscordMessage.serializer()),
            executeJsonWithRateLimit(
                Request.Builder()
                    .url("$baseUrl/channels/$channelId/messages?$query&limit=$limit")
                    .header("Authorization", "Bot $token")
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build(),
            ),
        )

    /** 雪花编号 [id] 是不是在 [after] 之后:位数多的更新,同位数按字典序。 */
    private fun snowflakeAfter(id: String, after: String): Boolean =
        id.length > after.length || (id.length == after.length && id > after)

    suspend fun sendTyping(rawToken: String, channelId: String) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = Request.Builder()
            .url("$baseUrl/channels/$channelId/typing")
            .header("Authorization", "Bot $token")
            .header("User-Agent", USER_AGENT)
            .post("".toRequestBody(null))
            .build()
        http.newCall(req).execute().use { /* best-effort typing indicator */ }
    }

    suspend fun sendMessage(
        rawToken: String,
        channelId: String,
        text: String,
        replyToMessageId: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val chunks = ChannelText.prepare(text, ChannelMarkup.Markdown, MAX_MESSAGE_CHARS).ifEmpty { listOf(" ") }
        var firstMessageId: String? = null
        chunks.forEachIndexed { idx, chunk ->
            val payload = buildJsonObject {
                put("content", chunk)
                // 切成几条时每一条都引用同一条消息,不让后面几条变成频道里的普通消息(和 Slack 的消息列一样)
                if (!replyToMessageId.isNullOrBlank()) {
                    put("message_reference", buildJsonObject {
                        put("message_id", replyToMessageId)
                        put("fail_if_not_exists", false)
                    })
                }
            }.toString()
            val body = executeJsonWithRateLimit(
                Request.Builder()
                    .url("$baseUrl/channels/$channelId/messages")
                    .header("Authorization", "Bot $token")
                    .header("User-Agent", USER_AGENT)
                    .post(payload.toRequestBody(jsonMedia))
                    .build(),
            )
            if (idx == 0) {
                firstMessageId = runCatching {
                    json.decodeFromString(SentMessageId.serializer(), body).id?.takeIf { it.isNotBlank() }
                }.getOrNull()
            }
        }
        firstMessageId
    }

    suspend fun deleteMessage(rawToken: String, channelId: String, messageId: String): Unit = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        executeJsonWithRateLimit(
            Request.Builder()
                .url("$baseUrl/channels/$channelId/messages/$messageId")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .delete()
                .build(),
        )
    }

    suspend fun sendPhoto(
        rawToken: String,
        channelId: String,
        bytes: ByteArray,
        fileName: String,
        caption: String = "",
        /** 有值时引用这条消息(和文字的 message_reference 同一个值)。 */
        replyToMessageId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val safeName = fileName.ifBlank { "image.jpg" }
        val mime = when {
            safeName.endsWith(".png", ignoreCase = true) -> "image/png"
            safeName.endsWith(".webp", ignoreCase = true) -> "image/webp"
            safeName.endsWith(".gif", ignoreCase = true) -> "image/gif"
            else -> "image/jpeg"
        }.toMediaType()
        val payloadJson = buildJsonObject {
            if (caption.isNotBlank()) put("content", caption.take(MAX_MESSAGE_CHARS))
            if (!replyToMessageId.isNullOrBlank()) {
                put("message_reference", buildJsonObject {
                    put("message_id", replyToMessageId)
                    put("fail_if_not_exists", false)
                })
            }
        }.toString()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("payload_json", null, payloadJson.toRequestBody(jsonMedia))
            .addFormDataPart("files[0]", safeName, bytes.toRequestBody(mime))
            .build()
        executeJsonWithRateLimit(
            Request.Builder()
                .url("$baseUrl/channels/$channelId/messages")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .post(body)
                .build(),
        )
    }

    suspend fun downloadAttachment(url: String, maxBytes: Long = MAX_DOWNLOAD_BYTES): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw DiscordApiException(res.code, message = "Discord attachment download failed (${res.code})")
            val body = res.body ?: throw IOException("Empty attachment body")
            val len = body.contentLength()
            if (len > maxBytes) throw IOException("Attachment exceeds limit ($len > $maxBytes)")
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) throw IOException("Attachment exceeds limit ($total > $maxBytes)")
                    out.write(buf, 0, read)
                }
            }
            out.toByteArray()
        }
    }

    private suspend fun executeJsonWithRateLimit(req: Request): String {
        return try {
            executeJson(req)
        } catch (e: DiscordApiException) {
            if (e.httpCode == 429) {
                val waitMs = e.message.substringAfter("retry_after=", "").toDoubleOrNull()
                    ?.let { (it * 1000.0).toLong().coerceIn(250L, 15_000L) } ?: 1_500L
                delay(waitMs)
                executeJson(req)
            } else {
                throw e
            }
        }
    }

    private fun executeJson(req: Request): String {
        try {
            http.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (res.code == 401 || res.code == 403) {
                    if (res.code == 401) throw DiscordAuthException("Discord bot token rejected (401)")
                }
                if (res.code == 429) {
                    val retryAfter = runCatching { json.decodeFromString(RateLimitResponse.serializer(), raw).retryAfter }.getOrDefault(1.5)
                    throw DiscordApiException(429, message = "Rate limited retry_after=$retryAfter")
                }
                if (!res.isSuccessful) {
                    val code = runCatching {
                        (json.parseToJsonElement(raw) as? JsonObject)?.get("code")?.toString()?.toIntOrNull()
                    }.getOrNull()
                    throw DiscordApiException(res.code, code, "Discord API ${res.code}: ${raw.take(200)}")
                }
                return raw
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://discord.com/api/v10"
        const val DEVELOPER_PORTAL_URL = "https://discord.com/developers/applications"
        const val MAX_MESSAGE_CHARS = 2000
        /** 雪花编号按数值比先后(位数多的更新,同位数按字典序)。 */
        val SNOWFLAKE_ORDER: Comparator<DiscordMessage> = compareBy({ it.id.length }, { it.id })
        const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L
        private const val USER_AGENT = "DiscordBot (https://github.com/wangzan101/Mika, 1.0)"
        private val TOKEN_PATTERN = Regex("^[A-Za-z0-9_-]{20,}\\.[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{20,}$")

        fun sanitizeToken(raw: String): String {
            val trimmed = raw.trim().trim('"', '\'')
            return if (trimmed.startsWith("Bot ", ignoreCase = true)) trimmed.substring(4).trim() else trimmed
        }

        fun isValidTokenFormat(raw: String): Boolean {
            val cleaned = sanitizeToken(raw)
            return TOKEN_PATTERN.matches(cleaned)
        }

        fun botInviteUrl(applicationId: String): String =
            "https://discord.com/oauth2/authorize?client_id=${applicationId.trim()}&scope=bot"

        fun dmProfileUrl(botUserId: String): String =
            "https://discord.com/users/${botUserId.trim()}"
    }
}
