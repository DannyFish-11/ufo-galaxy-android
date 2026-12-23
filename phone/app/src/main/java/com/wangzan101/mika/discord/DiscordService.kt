package com.wangzan101.mika.discord

import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelKeepAliveService

/** 只保活 Discord 网关长连接;任务仍在 TaskService 里跑。启停规则见 [ChannelKeepAliveService]。 */
class DiscordService : ChannelKeepAliveService() {
    override val channelId = DiscordChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = R.string.discord_title
    override val bodyRes = R.string.discord_notif_body
    override val turnOffRes = R.string.discord_notif_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.wangzan101.mika.discord.TURN_OFF"
        /** 和 McpService(30_001)、ChatGptSignInService(30_002)、WechatService(30_003)、TelegramService(30_004)错开。 */
        internal const val NOTIFICATION_ID = 30_005
    }
}
