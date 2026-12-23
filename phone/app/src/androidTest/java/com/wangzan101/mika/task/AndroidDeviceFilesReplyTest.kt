package com.wangzan101.mika.task

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.workspace.SandboxError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidDeviceFilesReplyTest {
    @Test
    fun malformedHelperBundlesAreRejectedOrSanitized() {
        for (reply in listOf(
            Bundle(),
            Bundle().apply { putLongArray("sizes", longArrayOf(1)) },
        )) {
            val error = assertThrows(SandboxError::class.java) { parseDownloadReply(reply) }
            assertEquals("helper_error", error.code)
        }

        val malformed = Bundle().apply {
            putStringArrayList("names", arrayListOf("ok.txt", "../bad", "dir/x", "also.txt"))
            putLongArray("sizes", longArrayOf(1, 2, 3, 4, 5))
            putLongArray("modified", longArrayOf(-1, 1))
        }
        val entries = parseDownloadReply(malformed)
        assertEquals(listOf("ok.txt", "also.txt"), entries.map { it.name })
        assertEquals(listOf(1L, 4L), entries.map { it.size })
        assertNull(entries[0].modifiedAt)
        assertNull(entries[1].modifiedAt)
    }
}
