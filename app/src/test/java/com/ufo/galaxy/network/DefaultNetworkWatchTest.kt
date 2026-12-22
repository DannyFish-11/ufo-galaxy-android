package com.ufo.galaxy.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DefaultNetworkWatchTest {

    private var calls = 0
    private val watch = DefaultNetworkWatch { calls++ }

    @Test
    fun `换了网络才叫一声,同一个网络重复报不算`() {
        watch.available("wifi")
        assertEquals(1, calls)
        watch.available("wifi")
        assertEquals("同一个网络又报了一次", 1, calls)
        watch.available("cell")
        assertEquals("Wi-Fi 切到流量", 2, calls)
    }

    @Test
    fun `断了又回到同一个网络也要叫`() {
        watch.available("wifi")
        watch.lost("wifi")
        watch.available("wifi")
        assertEquals(2, calls)
    }

    @Test
    fun `已经切走的旧网络报丢失,不影响现在的`() {
        watch.available("wifi")
        watch.available("cell")
        watch.lost("wifi")
        watch.available("cell")
        assertEquals(2, calls)
    }

    @Test
    fun `连接服务真的接上了它`() {
        val path = "src/main/java/com/ufo/galaxy/service/GalaxyConnectionService.kt"
        val src = listOf(File(path), File("app/$path")).first { it.isFile }.readText()
        assertTrue(src.contains("DefaultNetworkWatch { webSocketClient.notifyNetworkAvailable() }"))
        assertTrue(src.contains("networkWatch.start(this)") && src.contains("networkWatch.stop(this)"))
    }
}
