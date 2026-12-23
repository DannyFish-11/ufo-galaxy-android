package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import kotlinx.coroutines.CancellationException

/**
 * 按顺序排好的一串模型(主的在前,后面是备援;只有一个也行),给前台(聊天和通话)用:它们不经过 [ModelCaller],
 * 也不像 [GroupPool] 那样有模型组和健康记录。和任务主循环一样处理失败:一时的故障(限流、5xx、网络、流断、流里坏帧)
 * 先在同一个模型上按 [retry] 重试(等多久、限流冷却都走 [ModelRetry],和 [ModelCaller] 同一份),
 * 放弃之后错误可转移的换下一个([FailoverPolicy.canFailover],组里没人可用也换)。每次调用都从主模型问起,
 * 主模型还在限流冷却、要等的超过换模型的门槛,而后面有不用等这么久的模型时,先问后面的([ModelRetry.skipCooling]);
 * 后面的都没答出来,再回头等跳过的模型冷却完问它。
 * [RetryPolicy.taskWaitBudgetMs] 管的是一次调用里花在等重试上的总时间。
 *
 * 换模型时去掉别家模型的思考内容和工具调用私有字段([stripForeignPrivate]);流式里已经吐过字,重试或换模型前先用 onText("") 清空。
 */
class RetryingChatModel(
    private val models: List<ChatModel>,
    private val retry: RetryPolicy = RetryPolicy(),
) : StreamingChatModel {
    init {
        require(models.isNotEmpty()) { "RetryingChatModel requires at least one model" }
    }

    override val capabilities: Capabilities
        get() = models.first().capabilities

    override val name: String
        get() = models.first().name

    override val onDevice: Boolean
        get() = models.first().onDevice

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        attempt(system, messages, tools, onText = null)

    override suspend fun completeStreaming(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): ModelReply = attempt(system, messages, tools, onText)

    private suspend fun attempt(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        var waited = 0L
        // 在第 index 个模型上按 [ModelRetry] 重试;放弃时抛出它最后的错误
        suspend fun ask(index: Int): ModelReply {
            val model = models[index]
            // 主模型看原样的上文;换到备援时它读不懂别家的私有字段,原样发过去常被直接拒绝
            val view = if (index == 0) messages else stripForeignPrivate(messages)
            val again = when (models.getOrNull(index + 1)?.onDevice) {
                // 后面只剩手机上自己的模型:重试一次就换过去;限流照旧等,不算有得换
                true -> ModelRetry(retry, maxRetries = minOf(retry.maxRetries, Failover.RETRIES_BEFORE_ON_DEVICE))
                else -> ModelRetry(retry, hasNext = index < models.lastIndex)
            }
            while (true) {
                try {
                    ModelRetry.beforeSend(model.name)
                    return send(model, system, view, tools, onText).also { ModelRetry.succeeded(model.name) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onText?.invoke("")
                    val wait = (e as? ModelError)?.let { again.waitAfter(it, model.name, waited) } ?: throw e
                    waited += wait
                    again.pause(e as ModelError, wait)
                }
            }
        }
        var last: Throwable? = null
        val skipped = ArrayList<Int>()
        for (index in models.indices) {
            // 这个模型还在限流冷却、要等的超过换模型的门槛,后面有不用等这么久的:先问后面的
            if (ModelRetry.skipCooling(models[index].name, models.drop(index + 1).filterNot { it.onDevice }.map { it.name })) {
                skipped += index
                continue
            }
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 手机自己的模型也没答出来:照原来连不上的那个错报,用户才知道是网络的事
                if (last == null || !models[index].onDevice) last = e
                if (index == models.lastIndex || !canFailover(e, models[index + 1])) break
            }
        }
        // 后面的都没答出来:回头等跳过的模型冷却完再问,和没跳过时一样每个模型都问到
        for (index in skipped) {
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (!canFailover(e, null)) break
            }
        }
        throw last ?: IllegalStateException("RetryingChatModel has no models")
    }

    private suspend fun send(model: ChatModel, system: String, view: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply =
        if (onText != null && model is StreamingChatModel) {
            model.completeStreaming(system, view, tools, onText)
        } else {
            model.complete(system, view, tools).also { r ->
                if (onText != null) {
                    r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                        .takeIf { it.isNotEmpty() }?.let(onText)
                }
            }
        }

    private fun canFailover(e: Throwable, next: ChatModel?): Boolean = (
        FailoverPolicy.canFailover(e) ||
            e is ModelError.GroupExhausted ||
            e is ModelError.GroupUnavailable
        ) && (next == null || e !is ModelError || Failover.mayTake(e, next))
}
