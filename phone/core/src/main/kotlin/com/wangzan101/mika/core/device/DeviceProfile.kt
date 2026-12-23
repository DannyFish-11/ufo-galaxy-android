package com.wangzan101.mika.core.device

import java.util.Locale

/**
 * 厂商族:同一家公司、同一套系统皮肤的几个品牌算一族。按 Build.MANUFACTURER 认,认不出再看 Build.BRAND;
 * 都认不出是 [Generic],走通用(AOSP)做法。续加品牌:往对应一族的 [names] 里加。
 */
enum class VendorFamily(vararg val names: String) {
    Google("google"),
    Xiaomi("xiaomi", "redmi", "poco"),
    Oplus("oppo", "oneplus", "realme"),
    Vivo("vivo", "iqoo"),
    Honor("honor"),
    Huawei("huawei"),
    Samsung("samsung"),
    Generic;

    /**
     * 通话中静音手机麦克风(Telecom setMuted)会把整条上行静掉,连 AI 注入上行的音频也发不出去,对方整通无声。
     * 这些机型 AI 通话时不静音手机麦克风;通用做法照旧静音,免得手机周围的声音进上行。
     * 华为(EMUI / HarmonyOS)有真机依据。荣耀 2020 年后是 MagicOS,和华为不是一套,待荣耀测试机确认后再定是否入列。
     */
    val callMuteSilencesInjectedUplink: Boolean get() = this == Huawei
}

/** 系统皮肤(厂商在安卓上改的那一层),[label] 是写进报告的名字。 */
enum class SystemSkin(val label: String) {
    HyperOS("HyperOS"),
    MIUI("MIUI"),
    ColorOS("ColorOS"),
    OxygenOS("OxygenOS"),
    RealmeUI("realme UI"),
    MagicOS("MagicOS"),
    OriginOS("OriginOS"),
    OneUI("One UI"),
    HarmonyOS("HarmonyOS"),
    EMUI("EMUI"),
}

/**
 * 设备档案:厂商族、系统皮肤名、皮肤版本(原文)和大版本。输入只用公开信息:Build 字段和系统属性,
 * 由 App 读好传进来(这里不碰安卓接口)。认不出皮肤时 [skin] 为 null,按 [family] 走;族也认不出是 [VendorFamily.Generic]。
 * 各处按品牌分别适配(开发者选项引导、调试安全开关提示、通话音频提示……)都查这里,不再各自维护品牌名单。
 */
data class DeviceProfile(
    val family: VendorFamily,
    val skin: SystemSkin? = null,
    val skinVersion: String? = null,
    val skinMajor: Int? = null,
) {
    /** 报告里的一行 ROM:`Xiaomi, HyperOS OS2.0.5 (major 2)`;认不出皮肤写 `skin unknown`。 */
    val rom: String
        get() {
            val s = skin ?: return "${family.name}, skin unknown"
            val version = skinVersion?.let { " $it" }.orEmpty()
            val major = skinMajor?.let { " (major $it)" }.orEmpty()
            return "${family.name}, ${s.label}$version$major"
        }

    companion object {
        val Generic = DeviceProfile(VendorFamily.Generic)

        private const val HYPER_OS = "ro.mi.os.version.name"
        private const val MIUI = "ro.miui.ui.version.name"
        private const val REALME_UI = "ro.build.version.realmeui"
        private const val OXYGEN_OS = "ro.oxygen.version"
        private const val ORIGIN_OS = "ro.vivo.os.build.display.id"
        private const val ONE_UI = "ro.build.version.oneui"
        private const val HARMONY_OS = "hw_sc.build.platform.version"
        private const val EMUI = "ro.build.version.emui"

        private val colorOsProperties = listOf(
            "ro.build.version.oplusrom.display",
            "ro.product.version",
            "ro.build.version.oplusrom",
            "ro.build.version.opporom",
        )
        private val magicOsProperties = listOf(
            "ro.honor.version.magic",
            "ro.build.version.magic",
            "ro.build.magic.version",
            "ro.build.version.magicos",
        )
        private val versionPrefix = Regex("""^(?:V|OS)?\s*([0-9]{1,2})(?:$|[.\s_-])""", RegexOption.IGNORE_CASE)
        private val originOcean = Regex("""^OriginOS[\s_-]+Ocean(?:$|[.\s_-])""", RegexOption.IGNORE_CASE)

        /** 只认厂商族,不读系统属性,随处可调。官方模拟器(product 是 sdk_gphone…/sdk_phone…)算 Google。 */
        fun family(manufacturer: String?, brand: String?, product: String? = null): VendorFamily {
            val p = product?.trim().orEmpty()
            if (p.startsWith("sdk_gphone") || p.startsWith("sdk_phone")) return VendorFamily.Google
            for (name in listOf(manufacturer, brand)) {
                val n = name?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty) ?: continue
                VendorFamily.entries.firstOrNull { n in it.names }?.let { return it }
            }
            return VendorFamily.Generic
        }

        /**
         * 认厂商族,再按这一族的系统属性和 Build.DISPLAY 认皮肤与版本。[property] 只对认出的那一族读,读不到返回 null。
         * 读系统属性要起进程,在后台线程调。
         */
        fun resolve(
            manufacturer: String?,
            brand: String?,
            product: String?,
            display: String,
            incremental: String,
            property: (String) -> String?,
        ): DeviceProfile {
            val family = family(manufacturer, brand, product)
            fun value(name: String): String? = property(name)?.trim()?.takeIf(String::isNotEmpty)
            fun skin(skin: SystemSkin, version: String, major: Int?) = DeviceProfile(family, skin, version, major)
            val none = DeviceProfile(family)

            return when (family) {
                VendorFamily.Xiaomi -> {
                    val hyper = value(HYPER_OS) ?: display.namedVersion("HyperOS")
                    if (hyper != null) return skin(SystemSkin.HyperOS, hyper, major(hyper, "HyperOS"))
                    val miui = value(MIUI) ?: display.namedVersion("MIUI") ?: return none
                    skin(SystemSkin.MIUI, miui, major(miui, "MIUI") ?: major(incremental, "MIUI"))
                }
                VendorFamily.Oplus -> {
                    val realme = value(REALME_UI) ?: display.namedVersion("RealmeUI")
                    if (realme != null) return skin(SystemSkin.RealmeUI, realme, major(realme, "RealmeUI"))
                    val oxygen = value(OXYGEN_OS) ?: display.namedVersion("OxygenOS")
                    if (oxygen != null) return skin(SystemSkin.OxygenOS, oxygen, major(oxygen, "OxygenOS"))
                    val color = colorOsProperties.firstNotNullOfOrNull(::value) ?: display.namedVersion("ColorOS") ?: return none
                    skin(SystemSkin.ColorOS, color, major(color, "ColorOS"))
                }
                VendorFamily.Honor -> {
                    val magic = magicOsProperties.firstNotNullOfOrNull(::value) ?: display.namedVersion("MagicOS") ?: return none
                    skin(SystemSkin.MagicOS, magic, major(magic, "MagicOS"))
                }
                VendorFamily.Vivo -> {
                    val origin = value(ORIGIN_OS)?.namedVersion("OriginOS") ?: display.namedVersion("OriginOS") ?: return none
                    skin(SystemSkin.OriginOS, origin, if (originOcean.containsMatchIn(origin)) 2 else major(origin, "OriginOS"))
                }
                VendorFamily.Samsung -> {
                    // ro.build.version.oneui 是 60101 这种:大版本 × 10000 + 小版本 × 100 + 补丁
                    val code = value(ONE_UI)?.toIntOrNull() ?: return none
                    skin(SystemSkin.OneUI, "${code / 10000}.${code / 100 % 100}", code / 10000)
                }
                VendorFamily.Huawei -> {
                    value(HARMONY_OS)?.let { return skin(SystemSkin.HarmonyOS, it, major(it, "HarmonyOS")) }
                    val emui = value(EMUI) ?: return none
                    skin(SystemSkin.EMUI, emui, major(emui, "EmotionUI"))
                }
                VendorFamily.Google, VendorFamily.Generic -> none
            }
        }

        private fun String.namedVersion(prefix: String): String? = trim().takeIf { it.startsWith(prefix, ignoreCase = true) }

        private fun major(raw: String?, romName: String): Int? {
            val version = raw?.trim() ?: return null
            val number = if (version.startsWith(romName, ignoreCase = true)) {
                version.drop(romName.length).trimStart(' ', '_', '-')
            } else {
                version
            }
            return versionPrefix.find(number)?.groupValues?.get(1)?.toIntOrNull()
        }
    }
}
