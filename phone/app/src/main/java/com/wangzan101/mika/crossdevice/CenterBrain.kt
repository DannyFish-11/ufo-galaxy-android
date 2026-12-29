package com.wangzan101.mika.crossdevice

import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.core.agent.UserWords
import com.wangzan101.mika.core.frontdesk.AloneJudge
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.ReplyContext
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 跨设备开着时的前台:人说的话由电脑上的智能体在两边共用的那段对话里回答。手机单独就能做完的事([alone] 判断),
 * 话照样到电脑,事当场在手机上开工([CrossDevice.ask])。交不过去(没连着、电脑还没装好桥接 Agent)
 * 时由手机自己的前台 [local] 答;没配模型([local] 为 null)又交不过去就说明白为什么没人答。
 * 后台任务的汇报是手机自己的事,一直由 [local] 说。
 */
class CenterBrain(
    private val center: CrossDevice,
    private val conversationId: String,
    private val local: DeskBrain?,
    /** 这一句交代的事手机单独就能做完不能;没有模型来判断时为 null,都听电脑的。 */
    private val alone: AloneJudge?,
    /** 临了交不过去、改由手机答的那一句怎么轮到(DeskLine.onItsOwn)。电脑答的不排队,先后由电脑定。 */
    private val onItsOwn: suspend (String, suspend () -> Unit) -> Unit,
    /** 让给手机做的那一句,对人说的一声。 */
    private val onPhone: () -> String,
    /** 带着照片、文件的一句没交过去时说的;它们不经手机的前台([com.wangzan101.mika.chat.ui.DeskChatOps.sendFiles]),再发一次就由手机自己做。 */
    private val undelivered: () -> String,
    private val offline: () -> String,
) : DeskBrain {
    override val alongside get() = true

    private var prior: List<Turn> = emptyList()

    override suspend fun reply(userText: String, ctx: ReplyContext) {
        // 引了别的话的也交给电脑:开工只认用户自己说的原话,引的那段带不过去
        val own = UserWords.saidToDesk(userText) == userText.trim()
        var answer = ask(userText, ctx) { own && alone?.canDo(userText, prior) == true }
        if (answer == CrossDevice.TAKEN) {
            val started = ctx.callTool(DeskTools.DISPATCH, buildJsonObject { put("words", userText) })
            if (started != null && "task_id" in started) return ctx.say(onPhone())
            answer = ask(userText, ctx) { false } // 手机上没开成工,还是请电脑来
        }
        if (answer != null) return ctx.say(answer)
        if (UserScreenMessage.has(userText) || AttachmentLines.parse(userText).files.isNotEmpty()) throw java.io.IOException(undelivered())
        val brain = local ?: throw java.io.IOException(offline())
        onItsOwn(userText) { brain.reply(userText, ctx) }
    }

    private suspend fun ask(userText: String, ctx: ReplyContext, alone: suspend () -> Boolean): String? = coroutineScope {
        val steps = Channel<String>(Channel.UNLIMITED)
        val asked = async {
            try {
                center.ask(conversationId, userText, alone) { steps.trySend(it) }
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

    override suspend fun lateResult(name: String, result: kotlinx.serialization.json.JsonObject, ctx: ReplyContext) {
        local?.lateResult(name, result, ctx)
    }

    override suspend fun notice(text: String, ctx: ReplyContext) {
        local?.notice(text, ctx)
    }

    override fun remember(assistantText: String) { local?.remember(assistantText) }
    override fun heard(userText: String) { local?.heard(userText) }
    override fun seed(prior: List<Turn>) {
        this.prior = prior
        local?.seed(prior)
    }
}
