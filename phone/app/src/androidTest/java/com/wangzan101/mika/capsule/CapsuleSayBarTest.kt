package com.wangzan101.mika.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.chat.ui.PendingAttachment
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 从侧键拉出来的那一条:「＋」、打字、说话、发送。 */
@RunWith(AndroidJUnit4::class)
class CapsuleSayBarTest {
    @get:Rule val compose = createComposeRule()
    private val calls = mutableListOf<String>()
    private val actions = object : CardActions {
        override fun collapse() = Unit
        override fun stop(runKey: String) = Unit
        override fun takeOver(runKey: String) = Unit
        override fun resume(runKey: String) = Unit
        override fun answer(runKey: String, text: String) = Unit
        override fun approve(runKey: String, requestKey: Int) = Unit
        override fun decline(runKey: String, requestKey: Int) = Unit
        override fun openMika(conversationId: String) = Unit
        override fun zoom(on: Boolean) = Unit
        override fun openInput() { calls += "type" }
        override fun draft(text: String) = Unit
        override fun send() { calls += "send" }
        override fun freshChat(fresh: Boolean) = Unit
        override fun loadEarlier() = Unit
        override fun captureScreen() { calls += "screen" }
        override fun dropScreen() = Unit
        override fun pick(kind: PickKind) { calls += "pick $kind" }
    }
    private var ui by mutableStateOf(CardInputUi())
    private var stop by mutableStateOf<(() -> Unit)?>(null)
    private var talk by mutableStateOf<(() -> Unit)?>({ calls += "talk" })

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    @Test fun theBarAddsTalksTypesAndSends() {
        compose.setContent { MikaTheme(reduceMotion = true) { SayBar("说点什么", ui, actions, stop, talk) } }
        compose.onNodeWithTag("capsule-add-album").assertDoesNotExist()
        for (what in listOf("camera", "album", "files", "screen")) {
            tap("capsule-add")
            tap("capsule-add-$what")
            compose.onNodeWithTag("capsule-add-$what").assertDoesNotExist()
        }
        tap("capsule-mic")
        tap("capsule-input")
        assertEquals(listOf("pick Camera", "pick Album", "pick Files", "screen", "talk", "type"), calls)

        compose.onNodeWithTag("capsule-send").assertIsNotEnabled()
        compose.runOnIdle { ui = CardInputUi(files = listOf(PendingAttachment("content://a/1", "a.pdf", 10))) }
        tap("capsule-send")
        assertEquals("send", calls.last())

        // 还在回上一句:没写字时能叫停,写了字照样能发
        compose.runOnIdle { stop = { calls += "stop" } }
        compose.onNodeWithTag("capsule-send").assertExists()
        compose.runOnIdle { ui = CardInputUi(); talk = null }
        tap("capsule-stop")
        assertEquals("stop", calls.last())
        compose.onNodeWithTag("capsule-mic").assertDoesNotExist()
    }
}
