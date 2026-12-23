package com.wangzan101.mika.settings

import com.wangzan101.mika.core.net.LocalHosts
import com.wangzan101.mika.core.model.usage.AllowanceSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 一家服务商的余额从哪里查:官方地址认得出、对方有查余额的接口时给 [source];本机、局域网里的服务记 [selfHosted]。 */
internal data class AllowanceRoute(
    val source: AllowanceSource? = null,
    val selfHosted: Boolean = false,
) {
    companion object {
        fun forProvider(provider: Provider): AllowanceRoute {
            val url = provider.baseUrl.trim().toHttpUrlOrNull() ?: return AllowanceRoute()
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
                return AllowanceRoute()
            }
            val preset = ProviderPresets.forBaseUrl(url.toString())
            if (LocalHosts.bypassesProxy(url.host) && (preset?.selfHosted == true || provider.name in selfHostedNames)) {
                return AllowanceRoute(selfHosted = true)
            }
            // DeepSeek 同时把不带 /v1 和带 /v1 的地址列为官方接入地址。
            val label = if (url.toString().trimEnd('/') == "https://api.deepseek.com/v1") "DeepSeek" else preset?.label
            return when (label) {
                "DeepSeek" -> AllowanceRoute(AllowanceSource.DeepSeek)
                "Kimi" -> AllowanceRoute(AllowanceSource.Kimi)
                "硅基流动" -> AllowanceRoute(AllowanceSource.SiliconFlow)
                "OpenRouter" -> AllowanceRoute(AllowanceSource.OpenRouter)
                else -> AllowanceRoute()
            }
        }

        private val selfHostedNames = ProviderPresets.all.filter { it.selfHosted }.map { it.label }.toSet()
    }
}
