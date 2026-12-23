package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 历史里工具调用的参数回传给模型时统一走这里。模型给出的参数可能不是合法 JSON 对象(截断、多余文字、数组……),
 * 原样回传会让下一轮请求被服务端 400 拒掉,任务卡死;四家适配器一律换成空对象 `{}` 再发。
 * 参数不对这件事已经在这一步的工具结果里告诉过模型了。
 */
internal object ToolArgs {
    /** 参数作为 JSON 对象(Anthropic `input`、Gemini `args`)。 */
    fun obj(argsJson: String): JsonObject =
        runCatching { Json.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    /** 参数作为 JSON 字符串(OpenAI 兼容、Responses 的 `arguments`):合法对象原样发,否则 `{}`。 */
    fun wire(argsJson: String): String =
        if (runCatching { Json.parseToJsonElement(argsJson).jsonObject }.isSuccess) argsJson else "{}"
}
