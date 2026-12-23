package com.wangzan101.mika.calls.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPersonaStoreTest {
    private class Memory(var value: String? = null, var fail: Boolean = false) : CallPersonaBackend {
        override fun read(): String? = if (fail) error("unreadable") else value
        override fun write(value: String): Boolean { this.value = value; return true }
    }

    private var ids = 0
    private fun store(backend: Memory) = CallPersonaStore(backend) { "id${++ids}" }

    @Test
    fun startsOffWithDefaultsAndRoundTrips() {
        val backend = Memory()
        val s = store(backend)
        assertFalse(s.snapshot()!!.enabled)
        s.update { it.copy(enabled = true, ownerName = " 李女士 ") }
        s.saveOwner(0, OwnerItem("手机", "13800000000", true))
        val again = store(backend).snapshot()!!
        assertTrue(again.enabled)
        assertEquals("李女士", again.ownerName)
        assertEquals("13800000000", again.owner[0].value)
    }

    @Test
    fun newCardsGetIdsAndDeletingTheActiveOneFallsBack() {
        val s = store(Memory())
        s.saveCard(PersonaCard("", " 新卡 ", "人设"))
        val added = s.state.value.personas.last()
        assertEquals("id1", added.id)
        assertEquals("新卡", added.name)
        s.update { it.copy(activeId = added.id) }
        s.deleteCard(added.id)
        assertEquals(PersonaDefaults.cards.first().id, s.state.value.card.id)
    }

    @Test
    fun lastCardCannotBeDeleted() {
        val s = store(Memory())
        s.update { it.copy(personas = listOf(PersonaDefaults.cards.first())) }
        s.deleteCard(PersonaDefaults.cards.first().id)
        assertEquals(1, s.state.value.personas.size)
    }

    @Test
    fun rejectsInvalidSettings() {
        val s = store(Memory())
        assertThrows(IllegalArgumentException::class.java) { s.saveCard(PersonaCard("", "", "人设")) }
        assertThrows(IllegalArgumentException::class.java) { s.saveOwner(null, OwnerItem(" ", "x", true)) }
        assertThrows(IllegalArgumentException::class.java) { s.update { it.copy(ownerName = "x".repeat(CallPersonaStore.MAX_NAME_CHARS + 1)) } }
    }

    @Test
    fun unreadableSettingsAreNeverOverwritten() {
        val backend = Memory("{not json", fail = false)
        val s = store(backend)
        assertNull(s.snapshot())
        assertTrue(s.loadFailed.value)
        assertThrows(IllegalStateException::class.java) { s.update { it.copy(enabled = true) } }
        assertEquals("{not json", backend.value)
    }
}
