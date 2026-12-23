package com.wangzan101.mika.discord

import com.wangzan101.mika.cap.sandbox.JVM_GATE
import com.wangzan101.mika.channel.PreparedInboundImage
import com.wangzan101.mika.core.cap.discord.DiscordAttachment
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.cap.discord.DiscordUser
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.workspace.SandboxTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DiscordImageFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val peer = ChannelPeer("discord", "owner", "channel")
    private val limit = 20L shl 20
    private val smallPng = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(1024)
    private val firstFrame = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(64)
    private val sixMiBJpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(6 * 1024 * 1024)
    private val gif = "GIF89a".toByteArray() + ByteArray(16)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun message(vararg attachments: DiscordAttachment) =
        DiscordMessage("9007199254740993", "channel", null, DiscordUser("owner", "owner"), "look at these", attachments.toList())

    @Test fun savedImagesCarryThePreparedBytesAndExtension() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val downloads = mapOf("https://cdn.test/anim.gif" to gif, "https://cdn.test/IMG.jpg" to sixMiBJpeg)
        val prepared = mutableListOf<String>()
        val images = StoredDiscordImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, extension ->
                prepared.add("${bytes.size}:$extension")
                if (extension == "gif") PreparedInboundImage(firstFrame, "png") else PreparedInboundImage(smallPng, "jpg")
            },
        )
        val saved = images.saveIncoming(
            message(
                DiscordAttachment("1", "anim.gif", url = "https://cdn.test/anim.gif", contentType = "image/gif"),
                DiscordAttachment("2", "IMG_4032.jpg", url = "https://cdn.test/IMG.jpg", contentType = "image/jpeg"),
            ),
            peer, limit,
        )
        assertEquals(listOf("${gif.size}:gif", "${sixMiBJpeg.size}:jpg"), prepared)
        assertEquals(
            listOf("/workspace/inbox/discord_9007199254740993_anim.png", "/workspace/inbox/discord_9007199254740993_IMG_4032.jpg"),
            saved.map { it.workspacePath },
        )
        saved.zip(listOf(firstFrame, smallPng)).forEach { (image, bytes) ->
            assertArrayEquals(bytes, File(workspace, image.workspacePath.removePrefix("/workspace/")).readBytes())
            assertEquals(bytes.size.toLong(), image.bytes)
        }
        assertEquals(0, staging.listFiles()!!.size)
    }

    @Test fun sameNamedImagesInOneMessageAreBothKept() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val first = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 1.toByte() }
        val second = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 2.toByte() }
        val downloads = mapOf("https://cdn.test/one" to first, "https://cdn.test/two" to second)
        val images = StoredDiscordImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, _ -> PreparedInboundImage(bytes, "png") },
        )
        val saved = images.saveIncoming(
            message(
                DiscordAttachment("1", "image.png", url = "https://cdn.test/one", contentType = "image/png"),
                DiscordAttachment("2", "image.png", url = "https://cdn.test/two", contentType = "image/png"),
            ),
            peer, limit,
        )
        assertEquals(
            listOf("/workspace/inbox/discord_9007199254740993_image.png", "/workspace/inbox/discord_9007199254740993_image (2).png"),
            saved.map { it.workspacePath },
        )
        saved.zip(listOf(first, second)).forEach { (image, expected) ->
            assertArrayEquals(expected, File(workspace, image.workspacePath.removePrefix("/workspace/")).readBytes())
            assertEquals(expected.size.toLong(), image.bytes)
        }
        val onDisk = saved.map { File(workspace, it.workspacePath.removePrefix("/workspace/")).readBytes() }
        assertFalse(onDisk[0].contentEquals(onDisk[1]))
        assertEquals(0, staging.listFiles()!!.size)
    }

    @Test fun unsafeMessageIdCannotEscapeTheStagingDirectory() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val content = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 5.toByte() }
        val message = DiscordMessage(
            "../../" + "9".repeat(300), "channel", null, DiscordUser("owner", "owner"), "look at this",
            listOf(DiscordAttachment("1", "image.png", url = "https://cdn.test/one", contentType = "image/png")),
        )
        val images = StoredDiscordImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { _, _ -> content }, { limit }, { true }, { null },
            prepare = { bytes, _ -> PreparedInboundImage(bytes, "png") },
        )
        val saved = images.saveIncoming(message, peer, limit)
        val name = saved.single().workspacePath.removePrefix("/workspace/inbox/")
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
        assertArrayEquals(content, File(workspace, saved.single().workspacePath.removePrefix("/workspace/")).readBytes())
        assertEquals(0, staging.listFiles()!!.size)
    }

    @Test fun imageTypeComesFromTheFilenameWhenTheContentTypeIsMissing() = runBlocking {
        val workspace = tmp.newFolder()
        val downloads = mapOf("https://cdn.test/photo" to gif)
        var asked = ""
        val images = StoredDiscordImages(
            tmp.newFolder(), { workspace }, JVM_GATE, SandboxTree(), { url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, extension -> asked = extension; PreparedInboundImage(firstFrame, "jpg") },
        )
        val saved = images.saveIncoming(message(DiscordAttachment("1", "photo.GIF", url = "https://cdn.test/photo")), peer, limit)
        assertEquals("gif", asked)
        assertEquals("/workspace/inbox/discord_9007199254740993_photo.jpg", saved.single().workspacePath)
    }

    @Test fun undecodableImageFailsTheWholeBatchAndLeavesNoAttachment() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val downloads = mapOf("https://cdn.test/ok.png" to smallPng, "https://cdn.test/bad.gif" to gif)
        val images = StoredDiscordImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, extension ->
                if (extension == "gif") throw IOException("Cannot decode image")
                PreparedInboundImage(bytes, extension)
            },
        )
        val failure = runCatching {
            images.saveIncoming(
                message(
                    DiscordAttachment("1", "ok.png", url = "https://cdn.test/ok.png", contentType = "image/png"),
                    DiscordAttachment("2", "bad.gif", url = "https://cdn.test/bad.gif", contentType = "image/gif"),
                ),
                peer, limit,
            )
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(File(workspace, "inbox").exists())
        assertEquals(0, staging.listFiles()!!.size)
    }
}
