package com.ufo.galaxy.network

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSocketsTest {
    private val pinned = mutableListOf<String?>()

    @After fun reset() { LanSockets.pin = null }

    private fun dial(address: String) = LanSockets.createSocket().use {
        runCatching { it.connect(InetSocketAddress(address, 9), 50) }
    }

    @Test fun `only addresses of the local network are pinned to the wifi`() {
        LanSockets.pin = { address, _ -> pinned += address.hostAddress }
        listOf("192.168.1.20", "100.64.0.9", "8.8.8.8").forEach(::dial)
        assertEquals(listOf<String?>("192.168.1.20"), pinned)
    }

    @Test fun `it still connects when nothing can be pinned`() {
        LanSockets.pin = { _, _ -> error("VPN lockdown") }
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            LanSockets.createSocket(InetAddress.getLoopbackAddress(), server.localPort).use { assertTrue(it.isConnected) }
        }
    }
}
