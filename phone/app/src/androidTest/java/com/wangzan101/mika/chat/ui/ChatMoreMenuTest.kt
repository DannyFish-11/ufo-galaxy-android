package com.wangzan101.mika.chat.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatMoreMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exportEntryOpensExportWhenTheConversationHasMessages() {
        var exports = 0
        compose.setContent {
            MikaTheme { ChatMoreMenu(null, {}, {}, {}, onExport = { exports++ }, bare = true) }
        }
        compose.onNodeWithTag("chat-more").performClick()
        compose.onNodeWithTag("chat-menu-export").performClick()
        compose.waitForIdle()
        assertEquals(1, exports)
    }

    @Test fun noExportEntryForAnEmptyConversation() {
        compose.setContent {
            MikaTheme { ChatMoreMenu(null, {}, {}, {}, onExport = null, bare = true) }
        }
        compose.onNodeWithTag("chat-more").performClick()
        compose.onNodeWithTag("chat-menu-call-settings").assertExists()
        compose.onAllNodesWithTag("chat-menu-export").assertCountEquals(0)
    }
}
