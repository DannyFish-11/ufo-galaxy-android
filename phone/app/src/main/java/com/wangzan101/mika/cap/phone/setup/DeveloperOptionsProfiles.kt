package com.wangzan101.mika.cap.phone.setup

import com.wangzan101.mika.core.device.DeviceProfile
import com.wangzan101.mika.core.device.SystemSkin
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class DeveloperOptionsStart { AboutPhone, DeveloperOptions }

internal enum class DeveloperOptionsAction { TapVersion, EnableSwitch }

internal enum class WirelessSetupLayout { Standard, DetailsSwitch, DeveloperOptionsSwitch }

internal data class DeveloperOptionsProfile(
    val start: DeveloperOptionsStart,
    val intermediateLabels: Set<String> = emptySet(),
    val targetLabels: Set<String>,
    val action: DeveloperOptionsAction,
    val targetResourceNames: Set<String> = emptySet(),
    val maxVersionTaps: Int = 9,
    val wirelessLayout: WirelessSetupLayout = WirelessSetupLayout.DetailsSwitch,
)

/**
 * 系统提供的开发者选项入口按 ROM 和大版本选择。认得的 ROM 只在核对过的大版本上协助,其他版本返回 null,由用户手动操作;
 * 认不出的品牌按原生安卓(AOSP)的设置页试,点不到时引导页退回手动步骤。
 */
internal object DeveloperOptionsProfiles {
    private val buildNumberLabels = setOf("Build number", "版本号", "版本號", "版本號碼", "版本編號")
    private val aosp = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
        maxVersionTaps = 7,
        wirelessLayout = WirelessSetupLayout.Standard,
    )
    // 三星 One UI:「版本号」在「关于手机」下的「软件信息」里
    private val oneUi = aosp.copy(intermediateLabels = setOf("Software information", "软件信息", "軟體資訊", "軟件資訊"))
    private val hyperOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = setOf("OS version", "OS版本", "OS 版本"),
        action = DeveloperOptionsAction.TapVersion,
    )
    private val miui = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = setOf("MIUI version", "MIUI版本", "MIUI 版本"),
        action = DeveloperOptionsAction.TapVersion,
    )
    private val colorOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        intermediateLabels = setOf("Version", "Version information", "Version info", "版本信息", "版本資訊", "版本資料"),
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
    )
    private val magicOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
    )
    private val originOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.DeveloperOptions,
        targetLabels = setOf("Developer options", "开发者选项", "开发人员选项", "開發者選項", "開發人員選項"),
        action = DeveloperOptionsAction.EnableSwitch,
        targetResourceNames = setOf("development_settings_title"),
    )

    suspend fun forDevice(): DeveloperOptionsProfile? = withContext(Dispatchers.IO) { forProfile(DeviceProfiles.current) }

    internal fun resolve(
        manufacturer: String,
        product: String,
        display: String,
        incremental: String,
        property: (String) -> String?,
    ): DeveloperOptionsProfile? = forProfile(DeviceProfile.resolve(manufacturer, null, product, display, incremental, property))

    internal fun forProfile(device: DeviceProfile): DeveloperOptionsProfile? {
        val major = device.skinMajor
        return when (device.family) {
            VendorFamily.Google -> aosp
            VendorFamily.Xiaomi -> when (device.skin) {
                SystemSkin.HyperOS -> hyperOs.takeIf { major.isIn(1..4) }
                SystemSkin.MIUI -> when (major) {
                    12 -> miui.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    13, 14 -> miui
                    else -> null
                }
                else -> null
            }
            VendorFamily.Oplus -> when (device.skin) {
                SystemSkin.RealmeUI -> when (major) {
                    in 2..6 -> colorOs
                    7 -> colorOs.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    else -> null
                }
                SystemSkin.ColorOS -> when (major) {
                    in 11..15 -> colorOs
                    16, 17 -> colorOs.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    else -> null
                }
                // OxygenOS 还没核对过,认不出版本也一样:用户手动操作
                else -> null
            }
            VendorFamily.Honor -> magicOs.takeIf { device.skin == SystemSkin.MagicOS && major.isIn(7..11) }
            VendorFamily.Vivo -> originOs.takeIf { device.skin == SystemSkin.OriginOS && major.isIn(1..7) }
            VendorFamily.Samsung -> oneUi
            VendorFamily.Huawei, VendorFamily.Generic -> aosp
        }
    }

    private fun Int?.isIn(range: IntRange): Boolean = this != null && this in range
}
