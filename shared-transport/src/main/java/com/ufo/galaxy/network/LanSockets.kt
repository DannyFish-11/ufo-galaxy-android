package com.ufo.galaxy.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * 连局域网里的地址时直接走那张 Wi-Fi。
 *
 * 系统默认把连接交给「当前网络」:开着 VPN 就进 VPN,Wi-Fi 上不了外网就走流量 —— 两种情况下家里的电脑都连不上。
 * 只管目的地就在 Wi-Fi 那个网段里的连接,别的照旧;不占 VPN 的位置,也不改别的 App。没 [use] 过就是普通连接。
 */
object LanSockets : SocketFactory() {

    /** 给一个局域网地址,把连接钉到它所在的那张 Wi-Fi 上。 */
    @Volatile internal var pin: ((InetAddress, Socket) -> Unit)? = null

    fun use(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        pin = { address, socket ->
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { network ->
                val caps = cm.getNetworkCapabilities(network)
                caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    cm.getLinkProperties(network)?.routes.orEmpty().any { !it.isDefaultRoute && it.matches(address) }
            }?.bindSocket(socket)
        }
    }

    private class Pinned : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            val address = (endpoint as? InetSocketAddress)?.address
            // 钉不上(锁定模式的 VPN 不许)就按系统默认的走
            if (address != null && address.isSiteLocalAddress) runCatching { pin?.invoke(address, this) }
            super.connect(endpoint, timeout)
        }
    }

    override fun createSocket(): Socket = Pinned()

    override fun createSocket(host: String?, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        createSocket().apply { bind(InetSocketAddress(localHost, localPort)); connect(InetSocketAddress(host, port)) }

    override fun createSocket(host: InetAddress?, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        createSocket().apply { bind(InetSocketAddress(localAddress, localPort)); connect(InetSocketAddress(address, port)) }
}
