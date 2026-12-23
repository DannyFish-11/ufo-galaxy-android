package com.wangzan101.mika.settings

import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.DeviceAccessStore
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * [enabled]:「手机操作 › 锁屏时 › 亮屏和解锁」,一个开关管所有来源(界面、定时、电脑和网页版 AI、聊天软件),默认开。
 * [virtualDisplayWhileLocked]:「锁屏时在虚拟屏上办」——不管哪个来源来的任务都不物理解锁、只在 Mika 的
 * 隐藏虚拟屏上读写,手机一直锁着、黑着(回归 0.1.62 之前的做法)。与 [enabled] 互不带动,默认开。
 * 两个占位还是各记各的:本机任务和远程来源的一次失败互不连累。
 */
data class DeviceAccessConfig(val enabled: Boolean = true,
    val virtualDisplayWhileLocked: Boolean = true,
    val kind: CredentialKind? = null, val blocked: Boolean = false, val localBlocked: Boolean = false,
    val revision: String = "")

/** 全部设置加密原子写入。仅保留非秘密状态流,不缓存解密后的凭据。读不出时按关闭处理。 */
class DeviceAccessSettings(private val dir: File, private val cipher: KeyCipher) : DeviceAccessStore {
    private val file = File(dir, "device-access.bin")
    private val mutable = MutableStateFlow(runCatching { read()?.let(::configOf) ?: DeviceAccessConfig() }.getOrNull() ?: DeviceAccessConfig(enabled = false, virtualDisplayWhileLocked = false))
    val config = mutable.asStateFlow()
    override val enabled get() = config.value.enabled
    override val localEnabled get() = config.value.enabled
    override val credentialConfigured get() = config.value.kind != null
    override val attemptBlocked get() = config.value.blocked

    @Synchronized fun setEnabled(on: Boolean) {
        try { update(config.value.copy(enabled = on)) }
        catch (e: Exception) {
            // 撤销许可时即使磁盘/密钥不可用也先在进程内关闭;不让保存错误留下可用的旧许可。
            if (!on) { mutable.value = config.value.copy(enabled = false); file.delete() }
            throw e
        }
    }

    @Synchronized fun setVirtualDisplayWhileLocked(on: Boolean) {
        update(config.value.copy(virtualDisplayWhileLocked = on))
    }

    @Synchronized fun setCredential(kind: CredentialKind, value: String) {
        val chars = value.toCharArray()
        try { require(DeviceCredential.valid(kind, chars)) { "Unsupported credential format" } } finally { chars.fill('\u0000') }
        // 重新保存凭据同时解除两个占位:新凭据各自允许一次新尝试
        save(config.value.copy(kind = kind, blocked = false, localBlocked = false, revision = UUID.randomUUID().toString()), value)
    }

    @Synchronized fun clearCredential() { save(config.value.copy(kind = null, blocked = false, localBlocked = false, revision = ""), null) }

    @Synchronized override fun credential(): DeviceCredential? = runCatching {
        val o = read() ?: return null
        val c = configOf(o)
        if (c != config.value) return null
        c.kind?.let { DeviceCredential(it, (o.getValue("credential") as JsonPrimitive).content.toCharArray(), c.revision) }
    }.getOrNull()

    @Synchronized override fun beginAttempt(credential: DeviceCredential): Boolean {
        if (!enabled || attemptBlocked || config.value.revision != credential.revision || config.value.kind != credential.kind) return false
        update(config.value.copy(blocked = true))
        return true
    }

    /** 按键被系统拒绝、凭据一个键都没进锁屏:撤掉这次落的那个占位(落占位前它一定是开着的)。 */
    @Synchronized override fun releaseAttempt(local: Boolean) {
        update(if (local) config.value.copy(localBlocked = false) else config.value.copy(blocked = false))
    }

    /** 本机任务的独立占位:与 [beginAttempt] 的占位互不通,同样输入前落、失败即停。 */
    @Synchronized override fun beginLocalAttempt(): Boolean {
        if (!localEnabled || config.value.localBlocked || config.value.kind == null) return false
        update(config.value.copy(localBlocked = true))
        return true
    }

    @Synchronized override fun completeAttempt(credential: DeviceCredential) {
        // 占位为「凭据可能不对」而设;同修订号的核实成功把它证伪,两个占位一起解除
        if (config.value.revision == credential.revision) update(config.value.copy(blocked = false, localBlocked = false))
    }

    private fun read(): JsonObject? {
        if (!file.isFile) return null
        val bytes = cipher.decrypt(file.readBytes())
        return try { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject } finally { bytes.fill(0) }
    }

    private fun configOf(o: JsonObject): DeviceAccessConfig {
        val kind = (o["kind"] as? JsonPrimitive)?.content?.let(CredentialKind::valueOf)
        val value = (o["credential"] as? JsonPrimitive)?.content
        val chars = value?.toCharArray()
        try { check(kind == null && value == null || kind != null && chars != null && DeviceCredential.valid(kind, chars)) }
        finally { chars?.fill('\u0000') }
        val revision = (o["revision"] as? JsonPrimitive)?.content.orEmpty()
        check(kind == null || revision.isNotEmpty())
        // 旧文件是远程、本机两个开关:任一开着或存过锁屏密码就算开
        fun flag(key: String) = (o[key] as? JsonPrimitive)?.booleanOrNull == true
        val enabled = (o["unlock"] as? JsonPrimitive)?.booleanOrNull ?: (flag("enabled") || flag("local_enabled") || kind != null)
        // 0.1.66 曾把「锁屏时在虚拟屏上办」默认关、并把 false 写进文件;现在默认开,没迁过标记的旧文件一律按开
        val vdlRaw = (o["virtual_display_while_locked"] as? JsonPrimitive)?.booleanOrNull
        val vdlMigrated = (o["vdl_migrated"] as? JsonPrimitive)?.booleanOrNull == true
        return DeviceAccessConfig(enabled = enabled,
            virtualDisplayWhileLocked = !vdlMigrated || vdlRaw != false,
            kind = kind,
            blocked = (o["blocked"] as? JsonPrimitive)?.booleanOrNull == true,
            localBlocked = (o["local_blocked"] as? JsonPrimitive)?.booleanOrNull == true, revision = revision)
    }

    private fun update(config: DeviceAccessConfig) {
        val c = credential()
        try {
            check(config.kind == null || c != null) { "Credential unavailable; configure it again on the phone" }
            save(config, c?.let { String(it.value) })
        } finally { c?.close() }
    }

    private fun save(config: DeviceAccessConfig, value: String?) {
        val bytes = buildJsonObject {
            put("unlock", config.enabled)
            put("virtual_display_while_locked", config.virtualDisplayWhileLocked)
            put("vdl_migrated", true)
            put("blocked", config.blocked); put("local_blocked", config.localBlocked); put("revision", config.revision)
            config.kind?.let { put("kind", it.name); put("credential", value) }
        }.toString().toByteArray(Charsets.UTF_8)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        try {
            AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp)
            mutable.value = config
        } finally { bytes.fill(0); tmp.delete() }
    }
}
