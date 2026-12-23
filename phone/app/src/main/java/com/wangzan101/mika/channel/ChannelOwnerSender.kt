package com.wangzan101.mika.channel

import android.content.Context
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.cap.channel.ChannelOwnerPort
import com.wangzan101.mika.core.cap.channel.ChannelOwnerResult
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.run.Outbox
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * 各渠道主人最近一次发来消息的时间,只用来挑「不指定渠道时发哪个」:最近活跃的已绑定渠道排第一。
 * 记在 SharedPreferences,丢了也只是默认渠道退回登记顺序。
 */
object ChannelActivity {
    private const val PREFS = "channel_activity"

    fun touch(context: Context, channelId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(channelId, System.currentTimeMillis()).apply()
    }

    fun lastActive(context: Context): Map<String, Long> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}

/** 机主现在能收消息的渠道目标,按 [lastActive] 由近到远排(没记录的按登记顺序排在后面)。 */
fun RemoteChannels.ownerTargets(lastActive: Map<String, Long>): List<ChannelPeer> =
    all.mapIndexedNotNull { index, entry ->
        runCatching { entry.runtime.ownerDeliveryPeer() }.getOrNull()?.let { Triple(it, lastActive[entry.id] ?: Long.MIN_VALUE, index) }
    }.sortedWith(compareByDescending<Triple<ChannelPeer, Long, Int>> { it.second }.thenBy { it.third }).map { it.first }

/**
 * 机主结果推送的出口:构造时快照可用目标,发送时重读比对——运行中途换绑、停用或线程失效都判
 * 不可用且一次都不发。投递经 [Outbox]:同一运行同一段文本只发一次,结局不明也不自动重发。
 */
class AndroidChannelOwnerPort internal constructor(
    private val targets: () -> List<ChannelPeer>,
    private val channelFor: (String) -> Channel?,
    private val outbox: Outbox,
    private val runKey: String,
) : ChannelOwnerPort {
    constructor(app: MikaApp, runKey: String) : this(
        { app.channels.ownerTargets(ChannelActivity.lastActive(app)) }, app.channels::channelFor, app.outbox, runKey,
    )

    private val expected: List<ChannelPeer> = targets()

    override fun channels(): List<String> = expected.map { it.channelId }

    override suspend fun send(text: String, channel: String?): ChannelOwnerResult {
        val peer = if (channel == null) expected.firstOrNull() else expected.firstOrNull { it.channelId == channel }
        if (peer == null) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                if (channel == null) "No messaging chat is bound to the owner; nothing was sent."
                else "The owner has no bound $channel chat; nothing was sent. Bound: ${channels().joinToString().ifEmpty { "none" }}.")
        }
        val sink = channelFor(peer.channelId)
        if (sink == null || peer !in targets()) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                "The ${peer.channelId} binding changed or was paused during this run; nothing was sent.")
        }
        val id = "owner-send:$runKey:${sha256(peer.channelId + peer.threadId + text)}"
        val record = outbox.deliver(sink, peer, Delivery.Result(id, peer.threadId, text))
        return when (record.state) {
            DeliveryState.Delivered -> ChannelOwnerResult(ChannelOwnerResult.Status.Delivered, "Sent via ${peer.channelId}.")
            DeliveryState.Uncertain -> ChannelOwnerResult(ChannelOwnerResult.Status.Uncertain,
                "The message was handed to ${peer.channelId} but delivery was not confirmed; it was not resent.")
            else -> ChannelOwnerResult(ChannelOwnerResult.Status.Failed,
                "The ${peer.channelId} channel did not accept the message.")
        }
    }
}

/**
 * 不经模型的主动推送(定时提醒、通话总结):机主绑定了渠道才发,发到 [preferred](还能发时)或默认渠道;
 * 没绑定什么也不做,本机通知照旧。同一 [key] 只发一次。
 */
fun pushToOwnerChannel(context: Context, key: String, text: String, preferred: ChannelPeer? = null) {
    val app = context.applicationContext as MikaApp
    app.appScope.launch {
        runCatching {
            val peer = app.ownerNoticePeer(preferred) ?: return@launch
            app.channels.sendOwnerNotice(app.outbox, key, text, peer)
        }
    }
}

internal fun MikaApp.ownerNoticePeer(preferred: ChannelPeer?): ChannelPeer? {
    val targets = channels.ownerTargets(ChannelActivity.lastActive(this))
    return preferred?.let { p -> targets.firstOrNull { it.channelId == p.channelId } } ?: targets.firstOrNull()
}

internal suspend fun RemoteChannels.sendOwnerNotice(outbox: Outbox, key: String, text: String, peer: ChannelPeer): DeliveryState {
    val runtime = runtimeFor(peer.channelId) ?: return DeliveryState.Failed
    if (runtime.ownerDeliveryPeer() != peer) return DeliveryState.Failed
    return outbox.deliver(runtime.channel, peer, Delivery.Notice("owner-push:$key:${peer.channelId}", peer.threadId, text)).state
}

private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
