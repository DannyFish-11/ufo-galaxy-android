package com.wangzan101.mika.discord

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.channel.ChannelGroupMentions
import com.wangzan101.mika.channel.ChannelInbox
import com.wangzan101.mika.channel.ChannelPlaceholders
import com.wangzan101.mika.channel.PendingChannelMessage
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.core.run.sendOutcomeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Discord 机器人渠道:私信只收主人的;服务器频道里只收 @Mika 的消息,而且要群聊开关让收([DiscordStore.groups])。
 * 收件规则(提问编号、停止、图片收不下来)走共用的 [ChannelInbox],和微信、Telegram 一致。
 */
class DiscordChannel(
    private val api: DiscordApi,
    private val store: DiscordStore,
    private val images: DiscordImages,
    private val imageDownloadLimit: () -> Long,
    private val imageFailureText: () -> String,
    activeAsk: (String) -> Delivery.Ask? = { null },
    reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {

    override val id: String = ID
    override val supportsImages: Boolean = true
    override val confirms: Boolean = false
    @Volatile private var sink: ChannelInputSink? = null
    private val placeholders = ChannelPlaceholders<String>()
    private val inbox = ChannelInbox(ID, activeAsk) { peer, notice ->
        reportImageFailure?.invoke(peer, notice) ?: send(peer, notice)
    }

    override fun isAlive(peer: ChannelPeer): Boolean = store.accepts(peer)

    override fun start(sink: ChannelInputSink): AutoCloseable {
        this.sink = sink
        return AutoCloseable { if (this.sink === sink) this.sink = null }
    }

    override fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
        if (!store.accepts(peer)) return SendOutcome.Failed
        val account = store.current() ?: return SendOutcome.Failed

        return withContext(Dispatchers.IO) {
            try {
                val replyTo = peer.replyReference ?: store.lastSource(peer)
                when (delivery) {
                    is Delivery.Image -> {
                        if (!images.verify(peer, delivery)) {
                            MikaLog.w(TAG, "Skipping unverified outbound Discord image: ${delivery.uri}")
                            return@withContext SendOutcome.Failed
                        }
                        // 本地读图出错:肯定没发出去
                        val bytes = try { images.read(peer, delivery) } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            MikaLog.w(TAG, "Failed to read outbound Discord image", e)
                            return@withContext SendOutcome.Failed
                        }
                        val fileName = delivery.name.ifBlank { delivery.uri.substringAfterLast('/') }.ifBlank { "image.jpg" }
                        // 和文字落在同一处:频道里那一轮的图片也引用 @Mika 的那条
                        api.sendPhoto(account.botToken, targetOf(peer), bytes, fileName, replyToMessageId = replyTo)
                    }

                    is Delivery.Progress -> {
                        runCatching { api.sendTyping(account.botToken, targetOf(peer)) }
                        sendText(account, peer, delivery.text, replyTo)
                    }

                    is Delivery.Result -> sendText(account, peer, delivery.text, replyTo)
                    is Delivery.Ask -> sendText(account, peer, delivery.text, replyTo)
                    is Delivery.Notice -> placeholders.sent(delivery, sendText(account, peer, delivery.text, replyTo))
                }
                placeholders.retire(delivery) { api.deleteMessage(account.botToken, targetOf(peer), it) }
                SendOutcome.Delivered
            } catch (e: Exception) {
                sendOutcomeOf(e).also { MikaLog.w(TAG, "Discord delivery send $it", e) }
            }
        }
    }

    private suspend fun sendText(account: DiscordAccount, peer: ChannelPeer, text: String, replyTo: String?): String? {
        val body = text.trim()
        if (body.isEmpty()) return null
        return api.sendMessage(account.botToken, targetOf(peer), body, replyTo)
    }

    /** 发到哪个 Discord 频道:群里那一轮回到那个服务器频道,私聊回到私信频道。 */
    private fun targetOf(peer: ChannelPeer): String = peer.group ?: peer.threadId

    /**
     * 网关收到的一条消息。没开始接收(还没登记到网关)时不处理,也不标记,留给重连后的补发。
     * 服务器频道里没 @Mika、或开关不让收的消息直接忽略:不落盘、不确认、不回话。
     */
    suspend fun handleIncoming(message: DiscordMessage) {
        val input = sink ?: return
        if (message.author.bot) return
        val peer: ChannelPeer
        val body: String
        if (message.guildId == null) {
            if (!store.isOwner(message.author.id, message.channelId)) return
            peer = ChannelPeer(ID, message.author.id, message.channelId)
            body = message.content.trim()
        } else {
            val account = store.current() ?: return
            body = ChannelGroupMentions.extractUserIdMention(message.content, account.botUserId) ?: return
            peer = store.groups.peer(ID, message.author.id, message.channelId)?.copy(replyReference = message.id) ?: return
            if (ChannelGroupMentions.isBareMention(body, hasAttachments = message.attachments.isNotEmpty(),
                    quotesMessage = message.referencedMessage != null)) return
        }
        if (!store.accepts(peer) || store.hasMessage(message.id)) return

        val text = composePromptText(message, body)
        val hasImages = message.imageAttachments().isNotEmpty()
        if (ChannelPairing.isPairingCommand(body)) {
            store.acknowledge(message.id)
            return
        }
        store.rememberSource(peer, message.id)

        val askId = inbox.inputAskId(peer.threadId)
        val ownImages = message.attachments.any { it.isImage() }
        val (unsupported, alsoNotice) = inbox.verdict(text,
            ownImages = ownImages,
            // 回复的那条带着收不了的附件(文件、语音……)时,附件进不了任务:这条消息自己没带图,就和它自己带了收不了的附件一样回提示,
            // 不丢下附件按那句话起任务(#1535 给微信修的同一形态)。自己带了图时图片本身就是内容,照常起任务
            otherAttachments = message.attachments.any { !it.isImage() } ||
                (!ownImages && message.referencedMessage?.attachments.orEmpty().any { !it.isImage() }),
            quotedImages = message.referencedMessage?.attachments.orEmpty().any { it.isImage() })
        val pending = (if (unsupported) {
            store.journal(message.id, peer, inbox.unsupportedText(), noticeOnly = true)
        } else if (!hasImages) {
            store.journal(
                message.id, peer, text,
                replyToAskId = inbox.textReplyTo(askId, text, quotesMessage = message.referencedMessage != null),
                requireMatchingAsk = false,
            )
        } else {
            try {
                val saved = images.saveIncoming(message, peer, imageDownloadLimit())
                if (saved.isEmpty()) throw IOException("No Discord image could be saved")
                if (askId != null && inbox.inputAskId(peer.threadId) != askId) {
                    // 收图期间提问换了:这条不再是那个提问的回答,只确认收下
                    store.acknowledge(message.id)
                    return
                }
                store.journal(
                    message.id, peer, AttachmentLines.composeBytes(text, saved.map { it.workspacePath to it.bytes }),
                    replyToAskId = askId,
                    requireMatchingAsk = askId != null,
                    alsoNotice = alsoNotice,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                store.journal(message.id, peer, imageFailureText(), noticeOnly = true)
            }
        }) ?: return
        dispatch(pending, input)
    }

    /**
     * 重连后补收离线期间漏掉的主人消息:取上次收过的那条之后的私信历史,
     * 走和实时消息同一个入口([handleIncoming]),按消息编号去重。
     */
    suspend fun catchUp() {
        sink ?: return
        val account = store.current()?.takeIf { it.enabled } ?: return
        val after = store.catchUpCursor() ?: return
        for (message in api.messagesAfter(account.botToken, account.dmChannelId, after)) handleIncoming(message)
    }

    /** 连上(或续上)网关后,把上次没确认的消息再交一遍。 */
    suspend fun replayPending() {
        val input = sink ?: return
        for (pending in store.pending()) {
            if (!store.accepts(pending.peer)) {
                store.acknowledge(pending.messageId)
                continue
            }
            dispatch(pending, input)
        }
    }

    private suspend fun dispatch(pending: PendingChannelMessage, input: ChannelInputSink) =
        inbox.dispatch(pending, input, acknowledge = { store.acknowledge(pending.messageId) })

    /** 服务器频道里的 [body] 是去掉 @Mika 之后的那段。 */
    private fun composePromptText(message: DiscordMessage, body: String = message.content.trim()): String {
        val quoted = message.referencedMessage?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return body
        return if (body.isEmpty()) quoted else "> $quoted\n\n$body"
    }

    companion object {
        const val ID = "discord"
        private const val TAG = "DiscordChannel"
    }
}
