package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MessagingChannelsScreenTest {

    @Test
    fun navigationParentsPlaceChannelsUnderMessagingHub() {
        assertEquals(SettingsPage.Home, SettingsPage.MessagingChannels.parent())
        assertEquals(1, SettingsPage.MessagingChannels.depth())

        for (page in listOf(SettingsPage.Wechat, SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack)) {
            assertEquals(SettingsPage.MessagingChannels, page.parent())
            assertEquals(2, page.depth())
        }
    }

    @Test
    fun countConnectedChannelsCountsOnlyActiveConnections() {
        assertEquals(0, countConnectedChannels(false, false, false, false))
        assertEquals(1, countConnectedChannels(true, false, false, false))
        assertEquals(2, countConnectedChannels(false, true, false, true))
        assertEquals(4, countConnectedChannels(true, true, true, true))
    }
}
