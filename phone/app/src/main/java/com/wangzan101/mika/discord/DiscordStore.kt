package com.wangzan101.mika.discord

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import com.wangzan101.mika.channel.ChannelGroups
import com.wangzan101.mika.channel.PendingChannelMessage
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File

@Serializable
data class DiscordAccount(
    val botToken: String,
    val botUserId: String,
    val botUsername: String,
    val botDisplayName: String = "",
    val applicationId: String,
    val ownerUserId: String,
    val ownerUsername: String = "",
    val dmChannelId: String,
    val enabled: Boolean = true,
)

@Serializable
private data class DiscordState(
    /** 每个对话最近一条用户消息:回复时引用它,让回复挂在那条消息下面。 */
    val recentSources: Map<String, String> = emptyMap(),
    val pending: List<PendingChannelMessage> = emptyList(),
    val acknowledgedMessages: List<String> = emptyList(),
    val dmHistoryCursor: String? = null,
)

/** Discord 账号(加密)和收件箱记录(待处理 + 已确认的消息 id)。 */
class DiscordStore internal constructor(
    private val dir: File,
    private val cipher: KeyCipher,
) {
    constructor(context: Context) : this(File(context.filesDir, "discord"), KeystoreKeyCipher("mika-discord-account"))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val accountFile get() = File(dir, "account.enc")
    private val stateFile get() = File(dir, "state.json")

    private val _account = MutableStateFlow(readAccount())
    val account: StateFlow<DiscordAccount?> = _account.asStateFlow()

    private var state = readState()

    init {
        // 解锁改由「手机操作」统一开关管，旧版单渠道授权文件不再使用
        runCatching { File(dir, "unlock.json").delete() }
    }

    /** 群里 @Mika 的开关;主人是绑定的那个用户。 */
    val groups = ChannelGroups(File(dir, "group_policy.json")) { _account.value?.ownerUserId }

    @Synchronized fun current(): DiscordAccount? = _account.value

    /** 换了主人或机器人就从空收件箱重新开始;同一账号重新绑定保留未处理的消息。 */
    @Synchronized fun saveAccount(account: DiscordAccount) {
        val previous = _account.value
        if (previous == null || previous.ownerUserId != account.ownerUserId || previous.botUserId != account.botUserId) {
            writeState(DiscordState())
        }
        dir.mkdirs()
        val raw = json.encodeToString(DiscordAccount.serializer(), account).encodeToByteArray()
        AtomicFiles.write(accountFile, cipher.encrypt(raw), durable = true)
        _account.value = account
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        val current = _account.value ?: return
        if (current.enabled != enabled) saveAccount(current.copy(enabled = enabled))
    }

    @Synchronized fun isOwner(userId: String, channelId: String): Boolean {
        val acc = _account.value ?: return false
        return acc.ownerUserId == userId && acc.dmChannelId == channelId
    }

    /** 已绑定、打开着,且是主人的私信对话,或群聊开关还让收的群里那一方。 */
    @Synchronized fun accepts(peer: ChannelPeer): Boolean {
        val acc = _account.value ?: return false
        if (!acc.enabled || peer.channelId != DiscordChannel.ID) return false
        return if (peer.group != null) {
            groups.accepts(peer)
        } else {
            isOwner(peer.peerId, peer.threadId)
        }
    }

    /** 只有已绑定的主人在自己的私信对话里才行，群里的消息不算。 */
    @Synchronized fun canUnlock(peer: ChannelPeer?): Boolean {
        if (peer == null || peer.group != null || !accepts(peer)) return false
        return isOwner(peer.peerId, peer.threadId)
    }

    @Synchronized fun hasMessage(messageId: String): Boolean =
        messageId in state.acknowledgedMessages || state.pending.any { it.messageId == messageId }

    @Synchronized fun rememberSource(peer: ChannelPeer, messageId: String) {
        writeState(state.copy(recentSources = state.recentSources + (peerKey(peer) to messageId)))
    }

    @Synchronized fun lastSource(peer: ChannelPeer): String? = state.recentSources[peerKey(peer)]

    @Synchronized fun journal(
        messageId: String,
        peer: ChannelPeer,
        text: String,
        replyToAskId: String? = null,
        noticeOnly: Boolean = false,
        requireMatchingAsk: Boolean? = null,
        alsoNotice: String? = null,
    ): PendingChannelMessage? {
        if (!accepts(peer) || hasMessage(messageId)) return null
        val entry = PendingChannelMessage(messageId, peer, text, replyToAskId, noticeOnly, requireMatchingAsk, alsoNotice)
        val dmCursor = if (peer.group == null) latestMessageId(state.dmHistoryCursor, messageId) else state.dmHistoryCursor
        writeState(state.copy(pending = state.pending + entry, dmHistoryCursor = dmCursor))
        return entry
    }

    @Synchronized fun pending(): List<PendingChannelMessage> = state.pending

    /** 主人私信里已落盘的最大消息编号,频道消息不会推进私信补收。 */
    @Synchronized fun catchUpCursor(): String? = state.dmHistoryCursor

    @Synchronized fun acknowledge(messageId: String, privateMessage: Boolean = false) {
        val dmCursor = if (privateMessage) latestMessageId(state.dmHistoryCursor, messageId) else state.dmHistoryCursor
        if (dmCursor == state.dmHistoryCursor && messageId in state.acknowledgedMessages &&
            state.pending.none { it.messageId == messageId }) return
        writeState(
            state.copy(
                pending = state.pending.filterNot { it.messageId == messageId },
                dmHistoryCursor = dmCursor,
                acknowledgedMessages = (state.acknowledgedMessages.filterNot { it == messageId } + messageId)
                    .takeLast(MAX_ACKNOWLEDGED_MESSAGES),
            ),
        )
    }

    @Synchronized fun clear() {
        accountFile.delete()
        stateFile.delete()
        state = DiscordState()
        _account.value = null
    }

    private fun readAccount(): DiscordAccount? = runCatching {
        if (!accountFile.isFile) return@runCatching null
        json.decodeFromString(DiscordAccount.serializer(), cipher.decrypt(accountFile.readBytes()).decodeToString())
    }.onFailure { MikaLog.w(TAG, "Failed to read discord account", it) }.getOrNull()

    private fun readState(): DiscordState = runCatching {
        if (!stateFile.isFile) return@runCatching DiscordState()
        val raw = json.parseToJsonElement(stateFile.readText()).jsonObject
        val saved = json.decodeFromJsonElement(DiscordState.serializer(), raw)
        if ("dmHistoryCursor" in raw) return@runCatching saved
        val lastDm = _account.value?.let { saved.recentSources["${it.ownerUserId}:${it.dmChannelId}"] }
            ?.takeIf { it in saved.acknowledgedMessages }
        val privateIds = saved.pending.filter { it.peer.group == null }.map { it.messageId } + listOfNotNull(lastDm)
        // 较旧的确认记录没有来源;找不到已落盘的私信时,保留旧的补收起点,避免重放任务。
        saved.copy(dmHistoryCursor = privateIds.maxWithOrNull(MESSAGE_ORDER)
            ?: (saved.acknowledgedMessages + saved.pending.map { it.messageId }).maxWithOrNull(MESSAGE_ORDER))
    }.getOrElse { DiscordState() }

    private fun writeState(next: DiscordState) {
        dir.mkdirs()
        AtomicFiles.write(stateFile, json.encodeToString(DiscordState.serializer(), next), durable = true)
        state = next
    }

    private fun latestMessageId(previous: String?, next: String): String =
        if (previous == null || MESSAGE_ORDER.compare(next, previous) > 0) next else previous

    private fun peerKey(peer: ChannelPeer) = "${peer.peerId}:${peer.threadId}"

    companion object {
        private const val TAG = "DiscordStore"
        private val MESSAGE_ORDER = compareBy<String>({ it.length }, { it })
        internal const val MAX_ACKNOWLEDGED_MESSAGES = 512
    }
}
