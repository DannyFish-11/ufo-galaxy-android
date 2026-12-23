package com.wangzan101.mika.task

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds

/**
 * 排队中被取消的渠道任务欠渠道的一条「已停止」:渠道任务登记时发过「正在思考」占位,占位按任务记、
 * 只在结果和提问送达时删;排队中被取消的没开跑、不走收尾那一段,不补这一条占位就一直留着。
 * 编号带任务号([RunDeliveryIds.result]),渠道照登记确认的规矩找到并删掉它;说法与开跑后被停下的一样。
 */
internal fun queuedCancelDelivery(peer: ChannelPeer, runKey: String, threadId: String): Delivery.Result =
    TaskService.resultDelivery(RunDeliveryIds.result(runKey), threadId, TaskState.Cancelled, null)
