package com.wangzan101.mika.calls

import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.DeviceProfile
import com.wangzan101.mika.core.device.VendorFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioConflictsTest {
    private fun record(report: CallAudioReport? = null, failed: Boolean = false) = CallRecord(
        "id", "10086", CallDirection.OUTGOING, 0L, 1L, "通话已结束", emptyList(), audioReport = report, audioFailed = failed,
    )
    private fun report(speech: Long = 0L, received: Long = 0L, pipe: Long = 0L, device: Long? = null) =
        CallAudioReport(speech, 0L, CallAudioReport.Turn.NONE, received, pipe, device)

    @Test
    fun vendorHintFollowsTheDeviceProfileFamily() {
        val xiaomi = R.string.calls_audio_conflict_hint_xiaomi
        assertEquals(xiaomi, CallAudioConflicts.vendorHint(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(xiaomi, CallAudioConflicts.vendorHint(DeviceProfile.family("unknown", "POCO")))
        assertEquals(null, CallAudioConflicts.vendorHint(DeviceProfile.family("HONOR", "HONOR")))
        assertEquals(null, CallAudioConflicts.vendorHint(DeviceProfile.family(null, null)))
        // 官方模拟器按档案算 Google,不会因品牌字段被认成小米
        assertEquals(null, CallAudioConflicts.vendorHint(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
        // 没有专门说法的族都只给通用提示
        VendorFamily.entries.filter { it != VendorFamily.Xiaomi }.forEach { assertEquals(null, CallAudioConflicts.vendorHint(it)) }
    }

    @Test
    fun oneWayCallsAreFlaggedWhicheverDirectionIsMissing() {
        // 音频桥中途断了
        assertTrue(CallAudioConflicts.oneWay(record(failed = true)))
        // Mika 说了话,却一次没听到对方说话
        assertTrue(CallAudioConflicts.oneWay(record(report(speech = 0L, received = 4_000L, pipe = 4_000L, device = 4_000L))))
        // Mika 的声音写出去了,电话一个字节没收
        assertTrue(CallAudioConflicts.oneWay(record(report(speech = 2L, received = 4_000L, pipe = 4_000L, device = 0L))))
    }

    @Test
    fun twoWayCallsAndCallsWithoutAudioAreNotFlagged() {
        assertFalse(CallAudioConflicts.oneWay(record(report(speech = 3L, received = 4_000L, pipe = 4_000L, device = 4_000L))))
        assertFalse(CallAudioConflicts.oneWay(record()))
        assertFalse(CallAudioConflicts.oneWay(record(report(speech = 1L, device = null))))
    }
}
