package com.wangzan101.mika.core.model

/**
 * 一次回复最多给多少 token:四个对话适配器的回复上限、上下文给输出的预留([com.wangzan101.mika.core.agent.ContextLimits])
 * 都从这里取同一个数,主任务和旁路调用(判意图、判结局、摘要…)走的是同一批适配器,也就同一个数。
 *
 * - 模型资料写明了上限([Capabilities.maxOutputTokens])的用它;不知道的用 [DEFAULT]。
 * - 都不超过 [CAP],也不超过上下文窗口的四分之一:回复上限越大,能给输入的窗口越小(多数服务端要求输入 + 回复上限不超过窗口),
 *   [CAP] 已经足够一次写下整个文件、存一个小应用,思考开着时思考也占这份额度。
 *
 * 协议上必须给数的(Anthropic 的 `max_tokens` 必填)用 [of];可以不给的(Chat Completions、generateContent、Responses)
 * 只在资料写明了上限时用 [known] 发出,没写明的按服务端默认,免得超过某个模型的上限被拒。
 */
object OutputLimit {
    /** 不知道模型上限时的回复上限:主流模型的上限都不低于它(此前 4096 会把写文件一类的大参数工具调用截断)。 */
    const val DEFAULT = 32_000

    /** 回复上限的封顶:资料写的上限再大也不超过它,免得为输出预留太多窗口。 */
    const val CAP = 64_000

    /** 资料写明了上限时的回复上限(限在 [CAP] 和窗口四分之一以内);不知道为 null。 */
    fun known(caps: Capabilities): Int? = known(caps.contextTokens, caps.maxOutputTokens)

    /** 一定要给一个数时的回复上限:[known],不知道用 [DEFAULT](同样限在窗口四分之一以内)。 */
    fun of(caps: Capabilities): Int = of(caps.contextTokens, caps.maxOutputTokens)

    fun known(window: Int, maxOutput: Int?): Int? = maxOutput?.takeIf { it > 0 }?.let { clamp(it, window) }

    fun of(window: Int, maxOutput: Int?): Int = known(window, maxOutput) ?: clamp(DEFAULT, window)

    private fun clamp(tokens: Int, window: Int): Int {
        val capped = minOf(tokens, CAP)
        return if (window > 0) minOf(capped, window / 4) else capped
    }
}
