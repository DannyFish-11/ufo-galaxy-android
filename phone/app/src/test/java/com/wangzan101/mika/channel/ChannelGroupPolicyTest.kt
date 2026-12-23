package com.wangzan101.mika.channel

import com.wangzan101.mika.core.run.ChannelPeer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChannelGroupPolicyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dm = ChannelPeer("discord", "owner-1", "dm-1")

    @Test fun togglesOffMeansOnlyOwnerDms() {
        val groups = ChannelGroups(tmp.newFolder().resolve("group_policy.json")) { "owner-1" }
        assertEquals(ChannelGroupPolicy(), groups.policy.value)
        assertNull(groups.peer("discord", "owner-1", "chan-1"))
        assertFalse(groups.accepts(dm))
        assertTrue(groups.allowsPhoneTasks(dm))
    }

    @Test fun threeTogglesGateOwnerAnyoneAndPhoneTasks() {
        val dir = tmp.newFolder()
        val groups = ChannelGroups(dir.resolve("group_policy.json")) { "owner-1" }

        groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val owner = checkNotNull(groups.peer("discord", "owner-1", "chan-1"))
        assertNull(groups.peer("discord", "bob", "chan-1"))
        assertTrue(groups.allowsPhoneTasks(owner))

        groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        val bob = checkNotNull(groups.peer("discord", "bob", "chan-1"))
        assertFalse(groups.allowsPhoneTasks(bob))
        // 群 + 发言人一条对话线,回复去群里
        assertEquals("chan-1", bob.group)
        assertTrue(bob.threadId != owner.threadId)

        groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true, allowNonOwnerPhoneTasks = true))
        assertTrue(groups.allowsPhoneTasks(bob))

        // 上层关了,下层跟着关;重新读出来一样
        groups.set(ChannelGroupPolicy(allowGroupMentions = false, allowAnyone = true, allowNonOwnerPhoneTasks = true))
        assertEquals(ChannelGroupPolicy(), ChannelGroups(dir.resolve("group_policy.json")) { "owner-1" }.policy.value)
        // 已经收下的群消息,开关一关就不再算数
        assertFalse(groups.accepts(owner))
    }

    @Test fun mentionExtraction() {
        assertEquals("check battery", ChannelGroupMentions.extractUserIdMention("<@12345> check battery", "12345"))
        assertEquals("check battery", ChannelGroupMentions.extractUserIdMention("<@!12345>   check   battery", "12345"))
        assertEquals("", ChannelGroupMentions.extractUserIdMention("<@12345>", "12345"))
        assertEquals("line one\nline two", ChannelGroupMentions.extractUserIdMention("<@12345> line one\nline two", "12345"))
        assertNull(ChannelGroupMentions.extractUserIdMention("hello everyone", "12345"))

        assertEquals("status?", ChannelGroupMentions.extractTelegramGroupText("@Mika_Bot status?", "mika_bot", isReplyToBot = false))
        assertNull(ChannelGroupMentions.extractTelegramGroupText("@mika_bot2 status?", "mika_bot", isReplyToBot = false))
        assertEquals("follow up", ChannelGroupMentions.extractTelegramGroupText("follow up", "mika_bot", isReplyToBot = true))
        assertNull(ChannelGroupMentions.extractTelegramGroupText("random chat", "mika_bot", isReplyToBot = false))
    }
}
