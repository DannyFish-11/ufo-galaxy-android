package com.wangzan101.mika.cap.phone.setup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BootRestoreHandlerTest {
    @Test fun bootAndAppUpdateTakeTheSameRestorePath() {
        assertTrue(BootRestoreHandler.isRestart("android.intent.action.BOOT_COMPLETED"))
        assertTrue(BootRestoreHandler.isRestart("android.intent.action.MY_PACKAGE_REPLACED"))
        assertFalse(BootRestoreHandler.isRestart("android.intent.action.TIME_SET"))
        assertFalse(BootRestoreHandler.isRestart(null))
    }

    @Test fun manifestDeliversAppUpdateToTheBootReceiver() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .first { it.isFile }.readText()
        val receiver = Regex("""<receiver\s+android:name="\.setup\.BootRestoreReceiver".*?</receiver>""", RegexOption.DOT_MATCHES_ALL)
            .find(manifest)!!.value
        assertTrue(receiver.contains("android.intent.action.BOOT_COMPLETED"))
        assertTrue(receiver.contains("android.intent.action.MY_PACKAGE_REPLACED"))
    }
}
