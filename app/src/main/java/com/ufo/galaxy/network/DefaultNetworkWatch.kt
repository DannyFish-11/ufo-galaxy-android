package com.ufo.galaxy.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log

/**
 * 默认网络换了(Wi-Fi 切到流量、断网又回来)就马上叫一声,不等心跳超时才发现。
 *
 * 只在**真的换了**的时候叫:登记回调时系统会立刻报一次当前网络,那一次不算 —— 这时首次连接正在进行,
 * 打断它只会更慢。
 */
class DefaultNetworkWatch(private val onChanged: () -> Unit) {

    private val lock = Any()
    private var current: Any? = null
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        if (callback != null) return
        synchronized(lock) { current = runCatching { cm.activeNetwork }.getOrNull() }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = available(network)
            override fun onLost(network: Network) = lost(network)
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
            .onSuccess { callback = cb }
            .onFailure { Log.w(TAG, "监听网络变化失败,断网恢复只能等心跳超时: ${it.message}") }
    }

    fun stop(context: Context) {
        val cb = callback ?: return
        callback = null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    internal fun available(network: Any) {
        val changed = synchronized(lock) { (network != current).also { current = network } }
        if (changed) onChanged()
    }

    internal fun lost(network: Any) = synchronized(lock) { if (network == current) current = null }

    private companion object {
        const val TAG = "DefaultNetworkWatch"
    }
}
