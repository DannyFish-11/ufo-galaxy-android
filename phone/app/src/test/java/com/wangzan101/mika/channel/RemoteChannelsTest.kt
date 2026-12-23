package com.wangzan101.mika.channel

import android.app.Service
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.telegram.TelegramService
import com.wangzan101.mika.wechat.WechatService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteChannelsTest {
    private class FakeChannel(override val id: String) : Channel {
        override val confirms = false
        override fun start(sink: ChannelInputSink) = AutoCloseable {}
        override suspend fun send(peer: ChannelPeer, delivery: Delivery) = SendOutcome.Delivered
    }

    private class FakeRuntime(
        id: String,
        override val service: Class<out Service>,
        override val remoteUnlock: Boolean = false,
        val allow: Boolean = true,
        val failStop: Boolean = false,
        val failStart: Boolean = false,
    ) : ChannelRuntime {
        override val channel = FakeChannel(id)
        override val titleRes = 0
        var stops = 0
        var starts = 0
        val unlockAsks = mutableListOf<ChannelPeer>()
        override fun canUnlock(peer: ChannelPeer): Boolean { unlockAsks += peer; return allow }
        override fun ensureRunning() { starts++; if (failStart) error("background start refused") }
        override fun stop() { stops++; if (failStop) error("stop failed") }
        override fun sync() = true
        override fun setEnabled(enabled: Boolean) = Unit
    }

    private val a = FakeRuntime("a", WechatService::class.java, remoteUnlock = true, failStop = true, failStart = true)
    private val b = FakeRuntime("b", TelegramService::class.java, remoteUnlock = true, allow = false)
    private val c = FakeRuntime("c", Service::class.java)
    private val created = mutableListOf<String>()
    private val registry = RemoteChannels(listOf(a, b, c).map { rt ->
        RemoteChannel(rt.channel.id) { created += rt.channel.id; rt }
    })

    @Test fun lookupByIdOnlyCreatesThatChannel() {
        assertSame(b.channel, registry.channelFor("b"))
        assertNull(registry.channelFor("local"))
        assertEquals(listOf("b"), created)
    }

    /** 能否解锁看渠道自己的声明,判定交给那个渠道复核;没声明或不认识的渠道返回 null。 */
    @Test fun unlockFollowsEachChannelsDeclaration() {
        val peer = ChannelPeer("a", "owner", "t")
        assertTrue(requireNotNull(registry.unlockCheck("a")).invoke(peer))
        assertFalse(requireNotNull(registry.unlockCheck("b")).invoke(peer.copy(channelId = "b")))
        assertNull(registry.unlockCheck("c"))
        assertNull(registry.unlockCheck("unknown"))
        assertEquals(listOf(peer), a.unlockAsks)
        assertTrue(c.unlockAsks.isEmpty())
    }

    /** 关闭 Mika:登记表里每个渠道都停下监听、停掉保活服务;一个出错不挡后面的。 */
    @Test fun stopAllStopsEveryRegisteredChannelAndItsService() {
        val stoppedServices = mutableListOf<Class<out Service>>()
        registry.stopAll { stoppedServices += it }
        assertEquals(listOf(1, 1, 1), listOf(a, b, c).map { it.stops })
        assertEquals(listOf(WechatService::class.java, TelegramService::class.java, Service::class.java), stoppedServices)
    }

    @Test fun ensureRunningReachesEveryChannelEvenIfOneFails() {
        registry.ensureRunning()
        assertEquals(listOf(1, 1, 1), listOf(a, b, c).map { it.starts })
    }
}
