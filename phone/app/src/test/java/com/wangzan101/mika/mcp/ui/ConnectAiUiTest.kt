package com.wangzan101.mika.mcp.ui

import com.wangzan101.mika.core.remote.RelayState
import com.wangzan101.mika.core.remote.TailscaleNode
import com.wangzan101.mika.mcp.McpServerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/** 「让 AI 用 Mika」主页顶上那张卡说什么、「填配置」用哪个地址:远程优先,远程没开才看身边的路。 */
class ConnectAiUiTest {
    private val off = ConnectAiUi(McpServerState.Off, usb = false, wifi = false, port = 8765)
    private val ready = off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Ready("https://m.ts.net", "me"), publicBase = "https://m.ts.net")

    @Test fun nothingOnAsksToTurnOnRemote() = assertEquals(ConnectHero.Off, off.hero)

    @Test fun remoteReadyWinsOverEverythingNearby() {
        val ui = ready.copy(usb = true, server = McpServerState.Failed("busy"))
        assertEquals(ConnectHero.Ready("https://m.ts.net/mcp", "me"), ui.hero)
        assertEquals("https://m.ts.net/mcp", ui.configUrl)
    }

    @Test fun tailscaleStepsShowUntilReady() {
        val on = off.copy(tailscaleOn = true)
        assertEquals(ConnectHero.Starting, on.hero)
        assertEquals(ConnectHero.Login("https://l"), on.copy(tailscale = TailscaleNode.State.Login("https://l")).hero)
        assertEquals(ConnectHero.Funnel("me", "https://f"), on.copy(tailscale = TailscaleNode.State.Funnel("https://f", "me")).hero)
        assertEquals(ConnectHero.TailscaleFailed, on.copy(tailscale = TailscaleNode.State.Failed("x")).hero)
        // 公网地址还在但已退出:不算就绪
        assertNull(ready.copy(tailscaleOn = false).remoteMcp)
    }

    @Test fun gatewayCountsOnlyWhenPairedAndOn() {
        val gw = off.copy(tailscaleMode = false, publicBase = "https://relay.example/")
        assertEquals(ConnectHero.Off, gw.copy(relayEnabled = true).hero)
        assertEquals(ConnectHero.Gateway(RelayState.Offline), gw.copy(relayPaired = true, relayEnabled = true, relayState = RelayState.Offline).hero)
        assertEquals(ConnectHero.Ready("https://relay.example/mcp", null),
            gw.copy(relayPaired = true, relayEnabled = true, relayState = RelayState.Online).hero)
    }

    @Test fun nearbyOnlyShowsItsAddressOnceListening() {
        assertEquals(ConnectHero.Local(null), off.copy(usb = true).hero)
        assertEquals(ConnectHero.Local("http://127.0.0.1:8765/mcp"), off.copy(usb = true, server = McpServerState.Listening(8765)).hero)
        val wifi = off.copy(wifi = true, server = McpServerState.Listening(8765), addresses = listOf("192.168.1.2"))
        assertEquals(ConnectHero.Local("http://192.168.1.2:8765/mcp"), wifi.hero)
        assertEquals(ConnectHero.LocalFailed("busy"), off.copy(usb = true, server = McpServerState.Failed("busy")).hero)
    }

    @Test fun configNeedsRemoteOrWifi() {
        assertNull(off.copy(usb = true, server = McpServerState.Listening(8765)).configUrl)
        assertEquals("http://192.168.1.2:8765/mcp", off.copy(wifi = true, addresses = listOf("192.168.1.2")).configUrl)
    }

    // 「发一段话」复制出去的说明:远程就绪时带地址;没开远程时只有令牌(开了 Wi-Fi 也只给令牌),标签不能说地址也在里面
    @Test fun theSetupMessageOnlyCarriesAnAddressOnceRemoteIsReady() {
        assertTrue(ready.setupMessageHasAddress)
        assertFalse(off.setupMessageHasAddress)
        assertFalse(off.copy(wifi = true, server = McpServerState.Listening(8765), addresses = listOf("192.168.1.2")).setupMessageHasAddress)
        assertFalse(ready.copy(tailscaleOn = false).setupMessageHasAddress)
    }
}
