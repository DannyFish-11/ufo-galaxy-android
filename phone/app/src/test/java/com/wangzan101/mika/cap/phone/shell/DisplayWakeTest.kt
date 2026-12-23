package com.wangzan101.mika.cap.phone.shell

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 有带屏号的唤醒就只唤醒那块屏所在的组;没有这个方法、调用失败时返回 false,绝不改调不带屏号的全局唤醒。 */
class DisplayWakeTest {
    /** 安卓 16 起的 IPowerManager:带屏号的唤醒。 */
    class Power16 {
        val calls = mutableListOf<List<Any?>>()
        val globalCalls = mutableListOf<Long>()
        fun wakeUp(time: Long, reason: Int, details: String?, opPackageName: String?) { globalCalls += time }
        fun wakeUpWithDisplayId(time: Long, reason: Int, details: String?, opPackageName: String?, displayId: Int) {
            calls += listOf(time, reason, details, opPackageName, displayId)
        }
    }

    /** 安卓 13–15:只有不带屏号的唤醒(只点亮主屏)。 */
    class Power15 {
        val globalCalls = mutableListOf<Long>()
        fun wakeUp(time: Long, reason: Int, details: String?, opPackageName: String?) { globalCalls += time }
    }

    /** 厂商改了签名(屏号放前面):不认。 */
    class PowerVendor {
        fun wakeUpWithDisplayId(displayId: Int, time: Long, reason: Int, details: String?, opPackageName: String?) {}
    }

    class Broken {
        fun wakeUpWithDisplayId(time: Long, reason: Int, details: String?, opPackageName: String?, displayId: Int) {
            throw SecurityException("no DEVICE_POWER")
        }
    }

    @Test fun wakesOnlyTheGivenDisplay() {
        val power = Power16()
        val method = DisplayWake.method(Power16::class.java)
        assertNotNull(method)
        assertTrue(DisplayWake.wake(power, method, "com.android.shell", 42L, 7))
        assertTrue(DisplayWake.wake(power, method, "com.android.shell", 43L, Display.DEFAULT_DISPLAY))
        assertEquals(listOf(
            listOf<Any?>(42L, DisplayWake.WAKE_REASON_APPLICATION, "mika:wake", "com.android.shell", 7),
            listOf<Any?>(43L, DisplayWake.WAKE_REASON_APPLICATION, "mika:wake", "com.android.shell", Display.DEFAULT_DISPLAY),
        ), power.calls)
        assertTrue(power.globalCalls.isEmpty())
    }

    @Test fun missingOrChangedMethodNeverFallsBackToGlobalWake() {
        assertNull(DisplayWake.method(Power15::class.java))
        assertNull(DisplayWake.method(PowerVendor::class.java))
        val old = Power15()
        assertFalse(DisplayWake.wake(old, DisplayWake.method(Power15::class.java), "com.android.shell", 1L, 7))
        assertTrue(old.globalCalls.isEmpty())
        assertFalse(DisplayWake.wake(null, DisplayWake.method(Power16::class.java), "com.android.shell", 1L, 7))
    }

    @Test fun failedCallReturnsFalse() {
        assertFalse(DisplayWake.wake(Broken(), DisplayWake.method(Broken::class.java), "com.android.shell", 1L, 7))
    }

    // 带屏号的唤醒没报错、主屏却没亮(厂商这条路没接上):退回旧的全局唤醒,不能因此一直黑屏解不了锁
    @Test fun perDisplayWakeThatLeavesTheMainScreenOffFallsBackToLegacy() {
        var legacy = 0
        var slept = 0L
        assertTrue(DisplayWake.wakeMain({ true }, { false }, { legacy++; true }, { slept += it }, settleMs = 100, pollMs = 50))
        assertEquals(1, legacy)
        assertEquals(100L, slept)
    }

    @Test fun perDisplayWakeThatLitTheMainScreenSkipsLegacy() {
        var legacy = 0
        var checks = 0
        assertTrue(DisplayWake.wakeMain({ true }, { ++checks >= 2 }, { legacy++; true }, {}, settleMs = 100, pollMs = 50))
        assertEquals(0, legacy)
    }

    @Test fun missingPerDisplayWakeGoesStraightToLegacy() {
        var legacy = 0
        var slept = 0L
        assertFalse(DisplayWake.wakeMain({ false }, { false }, { legacy++; false }, { slept += it }))
        assertEquals(1, legacy)
        assertEquals(0L, slept)
    }
}
