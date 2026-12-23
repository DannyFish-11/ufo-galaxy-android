package com.wangzan101.mika.discord

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelLinkRuntime
import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordAuthException
import com.wangzan101.mika.core.cap.discord.DiscordBotIdentity
import com.wangzan101.mika.core.cap.discord.DiscordGateway
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.cap.sandbox.Attachments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class DiscordPairingSession(
    val code: String,
    val inviteUrl: String,
    val dmUrl: String,
)

/**
 * 单账号、只收主人私信的 Discord 机器人运行时。网关长连接由 [DiscordService] 保活,
 * 任务进 TaskService;路由、收件规则、保活服务、网络切换都用 `channel/` 里和微信、Telegram 共用的那一套。
 */
class DiscordRuntime(
    context: Context,
    val store: DiscordStore = DiscordStore(context),
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS),
    )
    /** 同一份代理设置和连接池;长连接不设读超时,靠 ping 保活。 */
    private val socketHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val api = DiscordApi(http)
    private val gateway = DiscordGateway(socketHttp)

    override val channel = DiscordChannel(
        api = api,
        store = store,
        images = androidDiscordImages(context, api) { Attachments.MAX_BYTES },
        imageDownloadLimit = { Attachments.MAX_BYTES },
        imageFailureText = { tr(R.string.discord_image_download_failed) },
        activeAsk = ::activeAsk,
        reportImageFailure = ::reportNotice,
    )

    val account: StateFlow<DiscordAccount?> = store.account

    override val service = DiscordService::class.java
    override val remoteUnlock = true
    override val titleRes = R.string.discord_title
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    override val groups get() = store.groups

    override val tag = TAG
    override val sessionRestartMs = SESSION_RESTART_MS
    override fun isBound() = store.current() != null
    override fun isEnabled() = store.current()?.enabled == true
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.current()?.let { ChannelPeer(DiscordChannel.ID, it.ownerUserId, it.dmChannelId) }
    override fun clearBinding() = store.clear()
    override fun isRevoked(e: Exception) = e is DiscordAuthException

    /** 网关续接信息,每次重新开始监听时清空。 */
    @Volatile private var resume = DiscordGateway.ResumeState()
    override fun onMonitorStart() { resume = DiscordGateway.ResumeState() }

    override suspend fun runSession(connected: () -> Unit) {
        val account = store.current()?.takeIf { it.enabled } ?: return
        // 群聊开关开着才订服务器消息;开关一变就重连(setGroupPolicy),续接状态随之清掉,按新意图重新登录
        resume = gateway.runSession(api.getGatewayUrl(account.botToken), account.botToken, resume,
            includeGuilds = groupPolicy.value.allowGroupMentions) { event ->
            when (event) {
                is DiscordGateway.Event.Connected -> {
                    connected()
                    channel.replayPending()
                    // 补收离线期间的消息;补不到不挡实时收件
                    try { channel.catchUp() } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { MikaLog.w(tag, "Discord catch-up failed", e) }
                }
                is DiscordGateway.Event.Message -> channel.handleIncoming(event.message)
            }
        }
    }

    suspend fun verifyBotToken(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        api.verifyBot(rawToken)
    }

    fun generatePairingSession(identity: DiscordBotIdentity): DiscordPairingSession {
        val code = ChannelPairing.generate()
        return DiscordPairingSession(
            code = code,
            inviteUrl = DiscordApi.botInviteUrl(identity.application.id),
            dmUrl = DiscordApi.dmProfileUrl(identity.user.id),
        )
    }

    /**
     * 等用户在私信里发配对码。网关随时可能让会话正常结束(要求重连、会话失效),那就接着连,
     * 直到收到配对码;连接出错(token 被拒等)直接抛给调用方,不会一直卡在等待里。
     */
    suspend fun awaitPairing(
        rawToken: String,
        identity: DiscordBotIdentity,
        code: String,
        confirmationText: String,
    ): DiscordAccount = withContext(Dispatchers.IO) {
        val token = DiscordApi.sanitizeToken(rawToken)
        val paired = CompletableDeferred<DiscordMessage>()
        val listener = launch {
            pairingSessions(token) { message ->
                if (ChannelPairing.matches(message.content, code)) paired.complete(message)
            }
        }
        val message = paired.await()
        listener.cancel()
        val account = DiscordAccount(
            botToken = token,
            botUserId = identity.user.id,
            botUsername = identity.user.username,
            botDisplayName = identity.user.displayLabel(),
            applicationId = identity.application.id,
            ownerUserId = message.author.id,
            ownerUsername = message.author.displayLabel(),
            dmChannelId = message.channelId,
            enabled = true,
        )
        stop()
        store.saveAccount(account)
        store.acknowledge(message.id, privateMessage = true)
        runCatching { api.sendMessage(token, message.channelId, confirmationText, message.id) }
        ensureRunning()
        account
    }

    private suspend fun pairingSessions(token: String, onMessage: (DiscordMessage) -> Unit) {
        var resume = DiscordGateway.ResumeState()
        while (currentCoroutineContext().isActive) {
            resume = gateway.runSession(api.getGatewayUrl(token), token, resume) { event ->
                if (event is DiscordGateway.Event.Message) onMessage(event.message)
            }
            delay(SESSION_RESTART_MS)
        }
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.current()) { "Discord account not bound" }
        api.sendMessage(account.botToken, account.dmChannelId, text)
    }

    companion object {
        private const val TAG = "MikaDiscord"
        private const val SESSION_RESTART_MS = 1_000L
    }
}
