package com.wangzan101.mika.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationHoldTest {
    private class FakeSettings(vararg start: Pair<String, String?>) : GlobalSettingPort {
        val values = mutableMapOf(*start)
        var failWrites = false
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?): Boolean {
            if (failWrites) return false
            if (value == null) values.remove(key) else values[key] = value
            return true
        }
    }

    private val w = "window_animation_scale"
    private val t = "transition_animation_scale"
    private val a = "animator_duration_scale"

    /** 旧版本关动画时记下的原值:还原时一项项写回、没设过的删掉,还原完清掉记录。 */
    @Test fun restoreWritesOriginalsBack() {
        val s = FakeSettings(w to "0", t to "0", a to "0")
        val store = MemoryMarker().apply { save(mapOf(w to "1.0", t to "0.5", a to null)) }
        val hold = AnimationHold(s, store)
        assertTrue(hold.holding)
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "1.0", t to "0.5"), s.values)
        assertNull(store.load())
        assertFalse(hold.holding)
    }

    /** 没有记录视为已还原,不碰系统设置。 */
    @Test fun noRecordIsLeftAlone() {
        val s = FakeSettings(w to "0", t to "0.0", a to "0")
        val hold = AnimationHold(s, MemoryMarker())
        assertFalse(hold.holding)
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "0", t to "0.0", a to "0"), s.values)
    }

    /** 写不回去的留在记录里下次再试;用户在这期间自己改过的不动。 */
    @Test fun failedRestoreStaysForLaterAndUserChangesWin() {
        val s = FakeSettings(w to "1.5", t to "0", a to "0")
        val store = MemoryMarker().apply { save(mapOf(w to "1", t to "1", a to "1")) }
        val hold = AnimationHold(s, store)
        s.failWrites = true
        assertFalse(hold.restore())
        assertEquals(mapOf(t to "1", a to "1"), store.load())
        s.failWrites = false
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "1.5", t to "1", a to "1"), s.values)
        assertNull(store.load())
    }
}
