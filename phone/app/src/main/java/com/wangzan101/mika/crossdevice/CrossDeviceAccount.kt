package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.shared.protocol.ConnectionPathPlanner
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** 能连到那台电脑的一条路:局域网、Tailscale、公网,各一个地址。 */
@Serializable
data class CenterPath(val kind: String, val url: String, val priority: Int) {
    fun candidate() = ConnectionPathPlanner.Candidate(kind, url, priority)
}

/** 配对后手里的东西。[agentId] 是配上的那个智能体:它换了电脑,凭这个认回来([CrossDevice] 的 refind)。 */
@Serializable
data class CenterAccount(val token: String, val paths: List<CenterPath>, val gatewayId: String? = null, val network: CenterNetwork? = null, val agentId: String? = null)

/**
 * 内网的会合服务器。第一次怎么进:[key] 是自建服务器配对时发的一次性钥匙,用过就删;
 * [signIn] 是 Tailscale 官方的,要人在浏览器里登录一次。之后都凭存下的身份,[joined] 说身份能不能用。
 */
@Serializable
data class CenterNetwork(val controlUrl: String, val key: String? = null, val signIn: Boolean = false, val joined: Boolean = false)

@Serializable
private data class CrossDeviceSwitch(
    val enabled: Boolean = false,
    /** 这台手机的号:第一次用时生成,解除配对、重新配对都不变,电脑那边认得出是同一台。 */
    val deviceId: String? = null,
    /** 每条对话里,电脑上的智能体已经知道到哪一刻(毫秒);之后手机自己答的几句,下次说话前先交过去。 */
    val heard: Map<String, Long> = emptyMap(),
    /** 还没连过电脑就先登录了 Tailscale:身份存着,连上电脑后核对一次是不是同一个账号。 */
    val signedInAhead: Boolean = false,
)

/** 配对的凭证(加密)和开关、交接进度(明文)。 */
class CrossDeviceStore(private val dir: File, private val cipher: KeyCipher) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val credentials = File(dir, "account.enc")
    private val switchFile = File(dir, "state.json")

    @Volatile private var account: CenterAccount? = read("account") {
        credentials.takeIf { it.isFile }?.let { json.decodeFromString(CenterAccount.serializer(), String(cipher.decrypt(it.readBytes()))) }
    }
    @Volatile private var switch: CrossDeviceSwitch = read("state") {
        switchFile.takeIf { it.isFile }?.let { json.decodeFromString(CrossDeviceSwitch.serializer(), it.readText()) }
    } ?: CrossDeviceSwitch()

    fun account(): CenterAccount? = account

    @Synchronized fun save(value: CenterAccount) {
        account = value
        write(credentials) { cipher.encrypt(json.encodeToString(CenterAccount.serializer(), value).toByteArray()) }
    }

    @Synchronized fun clear() {
        account = null
        credentials.delete()
        put(CrossDeviceSwitch(deviceId = switch.deviceId))
    }

    @Synchronized fun deviceId(): String =
        switch.deviceId ?: "android-${UUID.randomUUID()}".also { put(switch.copy(deviceId = it)) }

    fun enabled(): Boolean = switch.enabled && account != null

    @Synchronized fun setEnabled(value: Boolean) = put(switch.copy(enabled = value))

    fun signedInAhead(): Boolean = switch.signedInAhead

    @Synchronized fun setSignedInAhead(value: Boolean) {
        if (value != switch.signedInAhead) put(switch.copy(signedInAhead = value))
    }

    fun heardUntil(conversation: String): Long = switch.heard[conversation] ?: 0L

    @Synchronized fun markHeard(conversation: String, atMs: Long) {
        if (atMs <= heardUntil(conversation)) return
        put(switch.copy(heard = (switch.heard + (conversation to atMs)).entries.sortedByDescending { it.value }.take(KEEP).associate { it.toPair() }))
    }

    private fun put(next: CrossDeviceSwitch) {
        switch = next
        write(switchFile) { json.encodeToString(CrossDeviceSwitch.serializer(), next).toByteArray() }
    }

    /** 存不下只影响重启以后(要重新配对、开关回到原样、几句话再交一遍,电脑那边会去重),不拦眼下的事。 */
    private fun write(file: File, bytes: () -> ByteArray) {
        try {
            dir.mkdirs()
            AtomicFiles.write(file, bytes(), durable = true)
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not save ${file.name}", e)
        }
    }

    private fun <T> read(what: String, load: () -> T?): T? = try {
        load()
    } catch (e: Exception) {
        // 换过机、清过密钥库:凭证解不开就当没配对,重新配一次
        MikaLog.w(TAG, "could not read $what", e)
        null
    }

    private companion object {
        const val TAG = "MikaCrossDevice"
        const val KEEP = 50
    }
}
