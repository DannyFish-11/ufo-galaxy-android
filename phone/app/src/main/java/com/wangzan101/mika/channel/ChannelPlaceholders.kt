package com.wangzan101.mika.channel

import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * 远程渠道里任务登记时发的「正在思考」占位。结果和提问另发一条新消息(改旧消息不推送通知,
 * 也会排在中途的进展、图片上面),发出后把这件任务的占位删掉。按任务([RunDeliveryIds])而不是对话记,
 * 同一对话里排队的几件任务各删各的;结果发出即清掉这件任务的记录。[T] 是渠道自己的消息编号。
 */
class ChannelPlaceholders<T : Any> {
    private val byRun = ConcurrentHashMap<String, T>()

    /** [delivery] 刚以 [messageId] 发出;是登记确认时记下。 */
    fun sent(delivery: Delivery, messageId: T?) {
        if (messageId == null || !RunDeliveryIds.isAccepted(delivery)) return
        RunDeliveryIds.runKey(delivery)?.let { byRun[it] = messageId }
    }

    /** 结果或提问已作为新消息发出:删掉这件任务的占位,删不掉就留着。 */
    suspend fun retire(delivery: Delivery, delete: suspend (T) -> Unit) {
        if (delivery !is Delivery.Result && delivery !is Delivery.Ask) return
        val id = RunDeliveryIds.runKey(delivery)?.let(byRun::remove) ?: return
        try {
            delete(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
