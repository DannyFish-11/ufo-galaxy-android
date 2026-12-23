package com.wangzan101.mika.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryMarker : MarkerStore {
    var saved: Map<String, String?>? = null
    override fun load() = saved
    override fun save(values: Map<String, String?>) { saved = values }
    override fun clear() { saved = null }
}

class AudioMuteTest {
    private class FakeAudio(val modes: MutableMap<String, String>) : AudioPort {
        var online = true
        override fun mode(packageName: String) = if (online) modes[packageName] ?: "default" else null
        override fun mute(packageName: String): Boolean = online.also { if (it) modes[packageName] = "ignore" }
        override fun setMode(packageName: String, mode: String): Boolean = online.also { if (it) modes[packageName] = mode }
    }

    @Test
    fun restoresPriorModesAfterCrash() {
        val audio = FakeAudio(mutableMapOf("a.app" to "allow"))
        val store = MemoryMarker()
        val mute = AudioMute(audio, store)
        assertTrue(mute.mute("a.app"))
        assertTrue(mute.mute("b.app"))
        assertTrue(mute.mute("a.app")) // 再次静音不能把 ignore 记成原值
        assertEquals("ignore", audio.modes["a.app"])

        // 进程崩溃:新实例按持久化记录恢复
        assertTrue(AudioMute(audio, store).restoreAll())
        assertEquals("allow", audio.modes["a.app"])
        assertEquals("default", audio.modes["b.app"])
        assertNull(store.saved)
    }

    @Test
    fun unreadableModeMeansNotMuted() {
        val audio = FakeAudio(mutableMapOf()).apply { online = false }
        val store = MemoryMarker()
        assertFalse(AudioMute(audio, store).mute("a.app"))
        assertNull(store.saved)
    }

    @Test
    fun failedRestoreKeepsRecord() {
        val audio = FakeAudio(mutableMapOf("a.app" to "allow"))
        val store = MemoryMarker()
        AudioMute(audio, store).mute("a.app")
        audio.online = false
        assertFalse(AudioMute(audio, store).restoreAll())
        assertEquals(mapOf("a.app" to "allow"), store.saved)
    }

    @Test
    fun restoreOneForTakeoverThenMuteAgain() {
        val audio = FakeAudio(mutableMapOf("a.app" to "allow"))
        val store = MemoryMarker()
        val mute = AudioMute(audio, store)
        mute.mute("a.app")
        mute.mute("b.app")
        assertTrue(mute.restore("a.app"))
        assertEquals("allow", audio.modes["a.app"])
        assertEquals("ignore", audio.modes["b.app"])
        assertEquals(mapOf("b.app" to "default"), store.saved)
        // 交还后重新静音,原值仍是 allow
        assertTrue(mute.mute("a.app"))
        assertTrue(mute.restoreAll())
        assertEquals("allow", audio.modes["a.app"])
    }

    /** 两个任务共用记录的接法(同 TaskRecovery.audioMute):原值抄别的记录,别的在跑的任务还静着就不写回。 */
    private fun runs(audio: AudioPort, stores: Map<String, MemoryMarker>, live: MutableSet<String>, lock: Any = Any()) =
        stores.mapValues { (name, store) ->
            AudioMute(
                audio, store,
                priorElsewhere = { key -> stores.filterKeys { it != name }.values.mapNotNull { it.load() }.firstOrNull { key in it }?.get(key) },
                heldElsewhere = { key -> stores.filterKeys { it != name && it in live }.values.any { it.load()?.containsKey(key) == true } },
                lock = lock,
            )
        }

    // #1049:两个任务先后静同一个 App,不论谁先收尾,最后都回到静音前的原值,不会锁成静音值
    @Test fun sequentialRunsOnTheSameAppRestoreTheOriginalWhicheverEndsFirst() {
        for (firstToEnd in listOf("a", "b")) {
            val audio = FakeAudio(mutableMapOf("qq.app" to "allow", "qq.app@10" to "allow"))
            val stores = mapOf("a" to MemoryMarker(), "b" to MemoryMarker())
            val live = mutableSetOf("a", "b")
            val mutes = runs(audio, stores, live)
            for (key in listOf("qq.app", "qq.app@10")) {
                assertTrue(mutes.getValue("a").mute(key))
                assertTrue(mutes.getValue("b").mute(key))
            }
            val lastToEnd = if (firstToEnd == "a") "b" else "a"
            assertTrue(mutes.getValue(firstToEnd).restoreAll())
            live -= firstToEnd
            // 另一个任务还在用:先放手的不写回
            assertEquals("ignore", audio.modes["qq.app"])
            assertTrue(mutes.getValue(lastToEnd).restoreAll())
            assertEquals("allow", audio.modes["qq.app"])
            assertEquals("allow", audio.modes["qq.app@10"])
            assertNull(stores.getValue("a").saved)
            assertNull(stores.getValue("b").saved)
        }
    }

    // 用户要它出声(接管、主屏上看得见、明确恢复)时,别的任务还静着也照样写回
    @Test fun forcedRestoreWritesEvenWhileAnotherRunHoldsIt() {
        val audio = FakeAudio(mutableMapOf("qq.app" to "allow"))
        val stores = mapOf("a" to MemoryMarker(), "b" to MemoryMarker())
        val mutes = runs(audio, stores, mutableSetOf("a", "b"))
        mutes.getValue("a").mute("qq.app")
        mutes.getValue("b").mute("qq.app")
        assertTrue(mutes.getValue("a").restore("qq.app"))
        assertEquals("ignore", audio.modes["qq.app"])
        assertTrue(mutes.getValue("b").restore("qq.app", force = true))
        assertEquals("allow", audio.modes["qq.app"])
    }
}
