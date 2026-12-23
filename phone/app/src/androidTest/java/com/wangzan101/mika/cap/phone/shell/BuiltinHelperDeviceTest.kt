package com.wangzan101.mika.cap.phone.shell

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Binder
import android.os.Build
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.setup.BuiltinShellManager
import com.wangzan101.mika.settings.DeviceDirectoryStore
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.mika.shell.IMikaShell

/**
 * 真机测试:内置助手经无线调试起来、交接 Binder、在自己的虚拟屏上注入点击,解绑后助手留着、再绑定直接可用。
 * 前提:安卓 12+,无线调试开着。配对二选一:
 * - 带 `-e pairingCode <6 位码>`(可加 `-e pairingPort <端口>`),此时系统的「使用配对码配对」窗口要开着;
 * - 已经用 Mika 的钥匙配对过:带 `-e assumePaired true`。
 */
@RunWith(AndroidJUnit4::class)
class BuiltinHelperDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val phone = PhoneServices.of(context)
    private val engine = phone.shellManager.engine

    private fun helperUp(): IMikaShell = runBlocking {
        when {
            args.getString("pairingCode") != null && engine.status.value != BuiltinShellStatus.Running ->
                engine.startPairing(args.getString("pairingCode")!!, args.getString("pairingPort")?.toIntOrNull())
            else -> {
                if (args.getString("assumePaired") == "true") {
                    context.getSharedPreferences("builtin_shell", Context.MODE_PRIVATE).edit().putBoolean("paired", true).commit()
                }
                engine.retry()
                assumeTrue("not paired: pass -e pairingCode <code> or -e assumePaired true", engine.status.value != BuiltinShellStatus.NotPaired)
            }
        }
        assertEquals(BuiltinShellStatus.Running, engine.status.value)
        withTimeout(5_000) { phone.hub.shell.filterNotNull().first() }
    }

    private fun poll(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return true
            Thread.sleep(100)
        }
        return check()
    }

    @Test
    fun fileBridgeReadsOnlyTopLevelDownloadFilesAndRejectsStalePolicies() {
        val shell = helperUp()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun command(cmd: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(cmd)).use { it.readBytes() }
        }
        val pid = android.os.Process.myPid()
        val name = "mika-bridge-$pid.txt"
        val subdir = "mika-bridge-dir-$pid"
        val session = java.util.UUID.randomUUID().toString()
        fun set(revision: Long, enabled: Boolean) = shell.setDeviceFilePolicy(2, session, revision, enabled)
        try {
            command("rm -f /sdcard/Download/$name")
            command("rm -rf /sdcard/Download/$subdir")
            command("mkdir -p /sdcard/Download/$subdir")
            command("sh -c printf\${IFS}bridge>/sdcard/Download/$name")
            command("sh -c printf\${IFS}nested>/sdcard/Download/$subdir/inside.txt")
            val enabled = set(1, true)
            assertEquals("ok", enabled.getString("status"))
            assertEquals(2, enabled.getInt("protocol"))
            assertEquals(session, enabled.getString("session"))
            assertEquals(1L, enabled.getLong("revision"))

            // Only regular top-level files; subfolders and links are hidden and cannot be addressed by name.
            val listing = shell.listFiles(null, 128)
            assertEquals("ok", listing.getString("status"))
            val names = listing.getStringArrayList("names")!!
            assertTrue(name in names)
            assertTrue(subdir !in names)
            val index = names.indexOf(name)
            assertEquals(names.size, listing.getLongArray("sizes")!!.size)
            assertEquals(names.size, listing.getLongArray("modified")!!.size)
            assertEquals(6L, listing.getLongArray("sizes")!![index])
            assertTrue(listing.getLongArray("modified")!![index] > 0)
            val after = shell.listFiles(name, 128)
            assertEquals("ok", after.getString("status"))
            assertTrue(name !in after.getStringArrayList("names")!!)
            assertEquals("invalid", shell.listFiles("../x", 128).getString("status"))
            assertEquals("invalid", shell.listFiles(null, 0).getString("status"))
            assertEquals("invalid", shell.listFiles(null, 129).getString("status"))

            val opened = shell.openFile(name)
            assertEquals("ok", opened.getString("status"))
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                opened.getParcelable<android.os.ParcelFileDescriptor>("fd")!!,
            ).use { assertEquals("bridge", it.readBytes().toString(Charsets.UTF_8)) }
            assertEquals("denied", shell.openFile("$subdir/inside.txt").getString("status"))
            assertEquals("denied", shell.openFile("subdir/sample.txt").getString("status"))
            assertEquals("denied", shell.openFile("../x").getString("status"))
            assertEquals("denied", shell.openFile("/dev/null").getString("status"))
            assertEquals("denied", shell.openFile("/sdcard/Download/$name").getString("status"))
            assertEquals("not_found", shell.openFile("mika-bridge-missing-$pid").getString("status"))
            assertEquals("not_file", shell.openFile(subdir).getString("status"))

            val search = shell.searchFiles("mika-bridge-$pid", null, -1, -1, 100, 100, 5000)
            assertEquals("ok", search.getString("status"))
            assertTrue(name in search.getStringArrayList("names")!!)
            assertTrue(subdir !in search.getStringArrayList("names")!!)
            assertTrue(search.getInt("visited") >= 1)
            assertEquals("invalid", shell.searchFiles(null, null, 2, 1, 100, 100, 5000).getString("status"))
            assertEquals("invalid", shell.searchFiles(null, null, -1, -1, 0, 100, 5000).getString("status"))

            assertEquals("ok", set(2, false).getString("status"))
            assertEquals("denied", shell.listFiles(null, 128).getString("status"))
            assertEquals("denied", shell.openFile(name).getString("status"))
            assertEquals("denied", shell.searchFiles(null, null, -1, -1, 100, 100, 5000).getString("status"))
            assertEquals("stale_policy", set(1, true).getString("status"))
            assertEquals("stale_policy", set(2, true).getString("status"))
            val oldProtocol = shell.setDeviceFilePolicy(1, session, 3, true)
            assertEquals("invalid", oldProtocol.getString("status"))
            assertEquals(2, oldProtocol.getInt("protocol"))
            assertEquals("invalid", shell.setDeviceFilePolicy(2, "", 3, true).getString("status"))
            assertEquals("invalid", shell.setDeviceFilePolicy(2, session, -1, true).getString("status"))
            assertEquals("ok", set(3, true).getString("status"))
            assertTrue(name in shell.listFiles(null, 128).getStringArrayList("names")!!)
        } finally {
            runCatching { set(4, false) }
            command("rm -f /sdcard/Download/$name")
            command("rm -rf /sdcard/Download/$subdir")
        }
    }

    private fun fakeShell(handle: (String, Array<Any?>?) -> Any?): IMikaShell =
        java.lang.reflect.Proxy.newProxyInstance(
            IMikaShell::class.java.classLoader, arrayOf(IMikaShell::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "asBinder" -> Binder()
                "toString" -> "fake-shell"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> handle(method.name, args)
            }
        } as IMikaShell

    @Test
    fun hubFailsClosedForOlderHelpersAndUnsyncedPolicies() {
        val prefs = context.getSharedPreferences("helper-policy-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val store = DeviceDirectoryStore(prefs)
            store.setDownload(true)
            val expectedRevision = store.download().revision

            // An older helper answers with protocol 1: never treat it as synced and never call listFiles.
            val oldCalls = mutableListOf<String>()
            val older = HelperHub(context, store, fakeShell { name, _ ->
                oldCalls += name
                if (name == "setDeviceFilePolicy") Bundle().apply { putString("status", "invalid"); putInt("protocol", 1) }
                else error("unexpected call: $name")
            })
            assertEquals("helper_incompatible", older.listFiles(null, 10).getString("status"))
            assertEquals(listOf("setDeviceFilePolicy"), oldCalls)

            // A newer helper whose policy acknowledgement is stale or for another session is not synced.
            val stale = HelperHub(context, store, fakeShell { name, _ ->
                if (name == "setDeviceFilePolicy") Bundle().apply { putString("status", "stale_policy"); putInt("protocol", 2) }
                else error("unexpected call: $name")
            })
            assertEquals("policy_unsynced", stale.listFiles(null, 10).getString("status"))
            val wrongSession = HelperHub(context, store, fakeShell { name, _ ->
                if (name == "setDeviceFilePolicy") Bundle().apply {
                    putString("status", "ok"); putInt("protocol", 2); putString("session", "another-session")
                    putLong("revision", expectedRevision)
                } else error("unexpected call: $name")
            })
            assertEquals("policy_unsynced", wrongSession.listFiles(null, 10).getString("status"))

            // An exception while the binder is still alive points at an incompatible helper implementation.
            val broken = HelperHub(context, store, fakeShell { name, _ ->
                if (name == "setDeviceFilePolicy") throw IllegalStateException("old binder transaction")
                else error("unexpected call: $name")
            })
            assertEquals("helper_incompatible", broken.listFiles(null, 10).getString("status"))

            // A synced acknowledgement passes through to listFiles and returns the helper reply.
            val success = HelperHub(context, store, fakeShell { name, args ->
                when (name) {
                    "setDeviceFilePolicy" -> Bundle().apply {
                        putString("status", "ok"); putInt("protocol", 2)
                        putString("session", args!![1] as String); putLong("revision", args[2] as Long)
                    }
                    "listFiles" -> Bundle().apply {
                        putString("status", "ok"); putStringArrayList("names", arrayListOf("Report.pdf"))
                        putLongArray("sizes", longArrayOf(5)); putLongArray("modified", longArrayOf(1))
                    }
                    else -> error("unexpected call: $name")
                }
            })
            val page = success.listFiles(null, 10)
            assertEquals("ok", page.getString("status"))
            assertEquals(arrayListOf("Report.pdf"), page.getStringArrayList("names"))

            // Turning Download off is rejected before touching the helper.
            store.setDownload(false)
            val disabledCalls = mutableListOf<String>()
            val disabled = HelperHub(context, store, fakeShell { name, _ ->
                disabledCalls += name
                error("unexpected call: $name")
            })
            assertEquals("policy_disabled", disabled.listFiles(null, 10).getString("status"))
            assertTrue(disabledCalls.isEmpty())
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun helperRunsAsShellDrivesItsDisplayAndSurvivesUnbind() {
        assumeTrue(Build.VERSION.SDK_INT >= BuiltinShellManager.MIN_SDK)
        val shell = helperUp()
        val ids = shell.identity()
        assertEquals("helper uid", 2000, ids[0])
        assertTrue("helper pid", ids[1] > 0 && ids[1] != android.os.Process.myPid())

        val conn = BuiltinShellConnection(phone.hub) { engine.need() }
        val main = InstrumentationRegistry.getInstrumentation()
        main.runOnMainSync { conn.bind() }
        val bound = runBlocking { withTimeout(5_000) { conn.shell.filterNotNull().first() } }
        assertSame(shell, bound)

        val reader = ImageReader.newInstance(720, 1280, PixelFormat.RGBA_8888, 2)
        val dm = context.getSystemService(DisplayManager::class.java)
        try {
            val displayId = bound.createDisplay(reader.surface, 720, 1280, 320)
            assertTrue("createDisplay -> $displayId", displayId > 0)
            assertNotNull("display $displayId not visible", dm.getDisplay(displayId))
            assertTrue("injectTap", bound.injectTap(displayId, 100, 100))

            // 解绑:屏被撤掉,和服务结束一样;助手进程和它的 Binder 还在
            main.runOnMainSync { conn.unbind() }
            assertNull(conn.shell.value)
            assertTrue("display not released on unbind", poll(5_000) { dm.getDisplay(displayId) == null })
            assertTrue("helper died on unbind", shell.asBinder().pingBinder())
            assertSame(shell, phone.hub.shell.value)

            // 再绑定:直接拿到同一个助手,还能接着用
            main.runOnMainSync { conn.bind() }
            val again = runBlocking { withTimeout(5_000) { conn.shell.filterNotNull().first() } }
            assertSame(shell, again)
            val second = again.createDisplay(reader.surface, 720, 1280, 320)
            assertTrue("createDisplay after rebind -> $second", second > 0)
            assertTrue(again.injectTap(second, 50, 50))
        } finally {
            main.runOnMainSync { conn.unbind() }
            reader.close()
        }
    }
}
