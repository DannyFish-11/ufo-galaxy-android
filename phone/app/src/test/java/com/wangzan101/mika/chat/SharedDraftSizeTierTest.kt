package com.wangzan101.mika.chat

import com.wangzan101.mika.cap.sandbox.AttachmentFailureReason
import com.wangzan101.mika.cap.sandbox.Attachments
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class SharedDraftSizeTierTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun largeFile(file: File): File = file.also {
        it.parentFile?.mkdirs()
        RandomAccessFile(it, "rw").use { out -> out.setLength(300L shl 20) }
    }

    /** 以前把上传上限调高时存下的大草稿(比现在的上限大),重启后照样读得回来、还能再存。 */
    @Test fun largeDraftSurvivesRestartAboveTheCurrentLimit() {
        val directory = tmp.newFolder()
        val store = SharedDraftStore(directory)
        val file = largeFile(store.attachmentFile("large.bin")!!)
        assertTrue(file.length() > Attachments.MAX_BYTES)
        val draft = SharedDraft("conversation", "analyze", listOf(
            SharedDraftAttachment(file.name, file.name, file.length(), photo = false),
        ))
        assertTrue(store.save(draft))
        assertEquals(draft, SharedDraftStore(directory).read())

        val restored = SharedDraftStore(directory)
        restored.cleanup()
        assertEquals(draft, restored.read())
        assertTrue(file.exists())
        assertTrue(restored.save(draft.copy(text = "edited")))
    }

    @Test fun copyUsesTheGivenLimitAndCleansUpIfTheImportExceedsIt() = runTest {
        val directory = tmp.newFolder()
        val source = largeFile(File(directory, "source.bin"))
        val temporary = File(directory, "copy.tmp")
        val destination = File(directory, "copy.bin")
        val size = source.inputStream().use {
            SharedDraftCopy.copy(it, temporary, destination, maxBytes = 1024L shl 20) { 10L shl 30 }
        }
        assertEquals(source.length(), size)
        assertEquals(size, destination.length())
        val failedDestination = File(directory, "rejected.bin")
        val error = runCatching {
            source.inputStream().use {
                SharedDraftCopy.copy(it, temporary, failedDestination, maxBytes = Attachments.MAX_BYTES) { 10L shl 30 }
            }
        }.exceptionOrNull()
        assertEquals(AttachmentFailureReason.TOO_LARGE, (error as? SharedDraftCopyException)?.reason)
        assertFalse(temporary.exists())
        assertFalse(failedDestination.exists())
    }
}
