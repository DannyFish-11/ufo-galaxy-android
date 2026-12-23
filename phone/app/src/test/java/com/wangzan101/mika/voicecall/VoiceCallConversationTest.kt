package com.wangzan101.mika.voicecall

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceCallConversationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val parents = mapOf("task-1" to "main")

    @Test fun `聊天页开着一条普通会话,通话接着它`() {
        assertEquals("main", VoiceCallConversation.pick("main", parents::get) { error("不该新开") })
    }

    @Test fun `聊天页停在前台派出的任务会话里,通话接回它的前台会话,之前的通话还在`() {
        assertEquals("main", VoiceCallConversation.pick("task-1", parents::get) { error("不该新开") })
    }

    @Test fun `聊天页是空白新对话,占下一条,聊天页也停到这条上,下次打开还是它`() {
        var showing: String? = null
        val claim = { "fresh".also { showing = it } }
        val first = VoiceCallConversation.pick(showing, parents::get, claim)
        assertEquals("fresh", first)
        assertTrue(showing == "fresh")
        assertEquals(first, VoiceCallConversation.pick(showing, parents::get) { error("第二次不该再新开") })
    }

    @Test fun `父对话删掉后在保留子对话里发起通话,落在子对话且不复活父对话`() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("child", "parent")
        // 父对话首轮尚未落盘时,本进程内派出的任务仍归属父对话
        assertEquals("parent", VoiceCallConversation.pick("child", store::availableDeskParent) { error("不该新开") })

        store.append("parent", Turn("帮我查车次", "已派后台处理", "succeeded"))
        store.append("child", Turn("查明早车次", "七点发车", "succeeded"))
        store.delete("parent")

        val picked = VoiceCallConversation.pick("child", store::availableDeskParent) { error("不该新开") }
        assertEquals("child", picked)
        store.append(picked, Turn("改查后天的", "已查好", "succeeded"))
        assertFalse(store.exists("parent"))
        assertEquals(listOf("child"), store.list().map { it.id })
    }
}
