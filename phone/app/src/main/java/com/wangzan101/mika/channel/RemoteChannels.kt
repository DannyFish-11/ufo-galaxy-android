package com.wangzan101.mika.channel

import android.app.Service
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer

/**
 * 一个远程渠道(微信、Telegram……)在 app 里的运行时:收发接口、保活用的前台服务、能否远程解锁、启停。
 * 各渠道自己管绑定、长轮询和连接状态;任务服务、解锁判定、启动恢复和关闭只经 [RemoteChannels] 找它们。
 */
interface ChannelRuntime {
    val channel: Channel
    /** 渠道名(字符串资源),给提示文案用。 */
    val titleRes: Int
    /** 保活长连接的前台服务;导入备份后关闭 Mika 时按它停掉。 */
    val service: Class<out Service>
    /** 这个渠道的任务能否自动亮屏解锁(还要「手机操作 › 亮屏和解锁」开着,并按 [canUnlock] 认人)。 */
    val remoteUnlock: Boolean get() = false
    /** 实际解锁时每次复核:当前绑定、主人与私聊线程都对得上才行。 */
    fun canUnlock(peer: ChannelPeer): Boolean = false
    /**
     * 这一方能不能让 Mika 用手机和主人的资料(记忆、资料卡、技能……)办事。私聊的主人一律能;
     * 群里别人 @Mika 而主人没打开「别人也能用手机」时不能,那一轮只聊天(见 RunSpec.guest)。
     */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null
    /** 发这条消息的是不是主人:私聊一律是;群里看发言人是不是绑定的那个人。 */
    fun isOwnerSender(peer: ChannelPeer): Boolean = peer.group == null
    /** 已绑定并打开时拉起保活服务。 */
    fun ensureRunning()
    /** 保活服务每次启动时调:已绑定且打开就开始(或继续)监听并返回 true,否则返回 false 让服务停下。 */
    fun sync(): Boolean
    /** 用户的接收开关(设置页、通知上的「关闭」)。关掉时停监听、停服务。 */
    fun setEnabled(enabled: Boolean)
    /** 停下监听、拆掉网关登记;不改用户的绑定与开关。 */
    fun stop()
    /** 主动发给主人(推送结果、提醒、通话总结)的目标;没绑定、没打开或还没法发时为 null。 */
    fun ownerDeliveryPeer(): ChannelPeer? = null
}

/** 登记表里的一项。运行时按需创建:只查 id 不会把别的渠道的运行时也建起来。 */
class RemoteChannel(val id: String, runtime: () -> ChannelRuntime) {
    val runtime: ChannelRuntime by lazy(runtime)
}

/**
 * app 里全部远程渠道的登记表(`MikaApp.channels`)。新增渠道只在登记处加一行,
 * 按渠道 id 找收发接口、问能否解锁、启动时拉起、关闭时停下都遍历这里,不再逐个写死。
 */
class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    /**
     * 这个渠道能远程解锁时,返回按它复核某个 peer 授权的判定;不支持解锁或不认识的渠道返回 null,
     * 也不会去读任何渠道的授权。
     */
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    /** 每个渠道各自拉起;一个出错不挡后面的。 */
    fun ensureRunning() = all.forEach { runCatching { it.runtime.ensureRunning() } }

    /** 导入备份后关闭 Mika:每个渠道停下监听,再停掉它的前台服务。 */
    fun stopAll(stopService: (Class<out Service>) -> Unit) = all.forEach {
        runCatching { it.runtime.stop() }
        runCatching { stopService(it.runtime.service) }
    }
}

/**
 * 渠道保活服务统一从这里拉起。Android 12+ 不允许后台拉起前台服务,会抛异常:
 * 这里接住交给 [onFailure](渠道据此把状态改成失败),不让异常冒到启动或设置页。
 */
fun Context.startChannelService(service: Class<out Service>, onFailure: (Throwable) -> Unit) {
    runCatching { startForegroundService(Intent(this, service)) }
        .onSuccess { if (it == null) onFailure(IllegalStateException("startForegroundService returned null")) }
        .onFailure(onFailure)
}
