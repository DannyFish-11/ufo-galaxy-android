package com.wangzan101.mika.core.agent.ondevice

import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.model.ToolSpec

/**
 * 手机自己的模型(本机 llama-server 上的 2B 看图模型),接成循环认识的那一种 [ChatModel]:断网、或没配别的模型时,
 * 前台和任务照旧走同一个前台、同一个 [com.wangzan101.mika.core.agent.AgentLoop],守卫、确认、接管、任务卡都是同一套。
 *
 * 循环给大模型的提示词光系统部分就有七千多个 token、几十个工具,小模型的窗口装不下,也看不懂。所以这里不转发那份请求,
 * 而是从同一份历史里取出它要的几样(目标、做过的几步、此刻的屏幕),拼成一段短提示,只问「下一步」,
 * 再把答案翻成对应的工具调用。能由代码定的(先读屏、先列 App、一直没进展就停)不问模型。
 *
 * 它只做两件事:在前台说话([OnDeviceDesk]),在屏幕上一步步操作([OnDeviceSteps])。起标题、判结局、提取记忆这类
 * 旁支调用一律拒绝:那些地方本来就容得下模型没答,小模型答得不准反而会存下错的东西,每次还要占用十几秒。
 */
class OnDeviceModel(server: OnDeviceServer, override val name: String = NAME) : ChatModel {
    /** 窗口写的是名义值:提示词由这里自己压到服务的真实窗口以内,循环不用替它折叠历史。 */
    override val capabilities = Capabilities(toolCalls = true, vision = true, contextTokens = 128_000, reasoning = false)
    override val onDevice: Boolean get() = true

    private val desk = OnDeviceDesk(server)
    private val steps = OnDeviceSteps(server)

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        val offered = tools.mapTo(HashSet()) { it.name }
        val parts = when {
            DeskTools.DISPATCH in offered -> desk.reply(messages)
            OnDeviceSteps.LAUNCH in offered && OnDeviceSteps.GIVE_UP in offered -> steps.next(messages, offered)
            else -> throw ModelError.BadResponse("the on-device model only talks and operates the phone")
        }
        val stop = if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.EndTurn
        return ModelReply(parts, stop, usage = null)
    }

    companion object {
        const val NAME = "mai-ui-2b"

        /** 本机模型的词表拿不到,按粗估再加三成:宁可少给几行,也不让服务把提示截断。 */
        internal fun tokens(text: String): Int = (TokenEstimate.of(text) * 1.3).toInt() + 1
    }
}
