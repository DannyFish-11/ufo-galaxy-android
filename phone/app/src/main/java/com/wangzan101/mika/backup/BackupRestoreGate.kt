package com.wangzan101.mika.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The backup that was just restored into this process, kept until the process ends.
 *
 * Providers, chats, projects and cached settings are read from disk once at startup and kept in memory.
 * Right after an import the files on disk already hold the restored data while the process still holds
 * the pre-import copy, so anything this process writes from here on lands on top of the restored files.
 * From the moment an import succeeds the UI therefore leaves only "Close Mika" as the way out
 * (see the completion dialog in MainActivity). A restart starts a new process without this marker and
 * everything is loaded from the restored files as usual.
 */
object BackupRestoreGate {
    private val _restored = MutableStateFlow<BackupManifest?>(null)

    /** The backup restored into this process; null while no import has succeeded. */
    val restored: StateFlow<BackupManifest?> = _restored.asStateFlow()

    internal fun markRestored(manifest: BackupManifest) {
        _restored.value = manifest
    }
}
