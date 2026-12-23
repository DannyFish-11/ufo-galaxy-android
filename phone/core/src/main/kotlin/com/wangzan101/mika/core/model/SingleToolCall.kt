package com.wangzan101.mika.core.model

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 调用方每轮只执行第一个工具调用(任务主循环,其余回 `parallel_tool_call_skipped`):放进协程上下文,
 * 适配器在支持的协议上请求关掉并行工具调用,免得模型白写几个不会执行的调用。
 * Chat Completions、Responses 发 `parallel_tool_calls: false`,Anthropic 发 `tool_choice.disable_parallel_tool_use`;
 * Gemini 没有这个开关。只在带工具的请求上发。
 * 前台、个人助理这类把一轮里的调用都执行的调用方不放,照旧允许并行。
 */
internal class SingleToolCall : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SingleToolCall> {
        suspend fun active(): Boolean = currentCoroutineContext()[Key] != null
    }
}
