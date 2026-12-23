package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.HttpSupport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal sealed interface Handshake {
    data class Ok(val sessionId: String, val answer: String) : Handshake
    data class Refused(val end: SkydiveEnd, val detail: String) : Handshake
}

private val JSON_TYPE = "application/json".toMediaType()
private val JSON = Json { ignoreUnknownKeys = true }

/** 握手:带 offer POST,拿回会话 id 和 answer;401 时刷新令牌再试一次;403 可能只是报的版本太旧,有更新的版本号就换上再试一次。读不出应答为 null。 */
internal suspend fun skydiveHandshake(port: SkydivePort, link: SkydiveLink, first: SkydiveCredentials, model: String, url: String): Handshake? {
    var creds = first
    var version = port.clientVersion
    var refreshed = false
    var updated = false
    while (true) {
        val body = SkydiveProtocol.handshakeBody(link.offerSdp, model).toString().toRequestBody(JSON_TYPE)
        val req = Request.Builder().url(url)
            .header("Authorization", "Bearer ${creds.accessToken}")
            .header("ChatGPT-Account-ID", creds.accountId)
            .header("Content-Type", "application/json")
            .apply { SkydiveProtocol.headers(version).forEach { (k, v) -> header(k, v) } }
            .post(body).build()
        val raw = HttpSupport.execute(port.http, req)
        when (raw.status) {
            200, 201 -> return SkydiveProtocol.parseHandshake(raw.body)?.let { (id, sdp) -> Handshake.Ok(id, sdp) }
            401 -> if (!refreshed) {
                refreshed = true
                creds = try { port.credentials(fresh = true) } catch (e: SkydiveSignInNeeded) {
                    return Handshake.Refused(SkydiveEnd.SignInNeeded, "http_401")
                }
            } else return Handshake.Refused(SkydiveEnd.SignInNeeded, "http_401")
            403 -> {
                val newer = if (updated) null else port.newerClientVersion()?.takeIf { SkydiveProtocol.isNewer(it, version) }
                if (newer == null) return Handshake.Refused(SkydiveEnd.NotEligible, "http_403 " + raw.body.take(200))
                updated = true
                version = newer
            }
            else -> return Handshake.Refused(SkydiveEnd.Failed, "http_${raw.status} " + raw.body.take(200))
        }
    }
}

/** 事件里有给人看/听的文字(transcript、text、delta)时取出来。 */
internal fun skydiveSpokenText(raw: String): String? {
    val v = runCatching { JSON.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    for (k in listOf("transcript", "text", "delta")) {
        (v[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return null
}
