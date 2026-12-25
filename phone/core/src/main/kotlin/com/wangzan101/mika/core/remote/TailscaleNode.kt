package com.wangzan101.mika.core.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.Writer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 「用 Tailscale」的远程连接:子进程 [binary](companions/tailscale 编出的 libmikats.so)用用户自己的 Tailscale 账号
 * 拿到公网 https 地址(Funnel),把每个请求转给这里只在本机回环上监听的入口,入口再交给 [handler]——和经自建网关来的
 * 请求走同一个认证门口。子进程认不出 Mika 也就不收它的请求:每个请求带着启动时给它的 [secret](不对一律 403)。
 *
 * 进程的事件(要登录、要开 Funnel、就绪)变成 [state];进程意外退出就隔一会儿重起,登录状态留在 [stateDir] 里不丢。
 * 给了 [dial] 就反过来用(跨设备):不开 Funnel、不收请求,进用户自建的内网,在本机回环上开一个只通向一个地址的口,
 * [State.Ready.url] 就是那个口(host:port)。[dial] 每次起进程时问一次,给出通向哪、会合服务器和第一次加入的钥匙。
 *
 * [network] 是当前网络的 JSON(网卡、默认网卡、DNS),安卓不让子进程自己读,由 App 给、换网时再给。
 */
class TailscaleNode(
    private val binary: File,
    private val stateDir: File,
    private val scope: CoroutineScope,
    private val handler: (HttpRequest) -> HttpResponse = { HttpResponse.empty(403) },
    private val onError: (Throwable) -> Unit = {},
    private val hostname: String = "mika",
    private val dial: (() -> Dial)? = null,
) {
    /** [target] 是内网里的 host:port;[key] 只在第一次加入时要。 */
    data class Dial(val target: String, val controlUrl: String, val key: String?)

    sealed interface State {
        data object Off : State
        data object Starting : State
        /** 等用户在浏览器里登录 Tailscale。 */
        data class Login(val url: String) : State
        /** 登录好了,等用户在 Tailscale 网页上开 Funnel([url] 是那一页;拿不到时为空)。 */
        data class Funnel(val url: String, val user: String) : State
        /** [url] 是公网地址(https://<名字>.<tailnet>.ts.net,不带结尾斜杠);给了 [dial] 时是本机的 host:port。 */
        data class Ready(val url: String, val user: String) : State
        /** 进程报错或意外退出,正在重试。 */
        data class Failed(val message: String) : State
    }

    @Serializable private data class Event(val state: String, val url: String = "", val user: String = "", val message: String = "")

    private val mutable = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = mutable.asStateFlow()

    private val secret = ByteArray(32).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private var ingress: MiniHttpServer? = null
    private var process: Process? = null
    private var stdin: Writer? = null
    private var job: Job? = null
    @Volatile private var network = "{}"

    /** 起子进程(已在跑就不动)。 */
    @Synchronized fun start(network: String) {
        this.network = network
        if (job?.isActive == true) return
        val server = if (dial != null) null else ingress ?: MiniHttpServer(InetSocketAddress(LOOPBACK, 0), ::ingress,
            accept = { _, remote -> remote.isLoopbackAddress }, onError = onError).also { it.start(); ingress = it }
        mutable.value = State.Starting
        job = scope.launch {
            var backoff = 2_000L
            while (true) {
                val started = System.currentTimeMillis()
                val code = try { runOnce(server?.port) } catch (e: Exception) {
                    // 起不来(程序缺了、没有执行权限):照常当一次失败,隔一会儿再试
                    onError(e); mutable.value = State.Failed(e.message ?: e::class.simpleName.orEmpty()); -1
                }
                if (code == null) return@launch // 正常停下或退出登录
                if (mutable.value !is State.Failed) mutable.value = State.Failed("exit $code")
                if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000)
            }
        }
    }

    /** 跑一次子进程直到它退出;返回 null 表示是我们让它停的。 */
    private fun runOnce(port: Int?): Int? {
        stateDir.mkdirs()
        val p = synchronized(this) {
            if (job == null) return null
            ProcessBuilder(binary.absolutePath).apply {
                environment().putAll(mapOf("MIKA_TS_DIR" to stateDir.absolutePath, "MIKA_TS_HOSTNAME" to hostname, "HOME" to stateDir.absolutePath))
                val out = dial?.invoke()
                if (out == null) environment().putAll(mapOf("MIKA_TS_UPSTREAM" to "127.0.0.1:$port", "MIKA_TS_SECRET" to secret))
                else {
                    environment().putAll(mapOf("MIKA_TS_TARGET" to out.target, "MIKA_TS_CONTROL" to out.controlUrl))
                    out.key?.let { environment()["TS_AUTHKEY"] = it }
                }
                // 子进程自己的日志(登录、Funnel、证书)留一份最近一次的,排查用;安卓上没有 Redirect.DISCARD
                redirectError(ProcessBuilder.Redirect.to(File(stateDir.parentFile, "${stateDir.name}.log")))
            }.start().also { proc ->
                process = proc
                stdin = proc.outputStream.bufferedWriter()
                // 子进程可能启动后立刻退出（配置坏了、程序报错），这时管道可能已经断了：
                // 写第一行网络信息不能把这一轮带崩，否则读不到它退出前输出的真正错误，
                // 状态会变成 Broken pipe 而不是它报的 message。
                send("{\"net\":$network}")
            }
        }
        var loggedOut = false
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                val e = runCatching { json.decodeFromString<Event>(line) }.getOrNull() ?: return@forEachLine
                mutable.value = when (e.state) {
                    "login" -> State.Login(e.url)
                    "funnel" -> State.Funnel(e.url, e.user)
                    "ready" -> State.Ready(e.url.removeSuffix("/"), e.user)
                    "loggedOut" -> { loggedOut = true; State.Off }
                    else -> State.Failed(e.message)
                }
            }
        } catch (e: Exception) { onError(e) }
        val code = runCatching { p.waitFor() }.getOrDefault(-1)
        synchronized(this) {
            val stopped = job == null || process !== p
            if (process === p) { process = null; stdin = null }
            return if (stopped || loggedOut) null else code
        }
    }

    /** 换网了:把新的网络交给子进程,它重新读网卡、重绑连接。 */
    @Synchronized fun networkChanged(network: String) {
        this.network = network
        send("{\"net\":$network}")
    }

    /** 停下(登录状态保留,下次开照样用)。 */
    fun stop() {
        val p = synchronized(this) {
            job?.cancel(); job = null
            ingress?.stop(); ingress = null
            process.also { process = null; stdin = null }
        }
        p?.let(::kill)
        mutable.value = State.Off
    }

    /** 退出 Tailscale:让子进程从账号里注销这台设备(连不上也不等太久),再删掉本机的登录状态。 */
    fun logout() {
        val p = synchronized(this) {
            val p = process
            if (p != null) { job?.cancel(); job = null; send("{\"logout\":true}") }
            p
        }
        if (p != null && !p.waitFor(20, TimeUnit.SECONDS)) kill(p)
        stop()
        stateDir.deleteRecursively()
    }

    private fun send(line: String) {
        val out = stdin ?: return
        runCatching { out.write(line); out.write("\n"); out.flush() }
            .onFailure { runCatching { out.close() } }
    }

    private fun kill(p: Process) {
        // 关 stdin 它自己就退;不退再强杀
        runCatching { p.outputStream.close() }
        if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
    }

    /** 本机回环入口:只认带着 [secret] 的请求,调用方换成 Funnel 那头真实的公网地址。 */
    internal fun ingress(req: HttpRequest): HttpResponse {
        val given = req.header(HEADER_SECRET)
        if (given == null || !RemoteAccess.same(given, secret)) return HttpResponse.empty(403)
        val caller = req.header(HEADER_CALLER)?.takeIf { CALLER.matches(it) } ?: "?"
        val headers = req.headers - HEADER_SECRET - HEADER_CALLER
        // 和经网关来的一样:对方地址记成 0.0.0.0(不是回环,USB 令牌不认),来源记 relay|调用方
        // 本机回环这条连接就是 Tailscale 替对方开的:对方放弃时它关掉,照样看得到
        return handler(HttpRequest(req.method, req.path, headers, req.body, ANY, req.query, source = "relay|$caller", watch = req.watch))
    }

    internal fun secretForTest() = secret

    companion object {
        const val BINARY = "libmikats.so"
        private const val HEADER_SECRET = "x-mika-tailscale"
        private const val HEADER_CALLER = "x-mika-caller"
        private val CALLER = Regex("[0-9A-Fa-f.:]{2,45}")
        private val ANY = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        /** 子进程连的是 127.0.0.1;安卓的 getLoopbackAddress() 给的是 ::1,所以写死。 */
        private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val json = Json { ignoreUnknownKeys = true }
    }
}
