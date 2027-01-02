package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.bridge.BridgeAgentRuntime
import com.ufo.galaxy.config.DevicePairingClient
import com.ufo.galaxy.config.PairingTokenKeeper
import com.ufo.galaxy.network.GatewayDiscovery
import com.ufo.galaxy.shared.protocol.ConnectionPathPlanner
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription
import com.ufo.galaxy.shared.protocol.DeviceState
import com.wangzan101.mika.channel.ChannelBackoff
import com.wangzan101.mika.core.frontdesk.StoppedByUser
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 跨设备此刻的样子,按钮、设置页和通知看的是同一份。 */
sealed interface CrossDeviceState {
    data object NotPaired : CrossDeviceState
    data object Off : CrossDeviceState
    data object Connecting : CrossDeviceState
    /** 连上了,走的是哪条路(lan / tailscale / funnel)。 */
    data class Connected(val path: String) : CrossDeviceState
    /** 没连上,过会儿自己再试;[why] 说得清时是哪一种不通。 */
    data class Retrying(val why: Exception) : CrossDeviceState
    /** 电脑不认这台手机了,重连没有用,要重新配对。 */
    data object NeedsPairing : CrossDeviceState
}

/** 出门以后还连不连得上这台电脑(经内网),差哪一步。 */
sealed interface AwayState {
    /** 这个包里没带内网程序。 */
    data object Unavailable : AwayState
    /** 手机先登录好了,还没连过电脑。 */
    data object SignedIn : AwayState
    /** 电脑还没进内网,先在电脑上弄好。 */
    data object ComputerFirst : AwayState
    /** 差这台手机登录;[wrongAccount]:刚登录了,但在那个账号里找不到这台电脑。 */
    data class SignIn(val wrongAccount: Boolean = false) : AwayState
    /** 正在登录;[url] 是要在浏览器里打开的网址,还没拿到时为空。 */
    data class Waiting(val url: String?) : AwayState
    data object Ready : AwayState
}

/** 手机上存下的一句话。 */
data class SpokenLine(val role: String, val text: String, val atMs: Long)

/** 连接要用到的手机这一侧;安卓实现见 [PhoneCenterHost]。除 [command] 外都要很快返回。 */
interface CenterHost {
    fun describe(): DeviceSelfDescription
    fun state(): DeviceState
    /** 做一件单个的动作(电脑点名调的)。 */
    suspend fun command(name: String, params: JsonObject): JsonObject
    /** 把整件事交给手机自己的智能体去做;[done] 只调一次。 */
    fun startGoal(taskId: String, goal: String, progress: (JsonObject) -> Unit, done: (JsonObject) -> Unit)
    /** 对话 [conversation] 里的这句话带着的照片、文件、屏幕先交给电脑;交不过去抛 [IOException],这句话也不过去。 */
    suspend fun carry(conversation: String, text: String): Carried
    /** 手机上正聊着的那条对话;一条都没有时为 null。 */
    fun currentConversation(): String?
    /** [conversation] 里 [afterMs] 之后说过的话,旧的在前。 */
    fun linesAfter(conversation: String, afterMs: Long): List<SpokenLine>
    /** 手机自己的智能体此刻在做的事,每件一个对象([PhoneTasks.running])。 */
    fun running(): JsonArray
    /** 没人在等的一句回答(手机断开时答好的、电脑主动说的):写进对话并提醒。[conversation] 为 null 时开新对话。 */
    fun arrived(conversation: String?, text: String)
    /** 关掉跨设备时电脑交还的对话:手机里没有的几句补进来,手机自己接着聊。 */
    fun returned(conversation: String?, lines: List<Pair<String, String>>)
    /** 电脑上的智能体要人点头或回答([frame] 是 `decision_request` 或 `decision_withdraw` 原帧)。 */
    fun question(frame: String)
    /** 连上了:断着的时候没发完的文件接着发。 */
    fun connected() = Unit
}

/** 交给电脑的一句话:[words] 是用户自己说的字,[files] 是跟着交过去的几份的单号。 */
data class Carried(val words: String, val files: List<String> = emptyList())

/**
 * 手机的跨设备连接:一个开关、一条连接。
 *
 * 开着的时候和配过对的电脑保持一条 AIP v3 连接,电脑上的智能体在手机里装一个桥接 Agent([BridgeAgentRuntime]):
 * - 手机上说的话进电脑上的同一段对话([ask]),两边不是各聊各的;
 * - 电脑要手机做事时把整件事交过来,由手机自己的智能体去做,手机的模型和循环不变;
 * - 断了自己重连;断着的时候手机照旧自己答,答过的几句连上后先交过去。
 *
 * 先走局域网,不通再走 App 自带的内网([PrivateNetwork])。认的是那个智能体,不是哪台电脑:它带着数据搬到另一台,
 * 内网地址跟着走;只在家里用的,在同一个 Wi-Fi 里把它认回来([refind]),都不用重新配对。
 */
class CrossDevice(
    private val store: CrossDeviceStore,
    private val host: CenterHost,
    private val scope: CoroutineScope,
    private val name: String,
    osVersion: String,
    /** 这台手机的架构没带那个程序时为 null,只能在家用。 */
    private val network: PrivateNetwork? = null,
    private val link: CenterLink = CenterLink(tunnel = network),
    /** 在同一个 Wi-Fi 里找报这个名字、又证明得了自己的智能体([GatewayDiscovery.refind])。 */
    private val nearby: suspend (agent: String, token: String) -> GatewayDiscovery.Found? = { _, _ -> null },
    private val lostAfterMs: Long = LOST_AFTER_MS,
    private val reachWaitMs: Long = REACH_WAIT_MS,
) {
    private val frames = CenterFrames(store::deviceId, name, osVersion)
    private val mutableState = MutableStateFlow(resting())
    val state: StateFlow<CrossDeviceState> = mutableState.asStateFlow()

    private var job: Job? = null
    private var lastGoodPath: String? = null
    @Volatile private var connectedUrl: String? = null
    /** 登记过、正连着的那一条。 */
    @Volatile private var wire: CenterSocket? = null

    private val keeper = PairingTokenKeeper(
        token = { store.account()?.token.orEmpty() },
        store = { fresh -> store.account()?.let { store.save(it.copy(token = fresh)) } },
        paths = { (listOfNotNull(connectedUrl) + store.account()?.paths.orEmpty().map { it.url }).distinct() },
        deviceId = store::deviceId,
        onRenewed = {},
    )

    private val bridge = BridgeAgentRuntime(store::deviceId, ::send, object : BridgeAgentRuntime.Host {
        override fun handoffContext(resumed: Boolean): JsonObject? = handOver(resumed)
        override fun onReply(text: String, success: Boolean) = onReply(text, success, "")
        override fun onReply(text: String, success: Boolean, inReplyTo: String) = answered(inReplyTo, text)
        override fun onTaken(inReplyTo: String) = answered(inReplyTo, TAKEN)
        override fun onProgress(text: String) = onProgress(text, "")
        override fun onProgress(text: String, inReplyTo: String) = moved(inReplyTo, text)
        override fun runGoal(taskId: String, goal: String, constraints: List<String>, progress: (JsonObject) -> Unit, done: (JsonObject) -> Unit) =
            host.startGoal(taskId, (listOf(goal) + constraints).joinToString("\n"), progress, done)
        override fun onReturned(summary: String, openItems: List<String>, turns: List<Pair<String, String>>) {
            host.returned(conversation(), turns)
            conversation()?.let { store.markHeard(it, System.currentTimeMillis()) }
            handedBack?.complete(Unit)
        }
    })

    // ---- 开关 ----

    /** 出门也能连(App 带着内网那个程序)。 */
    val roams: Boolean get() = network != null

    fun paired(): Boolean = store.account() != null

    fun on(): Boolean = store.enabled()

    /** 开着、而且现在就能把话交给电脑。 */
    fun ready(): Boolean = state.value is CrossDeviceState.Connected && bridge.installed

    /** 该连就连着(App 启动、服务起来时调);返回开关是不是开着。 */
    @Synchronized fun start(): Boolean {
        if (!store.enabled()) return false.also { if (job?.isActive != true) mutableState.value = resting() }
        if (job?.isActive != true) job = scope.launch { keepConnected() }
        return true
    }

    /** 网络换了:马上重连,不等退避。 */
    @Synchronized fun reconnect() {
        if (job?.isActive != true) return
        job?.cancel()
        job = null
        lastGoodPath = null // 可能回到家了:从局域网试起
        start()
    }

    fun enable() {
        store.setEnabled(true)
        start()
    }

    /** 关掉:先请电脑把对话交回来(连着才有得交),再断开。 */
    suspend fun disable() {
        store.setEnabled(false)
        val back = CompletableDeferred<Unit>().also { handedBack = it }
        if (ready() && bridge.requestReturn()) withTimeoutOrNull(RETURN_WAIT_MS) { back.await() }
        handedBack = null
        stop()
    }

    @Synchronized fun stop() {
        job?.cancel()
        job = null
        signingIn?.cancel()
        network?.stop()
        mutableState.value = resting()
    }

    private var handedBack: CompletableDeferred<Unit>? = null

    private fun resting() = if (store.account() == null) CrossDeviceState.NotPaired else CrossDeviceState.Off

    // ---- 配对 ----

    /**
     * 用电脑上显示的短码或链接配对,成了就连上;[addresses] 依次试,连不上才换下一个。
     * [codeOrLink] 空着 = 在同一个局域网里直接请求,[onWaiting] 会拿到要和电脑上核对的数字。
     * 返回没成的原因(见 [DevicePairingClient.PairingResult.error]),成了是 null。
     */
    suspend fun pair(addresses: List<String>, codeOrLink: String, onWaiting: (String?) -> Unit): String? {
        val link = codeOrLink.trim().takeIf { it.startsWith("galaxy://") }
        var result = DevicePairingClient.PairingResult(ok = false, error = "network_error")
        val used = addresses.firstOrNull { address ->
            result = DevicePairingClient(address).claim(store.deviceId(), name, CenterFrames.TYPE,
                code = codeOrLink.trim().takeIf { link == null }, link = link, nearby = codeOrLink.isBlank(),
                capabilities = host.describe().actions.map { it.name },
                tailnet = network?.let { DeviceSelfDescription.Tailnet.EMBEDDED }, onWaiting = onWaiting)
            result.error != "network_error"
        }
        val token = result.token
        if (used == null || !result.ok || token == null) return result.error ?: "claim_rejected"
        // 配对时走通的这条排第一:电脑报的局域网地址可能探错(虚拟网卡、多网卡),也可能一个都没有
        val proven = CenterPath(ConnectionPathPlanner.KIND_LAN, ownPath(used.replaceFirst("http", "ws")), PROVEN)
        val paths = (listOf(proven) + result.candidates.map { CenterPath(it.kind, ownPath(it.url), it.priority) }).distinctBy { it.url }
        stop()
        // 新门票配新身份:旧的可能已经在电脑那边删掉了
        if (result.network != null) {
            withContext(Dispatchers.IO) { network?.forget() }
            store.setSignedInAhead(false)
        }
        // 重新配对没给新门票(电脑那边没开内网):以前进过的照旧能用
        store.save(CenterAccount(token, paths, result.gatewayDeviceId,
            result.network?.let { CenterNetwork(it.controlUrl, it.authKey) } ?: store.account()?.network?.copy(key = null), result.agentId))
        result.networkUnavailable?.let { MikaLog.w(TAG, "no private network: $it") }
        mutableAway.value = away()
        keeper.onPaired()
        enable()
        return null
    }

    // ---- 出门也能连 ----

    private val mutableAway = MutableStateFlow(away())
    val away: StateFlow<AwayState> = mutableAway.asStateFlow()
    private var signingIn: Job? = null

    private fun away(): AwayState {
        val account = store.account()
        return when {
            network == null -> AwayState.Unavailable
            account == null -> if (store.signedInAhead()) AwayState.SignedIn else AwayState.SignIn()
            account.network == null || awayPath(account.paths) == null -> AwayState.ComputerFirst
            account.network.signIn && !account.network.joined -> AwayState.SignIn()
            else -> AwayState.Ready
        }
    }

    private fun awayPath(paths: List<CenterPath>) = paths.firstOrNull { it.kind == ConnectionPathPlanner.KIND_TAILSCALE }
        ?.url?.substringAfter("://")?.substringBefore('/')

    /**
     * 点了「去登录」:[open] 收到要在浏览器里打开的网址。登录好就试一下够不够得着电脑,够不着多半是登了别的账号。
     * 还没连过电脑也能先登录,这时没有电脑可试,记下来等连上再试([wayIn])。
     */
    @Synchronized fun signIn(open: (String) -> Unit) {
        val network = network ?: return
        (away.value as? AwayState.Waiting)?.url?.let { return open(it) }
        val account = store.account()
        val target = if (account == null) null else awayPath(account.paths) ?: return
        if (signingIn?.isActive == true) return
        mutableAway.value = AwayState.Waiting(null)
        signingIn = scope.launch {
            var wrongAccount = false
            try {
                wrongAccount = !network.signIn(target ?: NOWHERE, open = { url ->
                    val first = (mutableAway.value as? AwayState.Waiting)?.url == null
                    mutableAway.value = AwayState.Waiting(url)
                    if (first) open(url)
                }, reaches = { local ->
                    // 电脑正连着却经内网够不着它,才是登错了;电脑没连着时说不准
                    target == null || state.value !is CrossDeviceState.Connected || answers(local)
                })
                if (target == null) store.setSignedInAhead(true)
                if (target == null || state.value == CrossDeviceState.Connected(ConnectionPathPlanner.KIND_LAN)) network.rest()
            } finally {
                mutableAway.value = away().let { if (it is AwayState.SignIn) it.copy(wrongAccount = wrongAccount) else it }
            }
        }
    }

    /** 经内网问电脑一声;刚进去时两边互相认得要几秒,多问几次。 */
    private suspend fun answers(local: String): Boolean = withTimeoutOrNull(reachWaitMs) {
        val http = OkHttpClient.Builder().callTimeout(REACH_TRY_MS, TimeUnit.MILLISECONDS).build()
        val ask = Request.Builder().url("http://$local/health").build()
        while (withContext(Dispatchers.IO) { runCatching { http.newCall(ask).execute().close() } }.isFailure) delay(500)
        true
    } ?: false

    /** 电脑随心跳回执说它现在怎么连:后来才登录 Tailscale、换了地址,都不用重新配对。 */
    private fun wayIn(ack: JsonObject) {
        val told = ack["payload"] as? JsonObject ?: return
        val account = store.account() ?: return
        val fresh = (told["candidates"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapIndexedNotNull { i, c ->
            c.str("url").takeIf { it.isNotBlank() }?.let { CenterPath(c.str("kind"), ownPath(it), i + 1) }
        }
        if (fresh.isEmpty()) return
        val paths = (account.paths.filter { it.priority == PROVEN } + fresh).distinctBy { it.url }
        val control = told.str("sign_in")
        val joins = if (control.isBlank() || account.network?.controlUrl == control) account.network else CenterNetwork(control, signIn = true)
        val agent = told.str("agent_id").ifBlank { null } ?: account.agentId
        val now = account.copy(paths = paths, network = joins, agentId = agent)
        if (now == account) return
        store.save(now)
        if (signingIn?.isActive == true) return
        mutableAway.value = away()
        if (mutableAway.value is AwayState.SignIn && store.signedInAhead()) {
            store.setSignedInAhead(false)
            // 身份已经有了,不用再打开浏览器;身份过期、又要登录时不在这里等,留给人点
            signIn {
                network?.stop()
                signingIn?.cancel()
            }
        }
    }

    /** 忘掉这台电脑,也请它把这台手机移出去。此刻连不上它照样忘掉:它那边的令牌最多 7 天就失效。 */
    suspend fun unpair() {
        disable()
        store.account()?.let { account ->
            withTimeoutOrNull(LEAVE_WAIT_MS) {
                account.paths.mapNotNull { PairingTokenKeeper.httpBase(it.url) }.distinct()
                    .any { DevicePairingClient(it).leave(store.deviceId(), account.token) }
            }
        }
        withContext(Dispatchers.IO) { network?.forget() }
        store.clear()
        mutableState.value = resting()
        mutableAway.value = away()
    }

    /** 名片里的地址拼的是电脑自己的号,换成这台手机的。 */
    private fun ownPath(url: String) = url.substringBefore("/ws/device/").trimEnd('/') + "/ws/device/" + store.deviceId()

    // ---- 连接 ----

    private suspend fun keepConnected() {
        val backoff = ChannelBackoff()
        while (true) {
            mutableState.value = CrossDeviceState.Connecting
            try {
                session(backoff::reset)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CenterRefused) {
                // 原来那个地址上现在是别人的智能体:自己的那个可能就在旁边
                if (refind()) continue
                MikaLog.w(TAG, "the computer no longer accepts this phone", e)
                mutableState.value = CrossDeviceState.NeedsPairing
                return
            } catch (e: Exception) {
                MikaLog.w(TAG, "connection lost, will retry", e)
                if (refind()) continue
                if (signingIn?.isActive != true) mutableAway.value = away() // 走内网时才发现登录过期了
                mutableState.value = CrossDeviceState.Retrying(e)
            }
            delay(backoff.nextDelay())
        }
    }

    /** 知道的路都不通时在同一个 Wi-Fi 里找回自己的智能体;只有找到一个没试过的地址才算。 */
    private suspend fun refind(): Boolean {
        val account = store.account() ?: return false
        val found = nearby(account.agentId ?: return false, account.token) ?: return false
        val path = CenterPath(ConnectionPathPlanner.KIND_LAN, ownPath(found.wsUrl), PROVEN)
        if (account.paths.any { it.url == path.url }) return false
        store.save(account.copy(paths = listOf(path) + account.paths.filter { it.priority != PROVEN }))
        lastGoodPath = null
        connectedUrl = null // 续令牌也别再先去问原来那台
        return true
    }

    private suspend fun session(connected: () -> Unit) {
        renew()
        val account = store.account() ?: throw CenterRefused("not paired")
        link.connect(account.paths, lastGoodPath).use { socket ->
            val self = host.describe()
            socket.send(frames.register(account.token, self))
            val ack = withTimeoutOrNull(ACK_WAIT_MS) {
                for (text in socket.inbox) frame(text)?.takeIf { it.str("type") == "device_register_ack" }?.let { return@withTimeoutOrNull it }
                null
            } ?: throw IOException("the computer did not answer the registration")
            CenterFrames.refusal(ack)?.let { throw it }
            wire = socket
            try {
                lastGoodPath = socket.path.kind
                connectedUrl = socket.url
                connected()
                host.connected()
                mutableState.value = CrossDeviceState.Connected(socket.path.kind)
                bridge.resendUnacked()
                socket.send(frames.capabilities(self))
                coroutineScope {
                    val beat = launch { keepAlive(self) }
                    if (socket.path.kind == ConnectionPathPlanner.KIND_LAN) launch { restNetwork(account.paths) }
                    for (text in socket.inbox) receive(text)
                    beat.cancel()
                }
            } finally {
                wire = null
            }
        }
    }

    /** 走着局域网就用不着内网那条,停掉省电;刚配对的先进去一次再停(钥匙只有十分钟)。 */
    private suspend fun restNetwork(paths: List<CenterPath>) {
        val network = network ?: return
        val target = awayPath(paths)
        try {
            if (target != null && network.unused()) network.to(target)
        } catch (e: IOException) {
            MikaLog.w(TAG, "could not join the private network", e)
        }
        network.rest()
    }

    private suspend fun renew() {
        if (keeper.renewIfDue() == PairingTokenKeeper.Outcome.NEEDS_REPAIR) throw CenterRefused("the pairing expired")
    }

    /** 30 秒一次心跳,带着手机此刻的状态;能做的事变了(关了权限、开了通话)就重报一次。令牌也在这里按天续。 */
    private suspend fun keepAlive(first: DeviceSelfDescription) {
        var told = first
        while (true) {
            send(frames.heartbeat(host.state()))
            delay(HEARTBEAT_MS)
            val now = host.describe()
            if (now != told) send(frames.capabilities(now)).also { told = now }
            renew()
        }
    }

    private fun receive(text: String) {
        val frame = frame(text) ?: return
        when (frame.str("type")) {
            "a2a" -> bridge.onFrame(text)
            "decision_request", "decision_withdraw" -> host.question(text)
            "command" -> scope.launch { runCommand(frame) }
            // 别的设备的动静,手机用不着
            "heartbeat_ack" -> wayIn(frame)
            else -> Unit
        }
    }

    private suspend fun runCommand(frame: JsonObject) {
        val payload = frame["payload"] as? JsonObject ?: JsonObject(emptyMap())
        val id = frame.str("command_id").ifBlank { payload.str("command_id") }.ifBlank { frame.str("message_id") }
        val name = frame.str("command").ifBlank { payload.str("command") }
        val params = frame["params"] as? JsonObject ?: payload["params"] as? JsonObject ?: JsonObject(emptyMap())
        val result = try {
            val out = host.command(name, params)
            if ("success" in out) out else JsonObject(mapOf("success" to JsonPrimitive("error" !in out)) + out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            buildJsonObject { put("success", false); put("error", e.message ?: e::class.simpleName.orEmpty()) }
        }
        send(frames.commandResult(id, result))
    }

    /** 往电脑发一帧;没连着、发不出去返回 false。 */
    fun send(frame: String): Boolean = wire?.send(frame) == true
    fun deviceId(): String = store.deviceId()
    fun token(): String = store.account()?.token.orEmpty()
    /**
     * 连上的那条路的地址(传文件走同一条);这次启动还没连上过是 null。
     * 不能按类别去名单里找:一台电脑常有好几个局域网地址(虚拟网卡),手机未必都够得着。
     */
    fun address(): String? = connectedUrl

    // ---- 对话 ----

    /** 正等着电脑回答的一句。 */
    private class Waiting(val progress: (String) -> Unit) {
        val reply = CompletableDeferred<String>()
    }

    private val bridgeLock = Any()

    /** 正等着的每一句,按电脑认得的编号、先问的在前:一件事还在做,也能接着说下一句。 */
    private val waiting = LinkedHashMap<String, Waiting>()
    @Volatile private var talkingIn: String? = null

    /** 问出去还没等到回答的:哪一句是在哪条对话里问的,回答迟到时写回那条对话。 */
    private val asked = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 32
    }

    private fun conversation(): String? = talkingIn ?: host.currentConversation()

    /**
     * 在对话 [conversation] 里说一句,由电脑上的智能体回答。返回 null 表示这会儿交不过去(没连着),手机自己答。
     * 连接断了 [lostAfterMs] 还没连回来就不再等,抛 [IOException];回答之后到了会写进这条对话。
     * 可以同时问好几句,哪句先答、要不要排队由电脑定。被 [StoppedByUser] 停下的,电脑上那一句也停。
     *
     * 话总是先交过去,[alone] 同时判断这件事手机单独就能做完不能:能就请电脑让给手机,省掉一来一回。电脑还没动手、
     * 让了,返回 [TAKEN],由调用方在手机上开工;电脑已经动手的不让,照常返回它的回答。
     */
    suspend fun ask(conversation: String, text: String, alone: suspend () -> Boolean = { false }, progress: (String) -> Unit): String? {
        if (!ready()) return null
        val said = host.carry(conversation, text)
        val mine = Waiting(progress)
        val id = synchronized(bridgeLock) {
            if (!ready()) return null
            talkingIn = conversation
            bridge.ask(said.words, said.files)?.also {
                asked[it] = conversation
                waiting[it] = mine
                // 这一句电脑已经听到了,之后不用再交一遍
                store.markHeard(conversation, System.currentTimeMillis())
            } ?: return null
        }
        try {
            return coroutineScope {
                val lost = async { untilLost() }
                val judging = launch { if (alone()) synchronized(bridgeLock) { bridge.take(id) } }
                try {
                    select {
                        mine.reply.onAwait { it }
                        lost.onAwait { throw IOException("the connection to the computer was lost") }
                    }
                } finally {
                    lost.cancel()
                    judging.cancel()
                }
            }
        } catch (e: StoppedByUser) {
            synchronized(bridgeLock) { bridge.stop(id) }
            throw e
        } finally {
            synchronized(bridgeLock) { waiting.remove(id) }
            store.markHeard(conversation, System.currentTimeMillis())
        }
    }

    private suspend fun untilLost() {
        while (true) {
            state.first { it !is CrossDeviceState.Connected }
            withTimeoutOrNull(lostAfterMs) { state.first { it is CrossDeviceState.Connected } } ?: return
        }
    }

    private fun answered(inReplyTo: String, text: String) {
        val late = synchronized(bridgeLock) {
            val from = asked.remove(inReplyTo)
            waiting[inReplyTo]?.let {
                it.reply.complete(text)
                return
            }
            if (text == TAKEN) return
            from ?: conversation()
        }
        arrived(late, text)
    }

    /** 做到哪了。问的那一句已经回过话、转到后台去做的:没有哪一行在等它,当一句话说出来。 */
    private fun moved(inReplyTo: String, text: String) {
        val conversation = synchronized(bridgeLock) {
            val row = if (inReplyTo.isEmpty()) waiting.values.firstOrNull() else waiting[inReplyTo]
            row?.let { return it.progress(text) }
            if (inReplyTo in asked) return
            conversation()
        }
        arrived(conversation, text)
    }

    private fun arrived(late: String?, text: String) = synchronized(bridgeLock) { // 写进去和记成听过之间,别让 [catchUp] 又交回去
        host.arrived(late, text)
        late?.let { store.markHeard(it, System.currentTimeMillis()) }
    }

    /** 对话 [conversation] 里多了几句:正和电脑共用着这条的,没听过的(手机自己做完的结果)马上交过去。 */
    fun catchUp(conversation: String) = synchronized(bridgeLock) { if (conversation == talkingIn && ready()) bridge.catchUp() }

    /** 电脑还没听过的那几句:断着的时候手机自己答的、开开关之前聊的。没有新的时重连不交,刚装上交一份空的。 */
    private fun handOver(resumed: Boolean): JsonObject? {
        val conversation = conversation()
        val lines = conversation?.let { host.linesAfter(it, store.heardUntil(it)) }.orEmpty().takeLast(HANDOVER_LINES)
        if (lines.isEmpty() && resumed) return null
        if (conversation != null && lines.isNotEmpty()) store.markHeard(conversation, lines.maxOf { it.atMs })
        return buildJsonObject {
            put("dialog", JsonArray(lines.map { line ->
                buildJsonObject { put("role", line.role); put("text", line.text); put("ts", line.atMs) }
            }))
            host.running().takeIf { it.isNotEmpty() }?.let { put("tasks", it) }
        }
    }

    private fun frame(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    companion object {
        /** [ask] 的回答:这一句归手机自己做。电脑的回答不会是空的。 */
        const val TAKEN = ""
        private const val TAG = "MikaCrossDevice"
        private const val HEARTBEAT_MS = 30_000L
        private const val ACK_WAIT_MS = 15_000L
        private const val RETURN_WAIT_MS = 5_000L

        /** 忘掉电脑时最多等它这么久。 */
        private const val LEAVE_WAIT_MS = 8_000L
        private const val LOST_AFTER_MS = 30_000L
        private const val HANDOVER_LINES = 24
        /** 刚进内网,最多等这么久让两边认得对方。 */
        private const val REACH_WAIT_MS = 30_000L
        private const val REACH_TRY_MS = 5_000L
        /** 先登录、还没有电脑可去时填的目的地,用不上。 */
        private const val NOWHERE = "127.0.0.1:9"
        /** 配对时走通的那条地址排最前。 */
        private const val PROVEN = 0
    }
}
