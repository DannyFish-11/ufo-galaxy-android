package com.ufo.galaxy.dialogue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手机手里的那份上下文:交出去的不重复交,交还回来的接得上,重启应用还在。 */
class PhoneDialogueTest {

    private class Memory : PhoneDialogue.Store {
        var text: String? = null
        override fun load() = text
        override fun save(text: String) { this.text = text }
    }

    private fun lines(d: PhoneDialogue) = d.recent().map { it.role to it.text }

    @Test
    fun `only what the center has not heard is handed over, and only once`() {
        val d = PhoneDialogue(clock = { 1000 })
        d.add("user", "连着的时候说的", shared = true)
        d.add("user", "断网时说的", shared = false)
        d.add("assistant", "断网时答的", shared = false)
        val fresh = d.unshared()
        assertEquals(listOf("断网时说的", "断网时答的"), fresh.map { it.text })
        assertEquals("同一毫秒也分得开", 3, d.recent().map { it.ts }.toSet().size)
        d.markShared(fresh.last().ts)
        assertTrue(d.unshared().isEmpty())
    }

    @Test
    fun `returned context keeps the mainline order without doubling what the phone already has`() {
        val d = PhoneDialogue()
        d.add("user", "帮我订车", shared = true)
        d.add("assistant", "订好了," + "很长的说明".repeat(120), shared = true)
        d.takeBack(
            listOf(
                "user" to "帮我订车",
                "assistant" to ("订好了," + "很长的说明".repeat(120)).take(500),
                "user" to "(在电脑上说的)改成八点",
                "assistant" to "改成八点了",
            ),
            openItems = 1
        )
        val got = lines(d)
        assertEquals(listOf("user", "assistant", "user", "assistant", "system"), got.map { it.first })
        assertEquals("手机自己那份长的留着", 604, got[1].second.length)
        assertEquals("改成八点了", got[3].second)
        assertTrue("交还回来的中心都知道", d.unshared().isEmpty())
    }

    @Test
    fun `it survives an app restart and a broken file`() {
        val store = Memory()
        PhoneDialogue(store).add("user", "记住这句", shared = false)
        assertEquals(listOf("user" to "记住这句"), lines(PhoneDialogue(store)))
        assertEquals(1, PhoneDialogue(store).unshared().size)
        store.text = "{不是一份清单"
        assertTrue(PhoneDialogue(store).recent().isEmpty())
    }

    @Test
    fun `it stays bounded and ignores blank lines`() {
        val d = PhoneDialogue()
        d.add("user", "   ", shared = false)
        repeat(100) { d.add("user", "第 $it 句", shared = false) }
        assertEquals(PhoneDialogue.MAX_TURNS, d.recent().size)
        assertEquals("第 99 句", d.recent().last().text)
    }
}
