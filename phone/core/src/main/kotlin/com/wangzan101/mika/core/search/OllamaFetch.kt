package com.wangzan101.mika.core.search

import com.wangzan101.mika.core.model.ApiKeyText
import com.wangzan101.mika.core.net.JsonHttp
import com.wangzan101.mika.core.net.NetProxy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Ollama 网页抓取:`POST https://ollama.com/api/web_fetch`,`Authorization: Bearer`,请求体 `{"url"}`,
 * 返回 title、content(正文,Markdown)和 links。和 [OllamaSearch] 用同一个密钥。
 */
class OllamaFetch(
    apiKey: String,
    private val client: OkHttpClient = NetProxy.shared.client(),
    private val url: HttpUrl = URL.toHttpUrl(),
) : WebFetch {
    private val key = apiKey.trim()

    override suspend fun fetch(url: String): WebFetchResult {
        val target = WebFetch.parseUrl(url)
            ?: return WebFetchResult.Failure("invalid_url", "Enter an HTTP or HTTPS address.")
        if (!ApiKeyText.isHeaderLegal(key)) {
            return WebFetchResult.Failure("authentication_failed", "The configured API key contains unusable characters.")
        }
        val request = Request.Builder().url(this.url).header("Authorization", "Bearer $key")
            .post(JsonHttp.json(buildJsonObject { put("url", target.toString()) })).build()
        return JsonHttp.call(
            client, request, "fetch", timeoutSec = TIMEOUT_SEC,
            failure = { WebFetchResult.Failure(it.code, it.message, it.retryAfterSeconds) },
        ) { root -> parse(target.toString(), root) }
    }

    private fun parse(requested: String, root: JsonObject): WebFetchResult {
        val text = JsonHttp.text(root, "content")
        if (text.isEmpty()) return WebFetchResult.Failure("no_text", "The fetch service returned no readable text for the page.")
        val links = (root["links"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty().distinct()
        return WebFetchResult.Success(WebPage(requested, requested, JsonHttp.text(root, "title"), text, links))
    }

    companion object {
        const val URL = "https://ollama.com/api/web_fetch"
        private const val TIMEOUT_SEC = 60
    }
}
