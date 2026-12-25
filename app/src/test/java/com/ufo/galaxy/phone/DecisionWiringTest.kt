package com.ufo.galaxy.phone

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** [DecisionFrames] 在共用模块里;这里看旧手机端确实把它接上了。 */
class DecisionWiringTest {
    @Test
    fun `the app installs the handler and the manifest has the button receiver and the dialog`() {
        val root = listOf(File("."), File("app")).first { File(it, "src/main/AndroidManifest.xml").isFile }
        val app = File(root, "src/main/java/com/ufo/galaxy/UFOGalaxyApplication.kt").readText()
        assertTrue(app.contains("PhoneDecisions.install(webSocketClient, this)"))
        val manifest = File(root, "src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".phone.DecisionReplyReceiver"))
        assertTrue(manifest.contains(".phone.DecisionActivity"))
        val client = File(root, "src/main/java/com/ufo/galaxy/network/GalaxyWebSocketClient.kt").readText()
        val branch = client.substringAfter("MsgType.DECISION_REQUEST,").substringBefore("}")
        assertTrue("decision_request / decision_withdraw 要交给 onDecisionFrame", branch.contains("onDecisionFrame(text)"))
    }
}
