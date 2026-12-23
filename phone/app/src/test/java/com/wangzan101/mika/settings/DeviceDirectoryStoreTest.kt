package com.wangzan101.mika.settings

import com.wangzan101.mika.core.cap.sandbox.FolderFiles
import com.wangzan101.mika.core.workspace.SandboxError
import com.wangzan101.mika.settings.DeviceDirectoryStore.WriteAccess
import org.junit.Assert.*
import org.junit.Test

class DeviceDirectoryStoreTest {
    @Test fun forgettingOneGrantClearsItsDescriptionAndRestrictionTogether() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val store = DeviceDirectoryStore(prefs)
        val removed = "/folders/docs"
        val kept = "/folders/docs2"
        for (path in listOf(removed, kept)) {
            store.updateDescription(path, "Notes")
            store.setWriteEnabled(path, false)
        }
        prefs.registerOnSharedPreferenceChangeListener { _, _ ->
            assertEquals("", store.description(removed))
            assertTrue(store.writeAccess(removed, true, true).writable)
        }
        store.forgetFolder(removed)
        assertEquals(setOf(kept, "$kept/readOnly"), prefs.getAll().keys)
        assertEquals("Notes", store.description(kept))
        assertFalse(store.writeAccess(kept, true, true).writable)
    }

    @Test fun folderWriteSwitchAppliesImmediatelyToExistingTasksAndOnlyThatGrant() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val settings = DeviceDirectoryStore(prefs)
        val task = DeviceDirectoryStore(prefs)
        val root = "/folders/docs"
        fun access() = task.writeAccess("$root/sub/notes.md", writeGranted = true, supportsCreate = true)

        assertTrue(access().writable)
        settings.setWriteEnabled(root, false)
        assertEquals(WriteAccess.ReadOnly, access())
        assertEquals("folder_access_denied", assertThrows(SandboxError::class.java) { access().requireWritable() }.code)
        assertTrue(task.writeAccess("/folders/docs2", true, true).writable)
        assertFalse(DeviceDirectoryStore(prefs).writeAccess(root, true, true).writable)

        settings.setWriteEnabled(root, true)
        assertTrue(access().writable)
        access().requireWritable()
    }

    @Test fun restoringWriteAccessCannotOverrideTheProviderOrDownload() {
        val store = DeviceDirectoryStore(FeatureFlagsCapsuleTest.MemoryPrefs())
        val root = "/folders/cloud"
        store.setWriteEnabled(root, false)
        store.setWriteEnabled(root, true)
        for (access in listOf(
            store.writeAccess(root, writeGranted = false, supportsCreate = true),
            store.writeAccess(root, writeGranted = true, supportsCreate = false),
            store.writeAccess(FolderFiles.DOWNLOAD, true, true),
        )) {
            assertEquals(WriteAccess.ProviderReadOnly, access)
            assertFalse(access.writable)
            assertThrows(SandboxError::class.java) { access.requireWritable() }
        }
        assertThrows(IllegalArgumentException::class.java) { store.setWriteEnabled(FolderFiles.DOWNLOAD, true) }
        assertThrows(IllegalArgumentException::class.java) { store.setWriteEnabled("$root/child", true) }
    }

    @Test fun descriptionsAreSharedByStableIdentifierAndSurviveDownloadToggle() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val task = DeviceDirectoryStore(prefs)
        val settings = DeviceDirectoryStore(prefs)
        val paths = listOf("/folders/internal", "/folders/sd", "/folders/cloud", "/folders/download")
        paths.forEach { settings.updateDescription(it, "Notes in $it") }
        assertFalse(task.download().enabled)
        settings.setDownload(true)
        assertTrue(task.download().enabled)
        task.setDownload(false)
        paths.forEach {
            assertEquals("Notes in $it", task.description(it))
            task.updateDescription(it, "")
            assertEquals("", settings.description(it))
        }
        assertEquals(2L, settings.download().revision)
    }

    @Test fun oldShellGrantsAndCorruptLegacyJsonNeverEnableDownload() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        for (old in listOf("{", """[{"path":"/sdcard/Download","allowed":true}]""")) {
            prefs.edit().putString("directories", old).apply()
            assertFalse(DeviceDirectoryStore(prefs).download().enabled)
        }
    }

    @Test fun legacyPathSettingsAreIgnoredOnUpgradeAndLeaveSafeDefaults() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val legacy = """{"schemaVersion":1,"revision":7,"directories":[
            {"path":"/storage/emulated/0/Documents","name":"Docs","description":"Old notes","source":"mika","allowed":true,"includeSubdirectories":true},
            {"path":"/sdcard/Download","name":"Download","description":"Old downloads","source":"user","allowed":true,"includeSubdirectories":false}
        ]}"""
        prefs.edit().putString("directories", legacy).apply()
        val store = DeviceDirectoryStore(prefs)
        // Old hand-written paths and descriptions are not migrated; the user re-grants via the system picker.
        assertFalse(store.download().enabled)
        assertEquals(0L, store.download().revision)
        assertEquals("", store.description("/folders/anything"))
        assertTrue(store.writeAccess("/folders/anything", writeGranted = true, supportsCreate = true).writable)
        assertEquals(legacy, prefs.getString("directories", null))
        store.setDownload(true)
        assertTrue(DeviceDirectoryStore(prefs).download().enabled)
        assertEquals(1L, store.download().revision)
    }

    @Test fun failedCommitFailsClosedEvenIfPreferencesWereMutated() {
        val base = FeatureFlagsCapsuleTest.MemoryPrefs()
        val prefs = object : android.content.SharedPreferences by base {
            override fun edit(): android.content.SharedPreferences.Editor {
                val editor = base.edit()
                return object : android.content.SharedPreferences.Editor by editor {
                    override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
                    override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
                    override fun commit(): Boolean { editor.commit(); return false }
                }
            }
        }
        val store = DeviceDirectoryStore(prefs)
        assertThrows(IllegalStateException::class.java) { store.setDownload(true) }
        assertFalse(DeviceDirectoryStore(prefs).download().enabled)
        assertFalse(store.writeAccess("/folders/docs", true, true).writable)
    }
}
