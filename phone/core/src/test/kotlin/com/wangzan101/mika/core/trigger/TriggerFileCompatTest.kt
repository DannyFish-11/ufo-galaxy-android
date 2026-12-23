package com.wangzan101.mika.core.trigger

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** 计划文件的格式兼容：后加的字段都有缺省值，旧文件照读，不用的字段也不写出去。 */
class TriggerFileCompatTest {
    @Test fun oldTriggerFileStillLoads() {
        // 加小应用字段之前写下的计划文件（没有 miniappId、miniappFeed）
        val old = """{"triggers":[{"id":"t1","threadId":"th","goal":"看看天气","nextAtMs":1000,"intervalMs":60000}],""" +
            """"windows":[{"triggerId":"t1","dueAtMs":1000,"claimedAtMs":1000,"state":"Delivered"}]}"""
        val snapshot = Json.decodeFromString(TriggerSnapshot.serializer(), old)
        val t = snapshot.triggers.single()
        assertEquals("看看天气", t.goal)
        assertNull(t.miniappId)
        assertNull(t.miniappFeed)
        // 普通计划写回去时也不带这两个键，旧版 App 读得回
        val written = Json.encodeToString(TriggerSnapshot.serializer(), snapshot)
        assertFalse(written, written.contains("miniapp"))
        assertEquals(snapshot, Json.decodeFromString(TriggerSnapshot.serializer(), written))
    }

    @Test fun miniappFieldsRoundTrip() {
        val t = TriggerDefinition("t1", "th", "记价格", 1000, intervalMs = 60_000, miniappId = "ledger-1a2b", miniappFeed = "bank")
        val back = Json.decodeFromString(TriggerDefinition.serializer(), Json.encodeToString(TriggerDefinition.serializer(), t))
        assertEquals(t, back)
    }
}
