package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.device.DeviceAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 和任务 API 挂在同一道门后的另一种协议入口(电脑用的 MCP,实现在 core/mcp)。remote 只按 [path] 转交,不认识协议本身;
 * 交给它的任务服务和手机工具与任务 API 用的是同一份。
 */
interface ProtocolEndpoint {
    val path: String
    /** 门口([RemoteAccess])拒绝这条路径上的请求时,按这种协议的格式回错误。 */
    fun rejected(status: Int, message: String, headers: Map<String, String>): HttpResponse
    /** [desk]:别的 AI 交来的话进对话前台的那条路(手机没接时为 null);[onClient]:对方报上的客户端名,记进近期连接。 */
    fun handle(
        req: HttpRequest, service: RemoteTaskService, phone: PhoneTools, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit,
    ): HttpResponse
}

/**
 * HTTP 与 MCP 每次请求都从同一个已认证归属构造任务服务,避免某条协议路径绕过任务、文件或导出权限。
 * 只读 Web 控制台([RemoteCompanion])与任务 API 并列,同样走这里的认证入口。
 */
class RemoteEndpoints(
    private val tasks: RemoteTasks,
    private val serverVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val device: DeviceAccess? = null,
    private val history: RemoteHistory? = null,
    private val records: RunExportSource? = null,
    private val calls: com.wangzan101.mika.core.calls.PhoneCallPort? = null,
    private val companion: RemoteCompanion? = null,
    /** 远程任务记录:电脑开的每个任务记一条(经哪条路、从哪来、要做什么)。 */
    private val log: RemoteTaskLog? = null,
    /** 小应用（设计稿 §13）：每次请求现取，总开关关着时给 null，mika_miniapp_* 工具就都不出现。 */
    private val miniapps: () -> com.wangzan101.mika.core.miniapp.MiniAppPort? = { null },
    /** 装一个 .mikaapp（和导入页同一条路）；为 null 时没有 mika_miniapp_import。 */
    private val miniappInstall: (suspend (com.wangzan101.mika.core.miniapp.PackageContent) -> com.wangzan101.mika.core.miniapp.InstallResult)? = null,
    /** 并列的 MCP 入口;为 null 时只有任务 API。 */
    private val protocol: ProtocolEndpoint? = null,
    /** 别的 AI 经 MCP 交来的话进对话前台;为 null 时 MCP 是旧的任务工具。 */
    private val desk: ExternalDesk? = null,
    /** 凭访问令牌连进来的 AI 记在这(让 AI 用 Mika 页列出来);为 null 时不记。 */
    private val tokenClients: TokenClients? = null,
) {
    private val companionApi = companion?.let(::CompanionApi)
    private val clients = LinkedHashMap<String, Long>()
    /** 每个客户端([HttpRequest.connection])最近报过的名字:老一代 MCP 只在握手时报,之后的请求靠它认回来。 */
    private val names = LinkedHashMap<String, String>()
    private val mutable = MutableStateFlow(RemoteActivity())
    val activity = mutable.asStateFlow()

    fun handle(req: HttpRequest, deviceAccess: Boolean = true): HttpResponse {
        // Relay adapters do not carry the phone's bearer token. They still get one isolated task namespace,
        // never the internal unscoped view.
        val owner = req.accessOwner ?: "relay"
        val scopedTasks = tasks.scope(owner).let { scoped ->
            log?.let { RemoteTaskLog.origin(req).let { (via, from) -> LoggedRemoteTasks(scoped, it, via, from) } } ?: scoped
        }
        val service = RemoteTaskService(scopedTasks, records = records?.scope(owner))
        // 亮屏/通话/小应用:MCP 工具和 HTTP 接口用同一份
        val phone = PhoneTools(device.takeIf { deviceAccess }, calls.takeIf { deviceAccess }, miniapps(), miniappInstall)
        if (protocol != null && req.path == protocol.path) return protocol.handle(req, service, phone, desk, serverVersion) { seen(req, it) }
        if (req.path == RemoteTaskApi.ROOT || req.path.startsWith("${RemoteTaskApi.ROOT}/")) {
            seen(req, req.header("x-mika-client")?.take(64))
            if (companionApi != null && CompanionApi.owns(req.path)) return companionApi.handle(req)
            val api = RemoteTaskApi(service, serverVersion, device.takeIf { deviceAccess }, history, companion = companion != null, phone = phone)
            return api.handle(req)
        }
        return RemoteTaskApi.error(404, "not_found", "No such endpoint")
    }

    /** 近期连接按 [HttpRequest.connection] 记:优先认独立令牌,否则按来源和 User-Agent 区分。 */
    private fun seen(req: HttpRequest, name: String?) {
        val now = clock()
        val known = synchronized(this) {
            val conn = req.connection
            if (name != null) { names.remove(conn); names[conn] = name; if (names.size > 256) names.keys.firstOrNull()?.let(names::remove) }
            val known = name ?: names[conn]
            val key = req.grantKey ?: "$conn|${known.orEmpty()}"
            clients.remove(key); clients[key] = now
            clients.entries.removeAll { now - it.value > RemoteHost.RECENT_MS }
            mutable.value = RemoteActivity(clients.size, now)
            known
        }
        // 凭令牌来的(网页版 AI 的授权另有记录)记进「已接入的 AI」:自己的令牌按令牌记;
        // 共用令牌、USB 的按名字记,名字还不知道的(手机重启后对方没再握手)这次不记
        if (req.accessClient == null && req.accessOwner != null)
            // 自己的令牌本身就认得是哪个 AI:只用这次请求自己报的名字,不拿同一来源猜的名字覆盖它记下的
            tokenClients?.seen(if (req.accessGrant != null) name else known, RemoteTaskLog.origin(req).first, req.accessGrant,
                usb = req.accessOwner == RemoteOwnership.USB)
    }
}
