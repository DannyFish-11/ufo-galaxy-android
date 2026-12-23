package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.workspace.SandboxError
import java.io.IOException

/**
 * SAF has no cross-provider atomic replace. Verify the write by reading it back; on any failure,
 * try to restore the previous bytes (or delete a newly created file) and report the real outcome.
 */
internal fun commitVerifiedWrite(
    old: ByteArray?,
    bytes: ByteArray,
    check: () -> Unit,
    write: (ByteArray) -> Unit,
    read: () -> ByteArray,
    delete: () -> Unit,
): ByteArray {
    try {
        check()
        write(bytes)
        if (!read().contentEquals(bytes)) throw IOException("Read-back mismatch")
    } catch (_: Exception) {
        val restored = try {
            if (old == null) {
                delete()
                true
            } else {
                write(old)
                read().contentEquals(old)
            }
        } catch (_: Exception) {
            false
        }
        throw SandboxError(
            "folder_write_failed",
            if (restored) "Saving failed; the previous contents were preserved."
            else "Saving failed and the file may have changed. Read it before trying again.",
            true,
        )
    }
    return bytes
}
