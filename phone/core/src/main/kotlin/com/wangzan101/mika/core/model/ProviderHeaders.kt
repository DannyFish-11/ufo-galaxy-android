package com.wangzan101.mika.core.model

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Metadata attached to provider requests so credentials can be removed on a cross-origin redirect. */
data class ProviderHeadersTag(val names: Set<String>, val sensitiveNames: Set<String> = emptySet())

/** Header rules shared by provider settings and the HTTP request builder. */
object ProviderHeaderPolicy {
    private val protected = setOf(
        "accept-encoding", "connection", "content-length", "expect", "host", "keep-alive", "proxy-authenticate",
        "proxy-authorization", "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade",
    )

    fun isNameLegal(name: String): Boolean =
        name.isNotBlank() && name == name.trim() && name.all { isTokenChar(it) } && name.lowercase() !in protected

    fun isValueLegal(value: String): Boolean = ApiKeyText.isHeaderLegal(value)

    fun isLegal(name: String, value: String): Boolean = isNameLegal(name) && isValueLegal(value)

    private fun isTokenChar(c: Char): Boolean = c.code in 0x21..0x7E && c !in "()<>@,;:\\\"/[]?={}"
}

private fun HttpUrl.sameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

/** Keep the saved origin with the templates, including when a model or a voice binding supplies its own URL. */
class ProviderRequestHeaders(
    baseUrl: String,
    private val defaults: Map<String, String>,
    private val templates: Map<String, String>,
) : AbstractMap<String, String>() {
    private val origin = baseUrl.trim().toHttpUrlOrNull()
    private fun merge(custom: Map<String, String>): Map<String, String> =
        defaults.filterKeys { name -> custom.keys.none { it.equals(name, true) } } + custom

    override val entries = merge(templates).entries
    override fun toString() = "ProviderRequestHeaders(redacted)"

    internal fun customNames(resolved: Map<String, String>) = resolved.filter { (name, value) -> defaults[name] != value }.keys

    internal fun forRequest(url: HttpUrl, apiKey: String?): Map<String, String> {
        if (origin?.sameOrigin(url) != true) return defaults
        val custom = if (apiKey.isNullOrEmpty()) templates.filterValues { !it.contains(API_KEY) }
            else templates.mapValues { (_, value) -> value.replace(API_KEY, apiKey) }
        return merge(custom)
    }

    companion object {
        const val API_KEY = "{{apiKey}}"
    }
}

/** Resolve only after this attempt has selected its key. OkHttp replaces names case-insensitively. */
fun Request.withHeaders(
    headers: Map<String, String>, apiKey: String?, authHeader: String? = "Authorization",
): Request {
    val resolved = (headers as? ProviderRequestHeaders)?.forRequest(url, apiKey) ?: headers
    val builder = newBuilder()
    if (authHeader != null && !apiKey.isNullOrEmpty() && resolved.keys.none { it.equals(authHeader, true) }) {
        builder.headerOrReject(authHeader, if (authHeader == "Authorization") "Bearer $apiKey" else apiKey)
    }
    resolved.forEach { (name, value) -> builder.headerOrReject(name, value) }
    val names = resolved.keys + listOfNotNull(authHeader)
    if (names.isNotEmpty()) {
        val sensitive = if (headers is ProviderRequestHeaders) headers.customNames(resolved) + listOfNotNull(authHeader) else emptySet()
        builder.tag(ProviderHeadersTag::class.java, ProviderHeadersTag(names, sensitive))
    }
    return builder.build()
}

/** Inspect every network hop, including redirects following a same-origin hop. */
fun providerHeadersRedirectInterceptor(chain: Interceptor.Chain): Response {
    val request = chain.request()
    val initial = chain.call().request()
    val tag = initial.tag(ProviderHeadersTag::class.java)
    if (tag == null || initial.url.sameOrigin(request.url)) return chain.proceed(request)
    return chain.proceed(request.newBuilder().apply { tag.names.forEach(::removeHeader) }.build())
}

/** A gateway may quote a rejected header in the body that is sent to traces and error dialogs. */
fun redactProviderHeaderErrors(chain: Interceptor.Chain): Response {
    val request = chain.request()
    val response = chain.proceed(request)
    val tag = request.tag(ProviderHeadersTag::class.java) ?: return response
    if (response.isSuccessful || tag.sensitiveNames.isEmpty()) return response
    val body = response.body ?: return response
    val secrets = tag.sensitiveNames.mapNotNull { request.header(it) }.filter { it.length >= 8 }.sortedByDescending { it.length }
    if (secrets.isEmpty()) return response
    val safe = secrets.fold(body.string()) { text, value -> text.replace(value, "[redacted]") }
    return response.newBuilder().body(safe.toResponseBody(body.contentType())).build()
}
