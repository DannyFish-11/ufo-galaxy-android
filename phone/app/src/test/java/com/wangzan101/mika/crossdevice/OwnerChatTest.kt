package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.shared.protocol.DeviceSelfDescription
import com.wangzan101.mika.core.cap.channel.ChannelOwnerPort
import com.wangzan101.mika.core.cap.channel.ChannelOwnerResult
import com.wangzan101.mika.core.cap.channel.ChannelOwnerResult.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerChatTest {
    private var bound = listOf("wechat", "telegram")
    private var ends = ChannelOwnerResult(Status.Delivered, "Sent via wechat.")
    private val sent = mutableListOf<Pair<String, String?>>()
    private val chat = OwnerChat {
        object : ChannelOwnerPort {
            override fun channels() = bound
            override suspend fun send(text: String, channel: String?) = ends.also { sent += text to channel }
        }
    }

    private fun send(text: String, channel: String? = null) =
        runBlocking { chat.send(buildJsonObject { put("text", text); channel?.let { put("channel", it) } }) }

    @Test fun `the action is told only while a messenger is bound, and names the bound ones`() {
        val action = checkNotNull(chat.action())
        assertEquals(DeviceSelfDescription.Effect.NOTIFY, action.effect)
        assertTrue(action.description.length <= DeviceSelfDescription.MAX_DESCRIPTION)
        assertTrue(""""enum":["wechat","telegram"]""" in action.params.toString())
        bound = emptyList()
        assertNull(chat.action())
    }

    @Test fun `the words go to the default chat or the one the user named`() {
        assertEquals("""{"status":"delivered","note":"Sent via wechat."}""", send("done").toString())
        send("done", "telegram")
        assertEquals(listOf("done" to null, "done" to "telegram"), sent)
    }

    @Test fun `an unconfirmed send is told as it is so nobody sends it twice, a failed one is an error`() {
        ends = ChannelOwnerResult(Status.Uncertain, "not confirmed")
        assertEquals("""{"status":"uncertain","note":"not confirmed"}""", send("done").toString())
        ends = ChannelOwnerResult(Status.Failed, "refused")
        assertEquals("refused", assertThrows(IllegalStateException::class.java) { send("done") }.message)
        assertThrows(IllegalArgumentException::class.java) { send("  ") }
    }
}
