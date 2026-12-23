package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.i18n.ChineseTexts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 就绪的运行环境补装升级时没装完的包:网络不通留着清单,下载失败(网络问题)留着重试,其它原因装不上的包放弃。 */
class RootfsPackageRestoreTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    private lateinit var dirs: SandboxDirs
    private lateinit var state: SandboxState
    private lateinit var pending: File
    private val bundle = RuntimeBundle("v1", "", 0, 0) { error("ready rootfs must not be extracted again") }

    private fun ready(packages: String) {
        dirs = SandboxDirs(tmp.newFolder("sandbox"), tmp.newFolder("cache"), tmp.newFolder("lib"), JVM_GATE, SandboxTree())
        state = SandboxState(dirs, File(tmp.root, "sandbox-settings.json")) { listOf("arm64-v8a") }
        File(dirs.rootfs, "bin/sh").apply { parentFile?.mkdirs(); writeText("shell") }
        state.markStep(InstallStep.Done, "v1")
        pending = File(dirs.root, "apk-restore").apply { writeText(packages) }
    }

    @Test
    fun waitsForNetworkAndKeepsListWhileIndexIsUnreachable() = runBlocking {
        ready("ffmpeg\n")
        val asked = mutableListOf<List<String>>()
        var online = false
        val installer = RootfsInstaller(dirs, state, bundle, runApk = { args ->
            asked += args
            // 补装期间不显示就绪:要用沙箱的等它,不会在「就绪」下卡在锁上
            assertTrue(state.status.value is SandboxStatus.Installing)
            if (online) 0 to "" else 1 to "network error"
        })

        state.networkAllowed = false
        installer.install { _, _ -> }
        assertTrue(asked.isEmpty())
        assertTrue(pending.exists())

        state.networkAllowed = true
        installer.install { _, _ -> }
        assertEquals(listOf(listOf("update", "-q")), asked)
        assertTrue(pending.exists())
        assertEquals(SandboxStatus.Ready(network = true), state.status.value)

        online = true
        installer.install { _, _ -> }
        assertFalse(pending.exists())
        asked.clear()
        installer.install { _, _ -> }
        assertTrue(asked.isEmpty())
    }

    @Test
    fun downloadFailureAfterIndexUpdateKeepsPackagesForRetry() = runBlocking {
        ready("ffmpeg\ngit\n")
        val commands = mutableListOf<List<String>>()
        var online = false
        val installer = RootfsInstaller(dirs, state, bundle, runApk = { args ->
            commands += args
            if (args.first() == "update" || online) 0 to "" else 1 to "ERROR: ffmpeg-6.1.1-r8: temporary error (try again later)"
        })

        installer.install { _, _ -> }
        assertEquals("ffmpeg\ngit\n", pending.readText())
        assertEquals(listOf(listOf("update", "-q"), listOf("add", "-q", "ffmpeg", "git")), commands)

        online = true
        commands.clear()
        installer.install { _, _ -> }
        assertEquals(listOf(listOf("update", "-q"), listOf("add", "-q", "ffmpeg", "git")), commands)
        assertFalse(pending.exists())
    }

    @Test
    fun onlyNetworkFailuresStayForRetryOtherFailuresAreDropped() = runBlocking {
        ready("ffmpeg\nclashes\nbad-script\ngit\nvim\n")
        val installer = RootfsInstaller(dirs, state, bundle, runApk = { args ->
            when {
                args.first() == "update" -> 0 to ""
                args.size > 3 -> 1 to "ERROR: clashes-1.0-r0: trying to overwrite usr/bin/x owned by ffmpeg-6.1.1-r8."
                "clashes" in args -> 1 to "ERROR: clashes-1.0-r0: trying to overwrite usr/bin/x owned by ffmpeg-6.1.1-r8."
                "bad-script" in args -> 1 to "ERROR: bad-script-1.0-r0.post-install: script exited with error 1"
                "git" in args -> 1 to "ERROR: git-2.45.2-r0: DNS lookup error"
                "vim" in args -> 1 to "ERROR: vim-9.1-r0: operation timed out"
                else -> 0 to ""
            }
        })

        installer.install { _, _ -> }
        assertEquals("git\nvim\n", pending.readText())
    }

    @Test
    fun packageThatCannotBeInstalledDoesNotBlockOthersAndIsDropped() = runBlocking {
        ready("ffmpeg\ngone-in-new-alpine\ngit\n")
        val installed = mutableListOf<String>()
        val installer = RootfsInstaller(dirs, state, bundle, runApk = { args ->
            when {
                args.first() == "update" -> 0 to ""
                // apk add 全有或全无:清单里有一个装不上,整批都失败
                "gone-in-new-alpine" in args -> 1 to "ERROR: unable to select packages:\n  gone-in-new-alpine (no such package)"
                else -> { installed += args.drop(2); 0 to "" }
            }
        })

        installer.install { _, _ -> }
        assertEquals(listOf("ffmpeg", "git"), installed)
        assertFalse("the list converges instead of retrying forever", pending.exists())
        assertEquals(SandboxStatus.Ready(network = true), state.status.value)
    }
}
