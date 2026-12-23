package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelErrors

/**
 * 主模型链的切换决策(项目 3):主模型这一步失败后,要不要换链上的下一个、换哪一个。纯函数,便于单测。
 * 原则:错误出在这个模型或账号身上(Key、额度、模型名、没开通、不支持工具、套餐资格)重试也没用,立刻换;
 * 一时的故障(限流、5xx、网络、流断或流里收到坏内容、代理连不上)先由 [RetryPolicy] 在同一个模型上重试,
 * [ModelCaller.complete] 放弃之后到这里,同样换下一个。内容被拒、整份回复解析不了、思考强度被拒不换
 * (换个模型多半一样;上下文超长另有压缩处理),原样交出,失败说法和没有备援时一致。
 */
internal object Failover {
    /**
     * [e] 是链上第 [fromIndex] 个模型失败的错误。返回下一个要试的下标，不换为 null。
     */
    fun nextIndex(e: ModelError, fromIndex: Int, chainSize: Int): Int? = when (e) {
        is ModelError.QuotaExceeded, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported, is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible,
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut,
        // 组当前无人可用/用尽:组内已经没法换了,让链上进下一条
        is ModelError.GroupUnavailable, is ModelError.GroupExhausted,
        is ModelError.Server, is ModelError.Proxy ->
            (fromIndex + 1).takeIf { it < chainSize }
        // 流式途中读不懂的内容和流断开同一类(见 ModelErrors.streamFault);整份回复格式不符的不换
        is ModelError.BadResponse -> if (ModelErrors.streamFault(e)) (fromIndex + 1).takeIf { it < chainSize } else null
        else -> null
    }
}
