package com.ufo.galaxy.config

import android.util.Log
import com.ufo.galaxy.data.AppSettings
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 让配对令牌一直有效:快到期就续,续到了立刻交给连接层;续不了了就说出来,让人重新配对。
 *
 * 令牌默认 24 小时有效。此前手机配完对就再没人管它:第二天网关不认了,连接层停止重连,界面上只有一句
 * `gateway_auth_failed` —— 手机每天掉一次线,而人不知道要做什么。
 *
 * @param renewAt 去某个网关地址续一次,默认走 [DevicePairingClient.renew]。
 * @param onRenewed 新令牌已经存好,交给连接层(之后的重连用它)。
 */
class PairingTokenKeeper(
    private val settings: AppSettings,
    private val deviceId: () -> String,
    private val onRenewed: (token: String) -> Unit,
    private val renewAt: suspend (base: String, deviceId: String, token: String) -> DevicePairingClient.RenewResult =
        { base, id, token -> DevicePairingClient(restBaseUrl = base).renew(id, token) },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    enum class Outcome { NOT_NEEDED, RENEWED, NEEDS_REPAIR, FAILED }

    private val mutex = Mutex()
    private val _needsRepair = MutableStateFlow(false)

    /** 手里的令牌再也用不了了(过期 / 被移除 / 网关不认):只有重新配对能解决。 */
    val needsRepair: StateFlow<Boolean> = _needsRepair.asStateFlow()

    /** 该续就续。网络不通回 [Outcome.FAILED],令牌留着下次再试。 */
    suspend fun renewIfDue(): Outcome = mutex.withLock {
        val old = settings.gatewayToken
        if (CapabilityTokenExpiry.isExpired(old, nowMs())) return needsRepair("expired")
        if (!CapabilityTokenExpiry.shouldRenew(old, nowMs())) return Outcome.NOT_NEEDED
        for (base in bases()) {
            val result = renewAt(base, deviceId(), old)
            // 续的这几秒里人重新配了对:手里已经是更新的令牌,别拿旧的结果盖掉它
            if (settings.gatewayToken != old) return Outcome.NOT_NEEDED
            when (result) {
                is DevicePairingClient.RenewResult.Renewed -> {
                    settings.gatewayToken = result.token
                    _needsRepair.value = false
                    onRenewed(result.token)
                    Log.i(TAG, "[PAIR] 令牌已续期")
                    return Outcome.RENEWED
                }
                is DevicePairingClient.RenewResult.Rejected -> return needsRepair(result.reason)
                is DevicePairingClient.RenewResult.Unreachable -> Unit // 换下一条路
            }
        }
        Log.w(TAG, "[PAIR] 令牌该续了,但没有一条路连得上网关,稍后再试")
        Outcome.FAILED
    }

    /** 网关在连接上明确不认这枚令牌。 */
    fun onRejectedByGateway(reason: String) {
        needsRepair(reason)
    }

    /** 刚重新配过对。 */
    fun onPaired() {
        _needsRepair.value = false
    }

    private fun needsRepair(reason: String): Outcome {
        Log.w(TAG, "[PAIR] 令牌用不了了($reason),需要重新配对")
        _needsRepair.value = true
        return Outcome.NEEDS_REPAIR
    }

    /** 能去续的地址:配对时拿到的每条路,再加手填的那个。 */
    private fun bases(): List<String> =
        (settings.effectiveCandidateWsUrls().mapNotNull(::httpBase) + settings.effectiveRestBaseUrl().trimEnd('/'))
            .filter { it.isNotBlank() }
            .distinct()

    companion object {
        private const val TAG = "PairingTokenKeeper"

        /** `wss://主机:端口/ws/…` → `https://主机:端口`;认不出来的返回 null。 */
        fun httpBase(wsUrl: String): String? {
            val uri = try {
                URI(wsUrl.trim())
            } catch (e: Exception) {
                return null
            }
            val scheme = when (uri.scheme?.lowercase()) {
                "ws", "http" -> "http"
                "wss", "https" -> "https"
                else -> return null
            }
            val host = uri.host ?: return null
            return "$scheme://$host" + (if (uri.port > 0) ":${uri.port}" else "")
        }
    }
}
