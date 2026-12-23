package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.RateLimitGovernor
import kotlinx.coroutines.delay

/**
 * 一次调用里同一个模型上一时的故障要不要再试、等多久。任务主循环([ModelCaller])和前台([RetryingChatModel])共用这一份,
 * 不各写一套。
 *
 * - 限流(429)记进进程级冷却([RateLimitGovernor]),别的任务、前台、子代理一起等;下次发之前 [beforeSend] 等够,不另外睡。
 *   后面还有成员或备援可换([hasNext])时只给一次机会,Retry-After 超过 [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS] 就直接交出去换;
 *   下一次调用开头这个模型还要冷却这么久、后面有不用等这么久的,也先换([skipCooling])。
 * - 其余一时的故障(5xx、网络、流断、流里坏帧、代理连不上)按 [RetryPolicy.delayFor] 退避,由 [pause] 等。
 * - 都受 [RetryPolicy.taskWaitBudgetMs] 管:调用方传进这一轮已经等过多久。
 */
internal class ModelRetry(
    private val policy: RetryPolicy,
    private val maxRetries: Int = policy.maxRetries,
    private val hasNext: Boolean = false,
) {
    /** 这次调用在这个模型上已重试几次。 */
    var retries = 0
        private set

    /** 出了 [e] 之后再试前要等的毫秒;不再试(不是一时的故障、次数或等待到了上限)为 null。[waited] 是这一轮已为重试等过的时间。 */
    fun waitAfter(e: ModelError, model: String, waited: Long): Long? {
        val wait = if (e is ModelError.RateLimited) {
            val wait = RateLimitGovernor.reportRateLimited(model, e.retryAfterMs)
            val withinRetryLimit = retries < maxRetries && (!hasNext || retries < RATE_LIMIT_FAILOVER_RETRIES)
            val withinWaitLimit = !hasNext || wait <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS
            if (!withinRetryLimit || !withinWaitLimit || waited + wait > policy.taskWaitBudgetMs) return null
            wait
        } else {
            policy.delayFor(e, retries, waited, maxRetries) ?: return null
        }
        retries += 1
        return wait
    }

    /** 等 [waitAfter] 给的时间:限流的冷却由下次发之前的 [beforeSend] 等,这里只等其余的退避。取消协程就此结束。 */
    suspend fun pause(e: ModelError, wait: Long) {
        if (e !is ModelError.RateLimited) delay(wait)
    }

    companion object {
        /** 后面还有组内成员或备援可换时，只给当前模型一次 429 重试机会，避免在单模型冷却里耗尽等待预算。 */
        private const val RATE_LIMIT_FAILOVER_RETRIES = 1
        /** 后面还有组内成员或备援可换时，超过这段 Retry-After 就直接切换。 */
        private const val RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS = 5_000L

        /**
         * [model] 的冷却还要等超过 [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS],而它后面的 [later] 里有冷却不超过这段的:先不等它,问后面的。
         * 后面的冷却都更久时不跳过,免得改去等更久的那个。
         */
        fun skipCooling(model: String, later: List<String>): Boolean =
            RateLimitGovernor.remainingMs(model) > RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS &&
                later.any { RateLimitGovernor.remainingMs(it) <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS }

        /** 发请求之前:这个模型撞过 429 的话等全局冷却窗口过去(不在冷却立即返回)。 */
        suspend fun beforeSend(model: String) = RateLimitGovernor.awaitClear(model)

        /** 请求成功:清掉这个模型的冷却。 */
        fun succeeded(model: String) = RateLimitGovernor.reportSuccess(model)
    }
}
