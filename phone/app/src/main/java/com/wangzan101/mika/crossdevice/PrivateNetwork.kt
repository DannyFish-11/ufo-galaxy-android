package com.wangzan101.mika.crossdevice

import android.content.Context
import com.wangzan101.mika.core.remote.TailscaleNode
import com.wangzan101.mika.core.remote.TailscaleNode.State
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.mcp.TailscaleNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/**
 * App 自带的内网:出门在外时手机直连家里的电脑。进的是用户自己的内网(登录 Tailscale 账号,或者用电脑在
 * 配对时给的钥匙进自建的),全在 App 自己的进程里([TailscaleNode] 的 dial 用法),不用装 Tailscale、不占系统的 VPN。
 *
 * 只在走这条路和登录时开着([to]、[signIn] 时起,连上局域网、关掉跨设备时停),平时不耗电。
 */
class PrivateNetwork(
    private val store: CrossDeviceStore,
    node: (dial: () -> TailscaleNode.Dial) -> TailscaleNode,
    /** 盯着换网(交给子进程),给出此刻的网络;停的时候 [unwatch]。 */
    private val watch: (changed: (String) -> Unit) -> String,
    private val unwatch: () -> Unit,
    private val waitMs: Long = JOIN_WAIT_MS,
) : Tunnel {
    @Volatile private var target = ""
    private val node = node { store.account()?.network.let { TailscaleNode.Dial(target, it?.controlUrl ?: OFFICIAL, it?.key) } }

    /** 正等人在浏览器里登录:这时别的都不去停它、也不去用它。 */
    @Volatile private var signingIn = false

    override suspend fun to(target: String): String {
        val network = store.account()?.network ?: throw IOException("this phone has not joined the private network; pair again")
        if (signingIn || network.signIn && !network.joined) throw IOException("this phone is not signed in to the private network")
        start(target)
        // 失败的那次它自己会再试;要登录说明身份和钥匙都不能用了
        val state = withTimeoutOrNull(waitMs) { node.state.first { it is State.Ready || it is State.Login } }
        if (state !is State.Ready) {
            val why = (node.state.value as? State.Failed)?.message
            stop()
            if (state is State.Login) mark(joined = false)
            throw IOException(if (state is State.Login) "the private network no longer knows this phone" else "could not join the private network ($why)")
        }
        mark(joined = true)
        return state.url
    }

    /**
     * 请人用 Tailscale 账号登录:[open] 收到要在浏览器里打开的网址(隔久了会换)。登录好用 [reaches] 试本机的
     * host:port 通不通电脑;不通就是登了别的账号,退出来,返回 false。
     */
    suspend fun signIn(target: String, open: (String) -> Unit, reaches: suspend (String) -> Boolean): Boolean {
        signingIn = true
        try {
            stop()
            start(target)
            val local = (node.state.onEach { if (it is State.Login) open(it.url) }.first { it is State.Ready } as State.Ready).url
            val right = reaches(local)
            if (!right) withContext(Dispatchers.IO) { forget() }
            mark(joined = right)
            return right
        } finally {
            signingIn = false
        }
    }

    private fun start(target: String) {
        if (this.target != target) stop()
        this.target = target
        node.start(watch(node::networkChanged))
    }

    /** 记下进去了没有;进去过钥匙就没用了。 */
    private fun mark(joined: Boolean) {
        val account = store.account() ?: return
        val now = account.network?.copy(key = null, joined = joined)
        if (now != account.network) store.save(account.copy(network = now))
    }

    /** 刚配对、钥匙还没用:趁它有效先进去一次。 */
    fun unused(): Boolean = store.account()?.network?.key != null

    /** 走着局域网,用不着它:停掉省电。正在登录的不停。 */
    fun rest() {
        if (!signingIn) stop()
    }

    fun stop() {
        unwatch()
        node.stop()
    }

    /** 和电脑解除配对:从内网里退出,丢掉身份。 */
    fun forget() {
        unwatch()
        node.logout()
    }

    companion object {
        /** Tailscale 官方的会合服务器:还没连过电脑就先登录时用它;连上以后以电脑说的为准。 */
        const val OFFICIAL = "https://controlplane.tailscale.com"
        private const val JOIN_WAIT_MS = 45_000L

        /** 这台手机在内网里的名字;电脑凭它认出是哪一台(V2 `core/tailnet_membership.py::phone_hostname` 同一规则)。 */
        internal fun hostnameFor(deviceId: String): String =
            "galaxy-phone-" + deviceId.lowercase().removePrefix("android-").filter { it in 'a'..'z' || it in '0'..'9' }.take(6)

        /** 安装包里没有这台手机能用的程序(不是 arm64)时为 null。 */
        fun of(app: Context, store: CrossDeviceStore, scope: CoroutineScope): PrivateNetwork? {
            val program = File(app.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile } ?: return null
            var tell: (String) -> Unit = {}
            val phone = TailscaleNetwork(app) { tell(it) }
            return PrivateNetwork(store,
                node = { dial ->
                    TailscaleNode(program, File(app.noBackupFilesDir, "cross-device-network"), scope,
                        onError = { MikaLog.w("MikaCrossDevice", "private network", it) }, hostname = hostnameFor(store.deviceId()), dial = dial)
                },
                watch = { changed -> tell = changed; phone.start(); phone.current() },
                unwatch = phone::stop)
        }
    }
}
