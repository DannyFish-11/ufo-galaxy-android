package com.wangzan101.mika.core.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 凭令牌连进来的一个 AI。
 * [name] 是它自己报的名字(MCP 握手的 clientInfo、命令行的 X-Mika-Client,去掉版本号),没报为空;
 * [kind] 说它用的是哪种令牌,决定能不能单个移除;[source] 是发给它的令牌当时是从哪复制的(连接说明、请求头、配置、命令行)。
 */
data class TokenClientInfo(
    val id: String, val name: String, val via: RemoteTransport, val firstAt: Long, val lastAt: Long,
    val kind: TokenKind = TokenKind.Own, val source: String? = null,
)

enum class TokenKind {
    /** 自己的令牌:复制连接说明、请求头、配置时发的,一个 AI 一个,移除就作废。 */
    Own,
    /** 以前大家共用的那个访问令牌;移除就换掉它,用它的一起断开。 */
    Shared,
    /** 经 USB 的(本机回环的令牌),拔线就断,不在这里移除。 */
    Usb,
}

/**
 * 凭令牌(不是网页版 AI 的授权)连进来的 AI,「让 AI 用 Mika」页照着列出来,每个能单独移除。
 * 每次复制连接说明、请求头的值、MCP 配置、命令行令牌,都 [issue] 一个新令牌(只存摘要):拿着它连进来的就是一个 AI,
 * 第一次用时记下它报的名字、经哪条路,移除就是让这个令牌作废。复制了没人用的令牌 [UNUSED_MS] 后失效,不让看不见的令牌一直有效。
 * 以前共用的访问令牌、经 USB 的令牌连进来的,按名字一个一条。
 * 名字是对方自己报的,只用来让人认出是谁,不参与鉴权。用过的时间十分钟写一次盘,界面上的列表每次都更新。
 */
class TokenClients(
    private val load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    @Serializable private data class Entry(
        val name: String = "", val via: String? = null, val firstAt: Long? = null, val lastAt: Long? = null,
        val id: String = "", val kind: String = "", val source: String? = null, val hash: String? = null, val createdAt: Long = 0,
    )
    @Serializable private data class Stored(val clients: List<Entry> = emptyList())

    private val map = LinkedHashMap<String, Entry>()
    private var lastSaved = 0L
    private val mutable = MutableStateFlow<List<TokenClientInfo>>(emptyList())
    /** 连进来过的(发出去还没人用的令牌不列),最近用过的在前。 */
    val clients: StateFlow<List<TokenClientInfo>> = mutable.asStateFlow()

    init {
        runCatching { load()?.let { json.decodeFromString<Stored>(it) } }.getOrNull()?.clients?.forEach { e ->
            // 上一版只按名字记了共用令牌和 USB 的,补上编号和种类
            val kind = e.kind.ifEmpty { if (e.via == RemoteTransport.Usb.name) TokenKind.Usb.name else TokenKind.Shared.name }
            val id = e.id.ifEmpty { keyOf(kind, e.name) }
            map[id] = e.copy(id = id, kind = kind)
        }
        publish()
    }

    /** 一个新令牌,还不算数:复制出去时再 [issue]。 */
    fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    /** 把复制出去的令牌记下来,从现在起它能用;[source] 是从哪复制的。 */
    @Synchronized fun issue(token: String, source: String) {
        val now = clock()
        prune(now)
        val id = "t" + newToken().take(12)
        map[id] = Entry(id = id, kind = TokenKind.Own.name, source = source, hash = hash(token), createdAt = now)
        persist(now)
    }

    /** 这个令牌是哪个 AI 的(它的编号);不是发出去的令牌,或已移除、没人用过期了,为 null。 */
    @Synchronized fun grantFor(token: String): String? {
        val now = clock()
        val h = hash(token)
        // 逐个比完,不因先对上就少比
        var found: String? = null
        for (e in map.values) if (e.hash != null && RemoteAccess.same(e.hash, h) && !expired(e, now)) found = e.id
        return found
    }

    /** 记一笔:凭自己的令牌来的按 [grant] 记(名字还不知道也记);共用令牌、USB 的要有名字才记。 */
    @Synchronized fun seen(rawName: String?, via: RemoteTransport, grant: String? = null, usb: Boolean = false) {
        val name = normalize(rawName)
        val now = clock()
        val id = grant ?: if (name.isEmpty()) return else keyOf(if (usb) TokenKind.Usb.name else TokenKind.Shared.name, name)
        val old = map[id]
        if (grant != null && old == null) return
        val kind = old?.kind ?: if (usb) TokenKind.Usb.name else TokenKind.Shared.name
        val next = (old ?: Entry(id = id, kind = kind)).let {
            it.copy(name = name.ifEmpty { it.name }, via = via.name, firstAt = it.firstAt ?: now, lastAt = now)
        }
        map[id] = next
        // 第一次来的、换了名字或路的马上存;只是又用了一次的十分钟存一次
        if (old?.lastAt == null || old.via != via.name || old.name != next.name || now - lastSaved > SAVE_EVERY_MS) persist(now) else publish()
    }

    /** 单个移除:它的令牌当场作废。共用令牌的由调用方换掉令牌再 [clearShared]。 */
    @Synchronized fun remove(id: String): Boolean {
        if (map.remove(id) == null) return false
        persist(clock()); return true
    }

    /** 换掉了共用的访问令牌:用它连的都断了,不再列。 */
    @Synchronized fun clearShared() {
        if (map.entries.removeAll { it.value.kind == TokenKind.Shared.name }) persist(clock())
    }

    private fun expired(e: Entry, now: Long) = e.lastAt == null && now - e.createdAt > UNUSED_MS

    private fun prune(now: Long) {
        map.entries.removeAll { expired(it.value, now) }
        // 复制了很多次却没人用的,只留最近的一些
        val unused = map.values.filter { it.hash != null && it.lastAt == null }.sortedBy { it.createdAt }
        unused.take((unused.size - MAX_UNUSED + 1).coerceAtLeast(0)).forEach { map.remove(it.id) }
    }

    private fun persist(now: Long) {
        lastSaved = now
        runCatching { save(json.encodeToString(Stored.serializer(), Stored(map.values.toList()))) }
        publish()
    }

    private fun publish() {
        mutable.value = map.values.filter { it.lastAt != null }.sortedByDescending { it.lastAt }.map {
            TokenClientInfo(it.id, it.name, runCatching { RemoteTransport.valueOf(it.via!!) }.getOrDefault(RemoteTransport.Network),
                it.firstAt ?: it.lastAt!!, it.lastAt!!, runCatching { TokenKind.valueOf(it.kind) }.getOrDefault(TokenKind.Shared), it.source)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val SAVE_EVERY_MS = 10 * 60_000L
        /** 复制出去的令牌多久没人用就失效。 */
        const val UNUSED_MS = 7 * 24 * 60 * 60_000L
        private const val MAX_UNUSED = 50

        /** 从哪复制的:连接说明、请求头的值、MCP 配置、命令行。 */
        const val FROM_MESSAGE = "message"
        const val FROM_HEADER = "header"
        const val FROM_CONFIG = "config"
        const val FROM_CLI = "cli"

        private fun keyOf(kind: String, name: String) = "${kind.lowercase()}:$name"

        private fun hash(token: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

        /** 「claude-code/2.1」「mika-cli/0.1.62」这类写法去掉版本号;名字长度有上限,没报为空。 */
        fun normalize(raw: String?): String = raw?.trim()?.substringBefore('/')?.trim()?.take(64).orEmpty()
    }
}
