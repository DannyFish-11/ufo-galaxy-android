package com.wangzan101.mika.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 删小应用的几步：先撤计划，撤不掉就整个不删；胶囊那格拿不下来只记下、照样删。 */
class MiniAppDeleteTest {
    @Test fun stepsRunInOrder() {
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "capsule", "store"), done)
        assertNull(err)
    }

    @Test fun feedsThatCannotBeRemovedStopTheDelete() {
        // 计划撤不掉还删存储的话，计划会以「不在了」的小应用一次次跑：整个不删、往外抛
        val done = mutableListOf<String>()
        val thrown = runCatching {
            MiniApps.deleteSteps({ error("triggers file locked") }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        }.exceptionOrNull()
        assertEquals("triggers file locked", thrown?.message)
        assertEquals(emptyList<String>(), done)
    }

    @Test fun capsuleFailureStillDeletes() {
        // 胶囊那格点开时本来就按「不在了」兜底：拿不下来不挡删除，交回去记日志
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { error("prefs") }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "store"), done)
        assertTrue(err is IllegalStateException)
    }
}
