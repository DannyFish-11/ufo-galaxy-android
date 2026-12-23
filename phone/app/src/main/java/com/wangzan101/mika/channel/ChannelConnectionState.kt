package com.wangzan101.mika.channel

/** 远程渠道(微信、Telegram、Discord、Slack)的连接状态,由 [ChannelLinkRuntime] 维护,设置页按它显示。 */
sealed interface ChannelConnectionState {
    data object Off : ChannelConnectionState
    /** 没绑定,或凭证被撤销/作废:要重新绑定才能再收消息。 */
    data object NeedsBinding : ChannelConnectionState
    data object Connecting : ChannelConnectionState
    data object Connected : ChannelConnectionState
    data class Failed(val message: String) : ChannelConnectionState
}
