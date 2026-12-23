package com.wangzan101.mika.skydive

import com.wangzan101.mika.cap.phone.skydive.applySkydiveMicState
import com.wangzan101.mika.cap.phone.skydive.prepareSkydiveMicForOpen
import com.wangzan101.mika.skydive.SkydiveController.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skydive 实时操控麦克风权限与底层采集状态切换:
 * 无权限建连绝不提前启 AudioRecord;连上后授权开麦同时拉起采集并解静音;已有权限照旧进页即听;任务侧无麦保持关闭。
 */
class SkydiveMicPermissionTest {
    private class FakeAdm {
        val calls = mutableListOf<String>()
        var recordEnabled = false
        var muted = true

        fun setRecord(on: Boolean) {
            recordEnabled = on
            calls += "record=$on"
        }

        fun setMute(mute: Boolean) {
            muted = mute
            calls += "mute=$mute"
        }
    }

    @Test fun connectWithoutPermissionNeverEnablesAudioRecordUntilGranted() {
        val adm = FakeAdm()
        val connectMic = skydiveMicForConnect(recordAudioGranted = false)
        assertFalse(connectMic)

        // 建连前与连上后都保持静音且不启底层采集
        prepareSkydiveMicForOpen(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)
        assertFalse(adm.recordEnabled)
        assertTrue(adm.muted)

        adm.calls.clear()
        applySkydiveMicState(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)

        // 用户在 Live 态授权并开麦:先启底层 AudioRecord 再解除静音
        adm.calls.clear()
        val afterGrant = skydiveMicAfterToggle(requested = true, phase = Phase.Live, recordAudioGranted = true)
        assertEquals(true, afterGrant)
        applySkydiveMicState(afterGrant!!, adm::setRecord, adm::setMute)
        assertEquals(listOf("record=true", "mute=false"), adm.calls)
        assertTrue(adm.recordEnabled)
        assertFalse(adm.muted)

        // 关麦:先静音再停底层采集
        adm.calls.clear()
        val afterOff = skydiveMicAfterToggle(requested = false, phase = Phase.Live, recordAudioGranted = true)
        assertEquals(false, afterOff)
        applySkydiveMicState(afterOff!!, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)
        assertFalse(adm.recordEnabled)
        assertTrue(adm.muted)
    }

    @Test fun connectWithPermissionEnablesCaptureAtOpenAndUnmutesWhenLive() {
        val adm = FakeAdm()
        val connectMic = skydiveMicForConnect(recordAudioGranted = true)
        assertTrue(connectMic)

        // 建连时先保持静音,允许初始化 AudioRecord
        prepareSkydiveMicForOpen(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=true"), adm.calls)
        assertTrue(adm.recordEnabled)
        assertTrue(adm.muted)

        // 连上后立即开麦听说话
        adm.calls.clear()
        applySkydiveMicState(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("record=true", "mute=false"), adm.calls)
        assertTrue(adm.recordEnabled)
        assertFalse(adm.muted)
    }

    @Test fun toggleOnRequiresLivePhaseAndGrantedPermissionWhileOffAlwaysApplies() {
        assertNull(skydiveMicAfterToggle(requested = true, phase = Phase.Live, recordAudioGranted = false))
        for (phase in Phase.entries.filter { it != Phase.Live }) {
            assertNull("phase=$phase", skydiveMicAfterToggle(requested = true, phase = phase, recordAudioGranted = true))
            assertEquals("phase=$phase", false, skydiveMicAfterToggle(requested = false, phase = phase, recordAudioGranted = false))
        }
    }

    @Test fun taskModeOpenKeepsAudioRecordDisabledAndMuted() {
        val adm = FakeAdm()
        adm.recordEnabled = true
        adm.muted = false
        prepareSkydiveMicForOpen(recordEnabled = false, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)
        assertFalse(adm.recordEnabled)
        assertTrue(adm.muted)
    }
}
