package com.ufo.galaxy.config

import com.ufo.galaxy.network.LanSockets
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * DevicePairingClient — 设备端配对客户端。
 *
 * 注:KDoc 内不要写出字面 "斜杠星" 序列(例如用 `路径/*` 表示通配)——Kotlin 块注释
 * **可嵌套**,那个序列会开一层新注释,本段的收尾 `*/` 只关掉它,外层一路吞到文件末尾。
 * 这不是假设:本文件就这么坏过一次,整个类变成 Unresolved reference。要表达通配请写
 * 具体端点名,或改用中文省略号。
 *
 * 一步换令牌
 * ==========
 * 桌面面板出示名片(二维码 + 6 位短码),本机把**码**连同**自己的身份**交给
 * `/api/v1/pair/claim`,当场换回一枚属于自己的能力令牌,外加"接下来往哪儿连"的
 * 候选路径清单。第一次接入要人在电脑上点一下「接入」,没点之前拿同一份凭据接着问。
 *
 * 和电脑在同一个局域网里时**不用码**([claim] 的 `nearby`):本机自己带一串随机数去请求,
 * 网关回一个四位数,两边屏幕上对得上人才点。
 *
 * 换掉了什么
 * ==========
 * 此前走的是 `/api/v1/pairing/enroll` → 轮询 `status` → `claim/{request_id}`
 * 这条「设备申请 · 桌面批准 · 设备领取」的三段式。手表那侧又是另一套
 * (`/auth/oauth/device/start` 起头的 OAuth device flow)。三种设备三条路,行为、失败模式、
 * 凭证形态各不相同,而它们要接的是同一台机器。
 *
 * 现在三仓统一到 `/api/v1/pair/claim` 这一条。
 *
 * 令牌签给谁
 * ==========
 * 签给**本机**。名片只证明"这个人手里有一张桌面签发、还没过期的邀请",不证明
 * "这个人就是名片上那台机器" —— 邀请本来就可转交(口述短码、转发二维码都是设计
 * 里的用法)。所以 [deviceId] 必须是本机**将用于 WS 鉴权握手的那个规范 id**:
 * 服务端把它写进令牌 subject,设备入口再拿 subject 与握手时自报的 id 对一次。
 * 两者不一致就是"已配对却连不上"。
 */
class DevicePairingClient(
    private val restBaseUrl: String,
    private val httpClient: OkHttpClient = defaultClient(),
) {

    /**
     * 配对结果。
     *
     * @param candidates 桌面的可达路径,已按可达性排序(lan → tailscale → funnel)。
     *   **必须存下来**:只留 `endpoints` 里那个内网地址的话,出了网段就是死地址,
     *   带流量单独出门时一条都连不上。
     * @param network 进自建内网的门票;没要、网关没配时为 null,原因在 [networkUnavailable]。
     */
    data class PairingResult(
        val ok: Boolean,
        val token: String? = null,
        val candidates: List<Candidate> = emptyList(),
        val gatewayDeviceId: String? = null,
        val scopes: List<String> = emptyList(),
        val status: String? = null,
        val error: String? = null,
        val network: NetworkJoin? = null,
        val networkUnavailable: String? = null,
        /** 配上的是哪个智能体;它换了电脑还是这个名字([com.ufo.galaxy.network.GatewayDiscovery.refind])。 */
        val agentId: String? = null,
    )

    /** 往哪台会合服务器登记、凭哪把钥匙(一次性、十分钟内有效)。 */
    data class NetworkJoin(val controlUrl: String, val authKey: String)

    /** 一条候选路径。[priority] 从 1 起连续编号,设备端按它依次试。 */
    data class Candidate(val kind: String, val url: String, val priority: Int)

    /**
     * 凭短码或链接接纳本机,当场领取令牌。
     *
     * @param code 面板上的 6 位短码(大小写不敏感,服务端会归一)。与 [link] 二选一。
     * @param link 扫码得到的 `galaxy://pair?...` 链接。与 [code] 二选一。
     * @param tailnet 本机怎么进自建内网(`embedded`:App 自带);声明了网关才发钥匙。
     * @param nearby 没有码,在同一个局域网里直接请求;只在 [code]、[link] 都没给时算数。
     * @param onWaiting 网关收下了,正等人在电脑上点「接入」。这时拿同一份凭据接着问,直到有结果。
     *   参数是要显示给人核对的数字;凭码来的没有。
     */
    suspend fun claim(
        deviceId: String,
        deviceName: String?,
        deviceType: String = "android",
        code: String? = null,
        link: String? = null,
        capabilities: List<String>? = null,
        tailnet: String? = null,
        nearby: Boolean = false,
        onWaiting: (number: String?) -> Unit = {},
    ): PairingResult {
        val ask = nearby && code.isNullOrBlank() && link.isNullOrBlank()
        if (!ask && code.isNullOrBlank() && link.isNullOrBlank()) {
            return PairingResult(ok = false, error = "need_code_or_link")
        }
        if (deviceId.isBlank()) {
            return PairingResult(ok = false, error = "missing_device_id")
        }

        val body = JSONObject().apply {
            if (!code.isNullOrBlank()) put("code", code.trim().uppercase())
            if (!link.isNullOrBlank()) put("link", link.trim())
            if (ask) put("ask", NearbyAsk.secret())
            put("device_id", deviceId)
            if (!deviceName.isNullOrBlank()) put("name", deviceName)
            put("device_type", deviceType)
            if (capabilities != null) put("capabilities", JSONArray(capabilities))
            if (!tailnet.isNullOrBlank()) put("tailnet", tailnet)
        }

        var res = post("${base()}$PATH_CLAIM", body)
        val giveUpAt = System.nanoTime() + WAIT_FOR_CLICK_NS
        var misses = 0
        val asked = res.isWaiting()
        if (asked) onWaiting(res?.body?.optString("number")?.takeIf { it.isNotBlank() })
        // 等的时候偶尔断一下不算失败:同一个码再问,网关给的是同一个结果
        while ((res.isWaiting() || (asked && res == null && misses <= MAX_MISSES)) && System.nanoTime() < giveUpAt) {
            delay(ASK_AGAIN_MS)
            res = post("${base()}$PATH_CLAIM", body)
            misses = if (res == null) misses + 1 else 0
        }
        if (res == null) return PairingResult(ok = false, error = "network_error")
        if (res.isWaiting()) return PairingResult(ok = false, error = "nobody_clicked")
        val json = res.body

        if (res.code == HTTP_TOO_MANY_REQUESTS) {
            // 服务端按来源节流猜错次数。这是**可恢复**的,与"码不对"要分开报,
            // 否则用户看到"码无效"会一直重输,而实际上是要等一会儿。
            return PairingResult(ok = false, status = "throttled", error = "too_many_attempts")
        }
        if (json == null) {
            return PairingResult(ok = false, error = "bad_response_${res.code}")
        }
        // 没问到人就被回绝:不在同一个局域网,或者那台电脑的版本还不认识这种请求 —— 都是改用码
        if (ask && !asked && !json.optBoolean("success", false)) return PairingResult(ok = false, error = "need_code")
        if (res.code == HTTP_FORBIDDEN) return PairingResult(ok = false, error = "not_approved")
        if (!json.optBoolean("success", false)) {
            val why = json.optString("error").takeIf { it.isNotBlank() } ?: "claim_rejected"
            Log.w(TAG, "[PAIR] claim rejected: $why")
            return PairingResult(ok = false, error = why)
        }

        val token = json.optString("capability_token").takeIf { it.isNotBlank() }
        if (token == null) {
            // 服务端明确区分了"配对成功"与"令牌签发成功"(token_issued)。
            // 没令牌就是连不上,不能因为 success=true 就当成配对完成。
            return PairingResult(ok = false, error = "no_token_issued")
        }

        return PairingResult(
            ok = true,
            token = token,
            candidates = parseCandidates(json.optJSONArray("candidates")),
            gatewayDeviceId = json.optString("gateway_device_id").takeIf { it.isNotBlank() },
            scopes = parseStrings(json.optJSONArray("token_scopes")),
            status = "paired",
            network = json.optJSONObject("tailnet_join")?.let { NetworkJoin(it.optString("control_url"), it.optString("auth_key")) }
                ?.takeIf { it.controlUrl.isNotBlank() && it.authKey.isNotBlank() },
            networkUnavailable = json.optJSONObject("tailnet_join_unavailable")?.optString("how_to_fix")?.takeIf { it.isNotBlank() },
            agentId = json.optString("agent_id").takeIf { it.isNotBlank() },
        )
    }

    /** 续期的结果。三种要分开:[Rejected] 只有重新配对能解决,[Unreachable] 换条路 / 过会儿再试就行。 */
    sealed interface RenewResult {
        data class Renewed(val token: String) : RenewResult
        data class Rejected(val reason: String) : RenewResult
        data class Unreachable(val why: String) : RenewResult
    }

    /** 拿还有效的令牌换一枚新的。旧的在网关那边还能再用几分钟,这条回包丢了可以重来。 */
    suspend fun renew(deviceId: String, token: String): RenewResult {
        val body = JSONObject().put("device_id", deviceId).put("token", token)
        val res = post("${base()}$PATH_RENEW", body) ?: return RenewResult.Unreachable("network_error")
        val fresh = res.body?.optString("capability_token").orEmpty()
        return when {
            res.success && res.body?.optBoolean("success") == true && fresh.isNotBlank() -> RenewResult.Renewed(fresh)
            // 只认网关自己的回绝(带 success:false 的 JSON);路上别的东西(登录页、代理)回的 401/403 不算
            (res.code == 401 || res.code == 403) && res.body?.has("success") == true ->
                RenewResult.Rejected(res.body.optString("error").ifBlank { "http_${res.code}" })
            else -> RenewResult.Unreachable("http_${res.code}")
        }
    }

    /** 这台设备自己退出:网关作废令牌、把它移出名册。返回网关有没有给明确回答(原本就不认识它也算)。 */
    suspend fun leave(deviceId: String, token: String): Boolean {
        val res = post("${base()}$PATH_LEAVE", JSONObject().put("device_id", deviceId).put("token", token))
        return res?.body?.has("success") == true && (res.success || res.code == 401 || res.code == 403)
    }

    /**
     * 那边是不是签发 [token] 的智能体。只交令牌里不保密的那一段和一串随机数,令牌本身不离开这台设备;
     * [host] 是正在拨的地址,算在答案里 —— 别人把问题转给真的那台去问,答案对不上。
     */
    suspend fun proves(token: String, host: String): Boolean {
        val (head, claims, signature) = token.split('.').takeIf { it.size == 3 } ?: return false
        val nonce = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val told = post("${base()}$PATH_PROVE", JSONObject().put("claims", claims).put("nonce", nonce).put("host", host))
            ?.takeIf { it.success }?.body?.optString("proof").orEmpty()
        return head == "v1" && MessageDigest.isEqual(told.toByteArray(), proof(signature, nonce, host).toByteArray())
    }

    // ── 解析 ─────────────────────────────────────────────────────────────────

    private fun parseCandidates(arr: JSONArray?): List<Candidate> {
        if (arr == null) return emptyList()
        val out = ArrayList<Candidate>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isBlank()) continue
            out.add(
                Candidate(
                    kind = o.optString("kind").ifBlank { "unknown" },
                    url = url,
                    // 缺 priority 时按数组次序兜底,而不是丢掉这一条 ——
                    // 丢掉等于少一条可达路径,而那正是这个字段存在的理由。
                    priority = o.optInt("priority", i + 1),
                )
            )
        }
        return out.sortedBy { it.priority }
    }

    private fun parseStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }

    // ── HTTP 内部 ─────────────────────────────────────────────────────────────
    private data class FetchResult(val code: Int, val success: Boolean, val body: JSONObject?)

    private fun FetchResult?.isWaiting(): Boolean = this?.body?.optBoolean("pending", false) == true

    private fun base(): String = restBaseUrl.trimEnd('/')

    private suspend fun post(url: String, json: JSONObject): FetchResult? =
        execute(Request.Builder().url(url).post(json.toString().toRequestBody(JSON_MEDIA_TYPE)).build())

    private suspend fun execute(request: Request): FetchResult? {
        return try {
            suspendCancellableCoroutine { continuation ->
                val call = httpClient.newCall(request)
                continuation.invokeOnCancellation { runCatching { call.cancel() } }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                        Log.e(TAG, "[PAIR] http error: ${e.message}")
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        response.use { resp ->
                            // body.string() 也可能抛(连接中途断)。OkHttp 已置 signalledCallback,
                            // 不会再回 onFailure,若不在此兜住,continuation 永不 resume → 挂死。
                            val parsed = runCatching { resp.body?.string() }.getOrNull()?.let {
                                runCatching { JSONObject(it) }.getOrNull()
                            }
                            if (continuation.isActive) {
                                continuation.resume(
                                    FetchResult(code = resp.code, success = resp.isSuccessful, body = parsed)
                                )
                            }
                        }
                    }
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "[PAIR] request failed: ${e.message}", e)
            null
        }
    }

    companion object {
        private const val TAG = "DevicePairingClient"

        /** 三仓统一的接纳端点。V2 侧对它**免鉴权** —— 还没配对的设备手里没有任何令牌。 */
        const val PATH_CLAIM = "/api/v1/pair/claim"

        /** 续期端点,凭手里还有效的配对令牌。 */
        const val PATH_RENEW = "/api/v1/pair/renew"

        /** 退出端点,凭手里的配对令牌。 */
        const val PATH_LEAVE = "/api/v1/pair/leave"

        /** 让那边证明自己是谁的端点。 */
        const val PATH_PROVE = "/api/v1/pair/prove"

        /** 与 V2 `core/agent_identity.py::prove` 同一个算法。 */
        internal fun proof(signature: String, nonce: String, host: String): String {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(signature.toByteArray(), "HmacSHA256")) }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal("galaxy-agent-proof:$nonce@$host".toByteArray()))
        }

        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_FORBIDDEN = 403
        private const val ASK_AGAIN_MS = 1_000L
        private const val MAX_MISSES = 5

        /** 网关那边等人点 5 分钟,这边多留一点收结果。 */
        private const val WAIT_FOR_CLICK_NS = 330_000_000_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .socketFactory(LanSockets)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
