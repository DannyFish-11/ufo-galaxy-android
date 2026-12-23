package com.wangzan101.mika.mcp

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.mcp.McpEndpoint
import com.wangzan101.mika.core.mcp.McpRpc
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.core.remote.RemoteAccess
import com.wangzan101.mika.core.remote.RemoteActivity
import com.wangzan101.mika.core.remote.RemoteHost
import com.wangzan101.mika.core.remote.RemoteEndpoints
import com.wangzan101.mika.core.remote.RemoteTaskLog
import com.wangzan101.mika.core.remote.RelayClient
import com.wangzan101.mika.core.remote.RelayGateway
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.RelaySettings
import com.wangzan101.mika.settings.TailscaleSettings
import com.wangzan101.mika.core.remote.TailscaleNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.wangzan101.mika.core.mcp.McpUsb
import com.wangzan101.mika.core.device.shell.HelperHandoff
import com.wangzan101.mika.device.AndroidDeviceAccess
import com.wangzan101.mika.core.remote.RemoteTasks
import com.wangzan101.mika.core.remote.RunExportSource
import com.wangzan101.mika.task.RemoteRunExport
import com.wangzan101.mika.task.RemoteTaskHub
import com.wangzan101.mika.settings.McpSettings
import com.wangzan101.mika.settings.McpUsbSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/** 电脑连接此刻的样子:关着、在监听哪个端口、或没能开起来(端口被占等)。 */
sealed interface McpServerState {
    data object Off : McpServerState
    data class Listening(val port: Int) : McpServerState
    data class Failed(val message: String) : McpServerState
}

/**
 * 电脑连接(MCP)的开关与服务:整个进程一份。局域网([settings])和 USB([usb])的监听范围见 [McpModes],
 * 远程网关([relaySettings])使用独立出站通道。有一种开着就起 [McpService] 前台服务,
 * 由各自开关决定本地监听和出站连接;都关了就停止。三种方式的任务共用 [tasks] 和同一协议入口。
 */
class McpRuntime(
    private val context: Context, val settings: McpSettings, val usb: McpUsbSettings, private val tasks: RemoteTasks,
    val device: AndroidDeviceAccess,
    val relaySettings: RelaySettings,
    private val history: com.wangzan101.mika.core.remote.RemoteHistory? = null,
    calls: com.wangzan101.mika.core.calls.PhoneCallPort? = null,
    companion: com.wangzan101.mika.core.remote.RemoteCompanion? = null,
    oauthStore: com.wangzan101.mika.settings.RelayOAuthStore? = null,
    val tailscaleSettings: TailscaleSettings = TailscaleSettings(File(context.filesDir, "settings")),
) {
    private val _state = MutableStateFlow<McpServerState>(McpServerState.Off)
    val state: StateFlow<McpServerState> = _state.asStateFlow()
    @Volatile private var host: RemoteHost? = null
    private var hostListen = McpModes.Listen.Off
    private val records: RunExportSource? = (tasks as? RemoteTaskHub)?.let { hub -> RemoteRunExport(hub) { (context.applicationContext as com.wangzan101.mika.MikaApp).runRecords } }
    /** 远程任务记录:电脑开的每个任务一条,「电脑连接」页里看。 */
    val taskLog = RemoteTaskLog(File(context.filesDir, RemoteTaskLog.FILE))
    /**
     * 凭令牌连进来的 AI(名字、经哪条路、什么时候用过),「让 AI 用 Mika」里列出来,一个一个能移除。
     * 复制连接说明、配置时发给每个 AI 的令牌也在这,只存摘要;名字不是秘密,明文存。
     */
    val tokenClients = com.wangzan101.mika.core.remote.TokenClients(
        load = { File(context.filesDir, TOKEN_CLIENTS_FILE).takeIf { it.isFile }?.readText() },
        save = { text -> com.wangzan101.mika.core.workspace.AtomicFiles.write(File(context.filesDir, TOKEN_CLIENTS_FILE), text.toByteArray(), durable = false) })
    private val endpoints = RemoteEndpoints(tasks, BuildConfig.VERSION_NAME, device = device.access, history = history, records = records, calls = calls, companion = companion,
        log = taskLog, tokenClients = tokenClients,
        // 小应用的工具:每次请求现取端口,取不到也只是没有这些工具
        miniapps = {
            runCatching { com.wangzan101.mika.miniapp.MiniApps.get(context).port }
                .onFailure { MikaLog.w("McpRuntime", "mini apps unavailable over MCP", it) }.getOrNull()
        },
        // 电脑交来的 .mikaapp 和导入页走同一条路（清绑定、保存器的检查和试跑、带的数据照样核对后拷进去），来源记导入
        miniappInstall = { content ->
            com.wangzan101.mika.miniapp.MiniAppTransfer.install(context, content, com.wangzan101.mika.core.miniapp.AppOrigin.Imported)
        },
        protocol = McpEndpoint,
        // 别的 AI 交来的话进对话的前台(和在 Mika 里打字同一条路);电脑交来的文件用任务接口那份分块上传
        desk = com.wangzan101.mika.frontdesk.ExternalDeskEntry(context.applicationContext as com.wangzan101.mika.MikaApp, tasks.fileAccess?.uploads))
    /** 网页版 AI 的授权:授权码、已授权列表都在这;公网地址(Tailscale 给的或网关的)就是授权服务的地址。 */
    val oauth = com.wangzan101.mika.core.remote.RemoteOAuth(
        issuer = { publicBase() },
        resourcePath = McpEndpoint.path,
        load = { runCatching { oauthStore?.load() }.onFailure { MikaLog.w("McpRuntime", "oauth store unreadable", it) }.getOrNull() },
        save = { text -> oauthStore?.save(text) })
    private val relayAccess = RemoteAccess(token = { if (relaySettings.config.value.enabled) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (relaySettings.config.value.enabled) tokenClients.grantFor(t) else null })
    // 亮屏和解锁只看手机操作里那一个开关(DeviceAccess 自己判断),不按连法另设
    private val relay = RelayClient(CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
        oauth.handle(req) ?: relayAccess.handle(req) { endpoints.handle(it) }
    })
    private val relayNetwork = RelayNetwork(context, relay::networkChanged)
    val relayState get() = relay.state

    private val tailscaleAccess = RemoteAccess(token = { if (tailscaleOn) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (tailscaleOn) tokenClients.grantFor(t) else null })
    /** 「用 Tailscale」:这台手机的架构带了那个程序(arm64)才有,没有就只有自建网关。 */
    val tailscale: TailscaleNode? = File(context.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile }?.let { bin ->
        TailscaleNode(bin, File(context.noBackupFilesDir, "tailscale"), CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
            oauth.handle(req) ?: tailscaleAccess.handle(req) { endpoints.handle(it) }
        }, onError = { MikaLog.w(TAG, "tailscale link error", it) })
    }
    private val tailscaleNetwork = TailscaleNetwork(context) { tailscale?.networkChanged(it) }

    /** 远程页的「连法」:选过就按选的;没选过时已配对网关的按网关,别的按 Tailscale。 */
    val remoteMode: String get() = when {
        tailscale == null -> TailscaleSettings.GATEWAY
        else -> tailscaleSettings.config.value.mode ?: if (relaySettings.config.value.paired) TailscaleSettings.GATEWAY else TailscaleSettings.TAILSCALE
    }
    private val relayOn get() = remoteMode == TailscaleSettings.GATEWAY && relaySettings.config.value.enabled
    private val tailscaleOn get() = remoteMode == TailscaleSettings.TAILSCALE && tailscale != null && tailscaleSettings.config.value.on
    private val active get() = listen() != McpModes.Listen.Off || relayOn || tailscaleOn
    /** 远程访问(按当前连法)开着:通知里说远程。 */
    internal val remoteOn get() = relayOn || tailscaleOn

    /** 网页版 AI 连的公网地址(不带结尾斜杠):按当前连法;还没有(没配对、Tailscale 没就绪)时为 null。 */
    fun publicBase(): String? = if (remoteMode == TailscaleSettings.TAILSCALE)
        (tailscale?.state?.value as? TailscaleNode.State.Ready)?.url
    else relaySettings.config.value.gateway?.let { g -> runCatching { RelayGateway.parse(g).toString().removeSuffix("/") }.getOrNull() }

    fun setRemoteMode(mode: String) {
        tailscaleSettings.setMode(mode)
        apply()
    }

    fun setTailscaleEnabled(on: Boolean) {
        if (!on) { tailscaleNetwork.stop(); tailscale?.stop() }
        try { tailscaleSettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    /** 退出 Tailscale:这台手机从用户的 Tailscale 网络里注销,远程访问关上;授权是对这个地址给的,一并撤销。 */
    fun logoutTailscale() {
        tailscaleNetwork.stop()
        tailscale?.logout()
        tailscaleSettings.setEnabled(false)
        apply()
        oauth.revokeAll()
    }

    /** 最近连过的客户端和最后一次请求;没在监听时为空。 */
    val activity: RemoteActivity get() = if (active) endpoints.activity.value else RemoteActivity()

    /** 配对只保存凭据,必须用户另行开启远程访问。 */
    suspend fun pairRelay(gateway: String, code: String) {
        check(!relaySettings.config.value.paired) { "Unpair the previous gateway first" }
        val remote = RelayGateway(RelayGateway.parse(gateway), RelayGateway.http())
        val paired = remote.pair(code)
        try { relaySettings.save(paired) }
        catch (e: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { remote.unpair(paired.deviceToken) } }
            throw e
        }
    }

    fun setRelayEnabled(on: Boolean) {
        if (!on) { relayNetwork.stop(); relay.stop() }
        try { relaySettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    suspend fun unpairRelay() {
        setRelayEnabled(false)
        relaySettings.pairing()?.let { RelayGateway(RelayGateway.parse(it.gateway), RelayGateway.http()).unpair(it.deviceToken) }
        relaySettings.clear()
        // 授权是对这个网关给的,换网关不带过去
        oauth.revokeAll()
    }

    fun listen(): McpModes.Listen = McpModes.listen(settings.enabled.value, usb.enabled.value)

    /** 设置页上局域网那种的开关。 */
    fun setEnabled(on: Boolean) {
        settings.setEnabled(on)
        apply()
    }

    /** 设置页上 USB 那种的开关(电脑经 adb 开关的走 [McpService] 的动作,同一套)。 */
    fun setUsbEnabled(on: Boolean) {
        if (on) usb.enable() else usb.disable()
        apply()
    }

    /** 换监听端口:存下、按新端口重写电脑上跑的脚本;有一种连接开着就重起服务按新端口重绑并重发连接信息。 */
    fun setPort(port: Int) {
        settings.setPort(port)
        writeUsbScript()
        apply()
    }

    /** 开关变了:还有一种开着就让服务按新的开关重新监听,都关了就停服务。 */
    private fun apply() {
        if (active) ensureRunning() else {
            context.stopService(Intent(context, McpService::class.java))
            _state.value = McpServerState.Off
        }
    }

    /**
     * 有一种开着就把服务起来(已经在跑就让它按开关重新对一遍)。从后台起前台服务可能被系统拒绝,这时记成没开起来,
     * 等下次打开 Mika 的界面再起。
     */
    fun ensureRunning() {
        if (!active) return
        runCatching { context.startForegroundService(Intent(context, McpService::class.java)) }
            .onFailure { e ->
                MikaLog.w(TAG, "could not start computer access service", e)
                _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
    }

    /**
     * 由 [McpService] 调:同步本地监听和远程通道。监听范围没变时复用服务,USB 开着时发布连接信息。
     * 本地监听和远程通道均未启用或未能启动时返回 false。
     */
    @Synchronized internal fun sync(): Boolean {
        val want = listen()
        // 端口改了也要重绑(RemoteHost 绑精确端口,boundPort 就是实际监听的口)
        if (host != null && (hostListen != want || host!!.boundPort != settings.port)) stopListener()
        if (want == McpModes.Listen.Off) _state.value = McpServerState.Off
        val ok = want != McpModes.Listen.Off && (host != null || startServer(want))
        if (ok && usb.enabled.value) runCatching { usb.publish(host!!.boundPort) }.onFailure { MikaLog.w(TAG, "cannot write USB connection info", it) }
        else usb.unpublish()
        val remoteOn = relayOn
        if (remoteOn) {
            val pairing = relaySettings.pairing()
            if (pairing != null) { relayNetwork.start(); relay.start(pairing) }
            else { relayNetwork.stop(); relay.stop(); relaySettings.setEnabled(false) }
        } else { relayNetwork.stop(); relay.stop() }
        val tailscaleUp = tailscaleOn
        if (tailscaleUp) { tailscaleNetwork.start(); tailscale!!.start(tailscaleNetwork.current()) }
        else { tailscaleNetwork.stop(); tailscale?.stop() }
        return ok || remoteOn && relaySettings.config.value.enabled || tailscaleUp
    }

    private fun startServer(want: McpModes.Listen): Boolean {
        val network = want == McpModes.Listen.PrivateNetworks
        val h = RemoteHost(tasks, { if (settings.enabled.value) settings.token() else null }, settings.port, allowAllInterfaces = network,
            serverVersion = BuildConfig.VERSION_NAME, onError = { MikaLog.w(TAG, "computer access server error", it) },
            loopbackToken = usb::token, device = device.access, protocol = McpEndpoint, endpoints = endpoints, grants = tokenClients::grantFor)
        return try {
            h.start()
            host = h
            hostListen = want
            _state.value = McpServerState.Listening(h.boundPort)
            true
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not listen on port ${settings.port}", e)
            _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            false
        }
    }

    @Synchronized internal fun stopServer() {
        relayNetwork.stop()
        relay.stop()
        tailscaleNetwork.stop()
        tailscale?.stop()
        stopListener()
    }

    private fun stopListener() {
        host?.stop()
        host = null
        hostListen = McpModes.Listen.Off
        if (_state.value is McpServerState.Listening) _state.value = McpServerState.Off
    }

    /** 给电脑跑的「经 USB 连接」脚本:不带秘密,App 启动时写一次(外部存储不可用就跳过)。 */
    fun writeUsbScript() {
        val dir = context.getExternalFilesDir(null) ?: return
        val f = File(dir, McpUsb.SCRIPT)
        val text = McpUsb.script(
            scriptPath = shortPath(f.absolutePath),
            helperScript = File(dir, HelperHandoff.USB_SCRIPT).absolutePath,
            infoPath = File(dir, McpUsb.INFO_FILE).absolutePath,
            component = "${context.packageName}/${McpService::class.java.name}",
            onAction = McpModes.ACTION_USB_ON, offAction = McpModes.ACTION_USB_OFF, port = settings.port,
        )
        if (runCatching { f.readText() }.getOrNull() == text) return
        check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
    }

    /** 电脑上要跑的那条命令(设置页显示的就是它)。 */
    fun usbCommand(): String {
        val path = context.getExternalFilesDir(null)?.let { File(it, McpUsb.SCRIPT).absolutePath }
            ?: "/storage/emulated/0/Android/data/${context.packageName}/files/${McpUsb.SCRIPT}"
        return "adb shell sh " + shortPath(path)
    }

    /** 发一个新令牌给要接的 AI(复制连接说明、请求头、配置、命令行令牌时),[token] 由 [TokenClients.newToken] 来。 */
    fun issueToken(token: String, source: String) = tokenClients.issue(token, source)

    /**
     * 移除一个凭令牌接入的 AI:它自己的令牌当场作废。用以前共用令牌的,换掉共用令牌,用它的一起断开(页上先说清)。
     * 网页版 AI 的授权在 [oauth] 里移除。
     */
    fun removeTokenClient(id: String) {
        val c = tokenClients.clients.value.firstOrNull { it.id == id } ?: return
        when (c.kind) {
            com.wangzan101.mika.core.remote.TokenKind.Shared -> { settings.regenerate(); tokenClients.clearShared() }
            com.wangzan101.mika.core.remote.TokenKind.Own -> tokenClients.remove(id)
            com.wangzan101.mika.core.remote.TokenKind.Usb -> Unit
        }
    }

    companion object {
        private const val TAG = "MikaMcp"
        private const val TOKEN_CLIENTS_FILE = "token-clients.json"

        /** 主用户的外部存储在 shell 里也叫 /sdcard;给人看的命令用短写法(和「用电脑启动」的脚本一样)。 */
        private fun shortPath(path: String) = HelperHandoff.usbScriptCommand(path).removePrefix("adb shell sh ")

        /** 电脑能连的地址:开着的网卡上的局域网、私有组网 IPv4 地址。 */
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && RemoteAccess.privateAddress(it) }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())

        fun url(address: String, port: Int) = "http://$address:$port${McpRpc.PATH}"

        /** 给电脑上的 MCP 客户端用的配置片段:地址加 Authorization 头。 */
        fun clientConfig(url: String, token: String): String = """
            {
              "mcpServers": {
                "mika": {
                  "type": "http",
                  "url": "$url",
                  "headers": { "Authorization": "Bearer $token" }
                }
              }
            }
        """.trimIndent()
    }
}
