package com.wangzan101.mika.crossdevice

import android.content.Context
import com.wangzan101.mika.core.remote.TailscaleNode
import com.wangzan101.mika.core.remote.TailscaleNode.State
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.mcp.TailscaleNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/**
 * App 自带的内网:出门在外时手机直连家里的电脑。进的是用户自建的内网(会合服务器和钥匙由电脑在配对时给),
 * 全在 App 自己的进程里([TailscaleNode] 的 dial 用法),不用装 Tailscale、不占系统的 VPN。
 *
 * 只在走这条路时开着([to] 时起,连上局域网、关掉跨设备时停),平时不耗电。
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
    private val node = node { store.account()?.network.let { TailscaleNode.Dial(target, it?.controlUrl.orEmpty(), it?.key) } }

    override suspend fun to(target: String): String {
        if (store.account()?.network == null) throw IOException("this phone has not joined the private network; pair again")
        if (this.target != target) stop()
        this.target = target
        node.start(watch(node::networkChanged))
        // 失败的那次它自己会再试;要登录说明身份和钥匙都不能用了
        val state = withTimeoutOrNull(waitMs) { node.state.first { it is State.Ready || it is State.Login } }
        if (state !is State.Ready) {
            val why = (node.state.value as? State.Failed)?.message
            stop()
            throw IOException(if (state is State.Login) "the private network no longer knows this phone; pair again" else "could not join the private network ($why)")
        }
        store.account()?.let { a -> if (a.network?.key != null) store.save(a.copy(network = a.network.copy(key = null))) }
        return state.url
    }

    /** 刚配对、钥匙还没用:趁它有效先进去一次。 */
    fun unused(): Boolean = store.account()?.network?.key != null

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
        private const val JOIN_WAIT_MS = 45_000L

        /** 安装包里没有这台手机能用的程序(不是 arm64)时为 null。 */
        fun of(app: Context, store: CrossDeviceStore, scope: CoroutineScope): PrivateNetwork? {
            val program = File(app.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile } ?: return null
            var tell: (String) -> Unit = {}
            val phone = TailscaleNetwork(app) { tell(it) }
            return PrivateNetwork(store,
                node = { dial ->
                    TailscaleNode(program, File(app.noBackupFilesDir, "cross-device-network"), scope,
                        onError = { MikaLog.w("MikaCrossDevice", "private network", it) }, hostname = "mika-phone", dial = dial)
                },
                watch = { changed -> tell = changed; phone.start(); phone.current() },
                unwatch = phone::stop)
        }
    }
}
