package com.wangzan101.mika.wechat

import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.cap.wechat.WechatAccount
import com.wangzan101.mika.settings.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class WechatStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(data: ByteArray): ByteArray = data
    }

    @Test fun accountCursorAndPendingMessageSurviveReopen() {
        val dir = tmp.newFolder()
        val first = WechatStore(dir, cipher)
        first.saveAccount(WechatAccount("secret", "https://example.test", "bot", "owner"))
        first.setEnabled(true)
        first.rememberContext("owner", "context")
        val peer = first.peer("owner")
        assertTrue(first.journal("message-1", peer, "任务"))
        assertFalse(first.journal("message-1", peer, "任务"))
        first.saveCursor("next")

        val reopened = WechatStore(dir, cipher)
        assertEquals("secret", reopened.account()?.token)
        assertTrue(reopened.enabled())
        assertEquals("next", reopened.cursor())
        assertEquals("context", reopened.contextToken("owner"))
        assertEquals(peer, reopened.peer("owner"))
        assertEquals(listOf(PendingWechatMessage("message-1", peer, "任务")), reopened.pending())

        reopened.acknowledge("message-1")
        assertEquals(emptyList<PendingWechatMessage>(), WechatStore(dir, cipher).pending())
        assertFalse(reopened.journal("message-1", peer, "任务"))
        assertFalse(WechatStore(dir, cipher).journal("message-1", peer, "任务"))
    }

    @Test fun acknowledgementHistoryPrunesOldestFirstAndSurvivesReopen() {
        val dir = tmp.newFolder()
        val store = WechatStore(dir, cipher)
        val peer = ChannelPeer(WechatChannel.ID, "owner", "thread")
        val count = WechatStore.MAX_ACKNOWLEDGED_MESSAGES + 2
        repeat(count) { index ->
            val id = "message-$index"
            assertTrue(store.journal(id, peer, "任务 $index"))
            store.acknowledge(id)
        }

        val reopened = WechatStore(dir, cipher)
        assertTrue(reopened.journal("message-0", peer, "旧消息"))
        assertTrue(reopened.journal("message-1", peer, "旧消息"))
        for (index in 2 until count) {
            assertFalse("message-$index should remain deduplicated", reopened.journal("message-$index", peer, "重复"))
        }
    }

    @Test fun accountSwitchClearsPollingStateButTokenRefreshPreservesIt() {
        val dir = tmp.newFolder()
        val store = WechatStore(dir, cipher)
        store.saveAccount(WechatAccount("secret", "https://example.test", "bot", "owner"))
        store.setEnabled(true)
        store.saveCursor("next")
        store.rememberContext("owner", "context")
        val oldPeer = store.peer("owner")
        store.journal("old-pending", oldPeer, "待登记")
        store.journal("old-ack", oldPeer, "已登记")
        store.acknowledge("old-ack")

        store.saveAccount(WechatAccount("new-token", "https://example.test", "bot", "owner"))
        assertTrue(store.enabled())
        assertTrue(store.canUnlock(oldPeer))
        assertEquals("next", store.cursor())
        assertEquals("context", store.contextToken("owner"))
        assertEquals(oldPeer, store.peer("owner"))
        assertEquals(1, store.pending().size)
        assertFalse(store.journal("old-ack", oldPeer, "重复"))

        store.saveAccount(WechatAccount("secret", "https://example.test", "bot", "new-owner"))
        assertFalse(store.enabled())
        assertEquals("", store.cursor())
        assertEquals(null, store.contextToken("owner"))
        assertEquals(emptyList<PendingWechatMessage>(), store.pending())
        val newPeer = store.peer("new-owner")
        assertTrue(store.journal("old-ack", newPeer, "新账号消息"))
        assertTrue(newPeer.threadId != oldPeer.threadId)
        assertFalse(store.canUnlock(newPeer))
        store.setEnabled(true)
        assertTrue(store.canUnlock(newPeer))
        assertFalse(store.canUnlock(oldPeer))
    }

    @Test fun unbindClearsCredentialsAndChannelState() {
        val dir = tmp.newFolder()
        val store = WechatStore(dir, cipher)
        store.saveAccount(WechatAccount("secret", "https://example.test", "bot", "owner"))
        store.setEnabled(true)
        val oldPeer = store.peer("owner")
        assertTrue(store.canUnlock(oldPeer))
        store.clear()
        assertEquals(null, store.account())
        assertFalse(store.enabled())
        assertFalse(store.canUnlock(oldPeer))
        assertEquals("", store.cursor())
        val reopened = WechatStore(dir, cipher)
        assertEquals(null, reopened.account())
        assertFalse(reopened.canUnlock(oldPeer))

        reopened.saveAccount(WechatAccount("secret", "https://example.test", "bot", "owner"))
        reopened.setEnabled(true)
        val newPeer = reopened.peer("owner")
        assertTrue(reopened.canUnlock(newPeer))
        assertFalse(reopened.canUnlock(oldPeer))
    }

    @Test fun unlockRequiresTheBoundOwnerAndItsCurrentWechatThread() {
        val store = boundStore(tmp.newFolder())
        val peer = store.peer("owner")
        val otherPeer = store.peer("other-owner")

        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(otherPeer))
        assertFalse(store.canUnlock(peer.copy(channelId = "mcp")))
        assertFalse(store.canUnlock(peer.copy(peerId = "other-owner")))
        assertFalse(store.canUnlock(peer.copy(threadId = "forged-thread")))
        assertFalse(store.canUnlock(peer.copy(threadId = otherPeer.threadId)))
    }

    @Test fun unboundStoreCannotUnlock() {
        val store = WechatStore(tmp.newFolder(), cipher)
        assertFalse(store.canUnlock(ChannelPeer(WechatChannel.ID, "owner", "thread")))
    }

    @Test fun missingCredentialsCannotUnlock() {
        val dir = tmp.newFolder()
        val peer = boundStore(dir).peer("owner")
        assertTrue(File(dir, "account.enc").delete())

        val reopened = WechatStore(dir, cipher)
        assertEquals(null, reopened.account())
        assertFalse(reopened.canUnlock(peer))
    }

    @Test fun pausingReceptionBlocksUnlockUntilReceptionResumes() {
        val dir = tmp.newFolder()
        val store = boundStore(dir)
        val peer = store.peer("owner")
        store.setEnabled(false)
        assertFalse(store.canUnlock(peer))

        val reopened = WechatStore(dir, cipher)
        assertFalse(reopened.canUnlock(peer))
        reopened.setEnabled(true)
        assertTrue(reopened.canUnlock(peer))
    }

    @Test fun changingBotsForTheSameOwnerCannotReuseAnOldThread() {
        val store = boundStore(tmp.newFolder())
        val oldPeer = store.peer("owner")

        store.saveAccount(WechatAccount("other-token", "https://example.test", "other-bot", "owner"))
        store.setEnabled(true)
        assertFalse(store.canUnlock(oldPeer))
        val newPeer = store.peer("owner")
        assertTrue(store.canUnlock(newPeer))
        assertFalse(store.canUnlock(oldPeer))
    }

    @Test fun leftoverPerChannelGrantFileIsRemovedOnOpen() {
        val dir = tmp.newFolder()
        val peer = boundStore(dir).peer("owner")
        val grantFile = File(dir, "unlock.json")
        grantFile.writeText("""{"ownerId":"owner","botId":"bot","allowed":false}""")

        val reopened = WechatStore(dir, cipher)
        assertFalse(grantFile.exists())
        assertTrue(reopened.canUnlock(peer))
    }

    @Test fun failedRebindKeepsTheOldCredentials() {
        val dir = tmp.newFolder()
        val store = boundStore(dir)
        val peer = store.peer("owner")
        blockWrites(dir, "account.enc")

        assertThrows(IOException::class.java) {
            store.saveAccount(WechatAccount("new-token", "https://example.test", "bot", "owner"))
        }
        assertEquals("secret", store.account()?.token)
        assertTrue(store.canUnlock(peer))
        assertEquals("secret", WechatStore(dir, cipher).account()?.token)
    }

    @Test fun failedAccountSwitchKeepsTheOldLedgerOnDisk() {
        val dir = tmp.newFolder()
        val store = boundStore(dir)
        val peer = store.peer("owner")
        store.journal("pending", peer, "待登记")
        blockWrites(dir, "state.json")

        assertThrows(IOException::class.java) {
            store.saveAccount(WechatAccount("new-token", "https://example.test", "bot", "new-owner"))
        }
        val reopened = WechatStore(dir, cipher)
        assertEquals("owner", reopened.account()?.ownerId)
        assertEquals(listOf(PendingWechatMessage("pending", peer, "待登记")), reopened.pending())
    }

    @Test fun receptionWriteFailuresCannotAllowUnlock() {
        val dir = tmp.newFolder()
        val store = boundStore(dir)
        val peer = store.peer("owner")
        store.saveCursor("next")
        store.journal("pending", peer, "待登记")
        store.setEnabled(false)
        val blocker = blockWrites(dir, "state.json")

        assertThrows(IOException::class.java) { store.setEnabled(true) }
        assertFalse(store.enabled())
        assertFalse(store.canUnlock(peer))
        assertFalse(WechatStore(dir, cipher).canUnlock(peer))
        assertTrue(blocker.delete())
        store.setEnabled(true)
        assertTrue(store.canUnlock(peer))
        blockWrites(dir, "state.json")
        // 关闭没能落盘也要立刻在内存里生效
        assertThrows(IOException::class.java) { store.setEnabled(false) }
        assertFalse(store.enabled())
        assertFalse(store.canUnlock(peer))
        val reopened = WechatStore(dir, cipher)
        assertEquals("next", reopened.cursor())
        assertEquals(listOf(PendingWechatMessage("pending", peer, "待登记")), reopened.pending())
    }

    @Test fun boundOwnerPeerRequiresEnabledAccountContextTokenAndAnExistingThread() {
        val dir = tmp.newFolder()
        val store = WechatStore(dir, cipher)
        assertEquals(null, store.boundOwnerPeer())
        store.saveAccount(WechatAccount("secret", "https://example.test", "bot", "owner"))
        assertEquals(null, store.boundOwnerPeer())
        store.setEnabled(true)
        assertEquals(null, store.boundOwnerPeer())
        store.rememberContext("owner", "context")
        assertEquals(null, store.boundOwnerPeer())
        val peer = store.peer("owner")
        assertEquals(peer, store.boundOwnerPeer())
        store.setEnabled(false)
        assertEquals(null, store.boundOwnerPeer())
    }

    private fun boundStore(dir: File) = WechatStore(dir, cipher).apply {
        saveAccount(WechatAccount("secret", "https://example.test", "bot", "owner"))
        setEnabled(true)
    }

    private fun blockWrites(dir: File, name: String) = File(dir, "$name.tmp").apply { assertTrue(mkdir()) }
}
