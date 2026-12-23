package com.wangzan101.mika.cap.phone.shell

internal const val DEVICE_FILE_POLICY_PROTOCOL = 2

/** A filename that stays inside Download: one path component, never a traversal or control sequence. */
internal fun validDeviceFileName(name: String?): Boolean = name != null && name.length in 1..255 &&
    name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.code < 32 }

/** The caller can supply a single filename. Only the helper chooses the directory. */
internal class DeviceFilePolicy(user: Int, val enabled: Boolean) {
    val root = "/storage/emulated/$user/Download"

    fun allows(name: String, regular: Boolean): Boolean = enabled && regular && validDeviceFileName(name)
}

/** What the helper's policy acknowledgement means for this call; anything unexpected fails closed. */
internal enum class DeviceFilePolicySync {
    Synced, Unsynced, Incompatible;

    companion object {
        fun classify(protocol: Int?, status: String?, session: String?, revision: Long?,
                     expectedSession: String, expectedRevision: Long, enabled: Boolean,
        ): DeviceFilePolicySync = when {
            protocol != DEVICE_FILE_POLICY_PROTOCOL -> Incompatible
            status != "ok" || !enabled || session != expectedSession || revision != expectedRevision -> Unsynced
            else -> Synced
        }
    }
}
