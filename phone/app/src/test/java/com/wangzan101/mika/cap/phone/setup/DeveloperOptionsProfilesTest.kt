package com.wangzan101.mika.cap.phone.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeveloperOptionsProfilesTest {
    @Test
    fun supportedFamiliesChooseTheirOwnSettingsRoutes() {
        for (version in 1..4) {
            val profile = requireNotNull(resolve("Xiaomi", "ro.mi.os.version.name" to "OS$version.0.2.0"))
            assertTrue("OS版本" in profile.targetLabels)
            assertEquals(WirelessSetupLayout.DetailsSwitch, profile.wirelessLayout)
        }
        for (version in 12..14) {
            val profile = requireNotNull(resolve("Redmi", "ro.miui.ui.version.name" to "V$version"))
            assertTrue("MIUI 版本" in profile.targetLabels)
            assertEquals(if (version == 12) WirelessSetupLayout.DeveloperOptionsSwitch else WirelessSetupLayout.DetailsSwitch, profile.wirelessLayout)
        }
        for (version in 11..17) {
            val profile = requireNotNull(resolve("OnePlus", "ro.build.version.oplusrom" to "V$version.0"))
            assertTrue("版本信息" in profile.intermediateLabels)
            assertEquals(if (version >= 16) WirelessSetupLayout.DeveloperOptionsSwitch else WirelessSetupLayout.DetailsSwitch, profile.wirelessLayout)
        }
        for (version in 2..7) {
            val profile = requireNotNull(resolve("realme", "ro.build.version.realmeui" to "V$version.0"))
            assertTrue("版本信息" in profile.intermediateLabels)
            assertEquals(if (version == 7) WirelessSetupLayout.DeveloperOptionsSwitch else WirelessSetupLayout.DetailsSwitch, profile.wirelessLayout)
        }
        for (version in 7..11) {
            val profile = requireNotNull(resolve("HONOR", "ro.build.version.magic" to "MagicOS_$version.0"))
            assertTrue("版本号" in profile.targetLabels)
            assertTrue(profile.intermediateLabels.isEmpty())
            assertEquals(WirelessSetupLayout.DetailsSwitch, profile.wirelessLayout)
        }
        for (version in 1..7) {
            val profile = requireNotNull(resolve("vivo", "ro.vivo.os.build.display.id" to "OriginOS $version.0"))
            assertEquals(DeveloperOptionsStart.DeveloperOptions, profile.start)
            assertEquals(DeveloperOptionsAction.EnableSwitch, profile.action)
            assertEquals(WirelessSetupLayout.DetailsSwitch, profile.wirelessLayout)
        }
    }

    @Test
    fun alternateVersionsAndAospHaveAProfile() {
        val aosp = requireNotNull(resolve("unknown", product = "sdk_gphone64_x86_64"))
        assertEquals(DeveloperOptionsStart.AboutPhone, aosp.start)
        assertEquals(setOf("build_number"), aosp.targetResourceNames)
        assertEquals(DeveloperOptionsAction.TapVersion, aosp.action)
        assertEquals(WirelessSetupLayout.Standard, aosp.wirelessLayout)

        assertNotNull(resolve("iQOO", "ro.vivo.os.build.display.id" to "OriginOS Ocean"))
        assertNotNull(resolve("Poco", "ro.miui.ui.version.name" to "V140", incremental = "V14.0.10.0.TMQCNXM"))
        assertNotNull(resolve("Honor", display = "MagicOS 10.0.0"))
    }

    @Test
    fun unknownBrandsTryTheAospSettingsPages() {
        val unknown = requireNotNull(resolve("HUAWEI", "hw_sc.build.platform.version" to "4.0"))
        assertEquals(DeveloperOptionsStart.AboutPhone, unknown.start)
        assertEquals(WirelessSetupLayout.Standard, unknown.wirelessLayout)
        assertTrue(unknown.intermediateLabels.isEmpty())
        // 三星的「版本号」在「软件信息」里
        assertTrue("Software information" in requireNotNull(resolve("Samsung", display = "One UI 7")).intermediateLabels)
    }

    @Test
    fun unsupportedOrConflictingEvidenceKeepsManualSetup() {
        assertNull(resolve("vivo", "ro.vivo.os.version" to "15"))
        assertNull(resolve("HONOR", "ro.build.version.magic" to "6.0"))
        assertNull(resolve("OnePlus", "ro.oxygen.version" to "15.0", "ro.build.version.oplusrom" to "V15.0"))
        assertNull(resolve("Xiaomi", "ro.mi.os.version.name" to "OS5.0", "ro.miui.ui.version.name" to "V14"))
        assertNull(resolve("OPPO", "ro.product.version" to "CPH2950"))
        assertNull(resolve("OPPO", "ro.product.version" to "V18.0", "ro.build.version.oplusrom" to "V16.0"))
    }

    private fun resolve(
        manufacturer: String,
        vararg properties: Pair<String, String>,
        product: String = "test",
        display: String = "test",
        incremental: String = "test",
    ): DeveloperOptionsProfile? = DeveloperOptionsProfiles.resolve(manufacturer, product, display, incremental, mapOf(*properties)::get)
}
