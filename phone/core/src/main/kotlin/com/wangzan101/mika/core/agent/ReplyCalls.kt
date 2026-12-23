package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Feedback
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROGRESS_CALL = "task_progress"

internal fun List<Part>.firstActionCall(): Part.ToolCall? =
    filterIsInstance<Part.ToolCall>().firstOrNull { it.name != PROGRESS_CALL }

/** 保留提供方原有的调用顺序和 ID。误写成调用的进度走文字块的校验，实际动作仍只执行一个。 */
internal class ReplyCalls(parts: List<Part>, accept: (CompletionPlanBlock.Extracted) -> Boolean) {
    private val calls = parts.filterIsInstance<Part.ToolCall>()
    val actions = calls.filter { it.name != PROGRESS_CALL }
    val action = actions.firstOrNull()
    val isEmpty = calls.isEmpty()

    private val reports = calls.filter { it.name == PROGRESS_CALL }.associate { call ->
        val ok = accept(CompletionPlanBlock.fromCall(call.argsJson))
        call.id to Part.ToolResult(call.id, buildJsonObject {
            put("ok", ok)
            if (!ok) put("error", "invalid_task_progress")
            put("message", Feedback["progress_call_format"])
        }.toString(), isError = !ok)
    }

    fun results(executed: Part.ToolResult? = null): Message {
        val results = calls.map { call ->
            if (executed != null && call.id == executed.callId) executed
            else reports[call.id] ?: Part.ToolResult(call.id, buildJsonObject {
                put("ok", false)
                put("error", "parallel_tool_call_skipped")
                put("message", Feedback["parallel_call_skipped"])
            }.toString(), isError = true)
        }
        return Message(Role.Tool, results, Author.Mika)
    }

    /** 回复被输出上限截断:参数可能只写了一半,一个调用也不执行,每个动作调用回一条截断错误让模型重来。 */
    fun truncated(): Message = Message(Role.Tool, calls.map { call ->
        reports[call.id] ?: Part.ToolResult(call.id, buildJsonObject {
            put("ok", false)
            put("error", TRUNCATED_CALL)
            put("message", Feedback["truncated_call"])
        }.toString(), isError = true)
    }, Author.Mika)

    companion object {
        const val TRUNCATED_CALL = "truncated_tool_call"
    }
}
