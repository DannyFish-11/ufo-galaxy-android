package com.ufo.galaxy.config

import java.util.Base64
import org.json.JSONObject

/**
 * 配对令牌什么时候到期、该不该续。
 *
 * V2 的能力令牌形如 `<前缀>.<base64url(JSON 载荷)>.<签名>`,载荷里有 `exp`(秒)。手机不验签(密钥不在手机上),
 * 只读 `exp` 决定什么时候去续;读错了最多早续或晚续一次,续的时候网关会真正验。
 *
 * 读不出 `exp` 的(手填的静态 API 令牌)不用续,也不去碰它。手表那侧是同一套规则(`com.galaxy.wear.auth`)。
 */
object CapabilityTokenExpiry {

    /**
     * 离到期不足这么久就续。令牌默认 24 小时,过期了就只能重新配对 —— 所以每 6 小时续一次,
     * 手机随时断网关机,回来时手里的令牌至少还有 18 小时。
     */
    const val RENEW_BEFORE_MS: Long = 18L * 60 * 60 * 1000

    fun expiresAtMs(token: String): Long? {
        val parts = token.trim().split('.')
        if (parts.size != 3) return null
        return try {
            val exp = JSONObject(String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)).optDouble("exp")
            if (exp.isNaN()) null else (exp * 1000).toLong()
        } catch (e: Exception) {
            null
        }
    }

    fun isExpired(token: String, nowMs: Long): Boolean = expiresAtMs(token)?.let { it <= nowMs } ?: false

    /** 该去续了:读得出到期时间、还没过期、离到期不足 [RENEW_BEFORE_MS]。 */
    fun shouldRenew(token: String, nowMs: Long): Boolean {
        val exp = expiresAtMs(token) ?: return false
        return exp > nowMs && exp - nowMs < RENEW_BEFORE_MS
    }
}
