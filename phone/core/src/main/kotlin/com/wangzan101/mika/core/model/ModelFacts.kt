package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 内置的模型资料(models.dev 生成,见 tools/models/refresh-catalog.py),按预设服务商的地址分。
 * 只补服务商自己的模型列表没给的字段:上下文、看图、工具调用、思考;列表给了的照用列表的。
 * 回复上限([outputTokens])列表里一般不给,建模型时按服务商地址和模型名查。
 * 认不出地址或模型时原样返回。
 */
object ModelFacts {
    private data class Fact(val context: Int?, val vision: Boolean?, val tools: Boolean?, val reasoning: Boolean?, val output: Int?)

    private val byProvider: Map<String, Map<String, Fact>> by lazy {
        val text = ModelFacts::class.java.getResourceAsStream("/models/catalog.json")?.use { it.readBytes().decodeToString() }
            ?: return@lazy emptyMap()
        val providers = Json.parseToJsonElement(text).jsonObject["providers"]?.jsonObject ?: return@lazy emptyMap()
        providers.mapKeys { normalize(it.key) }.mapValues { (_, models) ->
            models.jsonObject.mapValues { (_, f) ->
                val o = f as JsonObject
                Fact(o["c"]?.jsonPrimitive?.intOrNull, o["v"]?.jsonPrimitive?.booleanOrNull,
                    o["t"]?.jsonPrimitive?.booleanOrNull, o["r"]?.jsonPrimitive?.booleanOrNull,
                    o["o"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 })
            }
        }
    }

    private fun normalize(url: String) = url.trim().trimEnd('/').lowercase()

    /** 服务商列表里的模型名可能带厂商前缀(openai/gpt-x);先按原名找,再按去掉前缀的找。 */
    private fun lookup(baseUrl: String, id: String): Fact? {
        val models = byProvider[normalize(baseUrl)] ?: return null
        val key = id.lowercase()
        return models[key] ?: models[key.substringAfterLast('/')]
    }

    /** [baseUrl] 这家的 [id] 一次回复最多多少 token;资料里没有为 null。 */
    fun outputTokens(baseUrl: String, id: String): Int? = lookup(baseUrl, id)?.output

    /**
     * 内置资料里 [baseUrl] 这家的全部模型,当这家的模型列表用(这家不提供列表接口、或列出来是空的时);
     * 资料里没有这个地址为 null。
     */
    fun listed(baseUrl: String): List<ListedModel>? =
        byProvider[normalize(baseUrl)]?.map { (id, f) ->
            ListedModel(id, contextTokens = f.context, vision = f.vision, toolCalls = f.tools, reasoning = f.reasoning)
        }?.takeIf { it.isNotEmpty() }

    fun fill(baseUrl: String, m: ListedModel): ListedModel {
        val f = lookup(baseUrl, m.id) ?: return m
        return m.copy(
            contextTokens = m.contextTokens ?: f.context,
            vision = m.vision ?: f.vision,
            toolCalls = m.toolCalls ?: f.tools,
            reasoning = m.reasoning ?: f.reasoning,
        )
    }
}
