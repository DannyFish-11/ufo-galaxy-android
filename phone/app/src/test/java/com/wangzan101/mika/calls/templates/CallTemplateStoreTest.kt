package com.wangzan101.mika.calls.templates

import com.wangzan101.mika.core.calls.PhoneCallScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CallTemplateStoreTest {
    private class Backend : CallTemplateBackend {
        var value: String? = null
        var writable = true
        override fun read() = value
        override fun write(value: String): Boolean {
            if (writable) this.value = value
            return writable
        }
    }

    @Test fun startsEmptyAndHasNoBuiltInTemplates() {
        val store = CallTemplateStore(Backend())
        assertTrue(store.load())
        assertEquals(emptyList<CallTemplate>(), store.items.value)
        assertEquals(emptyList<Any>(), store.forAgent())
    }

    @Test fun savedTemplatesSurviveRecreationAndReachTheAgent() {
        val backend = Backend()
        var n = 0
        val store = CallTemplateStore(backend) { "t${++n}" }
        val saved = store.save(CallTemplate("", "  订位  ", " 订周五晚上两位 ", PhoneCallScene.Restaurant.id, "13800000000", "楼下小馆"))
        assertEquals("t1", saved.id)
        assertEquals("订位", saved.name)
        val again = CallTemplateStore(backend)
        assertTrue(again.load())
        assertEquals(listOf(saved), again.items.value)
        val forAgent = again.forAgent().single()
        assertEquals(PhoneCallScene.Restaurant, forAgent.scene)
        assertEquals("13800000000", forAgent.number)
    }

    @Test fun unknownSceneIsDroppedAndContactNeedsANumber() {
        val store = CallTemplateStore(Backend())
        val row = store.save(CallTemplate("", "报警", "打 110", scene = "110", contact = "某人"))
        assertEquals("", row.scene)
        assertEquals("", row.contact)
    }

    @Test fun invalidOrUnsavedTemplatesAreRejected() {
        val backend = Backend()
        val store = CallTemplateStore(backend)
        assertThrows(IllegalArgumentException::class.java) { store.save(CallTemplate("", " ", "任务")) }
        assertThrows(IllegalArgumentException::class.java) { store.save(CallTemplate("", "名", "任".repeat(401))) }
        backend.writable = false
        assertThrows(IllegalStateException::class.java) { store.save(CallTemplate("", "名", "任务")) }
        assertEquals(emptyList<CallTemplate>(), store.items.value)
    }

    @Test fun unreadableStorageIsNeverOverwritten() {
        val backend = Backend().apply { value = "bad json" }
        val store = CallTemplateStore(backend)
        assertThrows(IllegalStateException::class.java) { store.save(CallTemplate("", "名", "任务")) }
        assertEquals("bad json", backend.value)
        assertTrue(store.loadFailed.value)
        assertEquals(emptyList<Any>(), store.forAgent())
    }
}
