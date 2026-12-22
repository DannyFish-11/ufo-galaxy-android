package com.ufo.galaxy.transport

import com.ufo.galaxy.config.PairingTokenKeeper
import com.ufo.galaxy.data.AppSettings
import java.net.URI
import java.security.MessageDigest
import org.json.JSONObject

/**
 * 局域网直连这条路上,谁可信。
 *
 * 局域网里谁都能广播自己是网关,谁都能连上手机开的那个 TCP 端口。此前两头都不认人:连进来的一条 task_assign
 * 会真的让手机去点屏幕;手机也会把话说给第一个自称「local」的机器。
 */
class LanPeerTrust(private val settings: AppSettings) {

    /** 连进来的这一帧可不可以交给手机去办:带着手机自己的配对令牌(只有手机和签发它的网关知道)。 */
    fun admits(frame: JSONObject): Boolean {
        val own = settings.gatewayToken
        val shown = frame.optString("token")
        return own.isNotBlank() && MessageDigest.isEqual(own.toByteArray(), shown.toByteArray())
    }

    /** 广播里这个地址是不是配对过的网关:只有它才配收到手机的令牌。 */
    fun isKnownGateway(host: String): Boolean {
        val known = settings.parseCandidates().mapNotNull { c ->
            PairingTokenKeeper.httpBase(c.url)?.let { URI(it).host }
        } + settings.gatewayHost
        return host.isNotBlank() && known.any { it.isNotBlank() && it.equals(host, ignoreCase = true) }
    }
}
