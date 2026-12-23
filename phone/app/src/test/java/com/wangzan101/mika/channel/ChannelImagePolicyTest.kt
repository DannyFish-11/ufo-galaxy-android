package com.wangzan101.mika.channel

import com.wangzan101.mika.cap.sandbox.JVM_GATE
import com.wangzan101.mika.core.cap.discord.DiscordAttachment
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.cap.discord.DiscordReferencedMessage
import com.wangzan101.mika.core.cap.discord.DiscordUser
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.discord.StoredDiscordImages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** 四个渠道共用的收图规则和重连退避。 */
class ChannelImagePolicyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val peer = ChannelPeer("discord", "owner", "channel")
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + ByteArray(64)

    private fun images(workspace: File, downloads: Map<String, ByteArray>) = StoredDiscordImages(
        tmp.newFolder(), { workspace }, JVM_GATE, SandboxTree(), { url, _ -> downloads.getValue(url) }, { 1024L }, { true }, { null },
        prepare = { bytes, ext -> PreparedInboundImage(bytes, ext) },
    )

    private fun att(id: String, url: String) = DiscordAttachment(id, "$id.png", url = url, contentType = "image/png")

    @Test fun oneOversizedImageFailsTheWholeMessage() = runBlocking {
        val workspace = tmp.newFolder()
        val store = images(workspace, mapOf("ok" to png, "big" to ByteArray(4096)))
        val message = DiscordMessage("1", "channel", null, DiscordUser("owner", "owner"), "", listOf(att("a", "ok"), att("b", "big")))
        assertTrue(runCatching { store.saveIncoming(message, peer, 1024L) }.exceptionOrNull() is IOException)
        assertFalse(File(workspace, "inbox").exists())
    }

    @Test fun tooManyImagesFailTheWholeMessage() {
        assertTrue(runCatching { ChannelImagePolicy.checkCount(ChannelImagePolicy.MAX_IMAGES + 1) }.exceptionOrNull() is IOException)
        ChannelImagePolicy.checkCount(ChannelImagePolicy.MAX_IMAGES)
    }

    @Test fun replyWithoutImagesUsesTheQuotedMessageImages() = runBlocking {
        val workspace = tmp.newFolder()
        val store = images(workspace, mapOf("quoted" to png))
        val message = DiscordMessage("2", "channel", null, DiscordUser("owner", "owner"), "what is this",
            referencedMessage = DiscordReferencedMessage("1", "", attachments = listOf(att("q", "quoted"))))
        val saved = store.saveIncoming(message, peer, 1024L)
        assertEquals(1, saved.size)
    }

    @Test fun backoffDoublesUpToTheSharedCapAndResets() {
        val backoff = ChannelBackoff()
        val delays = List(8) { backoff.nextDelay() }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L, 30_000L), delays)
        backoff.reset()
        assertEquals(1_000L, backoff.nextDelay())
    }
}
