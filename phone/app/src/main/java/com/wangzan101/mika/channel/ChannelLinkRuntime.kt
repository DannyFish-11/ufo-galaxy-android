package com.wangzan101.mika.channel

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.MemoryOwnerIdentity
import com.wangzan101.mika.core.run.OwnerIdentity
import com.wangzan101.mika.settings.FeatureFlags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/** 连接出错后的重连等待:1 秒起翻倍,四个渠道统一封顶 [MAX_MS];连上就从头算。 */
class ChannelBackoff(private val initialMs: Long = 1_000L, private val maxMs: Long = MAX_MS) {
    private var next = initialMs
    fun reset() { next = initialMs }
    fun nextDelay(): Long = next.also { next = min(next * 2, maxMs) }

    companion object {
        const val MAX_MS = 30_000L
    }
}

/**
 * 远程渠道长连接(长轮询或 WebSocket)的共用运行时:登记网关、保活服务启停、网络切换重连、
 * 出错退避、凭证作废转「需要重新绑定」、连接状态都在这里,四个渠道只交出各自的「跑一轮会话」。
 *
 * - [runSession]:跑一轮。长轮询是取一次更新;WebSocket 是一整个会话,服务端要求重连时正常返回。
 *   连上(或这一轮取成功)时调 `connected()`。抛异常按失败退避重连;[isRevoked] 为真时停下等重新绑定。
 * - [sessionRestartMs]:会话正常结束后隔多久再连(WebSocket 用,长轮询为 0)。
 */
abstract class ChannelLinkRuntime(protected val context: Context) : ChannelRuntime {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    protected val owners = MemoryOwnerIdentity()
    protected val app get() = context.applicationContext as MikaApp
    /** 网关认的身份:私聊看绑定的主人;群里那一轮看群聊开关(见 [ChannelGroups])。 */
    private val identity = object : OwnerIdentity {
        override fun isOwner(peer: ChannelPeer) =
            if (peer.group != null) groups?.accepts(peer) == true else owners.isOwner(peer)
    }
    private val taskGateway by lazy { channelTaskGateway(context, identity) { channel } }

    /** 群聊、服务器频道里 @Mika 的开关和身份判定;不支持群聊的渠道为 null。 */
    protected open val groups: ChannelGroups? = null

    /** 群聊开关;不支持群聊的渠道一直是全关。 */
    val groupPolicy: StateFlow<ChannelGroupPolicy> by lazy { groups?.policy ?: MutableStateFlow(ChannelGroupPolicy()).asStateFlow() }

    override fun allowsPhoneTasks(peer: ChannelPeer): Boolean = groups?.allowsPhoneTasks(peer) ?: (peer.group == null)

    override fun isOwnerSender(peer: ChannelPeer): Boolean = groups?.isOwner(peer) ?: (peer.group == null)

    /**
     * 改群聊开关。收不收群消息变了时重连一次:Discord 的网关意图、Slack 的 @ 事件是连上时定的。
     * 只重连正在监听的会话,用户的接收开关不动。
     */
    fun setGroupPolicy(policy: ChannelGroupPolicy) {
        val groups = groups ?: return
        val wasListening = groups.policy.value.allowGroupMentions
        groups.set(policy)
        if (groups.policy.value.allowGroupMentions != wasListening) restartMonitor()
    }

    private var registration: AutoCloseable? = null
    private var monitor: Job? = null
    private val network = ChannelNetworkWatch(context) { restartMonitor() }
    private val mutableState by lazy {
        MutableStateFlow<ChannelConnectionState>(
            if (isBound()) ChannelConnectionState.Off else ChannelConnectionState.NeedsBinding,
        )
    }
    val state: StateFlow<ChannelConnectionState> by lazy { mutableState.asStateFlow() }

    protected abstract val tag: String
    protected open val sessionRestartMs: Long = 0L

    /** 有绑定的账号。 */
    protected abstract fun isBound(): Boolean
    /** 已绑定且用户打开了接收。 */
    protected abstract fun isEnabled(): Boolean
    protected abstract fun saveEnabled(enabled: Boolean)
    /** 已绑定主人的 peer,登记给网关的主人身份。 */
    protected abstract fun ownerPeer(): ChannelPeer?
    /** 默认:已绑定且打开接收时,发给主人的私聊就是 [ownerPeer]。会话要另记线程的渠道自己覆盖。 */
    override fun ownerDeliveryPeer(): ChannelPeer? = if (isBound() && isEnabled()) ownerPeer() else null
    /** 清掉绑定(解绑时调)。 */
    protected abstract fun clearBinding()
    protected abstract suspend fun runSession(connected: () -> Unit)
    protected abstract fun isRevoked(e: Exception): Boolean
    protected open suspend fun onSessionFailure(e: Exception) {}
    protected open fun failureMessage(e: Exception): String = e.message ?: e::class.simpleName.orEmpty()
    /** 每次(重新)开始监听前调,渠道在这里清掉上一轮的续接状态。 */
    protected open fun onMonitorStart() {}

    /** 任务正在等的提问,给渠道的收件规则用。 */
    protected fun activeAsk(threadId: String): Delivery.Ask? = app.taskState.asking(threadId)?.activeAsk

    /** 收件规则要回给主人的提示走发件箱,和任务结果同一条重试路径。 */
    protected suspend fun reportNotice(peer: ChannelPeer, notice: Delivery.Notice) {
        app.outbox.deliver(channel, peer, notice)
    }

    protected fun setState(value: ChannelConnectionState) { mutableState.value = value }

    @Synchronized override fun sync(): Boolean {
        if (!isBound() || !isEnabled()) {
            setState(if (isBound()) ChannelConnectionState.Off else ChannelConnectionState.NeedsBinding)
            return false
        }
        if (registration == null) {
            ownerPeer()?.let(owners::bind)
            registration = taskGateway.start(channel)
        }
        network.start()
        if (monitor?.isActive != true) launchMonitor()
        return true
    }

    @Synchronized override fun stop() {
        network.stop()
        monitor?.cancel()
        monitor = null
        registration?.close()
        registration = null
        // 凭证失效时已改成「需要重新绑定」;服务随后销毁再调到这里,别把它盖回「已关闭」
        setState(if (!isBound() || state.value == ChannelConnectionState.NeedsBinding)
            ChannelConnectionState.NeedsBinding else ChannelConnectionState.Off)
    }

    @Synchronized override fun ensureRunning() {
        if (!isBound() || !isEnabled()) return
        // 已经连着就别再拉一遍:回前台每次都会走到这里,别把已连接的状态打回「正在连接」
        if (monitor?.isActive == true && registration != null) return
        context.startChannelService(service) { setState(ChannelConnectionState.Failed(it.message ?: it::class.simpleName.orEmpty())) }
    }

    override fun setEnabled(enabled: Boolean) {
        saveEnabled(enabled)
        if (enabled) ensureRunning() else {
            stop()
            context.stopService(Intent(context, service))
        }
    }

    open fun unbind() {
        stop()
        ownerPeer()?.let(owners::unbind)
        clearBinding()
        groups?.clear()
        context.stopService(Intent(context, service))
        setState(ChannelConnectionState.NeedsBinding)
    }

    /** 网络换了、换了账号:正在监听就丢掉当前连接马上重连。 */
    @Synchronized protected fun restartMonitor() {
        if (!isEnabled() || monitor?.isActive != true) return
        monitor?.cancel()
        launchMonitor()
    }

    private fun launchMonitor() {
        setState(ChannelConnectionState.Connecting)
        onMonitorStart()
        monitor = scope.launch { monitorLoop() }
    }

    private suspend fun monitorLoop() {
        val backoff = ChannelBackoff()
        while (currentCoroutineContext().isActive && isEnabled()) {
            try {
                runSession {
                    setState(ChannelConnectionState.Connected)
                    backoff.reset()
                }
                if (sessionRestartMs > 0) {
                    setState(ChannelConnectionState.Connecting)
                    delay(sessionRestartMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isRevoked(e)) {
                    // 凭证被撤销、作废:重试不会好。关掉接收、改成「需要重新绑定」、停掉保活服务
                    MikaLog.w(tag, "Credentials rejected: ${e.message}")
                    saveEnabled(false)
                    setState(ChannelConnectionState.NeedsBinding)
                    context.stopService(Intent(context, service))
                    return
                }
                MikaLog.w(tag, "Connection failed", e)
                onSessionFailure(e)
                setState(ChannelConnectionState.Failed(failureMessage(e)))
                delay(backoff.nextDelay())
            }
        }
    }
}
