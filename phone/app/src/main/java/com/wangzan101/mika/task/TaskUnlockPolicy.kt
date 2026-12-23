package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.RunOrigin

/**
 * 开跑时决定这个任务锁屏时能不能自己解锁:定时任务总能;界面任务、电脑和网页版 AI 交来的任务(MCP)、
 * 聊天软件交来的任务都跟着「手机操作 › 锁屏时 › 亮屏和解锁」这一个开关([unlockEnabled])。实际解锁时仍重新读取。
 * 子任务永远拿不到解锁授权。
 *
 * 渠道任务另要渠道认得这个人:[channelUnlock] 按渠道 id 返回该渠道复核 peer 的判定(只认绑定的本人在私聊里),
 * 渠道不支持解锁(或不认识)时返回 null。不按渠道 id 逐个写死。
 */
internal fun taskUnlockAuthorization(
    origin: RunOrigin,
    peer: ChannelPeer?,
    unlockEnabled: () -> Boolean = { false },
    channelUnlock: (channelId: String) -> ((ChannelPeer) -> Boolean)?,
): (() -> Boolean)? = when {
    origin == RunOrigin.Trigger -> ({ true })
    origin == RunOrigin.Channel -> peer?.takeIf { unlockEnabled() }?.let { p ->
        channelUnlock(p.channelId)?.takeIf { it(p) }?.let { canUnlock -> { unlockEnabled() && canUnlock(p) } }
    }
    (origin == RunOrigin.Ui || origin == RunOrigin.Mcp) && unlockEnabled() -> ({ unlockEnabled() })
    else -> null
}
