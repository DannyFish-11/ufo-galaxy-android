package com.wangzan101.mika.cap.phone.shell.adb

import org.junit.Assert.assertEquals
import org.junit.Test

class AdbPairingNameTest {
    private val appId = "com.ufo.galaxy.phone"

    @Test
    fun defaultPackageKeepsOriginalName() {
        assertEquals("mika@Pixel 8", adbPairingName(appId, "Pixel 8"))
        assertEquals("mika@", adbPairingName(appId, ""))
    }

    @Test
    fun sideBySideInstallsIncludeThePackageSuffix() {
        assertEquals("mika-dev@Pixel 8", adbPairingName("$appId.dev", "Pixel 8"))
        assertEquals("mika-logs@Pixel 8", adbPairingName("$appId.logs", "Pixel 8"))
        assertEquals("mika-qa.beta@Pixel 8", adbPairingName("$appId.qa.beta", "Pixel 8"))
        assertEquals("mika-dev@", adbPairingName("$appId.dev", ""))
    }
}
