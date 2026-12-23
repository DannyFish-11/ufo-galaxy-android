package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.core.agent.FailureCode
import com.wangzan101.mika.core.agent.GuardWhy
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.ondevice.OnDeviceModel
import com.wangzan101.mika.i18n.tr

/**
 * 失败码 → 当前界面语言的文案;core 的失败、停止原因都从这里取字(启动时装进 [com.wangzan101.mika.core.agent.FailureTexts])。
 * 不带码的失败(模型自己说的放弃理由、旧记录里存的文字)原样显示。
 */
internal fun failureText(code: FailureCode): String = when (code) {
    is FailureCode.StepLimit -> tr(R.string.task_fail_step_limit, code.maxSteps)
    FailureCode.CloseoutNoResult -> tr(R.string.task_fail_closeout_no_result)
    is FailureCode.NoNewData -> tr(R.string.task_fail_no_new_data, code.limit)
    FailureCode.NoAnswer -> tr(R.string.task_fail_no_answer)
    FailureCode.ToolCallAsText -> tr(R.string.task_fail_tool_call_as_text)
    is FailureCode.ModelException -> tr(R.string.task_fail_model_exception, code.detail)
    is FailureCode.GuardStop -> tr(R.string.task_fail_guard_stop, code.code.wire, guardWhy(code.why))
    FailureCode.ModelAuth -> tr(R.string.task_fail_auth)
    FailureCode.IllegalHeader -> tr(R.string.task_fail_illegal_header)
    FailureCode.QuotaExceeded -> tr(R.string.task_fail_quota)
    FailureCode.ProactiveBudget -> tr(R.string.task_fail_proactive_budget)
    is FailureCode.ModelNotFound -> {
        val check = tr(if (code.model.isEmpty()) R.string.task_fail_check_generic else R.string.task_fail_check_named)
        when {
            code.detail.isNotEmpty() && code.model.isNotEmpty() -> tr(R.string.task_fail_not_found_said_named, code.model, code.detail, check)
            code.detail.isNotEmpty() -> tr(R.string.task_fail_not_found_said, code.detail, check)
            code.model.isEmpty() -> tr(R.string.task_fail_not_found_generic, check)
            else -> tr(R.string.task_fail_not_found_named, code.model, check)
        }
    }
    is FailureCode.ModelNotAvailable -> if (code.model == OnDeviceModel.NAME) tr(R.string.ondevice_cannot_start) else tr(R.string.task_fail_not_available, code.model.ifEmpty { tr(R.string.task_fail_current_model) })
    is FailureCode.ToolsUnsupported -> tr(R.string.task_fail_tools_unsupported, code.model.ifEmpty { tr(R.string.task_fail_current_model) })
    FailureCode.ContextTooLong -> tr(R.string.task_fail_context_too_long)
    FailureCode.ContentRefused -> tr(R.string.task_fail_content_refused)
    is FailureCode.ReasoningEffortRejected -> tr(R.string.task_fail_effort_rejected, code.detail)
    is FailureCode.ServiceTierRejected ->
        if (code.detail.isEmpty()) tr(R.string.task_fail_tier_rejected) else tr(R.string.task_fail_tier_rejected_detail, code.detail)
    FailureCode.ModelRateLimited -> tr(R.string.task_model_rate_limited)
    FailureCode.Network -> tr(R.string.task_fail_network)
    FailureCode.ProxyUnreachable -> tr(R.string.task_fail_proxy_unreachable)
    FailureCode.ProxyAuthFailed -> tr(R.string.task_fail_proxy_auth)
    is FailureCode.Server ->
        code.detail?.let { tr(R.string.task_fail_server_detail, code.status, it) } ?: tr(R.string.task_fail_server, code.status)
    FailureCode.StreamCut -> tr(R.string.task_fail_stream_cut)
    is FailureCode.BadResponse -> {
        val head = if (code.detail.isEmpty()) tr(R.string.task_fail_bad_response_head)
            else tr(R.string.task_fail_bad_response_head_detail, code.detail)
        tr(if (code.inStream) R.string.task_fail_bad_response_stream else R.string.task_fail_bad_response_config, head)
    }
    FailureCode.ChatGptLimitReached -> tr(R.string.task_fail_chatgpt_limit)
    is FailureCode.ChatGptNotEligible ->
        if (code.detail.isEmpty()) tr(R.string.task_fail_chatgpt_not_eligible) else tr(R.string.task_fail_chatgpt_not_eligible_detail, code.detail)
    is FailureCode.SignInExpired -> tr(R.string.task_fail_sign_in_expired, code.account)
    is FailureCode.AccountPlanNotAllowed ->
        if (code.detail.isEmpty()) tr(R.string.task_fail_plan_not_allowed, code.account)
        else tr(R.string.task_fail_plan_not_allowed_detail, code.account, code.detail)
    is FailureCode.ChainFailed -> tr(
        R.string.task_fail_chain, failureText(code.primary),
        code.trail.joinToString("; ") { tr(R.string.task_fail_chain_link, it.name, it.tag.trim()) },
    )
    is FailureCode.GroupUnavailable ->
        if (code.detail.isEmpty()) tr(R.string.task_fail_group_unavailable, code.group)
        else tr(R.string.task_fail_group_unavailable_detail, code.group, code.detail)
    is FailureCode.GroupExhausted ->
        if (code.detail.isEmpty()) tr(R.string.task_fail_group_exhausted, code.group)
        else tr(R.string.task_fail_group_exhausted_detail, code.group, code.detail)
    FailureCode.Cancelled -> tr(R.string.task_fail_cancelled)
    FailureCode.Aborted -> tr(R.string.task_fail_aborted)
}

private fun guardWhy(why: GuardWhy): String = tr(
    when (why) {
        GuardWhy.NoProgressUnresponsive -> R.string.task_fail_guard_unresponsive
        GuardWhy.NoProgress -> R.string.task_fail_guard_no_progress
        GuardWhy.Circling -> R.string.task_fail_guard_circling
        GuardWhy.ReadLoop -> R.string.task_fail_guard_read_loop
        GuardWhy.TooManyFailures -> R.string.task_fail_guard_failures
        GuardWhy.SandboxLoop -> R.string.task_fail_guard_sandbox_loop
    },
)

/** 发布、保存结果前按失败码换成当前语言;没有码的原样。 */
internal fun localizeTaskFailure(state: TaskState): TaskState {
    if (state !is TaskState.Failed) return state
    val code = state.code ?: return state
    return state.copy(reason = failureText(code))
}
