package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPoolManagerTest {
    @Test fun registeringUnchangedKeysPreservesRotationAndCooldown() {
        val manager = KeyPoolManager(clock = { 1_000L })
        val selected = (1..3).map {
            manager.register("p", "keyA,keyB,keyC")
            manager.getActiveKey("p")
        }
        assertEquals(listOf("keyA", "keyB", "keyC"), selected)
        manager.markRateLimited("p", "keyA", 10_000L)
        manager.register("p", "keyA,keyB,keyC")
        assertEquals("keyC", manager.getActiveKey("p"))
        manager.register("p", "keyA,keyB,keyC")
        assertEquals("keyB", manager.getActiveKey("p"))
    }


    @Test
    fun parseKeysHandlesMultipleFormats() {
        val manager = KeyPoolManager()

        // Comma separated
        val comma = manager.parseKeys("key1, key2,  key3 ")
        assertEquals(listOf("key1", "key2", "key3"), comma)

        // Newline separated
        val newline = manager.parseKeys("keyA\nkeyB\r\nkeyC")
        assertEquals(listOf("keyA", "keyB", "keyC"), newline)

        // Semicolon separated
        val semicolon = manager.parseKeys("keyX; keyY; keyZ")
        assertEquals(listOf("keyX", "keyY", "keyZ"), semicolon)

        // JSON bracket format with quotes
        val bracket = manager.parseKeys("[\"key_1\", \"key_2\"]")
        assertEquals(listOf("key_1", "key_2"), bracket)

        // Deduplication and empty string filtering
        val dedup = manager.parseKeys("k1, k1, , k2, \n, k1")
        assertEquals(listOf("k1", "k2"), dedup)

        // Null or blank
        assertTrue(manager.parseKeys(null).isEmpty())
        assertTrue(manager.parseKeys("   ").isEmpty())
    }

    @Test
    fun getActiveKeyRotatesRoundRobin() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime })

        manager.register("provider1", "keyA, keyB")

        assertEquals("keyA", manager.getActiveKey("provider1"))
        assertEquals("keyB", manager.getActiveKey("provider1"))
        assertEquals("keyA", manager.getActiveKey("provider1"))
    }

    @Test
    fun rateLimitedKeyBypassedAndAutoRecovers() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)

        manager.register("provider1", "key1, key2")

        // First is key1
        assertEquals("key1", manager.getActiveKey("provider1"))

        // Key1 hits 429
        manager.markRateLimited("provider1", "key1", retryAfterMs = 5_000L)

        // Immediate next call MUST be key2
        assertEquals("key2", manager.getActiveKey("provider1"))
        assertEquals("key2", manager.getActiveKey("provider1"))

        // Now key2 also hits 429
        manager.markRateLimited("provider1", "key2", retryAfterMs = 10_000L)

        // Both are in cooldown, pool exhausted
        assertNull(manager.getActiveKey("provider1"))

        // Advance time past key1's reset (5,000ms)
        fakeTime += 6_000L
        assertEquals("key1", manager.getActiveKey("provider1"))

        // Advance time past key2's reset (10,000ms)
        fakeTime += 5_000L
        assertEquals(setOf("key1", "key2"), usableKeys(manager, "provider1"))
    }

    @Test
    fun exhaustedKeyNeverRecovers() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime })

        manager.register("provider1", "badKey, goodKey")
        manager.markExhausted("provider1", "badKey")

        assertEquals("goodKey", manager.getActiveKey("provider1"))

        // Advance time far into future
        fakeTime += 100_000_000L
        assertEquals("goodKey", manager.getActiveKey("provider1"))
    }

    @Test
    fun rejected401MarksExhaustedInsteadOfCooldown() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)

        manager.register("provider1", "badKey, goodKey")
        assertEquals("badKey", manager.getActiveKey("provider1"))

        // 坏 key 撞 401:是耗尽,不是限流冷却
        manager.markRejected("provider1", "badKey", status = 401, retryAfterMs = 5_000L)
        assertEquals("goodKey", manager.getActiveKey("provider1"))

        // 冷却时长过去也不会复活(耗尽是永久的)
        fakeTime += 100_000L
        assertEquals("goodKey", manager.getActiveKey("provider1"))
    }

    @Test
    fun rejected403MarksExhausted() {
        val manager = KeyPoolManager()
        manager.register("provider1", "bannedKey, goodKey")
        manager.getActiveKey("provider1") // badKey 轮到 bannedKey

        manager.markRejected("provider1", "bannedKey", status = 403)
        assertEquals("goodKey", manager.getActiveKey("provider1"))
    }

    @Test
    fun rejected429StillCooldownsAndRecovers() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)

        manager.register("provider1", "key1, key2")
        assertEquals("key1", manager.getActiveKey("provider1"))

        // 429 仍是临时冷却,冷却期满回到轮询
        manager.markRejected("provider1", "key1", status = 429, retryAfterMs = 5_000L)
        assertEquals("key2", manager.getActiveKey("provider1"))
        fakeTime += 6_000L
        assertEquals("key1", manager.getActiveKey("provider1"))
    }

    /** 报给界面的拒绝名单:401/403 标耗尽的在列,限流冷却中的不在,别家池的不混进来;429 的冷却照旧不受影响。 */
    @Test fun rejectedKeysAreReportedUntilEnabledAgain() {
        var fakeTime = 1_000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)
        manager.register("provider1", "key1, key2, key3")
        manager.register("provider2", "other")

        manager.markRejected("provider1", "key1", status = 401)
        manager.markRejected("provider1", "key2", retryAfterMs = 5_000L, status = 429)
        assertEquals(mapOf("provider1" to setOf("key1")), manager.rejected.value)

        manager.reactivate("provider1")
        assertEquals(emptyMap<String, Set<String>>(), manager.rejected.value)
        // 只放回被拒绝的 key1;key2 还在冷却,池里能用的是另外两把
        assertEquals(setOf("key1", "key3"), (1..4).map { manager.getActiveKey("provider1") }.toSet())
        // 放回的密钥又被拒,再报出来
        manager.markRejected("provider1", "key1", status = 403)
        assertEquals(mapOf("provider1" to setOf("key1")), manager.rejected.value)
    }

    /**
     * 被标成被拒绝的密钥只要用成功一次就回到轮换:池里没有可用密钥时请求落回被标过的那把,用成功了不能还挂着「被拒绝」。
     * 走的是请求路径真正用的那一套:池现取、轮换入口经 [KeyPoolManager.ledger] 记账。
     */
    @Test fun aKeyThatSucceedsIsNoLongerRejected() = kotlinx.coroutines.test.runTest {
        val manager = KeyPoolManager(defaultCooldownMs = 10_000L)
        manager.register("provider1", listOf("key1", "key2"))
        manager.markRejected("provider1", "key1", status = 401)
        manager.markRejected("provider1", "key2", status = 429)
        assertNull(manager.getActiveKey("provider1"))

        val next = { manager.getActiveKey("provider1") ?: "key1" }
        assertEquals("ok", withKeyRotationOnFailure(next, manager.ledger("provider1")) { "ok" })
        assertEquals(emptyMap<String, Set<String>>(), manager.rejected.value)
        assertEquals(setOf("key1"), (1..3).map { manager.getActiveKey("provider1") }.toSet())

        // 冷却中的那把用成功了也立即回来;用成功不影响别的池
        manager.register("provider2", listOf("other"))
        manager.markRejected("provider2", "other", status = 403)
        manager.ledger("provider1").accepted("key2")
        assertEquals(setOf("key1", "key2"), usableKeys(manager, "provider1"))
        assertEquals(mapOf("provider2" to setOf("other")), manager.rejected.value)
    }

    /** 移除后重新保存同一把密钥:它重新入池,不再算被拒绝。 */
    @Test fun savingTheKeysAgainClearsARejectedKey() {
        val manager = KeyPoolManager()
        manager.register("provider1", listOf("key1", "key2"))
        // 另一家池里有同名密钥:各家的拒绝名单互不影响
        manager.register("provider2", listOf("key1"))
        manager.markRejected("provider1", "key1", status = 401)
        manager.markRejected("provider2", "key1", status = 401)

        // 请求时反复注册同一份配置:被拒的密钥不因这个被放回
        manager.register("provider1", "key1, key2")
        assertEquals(mapOf("provider1" to setOf("key1"), "provider2" to setOf("key1")), manager.rejected.value)

        manager.register("provider1", listOf("key2"))
        manager.register("provider1", listOf("key1", "key2"))
        assertEquals(mapOf("provider2" to setOf("key1")), manager.rejected.value)
        assertEquals(setOf("key1", "key2"), usableKeys(manager, "provider1"))
    }

    /** 池里现在能轮到的密钥:多取几轮,看出现过哪几把。 */
    private fun usableKeys(manager: KeyPoolManager, id: String): Set<String> =
        (1..6).mapNotNull { manager.getActiveKey(id) }.toSet()
}
