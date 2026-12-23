package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.SystemAction
import com.wangzan101.mika.core.screen.uistate.SystemActionResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** 没有内置助手/无障碍时:不用手机的步骤照常,用到手机才报 phone_unavailable(带怎么弄好),之后还能再试。 */
class LazyPhoneScreenTest {
    private var attempts = 0
    private var available = false
    private val opened = mutableListOf<String>()

    private val real: ScreenPort = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, m, args ->
        if (m.name == "openApp") { opened += args[0] as String; ActionResult.Ok() } else throw UnsupportedOperationException(m.name)
    } as ScreenPort

    private val screen = LazyPhoneScreen(1080, 2400, listApps = { listOf("a.b" to "A") }) {
        attempts++
        if (!available) throw PhoneUnavailable("手机操作助手没在运行")
        real
    }

    @Test fun blockedAppDoesNotConnectHelper() = runTest {
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }) { attempts++; real }
        val guarded = com.wangzan101.mika.core.screen.uistate.AppAccessScreenPort(lazy,
            com.wangzan101.mika.core.device.access.AppAccessPolicy {
                com.wangzan101.mika.core.device.access.AppAccessState(blocked = setOf("bank"))
            }, packages = { emptyList() })
        try {
            guarded.openApp("bank")
            org.junit.Assert.fail("blocked app must be refused")
        } catch (e: com.wangzan101.mika.core.device.access.AppAccessDenied) {
            assertEquals("app_blocked", e.code)
        }
        assertEquals(0, attempts)
    }

    @Test fun readsAndAppListWorkWithoutConnecting() = runTest {
        assertFalse(screen.snapshot().hasWindow)
        assertEquals(listOf("a.b" to "A"), screen.listApps())
        assertEquals(ActionResult.Failed("no_app_open"), screen.tapXY(1, 1))
        assertEquals(0, attempts)
        assertFalse(screen.acquired)
    }

    // 音量、媒体键整机生效:不接手机、不用先打开 App 就能按;别的键照旧投给屏幕
    @Test fun volumeAndMediaKeysWorkWithoutAnOpenApp() = runTest {
        val pressed = mutableListOf<Int>()
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() },
            deviceKey = { pressed += it; ActionResult.Ok(changed = true) }) { attempts++; real }
        for (k in listOf(24, 25, 164, 85, 87, 88)) assertTrue(lazy.pressKey(k) is ActionResult.Ok)
        assertEquals(listOf(24, 25, 164, 85, 87, 88), pressed)
        assertEquals(ActionResult.Failed("no_app_open"), lazy.pressKey(66))
        assertEquals(0, attempts)
        // press_key 认这些键名
        assertEquals(24, com.wangzan101.mika.core.screen.uistate.PressKeys.resolve("KEYCODE_VOLUME_UP"))
        assertEquals(85, com.wangzan101.mika.core.screen.uistate.PressKeys.resolve("KEYCODE_MEDIA_PLAY_PAUSE"))
    }

    @Test fun launchingAnAppConnectsOrSaysWhy() = runTest {
        assertEquals(ActionResult.Failed(LazyPhoneScreen.PHONE_UNAVAILABLE, "手机操作助手没在运行"), screen.openApp("a.b"))
        assertFalse(screen.acquired)
        available = true
        assertTrue(screen.openApp("a.b") is ActionResult.Ok)
        assertTrue(screen.acquired)
        assertEquals(listOf("a.b"), opened)
        assertEquals(2, attempts)
    }

    @Test fun ensureDisplayConnectsAndForwardsOrSaysWhy() = runTest {
        val calls = mutableListOf<String>()
        val inner = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, method, _ ->
            calls += method.name
            if (method.name == "ensureDisplay") ActionResult.Ok() else throw UnsupportedOperationException(method.name)
        } as ScreenPort
        var builds = 0
        var ready = false
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }) {
            builds++
            if (!ready) throw PhoneUnavailable("手机操作助手没在运行")
            inner
        }

        // 只读窥屏不触发建屏
        assertFalse(lazy.peek().hasWindow)
        assertEquals(0, builds)
        assertFalse(lazy.acquired)

        // 手机未就绪时按 phone_unavailable 干净返回
        assertEquals(ActionResult.Failed(LazyPhoneScreen.PHONE_UNAVAILABLE, "手机操作助手没在运行"), lazy.ensureDisplay())
        assertEquals(1, builds)
        assertFalse(lazy.acquired)

        // 就绪后首次 ensureDisplay 接上手机并转交底层建屏,再次调用复用已建端口
        ready = true
        assertEquals(ActionResult.Ok(), lazy.ensureDisplay())
        assertEquals(ActionResult.Ok(), lazy.ensureDisplay())
        assertEquals(2, builds)
        assertTrue(lazy.acquired)
        assertEquals(listOf("ensureDisplay", "ensureDisplay"), calls)
    }

    @Test fun audioCapabilityDoesNotConnectThePhone() {
        var builds = 0
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }, canShareAudio = true) {
            builds++
            error("checking the capability must stay lazy")
        }
        assertTrue(lazy.canShareAudio)
        assertEquals(0, builds)
    }

    @Test fun shareAudioIsForwardedAfterLazyBuild() = runTest {
        val calls = mutableListOf<String>()
        val inner = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, method, _ ->
            calls += method.name
            if (method.name == "shareAudio") ActionResult.Ok() else null
        } as ScreenPort
        var builds = 0
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }, canShareAudio = true) {
            builds++
            inner
        }

        assertEquals(ActionResult.Ok(), lazy.shareAudio("com.example.app", "/workspace/out/a.wav", null))
        assertEquals(1, builds)
        assertEquals(listOf("shareAudio"), calls)
    }

    @Test fun imageAndVideoCapabilitiesDoNotConnectThePhone() {
        var builds = 0
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }, canShareImage = true, canShareVideo = true) {
            builds++
            error("checking the capability must stay lazy")
        }
        assertTrue(lazy.canShareImage)
        assertTrue(lazy.canShareVideo)
        assertEquals(0, builds)
    }

    @Test fun shareImageAndVideoAreForwardedAfterLazyBuild() = runTest {
        val calls = mutableListOf<String>()
        val inner = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, method, _ ->
            calls += method.name
            if (method.name == "shareImage" || method.name == "shareVideo") ActionResult.Ok() else null
        } as ScreenPort
        var builds = 0
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }, canShareImage = true, canShareVideo = true) {
            builds++
            inner
        }

        assertEquals(ActionResult.Ok(), lazy.shareImage("com.example.app", "/workspace/out/a.png", null))
        assertEquals(ActionResult.Ok(), lazy.shareVideo("com.example.app", "/workspace/out/a.mp4", "hi"))
        assertEquals(1, builds)
        assertEquals(listOf("shareImage", "shareVideo"), calls)
    }

    @Test fun bulkCalendarInsertUsesInjectedWriterWithoutBuildingThePhone() = runTest {
        var builds = 0
        var received: List<SystemAction.AddCalendarEvent>? = null
        val expected = SystemActionResult(ActionResult.Ok(), eventUris = listOf("content://calendar/events/1"))
        val lazy = LazyPhoneScreen(
            1080,
            2400,
            listApps = { emptyList() },
            calendarBulkWriter = { events ->
                received = events
                expected
            },
        ) {
            builds++
            error("calendar insertion must not build the phone")
        }

        val events = listOf(SystemAction.AddCalendarEvent("title", 1L))
        assertEquals(expected, lazy.bulkCalendarInsert(events))
        assertEquals(events, received)
        assertEquals(0, builds)
    }

    @Test fun bulkCalendarInsertFallsBackToBuiltPort() = runTest {
        val calls = mutableListOf<String>()
        val expected = SystemActionResult(ActionResult.Ok(), eventUris = listOf("content://calendar/events/2"))
        val inner = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, method, _ ->
            calls += method.name
            if (method.name == "bulkCalendarInsert") expected else null
        } as ScreenPort
        var builds = 0
        val lazy = LazyPhoneScreen(1080, 2400, listApps = { emptyList() }) {
            builds++
            inner
        }

        assertEquals(expected, lazy.bulkCalendarInsert(listOf(SystemAction.AddCalendarEvent("title", 1L))))
        assertEquals(1, builds)
        assertEquals(listOf("bulkCalendarInsert"), calls)
    }
}
