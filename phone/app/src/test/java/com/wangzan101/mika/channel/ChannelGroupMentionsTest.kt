package com.wangzan101.mika.channel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelGroupMentionsTest {
    /** 群里 @Mika 时贴的东西:代码块靠缩进表意,堆栈每行开头的空白是原文的一部分。 */
    private val pasted = "为什么报错\n```\n    def foo():\n        return 1\n```\n    at com.foo.Bar(Bar.java:12)\n        at com.foo.Baz(Baz.java:34)"

    @Test
    fun `code blocks and indented lines keep their spaces`() {
        assertEquals(pasted, ChannelGroupMentions.extractUserIdMention("<@123> $pasted", "123"))
        assertEquals(pasted, ChannelGroupMentions.extractTelegramGroupText("@Mika_Bot $pasted", "mika_bot", isReplyToBot = false))
    }

    @Test
    fun `extra spaces inside a plain line still collapse`() {
        // 正文里多打的空格照旧并成一个,标记两侧的空隙收干净,首尾的空白去掉
        assertEquals("check battery", ChannelGroupMentions.extractUserIdMention("<@!123>   check   battery", "123"))
        assertEquals("check battery", ChannelGroupMentions.extractTelegramGroupText("@Mika_Bot   check   battery", "mika_bot", isReplyToBot = false))
        assertEquals("", ChannelGroupMentions.extractUserIdMention("<@123>   ", "123"))
        // 代码块结束之后的正文照旧
        assertEquals("```\n  a  b\n```\ncheck battery", ChannelGroupMentions.extractUserIdMention("<@123> ```\n  a  b\n```\ncheck   battery", "123"))
    }

    @Test
    fun `no mention means no message`() {
        assertNull(ChannelGroupMentions.extractUserIdMention("hello <@124>", "123"))
        assertNull(ChannelGroupMentions.extractUserIdMention("hello", null))
        assertNull(ChannelGroupMentions.extractTelegramGroupText("hello @mika_bot2", "mika_bot", isReplyToBot = false))
        // 回复机器人的消息不要 @
        assertEquals("hi there", ChannelGroupMentions.extractTelegramGroupText("hi there", "mika_bot", isReplyToBot = true))
    }

    @Test
    fun `a mention with nothing after it is bare, anything carried makes it a request`() {
        // 各渠道去掉 @ 之后的文字都走这一条:只 @ 一下才忽略,带了字、附件或引用都照常收
        val bare = ChannelGroupMentions.extractUserIdMention("<@123>  ", "123")!!
        assertTrue(ChannelGroupMentions.isBareMention(bare, hasAttachments = false, quotesMessage = false))
        assertTrue(ChannelGroupMentions.isBareMention(
            ChannelGroupMentions.extractTelegramGroupText("@mika_bot", "mika_bot", isReplyToBot = false)!!,
            hasAttachments = false, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention("check battery", hasAttachments = false, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention(bare, hasAttachments = true, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention(bare, hasAttachments = false, quotesMessage = true))
    }
}
