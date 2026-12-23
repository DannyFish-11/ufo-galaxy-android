package com.wangzan101.mika.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.search.WebSearchProvider
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.GroundingStatus
import com.wangzan101.mika.settings.WebSearchConfig
import com.wangzan101.mika.settings.WebSearchEntry
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.theme.MikaIcons

/** 网页搜索设置里要的文字;不碰界面,单测直接测。 */
internal object WebSearchCopy {
    /** 服务商在界面上的名字:品牌名,不翻译。 */
    fun name(p: WebSearchProvider): String = when (p) {
        WebSearchProvider.Google -> "Google Search"
        WebSearchProvider.You -> "You.com"
        WebSearchProvider.Jina -> "Jina"
        WebSearchProvider.Exa -> "Exa"
        WebSearchProvider.DeepSeek -> "DeepSeek"
        WebSearchProvider.SearXNG -> "SearXNG"
        WebSearchProvider.Ollama -> "Ollama"
    }

    /** 服务商那一行下面的一句:它怎么用、要填什么。 */
    fun note(p: WebSearchProvider): String = tr(
        when (p) {
            WebSearchProvider.Google -> R.string.web_search_sub_google
            WebSearchProvider.You -> R.string.web_search_sub_you
            WebSearchProvider.Jina, WebSearchProvider.Exa -> R.string.web_search_sub_key
            WebSearchProvider.DeepSeek -> R.string.web_search_sub_deepseek
            WebSearchProvider.SearXNG -> R.string.web_search_sub_searxng
            WebSearchProvider.Ollama -> R.string.web_search_sub_ollama
        },
    )

    fun groundingUnavailableMessage(grounding: GroundingStatus): String =
        if (grounding.providerName.isNullOrBlank()) {
            tr(R.string.web_search_google_unavailable_none)
        } else {
            tr(R.string.web_search_google_unavailable_provider, grounding.providerName)
        }

    fun keyLabel(p: WebSearchProvider): String = tr(if (p.keyRequired) R.string.web_search_api_key_required else R.string.web_search_api_key)

    /** 要填地址的只有 SearXNG:它的实例地址。 */
    fun endpointLabel(): String = tr(R.string.web_search_searxng_url)

    const val ENDPOINT_PLACEHOLDER = "https://searx.example.org"

    fun problem(
        p: WebSearchProvider,
        why: WebSearchProvider.Problem,
        grounding: GroundingStatus = GroundingStatus(),
    ): String = when (why) {
        WebSearchProvider.Problem.Endpoint -> tr(R.string.web_search_invalid_endpoint)
        WebSearchProvider.Problem.Key -> tr(R.string.web_search_missing_key, name(p))
        WebSearchProvider.Problem.UnsupportedProvider -> groundingUnavailableMessage(grounding)
    }

    /** 有密钥框的那几家去哪里拿密钥(官方的密钥页);You.com 不填也能用,填了额度更高。 */
    fun keyPage(p: WebSearchProvider): String? = when (p) {
        WebSearchProvider.You -> "https://you.com/platform/api-keys"
        WebSearchProvider.Jina -> "https://jina.ai/?sui=apikey"
        WebSearchProvider.Exa -> "https://dashboard.exa.ai/api-keys"
        WebSearchProvider.DeepSeek -> "https://platform.deepseek.com/api_keys"
        WebSearchProvider.Ollama -> "https://ollama.com/settings/keys"
        else -> null
    }

    /** 设置首页那一行右边:开着时写用的哪一家,关着写「关闭」。 */
    fun value(config: WebSearchConfig): String = when {
        !config.enabled -> tr(R.string.state_off)
        config.provider == WebSearchProvider.Google && !config.grounding.available ->
            tr(R.string.web_search_google_unavailable_value)
        else -> name(config.provider)
    }
}

/**
 * 设置 › 网页搜索。顶上一个总开关;开着时下面一行一家服务商(带一句它怎么用),再下面只放选中那一家要填的:
 * 托管的几家只有密钥(Jina、Exa 必填),SearXNG 只有实例地址,Google 搜索接地什么都不用填(要 Gemini 主模型,否则灰掉)。
 * 各家填的东西分开记着,来回切换不会丢、也不会串到别家。
 * 改了就存:能存的(没缺必填的)当场交给 [onSave];缺东西时在那一栏下面写明缺什么,不存,留着上一次存好的。
 */
@Composable
fun WebSearchScreen(initial: WebSearchConfig, onSave: (WebSearchConfig) -> Unit, onBack: () -> Unit) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var provider by remember { mutableStateOf(initial.provider) }
    val entries = remember { mutableStateMapOf<WebSearchProvider, WebSearchEntry>().apply { putAll(initial.entries) } }
    val grounding = initial.grounding
    val entry = entries[provider] ?: WebSearchEntry()
    val config = WebSearchConfig(enabled, provider, entries.toMap(), grounding)
    val problem = config.problem
    LaunchedEffect(config) { if (config != initial && problem == null) onSave(config) }
    val context = androidx.compose.ui.platform.LocalContext.current
    PageScaffold(stringResource(R.string.web_search_title), onBack) {
        GroupCard {
            ListRow(MikaIcons.Search, stringResource(R.string.web_search_title), stringResource(R.string.web_search_sub), first = true) {
                MikaSwitch(
                    enabled,
                    { next ->
                        // 第一次打开、还没填过 You.com 密钥时,有 Gemini 就先用 Google 搜索接地:什么都不用填
                        if (!enabled && next && grounding.available &&
                            (provider == WebSearchProvider.Google ||
                                (provider == WebSearchProvider.You && entries[WebSearchProvider.You]?.apiKey.isNullOrBlank()))
                        ) provider = WebSearchProvider.Google
                        enabled = next
                    },
                    Modifier.testTag("web-search-enabled"),
                )
            }
        }
        if (!enabled) return@PageScaffold
        GroupLabel(stringResource(R.string.web_search_provider))
        GroupCard(Modifier.testTag("web-search-provider")) {
            // 用不了的(主模型不是 Gemini 时的 Google)排到最后,说明写怎样才能用
            fun usable(p: WebSearchProvider) = p != WebSearchProvider.Google || grounding.available
            WebSearchProvider.entries.sortedBy { !usable(it) }.forEachIndexed { i, p ->
                val usable = usable(p)
                RadioRow(
                    WebSearchCopy.name(p), p == provider, { provider = p },
                    subtitle = if (usable) WebSearchCopy.note(p) else stringResource(R.string.web_search_google_needs_gemini),
                    first = i == 0, enabled = usable,
                    modifier = Modifier.testTag("web-search-provider-${p.wire}"),
                )
            }
        }
        if (provider.needsEndpoint || provider.takesKey) {
            GroupLabel(WebSearchCopy.name(provider))
            GroupCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (provider.needsEndpoint) {
                        val error = problem == WebSearchProvider.Problem.Endpoint && entry.endpoint.isNotBlank()
                        MikaTextField(
                            entry.endpoint, { entries[provider] = entry.copy(endpoint = it) },
                            Modifier.fillMaxWidth().testTag("web-search-endpoint"),
                            singleLine = true, isError = error,
                            label = { Text(WebSearchCopy.endpointLabel()) }, placeholder = { Text(WebSearchCopy.ENDPOINT_PLACEHOLDER) },
                            supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Endpoint, grounding)) }) else null,
                        )
                    }
                    if (provider.takesKey) {
                        val error = problem == WebSearchProvider.Problem.Key
                        MikaTextField(
                            entry.apiKey, { entries[provider] = entry.copy(apiKey = it) },
                            Modifier.fillMaxWidth().testTag("web-search-key"),
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            isError = error,
                            label = { Text(WebSearchCopy.keyLabel(provider)) },
                            supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Key, grounding)) }) else null,
                        )
                        WebSearchCopy.keyPage(provider)?.let { page ->
                            TextButton({ runCatching { com.wangzan101.mika.ui.openInBrowser(context, page) } }, Modifier.testTag("web-search-get-key")) {
                                Text(stringResource(R.string.web_search_get_key))
                            }
                        }
                    }
                }
            }
        }
    }
}
