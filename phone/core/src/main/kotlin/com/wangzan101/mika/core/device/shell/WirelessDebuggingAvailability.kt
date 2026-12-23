package com.wangzan101.mika.core.device.shell

/**
 * 系统里有没有无线调试这一项。
 *
 * 原版(安卓 11 起)开机时会把 `adb_wifi_enabled` 按当前状态写成 0 或 1,所以开着关着都读得到;一直没有这一项,
 * 说明系统没带无线调试。华为 EMUI/HarmonyOS 保留了这一项,却把开发者选项里的入口和「允许在此网络上使用无线调试」
 * 的确认框一起删掉:写 1 会被系统拨回 0,界面上也无处可开。关着时同样按没有算;已经开着(以前允许过这个网络)
 * 就照常当有,免得把还能用的连接判没。
 */
object WirelessDebuggingAvailability {
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean =
        settingValue == null || (settingValue != "1" && vendorRemovesIt)
}
