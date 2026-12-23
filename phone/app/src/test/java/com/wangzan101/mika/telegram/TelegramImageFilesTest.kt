package com.wangzan101.mika.telegram

import com.wangzan101.mika.cap.sandbox.JVM_GATE
import com.wangzan101.mika.channel.PreparedInboundImage
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.workspace.SandboxTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class TelegramImageFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val peer = ChannelPeer("telegram", "owner", "thread")
    private val smallPng = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(1024)
    private val firstFrame = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(64)
    /** A photo sent as a file: within Telegram's 20 MiB download limit, over read_file's 5 MiB image budget. */
    private val sixMiBJpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(6 * 1024 * 1024)
    private val gif = "GIF89a".toByteArray() + ByteArray(16)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun downloadedImagesArePreparedBeforeTheyEnterTheWorkspace() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val downloads = mapOf("big" to sixMiBJpeg, "anim" to gif)
        val prepared = mutableListOf<String>()
        val files = StoredTelegramImages(
            staging, { _, id -> downloads.getValue(id) }, { workspace }, JVM_GATE, SandboxTree(), { true }, { null },
            prepare = { bytes, extension ->
                prepared.add("${bytes.size}:$extension")
                if (extension == "gif") PreparedInboundImage(firstFrame, "jpg") else PreparedInboundImage(smallPng, "png")
            },
        )
        var stored = emptyList<SavedTelegramImage>()
        assertTrue(files.receive("token", peer, listOf(DownloadTelegramImage("big", "jpg"), DownloadTelegramImage("anim", "gif"))) { stored = it; true })
        assertEquals(listOf("${sixMiBJpeg.size}:jpg", "${gif.size}:gif"), prepared)
        assertEquals(listOf("/workspace/inbox/telegram-1.png", "/workspace/inbox/telegram-2.jpg"), stored.map { it.path })
        stored.zip(listOf(smallPng, firstFrame)).forEach { (image, bytes) ->
            assertArrayEquals(bytes, File(workspace, image.path.removePrefix("/workspace/")).readBytes())
            assertEquals(bytes.size.toLong(), image.bytes)
            assertEquals(sha256(bytes), image.sha256)
        }
        assertEquals(0, staging.listFiles()!!.size)
    }

    @Test fun undecodableImageFailsTheWholeBatchAndLeavesNoAttachment() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val downloads = mapOf("ok" to smallPng, "bad" to gif)
        val files = StoredTelegramImages(
            staging, { _, id -> downloads.getValue(id) }, { workspace }, JVM_GATE, SandboxTree(), { true }, { null },
            prepare = { bytes, extension ->
                if (extension == "gif") throw IOException("Cannot decode image")
                PreparedInboundImage(bytes, extension)
            },
        )
        val failure = runCatching {
            files.receive("token", peer, listOf(DownloadTelegramImage("ok", "png"), DownloadTelegramImage("bad", "gif"))) { fail("Must not launch a partial batch"); true }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(File(workspace, "inbox").exists())
        assertEquals(0, staging.listFiles()!!.size)
    }
}
