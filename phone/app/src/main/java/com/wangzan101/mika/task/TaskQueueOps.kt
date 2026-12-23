package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.i18n.tr
import android.os.Build
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Conversation
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import com.wangzan101.mika.task.TaskService.Companion.TAG
import com.wangzan101.mika.task.TaskService.Companion.nextResultId
import com.wangzan101.mika.task.TaskService.Companion.notifyDelivery
import com.wangzan101.mika.task.TaskService.Companion.start

// 任务服务:并发名额、追问排队与渠道回执
internal fun TaskService.localDeliveryChannel() = LocalChannel { _, delivery ->
    if (delivery is Delivery.Ask) {
        center.byConversation(delivery.threadId)?.let(::refreshNotifications)
        SendOutcome.Delivered
    } else {
        val run = center.byConversation(delivery.threadId)
        val resultId = nextResultId()
        val own = delivery !is Delivery.Result ||
            ownResultNotice(delivery, run?.key, run?.state?.value ?: TaskState.Idle, (application as MikaApp).deskReportsEnding)
        notifyDelivery(this, delivery, resultId, ownResult = own)
    }
}

/**
 * 任务办完时自己发不发「任务完成」通知:运行 [runKey] 以 [end] 收尾、有前台此刻正跟着它并会把这个结局说出来
 * ([deskReportsEnding])时不发,前台那一条就是唯一的声音;进程没了以后补送的([Delivery.Result.restored])、
 * 找不到是哪次运行的,和其余情况一样照旧自己发。
 */
internal fun ownResultNotice(
    delivery: Delivery.Result,
    runKey: String?,
    end: TaskState,
    deskReportsEnding: (runKey: String, end: TaskState) -> Boolean,
): Boolean = delivery.restored || runKey == null || !deskReportsEnding(runKey, end)

/**
 * 任务总数上限:宽的常量(见 [TaskCapacity]),同时操作手机的任务数由 [seatLimit] 管。
 * 每次决定开始还是排队时发布到 [TaskCenterState.parallelLimit](它一建好就是同一个数),前台按同一个数预判。
 */
internal fun TaskService.limit(): ParallelLimit =
    ParallelLimit(TaskCapacity.max(lowRam), null).also { taskState._parallelLimit.value = it }

/**
 * 手机座位数。在座位和登记处的锁里调用:只读内存里的设置和开服务时记下的 [TaskService.lowRam],
 * 不做阻塞读写、不拿别的锁。
 */
internal fun TaskService.seatLimit(): ParallelLimit =
    ParallelCapability.detect(Build.VERSION.SDK_INT, lowRam, ParallelCapability.DEFAULT_MAX)

/** 登记处里没人用的最小槽位;只在登记处的锁内调用。 */
internal fun TaskService.freeSlot(): Int {
    val used = center.runs().map { it.slot }.toSet()
    return generateSequence(0) { it + 1 }.first { it !in used }
}

/** 这个对话空着就当场开始;还有任务就留在持久队列里,它收尾时([onRunEnded])交出来。查与留在同一把锁里。 */
internal fun TaskService.deferMessage(threadId: String, text: String, messageId: String) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), QueuedSource.Fallback)
    if (center.deferOrStart(threadId, text, messageId, QueuedSource.Fallback)) startFollowUp(item)
    else keepForeground()
}

/** 用户明确选了「排队」:这个对话还有任务就写进持久队列;刚好空了就当场开始。 */
internal fun TaskService.queueFollowUp(threadId: String, text: String, messageId: String, source: QueuedSource) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), source)
    if (center.deferOrStart(threadId, text, messageId, source)) {
        // 这个对话刚空:不先入队,直接走 startNew;若这中间又来了任务,tryStart 会把它原子放回队列
        startFollowUp(item)
    } else {
        keepForeground()
    }
}

/** 取这个对话的下一件;只取一件,由 startNew 登记或放回。 */
internal fun TaskService.drainReady(conversationId: String?) {
    if (teachingBlocks()) return
    center.takeReady(conversationId).forEach(::startFollowUp)
}

/** 起动一件排队项;先确认已经写盘,起不来就放回队列,别停在 claim 状态。 */
internal fun TaskService.startFollowUp(item: QueuedFollowUp) {
    if (!center.persistFollowUp(item)) return
    runCatching {
        startNew(item.text, item.conversationId, provenance = item.provenance, followUp = item,
            channelPeer = item.channelPeer, channelMessageId = item.channelMessageId)
    }.onFailure { center.followUps.add(item) }
}

internal fun TaskService.channelFor(peer: ChannelPeer): Channel = when (peer.channelId) {
    LocalChannel.ID -> localChannel
    else -> checkNotNull((application as com.wangzan101.mika.MikaApp).channels.channelFor(peer.channelId)) {
        "unknown channel ${peer.channelId}"
    }
}

/**
 * 在渠道里建的计划到点时带着建它的渠道;那个渠道现在还认这个主人和对话才发回去,
 * 否则(解绑、换了主人)退回今天的做法:结果留在本机。
 */
internal fun TaskService.triggerChannelPeer(intent: android.content.Intent): ChannelPeer? {
    val id = intent.getStringExtra(TaskService.EXTRA_CHANNEL_ID) ?: return null
    val peer = ChannelPeer(id, intent.getStringExtra(TaskService.EXTRA_PEER_ID).orEmpty(),
        intent.getStringExtra(TaskService.EXTRA_TRIGGER_CHANNEL_THREAD).orEmpty(), intent.getStringExtra(TaskService.EXTRA_PEER_GROUP))
    val channel = (application as com.wangzan101.mika.MikaApp).channels.channelFor(id) ?: return null
    return peer.takeIf { runCatching { channel.isAlive(it) }.getOrDefault(false) }
}

internal fun TaskService.acknowledgeChannel(peer: ChannelPeer?, messageId: String?) {
    if (peer != null && messageId != null) channelFor(peer).acknowledge(messageId)
}

/**
 * 每个新登记的任务只确认一次，不转发运行阶段。立即进入可靠送达账本并占住发送顺序，
 * 网络发送在后台进行；重复消息不会建任务，因此也不会再确认。
 */
internal fun TaskService.acceptChannel(run: TaskRun) {
    val peer = run.channelPeer ?: return
    // 定时计划到点发回渠道的任务不是主人刚发的消息,不回「已收到」
    if (run.provenance.origin == com.wangzan101.mika.core.run.RunOrigin.Trigger) return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        outbox.deliver(channelFor(peer), peer,
            Delivery.Notice(RunDeliveryIds.accepted(run.key), peer.threadId, tr(R.string.channel_task_accepted)))
    }
}

/** 排队中的任务被取消(已移出队伍):没开跑,直接记为已取消;排在它后面的下一件接着取。 */
internal fun TaskService.cancelQueued(run: TaskRun) {
    run.handoffUnconsumed(cancelled = true)
    run.mcpExternalId?.let { (application as com.wangzan101.mika.MikaApp).remoteTasks.ended(it, TaskState.Cancelled, run.steers.value, run.runId.value, run.sharedFiles.value) }
    run.triggerWindowKey?.let { key ->
        TriggerRuntime.actionFailed(this, key, Conversation.CANCELLED_OUTCOME)
    }
    run.end(TaskState.Cancelled)
    recordTurn(ConversationStore.shared(this), run, TaskState.Cancelled, null, audios = run.audios.value, videos = run.videos.value)
    run.mcpExternalId = null
    publishRuns()
    tellChannelCancelledWhileQueued(run)
    center.queued().forEachIndexed { i, q -> q.queue(i + 1) }
    drainReady(run.conversationId)
}

/**
 * 排队中被取消的渠道任务补一条「已停止」:登记时发过「正在思考」占位,占位按任务记、只在结果和提问送达时删,
 * 排队中被取消的不走收尾那一段,不补就一直留着。同登记确认一样尽力发,发不出去就算了;渠道已经删掉也不挡取消。
 */
internal fun TaskService.tellChannelCancelledWhileQueued(run: TaskRun) {
    val peer = run.channelPeer ?: return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        runCatching { outbox.deliver(channelFor(peer), peer, queuedCancelDelivery(peer, run.key, run.conversationId)) }
            .onFailure { MikaLog.w(TAG, "queued cancel notice failed", it) }
    }
}
