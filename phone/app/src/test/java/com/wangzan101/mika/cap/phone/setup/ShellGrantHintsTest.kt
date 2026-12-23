package com.wangzan101.mika.cap.phone.setup

import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellGrantHintsTest {
    /** 按厂商或品牌(大小写不论)取到点名开关的提示;认不出、读不到的走通用提示。 */
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OPPO", "OPPO")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("realme", "realme")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("unknown", "POCO")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Google", "google")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family(null, null)))
        // 官方模拟器按档案算 Google
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }
}
