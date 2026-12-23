package com.wangzan101.mika.core.run

/** 提问从 AgentLoop 发出，由当前渠道负责送达；答案仍只从 RunInbox 回来。 */
interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
    /** 提问发到机主的消息渠道(不是手机上的卡片):不在手机旁的任务(定时)也能经它问机主。 */
    val remote: Boolean get() = false
}

/** 今天的界面与通知由 App 状态订阅显示，发布即视作可见。 */
object LocalInteraction : Interaction {
    override suspend fun publish(ask: Delivery.Ask) = DeliveryState.Delivered
    override fun resolved(askId: String) = Unit
}

class ChannelInteraction(
    private val outbox: Outbox,
    private val channel: Channel,
    private val peer: ChannelPeer,
    /** 发问的任务([RunDeliveryIds]);带上后渠道能把提问和这件任务的其他消息对上。 */
    private val runKey: String? = null,
    override val remote: Boolean = false,
    /** 确认类提问在渠道里怎么说(告诉机主回「1」同意);为 null 时原样发。 */
    private val confirmText: ((String) -> String)? = null,
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState {
        val worded = if (ask.kind == Delivery.Ask.Kind.Confirm && confirmText != null) ask.copy(text = confirmText.invoke(ask.text)) else ask
        return outbox.deliver(channel, peer, if (runKey == null) worded else worded.copy(id = RunDeliveryIds.ask(runKey, worded.id))).state
    }
    override fun resolved(askId: String) = Unit
}
