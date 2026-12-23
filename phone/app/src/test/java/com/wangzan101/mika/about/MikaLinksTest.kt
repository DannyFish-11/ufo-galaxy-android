package com.wangzan101.mika.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class MikaLinksTest {
    private val device = MikaLinks.Device("Google", "Pixel 8", "14", 34, "0.1.0", "65fcf92")

    @Test
    fun fieldsPrefillVersionModelAndSystem() {
        val f = MikaLinks.issueFields(device)
        assertEquals("0.1.0 (65fcf92)", f["mika-version"])
        assertEquals("Google Pixel 8", f["model"])
        assertEquals("14 (SDK 34)", f["system"])
    }

    /** 型号里已经带厂商名时不重复写。 */
    @Test
    fun modelNotDoubled() {
        val f = MikaLinks.issueFields(device.copy(manufacturer = "samsung", model = "SAMSUNG SM-S9180"))
        assertEquals("SAMSUNG SM-S9180", f["model"])
    }

    @Test
    fun issueUrlOpensBugTemplateEncoded() {
        val url = MikaLinks.issueUrl(device)
        assertTrue(url.startsWith("https://github.com/DannyFish-11/ufo-galaxy-android/issues/new?template=bug_report.yml&"))
        val query = url.substringAfter('?')
        assertFalse("no raw spaces or newlines", query.any { it == ' ' || it == '\n' || it == '+' })
        URI(url)
        val params = query.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals(MikaLinks.issueFields(device), params - "template")
    }
}
