package com.wangzan101.mika.cap.phone.setup

import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles

/**
 * 经调试连接授权限、改系统设置失败时附的一句「去哪里改」。不少系统在「开发者选项」里另有一个安全开关,
 * 关着(或开着)时 shell 身份授不了权限、写不了设置,或者重启后把授过的权限收回。
 * 按厂商族(设备档案 [DeviceProfiles.family])点名那个开关;认不出的给通用提示。
 * 续加品牌:在 [hintFor] 里给那一族加一行,文案加到各语言的 strings_recovery.xml。
 */
object ShellGrantHints {
    @StringRes
    fun hintFor(family: VendorFamily = DeviceProfiles.family): Int =
        when (family) {
            // ColorOS / OxygenOS / realme UI:开发者选项里的「禁止权限监控」
            VendorFamily.Oplus -> R.string.rec_hint_oplus
            // MIUI / HyperOS:开发者选项里的「USB 调试(安全设置)」
            VendorFamily.Xiaomi -> R.string.rec_hint_xiaomi
            else -> R.string.rec_hint_generic
        }
}
