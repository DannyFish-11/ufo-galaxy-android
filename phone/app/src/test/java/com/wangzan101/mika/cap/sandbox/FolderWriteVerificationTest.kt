package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.workspace.SandboxError
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class FolderWriteVerificationTest {
    @Test fun successfulWriteReturnsVerifiedBytes() {
        var stored = "old".toByteArray()
        val result = commitVerifiedWrite(
            old = stored, bytes = "new".toByteArray(), check = {},
            write = { stored = it.copyOf() }, read = { stored }, delete = { error("unused") },
        )
        assertArrayEquals("new".toByteArray(), result)
        assertArrayEquals("new".toByteArray(), stored)
    }

    @Test fun readBackMismatchRestoresThePreviousContents() {
        var stored = "old".toByteArray()
        var writes = 0
        val error = assertThrows(SandboxError::class.java) {
            commitVerifiedWrite(
                old = stored, bytes = "new".toByteArray(), check = {},
                write = { writes++; stored = if (writes == 1) "corrupt".toByteArray() else it.copyOf() },
                read = { stored }, delete = { error("unused") },
            )
        }
        assertEquals("folder_write_failed", error.code)
        assertTrue(error.message!!.contains("preserved"))
        assertArrayEquals("old".toByteArray(), stored)
        assertEquals(2, writes)
    }

    @Test fun failedNewFileIsDeletedBeforeReporting() {
        var stored: ByteArray? = null
        var deleted = false
        val error = assertThrows(SandboxError::class.java) {
            commitVerifiedWrite(
                old = null, bytes = "new".toByteArray(), check = {},
                write = { stored = "corrupt".toByteArray() }, read = { stored ?: byteArrayOf() },
                delete = { stored = null; deleted = true },
            )
        }
        assertEquals("folder_write_failed", error.code)
        assertTrue(error.message!!.contains("preserved"))
        assertTrue(deleted)
        assertNull(stored)
    }

    @Test fun failedRollbackReportsThatTheFileMayHaveChanged() {
        var stored = "old".toByteArray()
        var writes = 0
        val error = assertThrows(SandboxError::class.java) {
            commitVerifiedWrite(
                old = stored, bytes = "new".toByteArray(), check = {},
                write = {
                    writes++
                    if (writes == 1) stored = "corrupt".toByteArray() else throw IOException("restore failed")
                },
                read = { stored }, delete = { error("unused") },
            )
        }
        assertEquals("folder_write_failed", error.code)
        assertTrue(error.message!!.contains("may have changed"))
    }

    @Test fun nameCheckFailureStillAttemptsRollback() {
        var old = "old".toByteArray()
        val error = assertThrows(SandboxError::class.java) {
            commitVerifiedWrite(
                old = old, bytes = "new".toByteArray(),
                check = { throw SandboxError("folder_name_changed", "renamed", true) },
                write = { old = it.copyOf() }, read = { old }, delete = { error("unused") },
            )
        }
        assertEquals("folder_write_failed", error.code)
        assertTrue(error.message!!.contains("preserved"))
        assertArrayEquals("old".toByteArray(), old)
    }
}
