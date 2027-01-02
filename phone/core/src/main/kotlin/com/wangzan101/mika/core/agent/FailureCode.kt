package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.agent.ondevice.OnDeviceModel
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.ProxyFailure
import com.wangzan101.mika.core.safety.guard.GuardCode

/**
 * 程序生成的任务失败、停止原因:结构化的码加参数,界面按码取本地化文案(app 的 `localizeTaskFailure`)。
 * core 不替界面选语言;[FailureTexts] 是界面装进来的翻译,没装(命令行评测、单测)时用 [fallback] 的中文。
 * 参数里的服务端原话、模型名、服务商名原样带着,不翻译。
 */
sealed interface FailureCode {
    data class StepLimit(val maxSteps: Int) : FailureCode
    /** 收尾时进度已完成,模型却没给出结果。 */
    data object CloseoutNoResult : FailureCode
    data class NoNewData(val limit: Int) : FailureCode
    data object NoAnswer : FailureCode
    data object ToolCallAsText : FailureCode
    /** 不是 [ModelError] 的模型调用异常;[detail] 是异常原话。 */
    data class ModelException(val detail: String) : FailureCode
    /** 守卫叫停;[code] 是守卫的码(显示它的 wire 名),[why] 是说明。 */
    data class GuardStop(val code: GuardCode, val why: GuardWhy) : FailureCode

    data object ModelAuth : FailureCode
    data object IllegalHeader : FailureCode
    data object QuotaExceeded : FailureCode
    data object ProactiveBudget : FailureCode
    /** [detail] 是服务端原话(已去掉末尾句号),没有为空;[model] 不知道为空。 */
    data class ModelNotFound(val model: String, val detail: String) : FailureCode
    data class ModelNotAvailable(val model: String) : FailureCode
    data class ToolsUnsupported(val model: String) : FailureCode
    data object ContextTooLong : FailureCode
    data object ContentRefused : FailureCode
    data class ReasoningEffortRejected(val detail: String) : FailureCode
    data class ServiceTierRejected(val detail: String) : FailureCode
    data object ModelRateLimited : FailureCode
    data object Network : FailureCode
    data object ProxyUnreachable : FailureCode
    data object ProxyAuthFailed : FailureCode
    /** [detail] 已脱敏、去掉网页;没有可显示的原话为 null。 */
    data class Server(val status: Int, val detail: String?) : FailureCode
    data object StreamCut : FailureCode
    /** [detail] 是解析失败的说明原话,没有为空。 */
    data class BadResponse(val detail: String, val inStream: Boolean) : FailureCode
    data object ChatGptLimitReached : FailureCode
    data class ChatGptNotEligible(val detail: String) : FailureCode
    data class SignInExpired(val account: String) : FailureCode
    data class AccountPlanNotAllowed(val account: String, val detail: String) : FailureCode
    /** 整条备援链都失败:[primary] 是主模型的失败,[trail] 按尝试顺序记每个模型。 */
    data class ChainFailed(val primary: FailureCode, val trail: List<ChainLink>) : FailureCode
    data class GroupUnavailable(val group: String, val detail: String) : FailureCode
    data class GroupExhausted(val group: String, val detail: String) : FailureCode

    /** 运行记录里取消、异常中断的结束说明。 */
    data object Cancelled : FailureCode
    data object Aborted : FailureCode

    companion object {
        /** 模型错误对应的失败码。 */
        fun of(e: ModelError): FailureCode = when (e) {
            is ModelError.Auth -> ModelAuth
            is ModelError.IllegalHeader -> IllegalHeader
            is ModelError.QuotaExceeded -> QuotaExceeded
            is ModelError.ProactiveBudgetExceeded -> ProactiveBudget
            is ModelError.ModelNotFound -> ModelNotFound(e.model, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ModelNotAvailable -> ModelNotAvailable(e.model)
            is ModelError.ToolsUnsupported -> ToolsUnsupported(e.model)
            is ModelError.ContextTooLong -> ContextTooLong
            is ModelError.ContentRefused -> ContentRefused
            is ModelError.ReasoningEffortRejected -> ReasoningEffortRejected(quoted(e.detail))
            is ModelError.ServiceTierRejected -> ServiceTierRejected(if (e.detail.isBlank()) "" else quoted(e.detail))
            is ModelError.RateLimited -> ModelRateLimited
            is ModelError.Network -> Network
            is ModelError.Proxy -> when (e.failure) {
                ProxyFailure.Unreachable -> ProxyUnreachable
                ProxyFailure.AuthFailed -> ProxyAuthFailed
            }
            is ModelError.Server -> Server(e.status, safeServerDetail(e.detail))
            is ModelError.StreamCut -> StreamCut
            is ModelError.BadResponse -> BadResponse(e.detail, e.inStream)
            is ModelError.ChatGptLimitReached -> ChatGptLimitReached
            is ModelError.ChatGptNotEligible -> ChatGptNotEligible(if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.SignInExpired -> SignInExpired(e.account)
            is ModelError.AccountPlanNotAllowed -> AccountPlanNotAllowed(e.account, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ChainFailed -> ChainFailed(of(e.primary), e.entries.map { (name, err) ->
                ChainLink(name, chainErrorTag(err), err.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(80))
            })
            is ModelError.GroupUnavailable -> GroupUnavailable(e.group, e.detail)
            is ModelError.GroupExhausted -> GroupExhausted(e.group, e.detail)
        }
    }
}

/** 备援链里的一环:[tag] 是状态码或故障名(如「HTTP 429」「network」),[summary] 是这个错误的一行原话(诊断用)。 */
data class ChainLink(val name: String, val tag: String, val summary: String)

/** 守卫叫停的说明。 */
enum class GuardWhy { NoProgressUnresponsive, NoProgress, Circling, ReadLoop, TooManyFailures, SandboxLoop }

/** 失败码 → 文字。界面启动时装上 [localized](按界面语言取资源);没装时用中文 [fallback]。 */
object FailureTexts {
    @Volatile var localized: ((FailureCode) -> String)? = null

    fun text(code: FailureCode): String = localized?.invoke(code) ?: fallback(code)

    /** 带码的失败结局,说明按当前语言给出。 */
    fun failed(code: FailureCode, kind: FailKind): TaskState.Failed = TaskState.Failed(text(code), kind, code)

    /** 没装界面翻译时的中文说法(命令行评测、单测按它认)。 */
    fun fallback(code: FailureCode): String = when (code) {
        is FailureCode.StepLimit -> "已达到 ${code.maxSteps} 步上限,任务没有完成。"
        FailureCode.CloseoutNoResult -> "任务进度已经完成,但模型没有给出结果。"
        is FailureCode.NoNewData -> "连续 ${code.limit} 次没有读到新数据,任务已停止。"
        FailureCode.NoAnswer -> "模型停止了操作,没有给出回答。"
        FailureCode.ToolCallAsText -> "模型的工具调用没有被服务端识别,原样作为文字返回了,没能执行。"
        is FailureCode.ModelException -> "模型调用异常:${code.detail}"
        is FailureCode.GuardStop -> "已安全停止(${code.code.wire}):${guardWhy(code.why)}。"
        FailureCode.ModelAuth -> "模型服务拒绝了请求:API Key 无效或没有权限。请在设置里检查 API Key 是否填写正确、是否有权使用该模型。"
        FailureCode.IllegalHeader -> "API Key 含有无法使用的字符。请在设置 › 模型里只粘贴密钥本身，不要带说明文字、换行或表情。"
        FailureCode.QuotaExceeded -> "模型账户额度已用完,请检查服务商账户的余额或套餐。"
        FailureCode.ProactiveBudget -> "主动能力已达到今天的预算上限。本地日期变更后会自动恢复。"
        is FailureCode.ModelNotFound -> {
            // 404 不一定是模型名不对(地址不对,或网关、中转服务说的别的情况):有原话时照原话说,不断定模型不存在
            val check = if (code.model.isEmpty()) "请到设置 › 模型检查模型名和 Base URL 是否正确。"
                else "去设置 › 模型,检查模型名(要填完整的模型 ID,比如 Gemini 的模型名类似 gemini-flash-latest)或改用对应的预设。"
            when {
                code.detail.isNotEmpty() ->
                    (if (code.model.isEmpty()) "" else "调用模型「${code.model}」时") +
                        "服务端回复：${code.detail}。可能是模型名不对，或者服务那边暂时不可用。$check"
                code.model.isEmpty() -> "找不到该模型,$check"
                else -> "模型「${code.model}」在这个服务商那里不存在。$check"
            }
        }
        is FailureCode.ModelNotAvailable -> if (code.model == OnDeviceModel.NAME) "手机自己的模型没能启动，多半是内存不够。关掉几个 App 再试。" else
            "模型「${code.model.ifEmpty { "当前模型" }}」这个账号没开通或没权限用。去设置 › 模型换一个模型，或到服务商后台开通。"
        is FailureCode.ToolsUnsupported ->
            "模型「${code.model.ifEmpty { "当前模型" }}」不支持调用工具,Galaxy 干活要靠工具。去设置 › 模型换一个会调用工具的模型。"
        FailureCode.ContextTooLong -> "对话内容超出了模型的上下文长度,请换用上下文更长的模型,或把任务拆小一些。"
        FailureCode.ContentRefused -> "模型拒绝处理该内容,请调整任务描述或换一个模型。"
        is FailureCode.ReasoningEffortRejected ->
            "模型不接受所选的思考强度。服务端回复：${code.detail}。请到设置 › 模型,把思考强度改为默认或服务端支持的档位。"
        is FailureCode.ServiceTierRejected ->
            "OpenAI 不接受所选的响应速度。" +
                (if (code.detail.isEmpty()) "" else "服务端回复：${code.detail}。") +
                "请到设置 › 模型 › 服务商，打开该模型，将响应速度改为默认或其他可用档位。"
        FailureCode.ModelRateLimited -> "模型服务限流,重试后仍然请求太频繁。请稍后再试,或检查账户的调用频率限制。"
        FailureCode.Network -> "连接模型服务失败,重试后仍然不通。请检查网络和 Base URL。"
        FailureCode.ProxyUnreachable ->
            "连不上网络代理,或代理没有转发这个请求,重试后仍然不通。请检查代理是否开着、设置 › 网络代理 里的地址和端口是否正确;不需要代理时把它清空。"
        FailureCode.ProxyAuthFailed -> "网络代理拒绝了账号或密码(HTTP 407)。请在设置 › 网络代理 里检查代理地址中的用户名和密码。"
        is FailureCode.Server ->
            if (code.detail != null) "模型服务出错(HTTP ${code.status}: ${code.detail}),请稍后再试。"
            else "模型服务出错(HTTP ${code.status}),请稍后再试。"
        FailureCode.StreamCut ->
            "模型的回复还没传完,连接就在上游被断开了,重试后仍然如此。常见原因是网络不稳,或中转服务、网关的空闲超时太短(模型长时间思考时容易碰上)。请稍后再试。"
        is FailureCode.BadResponse -> {
            val head = if (code.detail.isEmpty()) "模型返回了无法解析的内容" else "模型返回了无法解析的内容: ${code.detail}"
            if (code.inStream) "$head。这是模型的流式回复途中出的错,重试后仍然如此,多半是中转服务或服务商暂时出错。请稍后再试,或换一个模型。"
            else "$head。请检查 Base URL 和接口类型是否匹配。"
        }
        FailureCode.ChatGptLimitReached ->
            "ChatGPT 额度用完了,稍后再试。用量可以在 ChatGPT 设置 › 用量(chatgpt.com/settings/usage)查看;Plus 每 5 小时的额度和其他用 ChatGPT 登录的 App 共用。也可以先换一个模型。"
        is FailureCode.ChatGptNotEligible ->
            "这个账号不能在其他 App 里用 ChatGPT 额度(需要 Go / Plus / Pro / Business,并且所在地区和账号设置允许;Business 还要工作区管理员在管理后台 › External access 里允许)。${if (code.detail.isEmpty()) "" else "服务端说明:${code.detail}。"}可以换一个模型。"
        is FailureCode.SignInExpired -> "${code.account} 登录已失效,请在设置 › 模型里重新用 ${code.account} 登录。"
        is FailureCode.AccountPlanNotAllowed ->
            "你的 ${code.account} 订阅档位不能用这个接口(HTTP 403)。${if (code.detail.isEmpty()) "" else "服务端说明:${code.detail}。"}可以改用 ${code.account} 的 API Key,或在设置 › 模型里换一个模型。"
        is FailureCode.ChainFailed -> {
            // 主消息是主模型最初的错误,后面附整条链每个模型的状态码与一行摘要(MK-1 第 2 批)
            val trail = code.trail.joinToString("；") { "「${it.name}」${it.tag}：${it.summary}" }
            fallback(code.primary) + "本任务把整条备援链都试过了，全部失败：$trail。"
        }
        is FailureCode.GroupUnavailable ->
            "模型组「${code.group}」没有可用的模型${if (code.detail.isEmpty()) "" else "(${code.detail})"}。请到设置 › 模型检查组成员是否启用、能力是否符合,或稍后再试。"
        is FailureCode.GroupExhausted ->
            "模型组「${code.group}」的模型都达到限额了${if (code.detail.isEmpty()) "" else "(${code.detail})"}。请稍后再试或调整组设置。"
        FailureCode.Cancelled -> "已取消"
        FailureCode.Aborted -> "任务异常中断"
    }

    private fun guardWhy(why: GuardWhy): String = when (why) {
        GuardWhy.NoProgressUnresponsive -> "读不到这个界面的控件,点击和滑动画面也没有反应,该应用可能不响应 Galaxy 的自动化操作"
        GuardWhy.NoProgress -> "操作多次后画面一直没有变化"
        GuardWhy.Circling -> "反复回到同样几个界面,一直没有新进展"
        GuardWhy.ReadLoop -> "页面没有变化,反复读也读不出要找的内容"
        GuardWhy.TooManyFailures -> "操作连续失败"
        GuardWhy.SandboxLoop -> "同一条命令原样重复仍然失败"
    }
}

/** 链失败记录里每个错误的短标签:认得出的写 HTTP 状态码,其余写故障名。 */
private fun chainErrorTag(e: ModelError): String = when (e) {
    is ModelError.Server -> " HTTP ${e.status}"
    is ModelError.RateLimited -> " HTTP 429"
    else -> " ${RetryPolicy.label(e)}"
}

private fun safeServerDetail(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.startsWith("<!", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<head", ignoreCase = true) ||
        trimmed.startsWith("<body", ignoreCase = true)
    ) return null
    val normalized = trimmed.replace(Regex("""\s+"""), " ")
    val masked = com.wangzan101.mika.core.run.record.Redactor.text(normalized).trim()
    return masked.takeIf { it.isNotEmpty() }?.let(::quoted)
}

/** 引在句中的服务端原话:去掉末尾一个句号(原话自带的),由引它的句子补上自己的句号;省略号(截短的「…」、「...」)不动。 */
private fun quoted(detail: String): String =
    when {
        detail.endsWith("..") -> detail
        detail.endsWith(".") || detail.endsWith("。") -> detail.dropLast(1)
        else -> detail
    }
