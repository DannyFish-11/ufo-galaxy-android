package com.wangzan101.mika.slack

import com.wangzan101.mika.cap.sandbox.JVM_GATE
import com.wangzan101.mika.channel.PreparedInboundImage
import com.wangzan101.mika.core.cap.slack.SlackFile
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.workspace.SandboxTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SlackImageFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val peer = ChannelPeer("slack", "owner", "channel")
    private val limit = 20L shl 20
    private val smallPng = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(1024)
    private val firstFrame = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(64)
    private val sixMiBJpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(6 * 1024 * 1024)
    private val gif = "GIF89a".toByteArray() + ByteArray(16)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun message(vararg files: SlackFile) =
        SlackMessage("Ev1", "channel", "im", "owner", files = files.toList())

    @Test fun savedImagesCarryThePreparedBytesAndExtension() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val downloads = mapOf("https://files.test/anim" to gif, "https://files.test/img" to sixMiBJpeg)
        val prepared = mutableListOf<String>()
        val images = StoredSlackImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { _, url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, extension ->
                prepared.add("${bytes.size}:$extension")
                if (extension == "gif") PreparedInboundImage(firstFrame, "png") else PreparedInboundImage(smallPng, "jpg")
            },
        )
        val saved = images.saveIncoming(
            "token",
            message(
                SlackFile("F1", "anim.gif", "image/gif", 16, "https://files.test/anim"),
                SlackFile("F2", "IMG_4032.jpg", "image/jpeg", sixMiBJpeg.size.toLong(), "https://files.test/img"),
            ),
            peer, limit,
        )
        assertEquals(listOf("${gif.size}:gif", "${sixMiBJpeg.size}:jpg"), prepared)
        assertEquals(listOf("/workspace/inbox/slack_F1_anim.png", "/workspace/inbox/slack_F2_IMG_4032.jpg"), saved.map { it.workspacePath })
        saved.zip(listOf(firstFrame, smallPng)).forEach { (image, bytes) ->
            assertArrayEquals(bytes, File(workspace, image.workspacePath.removePrefix("/workspace/")).readBytes())
            assertEquals(bytes.size.toLong(), image.bytes)
        }
        assertEquals(0, staging.listFiles()!!.size)
    }

    @Test fun longNamesWithTheSameTailInOneMessageAreBothKept() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val first = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 1.toByte() }
        val second = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 2.toByte() }
        val downloads = mapOf("https://files.test/one" to first, "https://files.test/two" to second)
        // 清洗后 84 字符、后 64 字符相同;截断整串会丢掉 f.id 前缀,两张图落到同一暂存文件名。
        val longName = "a".repeat(80) + ".png"
        val images = StoredSlackImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { _, url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, _ -> PreparedInboundImage(bytes, "png") },
        )
        val saved = images.saveIncoming(
            "token",
            message(
                SlackFile("F1", longName, "image/png", first.size.toLong(), "https://files.test/one"),
                SlackFile("F2", longName, "image/png", second.size.toLong(), "https://files.test/two"),
            ),
            peer, limit,
        )
        assertEquals(
            listOf(
                "/workspace/inbox/slack_F1_${"a".repeat(57)}.png",
                "/workspace/inbox/slack_F2_${"a".repeat(57)}.png",
            ),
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

    @Test fun repeatedFileIdsInOneMessageAreBothKept() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val first = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 1.toByte() }
        val second = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 2.toByte() }
        val downloads = mapOf("https://files.test/one" to first, "https://files.test/two" to second)
        val images = StoredSlackImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { _, url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, _ -> PreparedInboundImage(bytes, "png") },
        )
        val saved = images.saveIncoming(
            "token",
            message(
                SlackFile("F1", "image.png", "image/png", first.size.toLong(), "https://files.test/one"),
                SlackFile("F1", "image.png", "image/png", second.size.toLong(), "https://files.test/two"),
            ),
            peer, limit,
        )
        assertEquals(
            listOf("/workspace/inbox/slack_F1_image.png", "/workspace/inbox/slack_F1_image (2).png"),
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

    @Test fun veryLongFileIdStillImports() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val content = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(128) { 7.toByte() }
        val downloads = mapOf("https://files.test/long" to content)
        val longId = "F".repeat(250)
        val images = StoredSlackImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { _, url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, _ -> PreparedInboundImage(bytes, "png") },
        )
        val saved = images.saveIncoming(
            "token",
            message(SlackFile(longId, "image.png", "image/png", content.size.toLong(), "https://files.test/long")),
            peer, limit,
        )
        assertEquals("/workspace/inbox/slack_${"F".repeat(32)}_image.png", saved.single().workspacePath)
        assertArrayEquals(content, File(workspace, saved.single().workspacePath.removePrefix("/workspace/")).readBytes())
        assertTrue(File(workspace, "inbox").listFiles()!!.all { it.name.toByteArray(Charsets.UTF_8).size <= 255 })
        assertEquals(0, staging.listFiles()!!.size)
    }

    @Test fun undecodableImageFailsTheWholeBatchAndLeavesNoAttachment() = runBlocking {
        val workspace = tmp.newFolder()
        val staging = tmp.newFolder()
        val downloads = mapOf("https://files.test/ok" to smallPng, "https://files.test/bad" to gif)
        val images = StoredSlackImages(
            staging, { workspace }, JVM_GATE, SandboxTree(), { _, url, _ -> downloads.getValue(url) }, { limit }, { true }, { null },
            prepare = { bytes, extension ->
                if (extension == "gif") throw IOException("Cannot decode image")
                PreparedInboundImage(bytes, extension)
            },
        )
        val failure = runCatching {
            images.saveIncoming(
                "token",
                message(SlackFile("F1", "ok.png", "image/png", smallPng.size.toLong(), "https://files.test/ok"),
                    SlackFile("F2", "bad.gif", "image/gif", 16, "https://files.test/bad")),
                peer, limit,
            )
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(File(workspace, "inbox").exists())
        assertEquals(0, staging.listFiles()!!.size)
    }
}
