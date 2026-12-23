package com.wangzan101.mika.core.device.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessDebuggingAvailabilityTest {
    @Test
    fun missingWhenTheSettingWasNeverWritten() {
        assertTrue(WirelessDebuggingAvailability.missing(null, vendorRemovesIt = false))
        assertTrue(WirelessDebuggingAvailability.missing(null, vendorRemovesIt = true))
    }

    @Test
    fun huaweiKeepsTheSettingButRemovesTheEntry() {
        assertTrue(WirelessDebuggingAvailability.missing("0", vendorRemovesIt = true))
    }

    @Test
    fun otherVendorsStillTreatAWrittenZeroAsAvailable() {
        assertFalse(WirelessDebuggingAvailability.missing("0", vendorRemovesIt = false))
    }

    @Test
    fun alreadyEnabledWirelessDebuggingIsNeverMissing() {
        assertFalse(WirelessDebuggingAvailability.missing("1", vendorRemovesIt = true))
        assertFalse(WirelessDebuggingAvailability.missing("1", vendorRemovesIt = false))
    }
}
