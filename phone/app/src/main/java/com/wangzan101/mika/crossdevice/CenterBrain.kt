package com.wangzan101.mika.crossdevice

import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope

/**
 * 跨设备开着时的前台:人说的话由电脑上的智能体在两边共用的那段对话里回答。交不过去(没连着、电脑还没装好桥接 Agent)
 * 时由手机自己的前台 [local] 答;没配模型([local] 为 null)又交不过去就说明白为什么没人答。
 * 后台任务的汇报是手机自己的事,一直由 [local] 说。
 */
class CenterBrain(
    private val center: CrossDevice,
    private val conversationId: String,
    private val local: DeskBrain?,
    /** 临了交不过去、改由手机答的那一句怎么轮到(DeskLine.onItsOwn)。电脑答的不排队,先后由电脑定。 */
    private val onItsOwn: suspend (String, suspend () -> Unit) -> Unit,
    private val offline: () -> String,
) : DeskBrain {
    override val alongside get() = true

    override suspend fun reply(userText: String, ctx: ReplyContext) {
        val answer = coroutineScope {
            val steps = Channel<String>(Channel.UNLIMITED)
            val asked = async {
                try {
                    center.ask(conversationId, userText) { steps.trySend(it) }
                } finally {
                    steps.close()
                }
            }
            // 进度先显示着,下一句进度或最后的回答一到就换掉
            for (step in steps) {
                ctx.say(step)
                ctx.nextRound()
            }
            asked.await()
        }
        if (answer != null) return ctx.say(answer)
        val own = local ?: throw java.io.IOException(offline())
        onItsOwn(userText) { own.reply(userText, ctx) }
    }

    override suspend fun lateResult(name: String, result: kotlinx.serialization.json.JsonObject, ctx: ReplyContext) {
        local?.lateResult(name, result, ctx)
    }

    override suspend fun notice(text: String, ctx: ReplyContext) {
        local?.notice(text, ctx)
    }

    override fun remember(assistantText: String) { local?.remember(assistantText) }
    override fun heard(userText: String) { local?.heard(userText) }
    override fun seed(prior: List<Turn>) { local?.seed(prior) }
}
