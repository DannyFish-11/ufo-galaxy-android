package com.wangzan101.mika.discord

import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordAttachment
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.cap.discord.DiscordReferencedMessage
import com.wangzan101.mika.core.cap.discord.DiscordUser
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.channel.ChannelGroupPolicy
import com.wangzan101.mika.channel.groupPeer
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class DiscordStoreAndChannelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.wangzan101.mika.i18n.ChineseTexts()

    private val passthroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    private val owner = DiscordUser("owner1", "alice")
    private val peer = ChannelPeer(DiscordChannel.ID, "owner1", "dm1")

    private fun sampleAccount() = DiscordAccount(
        botToken = "token",
        botUserId = "bot1",
        botUsername = "mika_bot",
        botDisplayName = "Galaxy",
        applicationId = "app1",
        ownerUserId = "owner1",
        ownerUsername = "alice",
        dmChannelId = "dm1",
        enabled = true,
    )

    private fun images(fail: Boolean) = object : DiscordImages {
        override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> =
            if (fail) throw IOException("too large") else listOf(SavedDiscordImage("/workspace/inbox/discord_${message.id}.png", 10L))
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private class Harness(val store: DiscordStore, val channel: DiscordChannel) {
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
    }

    /** 每张图片附件各存成一个文件(上面那个假实现不管几张都只存一个)。 */
    private fun everyImageSaved() = object : DiscordImages {
        override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> =
            message.imageAttachments().mapIndexed { index, _ -> SavedDiscordImage("/workspace/inbox/discord_${message.id}_$index.png", 10L) }
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private fun harness(
        ask: Delivery.Ask? = null,
        failImages: Boolean = false,
        save: DiscordImages = images(failImages),
        asks: (String) -> Delivery.Ask? = { ask },
    ): Harness {
        val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
        lateinit var h: Harness
        val channel = DiscordChannel(
            DiscordApi(OkHttpClient()), store, save, { 1024L }, { "images failed" },
            activeAsk = asks,
            reportImageFailure = { _, notice -> h.notices += notice },
        )
        h = Harness(store, channel)
        channel.start(ChannelInputSink { h.received += it })
        return h
    }

    private fun dm(id: String, text: String, quote: String? = null, image: Boolean = false) = DiscordMessage(
        id = id,
        channelId = "dm1",
        author = owner,
        content = text,
        attachments = if (image) listOf(DiscordAttachment("a$id", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")) else emptyList(),
        referencedMessage = quote?.let { DiscordReferencedMessage("q$id", it) },
    )

    @Test fun storePersistsAccountUnlockChecksAndDeduplicatesMessages() {
        val dir = tmp.newFolder()
        val store = DiscordStore(dir, passthroughCipher)
        assertNull(store.current())
        assertFalse(store.canUnlock(peer))

        store.saveAccount(sampleAccount())
        assertTrue(store.isOwner("owner1", "dm1"))
        assertFalse(store.isOwner("other", "dm1"))
        assertFalse(store.isOwner("owner1", "other_dm"))

        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "owner1", "other_dm")))
        // 群里的消息不能解锁，主人本人发的也不行
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "owner1", "dm1", group = "G1")))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "other", "dm1")))
        assertFalse(store.canUnlock(ChannelPeer("wechat", "owner1", "dm1")))

        assertNotNull(store.journal("m1", peer, "hello"))
        assertNull(store.journal("m1", peer, "hello"))
        store.acknowledge("m1")
        assertTrue(store.hasMessage("m1"))

        val reloaded = DiscordStore(dir, passthroughCipher)
        assertNotNull(reloaded.current())
        assertTrue(reloaded.canUnlock(peer))
        assertTrue(reloaded.hasMessage("m1"))

        // 关掉接收后不再解锁
        reloaded.setEnabled(false)
        assertFalse(reloaded.canUnlock(peer))

        reloaded.clear()
        assertFalse(reloaded.canUnlock(peer))
    }

    @Test fun leftoverPerChannelGrantFileIsRemovedOnOpen() {
        val dir = tmp.newFolder()
        val grantFile = File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        DiscordStore(dir, passthroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test fun channelFiltersNonOwnerAndRoutesQuotedAndStopMessages() = runTest {
        val h = harness()
        h.channel.handleIncoming(DiscordMessage("m1", "dm1", null, DiscordUser("stranger", "bob"), "hello"))
        h.channel.handleIncoming(DiscordMessage("m2", "dm1", "guild1", owner, "hello"))
        h.channel.handleIncoming(dm("m3", "!pair ABC123"))
        assertTrue(h.received.isEmpty())

        h.channel.handleIncoming(dm("m4", "summarize this", quote = "old text"))
        h.channel.handleIncoming(dm("m4", "summarize this"))
        h.channel.handleIncoming(dm("m5", "/stop"))

        assertEquals(2, h.received.size)
        assertEquals("> old text\n\nsummarize this", (h.received[0] as ChannelInput.Text).text)
        assertEquals("/stop", (h.received[1] as ChannelInput.Text).text)
    }

    /** 任务在等回答时,私信里的回复要带上提问编号,网关才会当回答;没引用的「停止」不带,停整条线。 */
    @Test fun replyWhileAskIsOpenCarriesAskIdExceptBareStop() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "dm1", "ask-1", Delivery.Ask.Kind.Input, "Which one?"))
        h.channel.handleIncoming(dm("m1", "the blue one"))
        h.channel.handleIncoming(dm("m2", "stop"))
        h.channel.handleIncoming(dm("m3", "stop", quote = "Which one?"))
        h.channel.handleIncoming(dm("m4", "this", image = true))

        val texts = h.received.map { it as ChannelInput.Text }
        assertEquals(listOf("ask-1", null, "ask-1", "ask-1"), texts.map { it.replyToAskId })
        assertEquals(listOf(false, false, false, true), texts.map { it.requireMatchingAsk })
    }

    @Test fun confirmAskIsNotAnsweredByChat() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "dm1", "ask-1", Delivery.Ask.Kind.Confirm, "Pay?"))
        h.channel.handleIncoming(dm("m1", "yes"))
        assertNull((h.received.single() as ChannelInput.Text).replyToAskId)
    }

    /** 图片收不下来:只回一条提示并确认,不把提示当成用户的话起任务。 */
    @Test fun imageFailureSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness(failImages = true)
        h.channel.handleIncoming(dm("m1", "look at this", image = true))

        assertTrue(h.received.isEmpty())
        assertEquals("images failed", h.notices.single().text)
        assertTrue(h.store.hasMessage("m1"))
        assertTrue(h.store.pending().isEmpty())
    }

    /** 文件、语音这类收不了的消息:回一句不支持,不起任务;带了字也一样(不能丢下附件开跑)。 */
    @Test fun unsupportedAttachmentSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness()
        val file = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        h.channel.handleIncoming(dm("m1", "summarize this").copy(attachments = listOf(file)))

        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        assertTrue(h.store.pending().isEmpty())
    }

    /** 图片和文件混在一条消息里:图片照常起任务,收不了的文件另回一句提示,不整条判成不支持(同 Telegram 相册里混着视频)。 */
    @Test fun imagesMixedWithAnotherFileStillStartTheTaskAndNoticeTheFile() = runTest {
        val h = harness(save = everyImageSaved())
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")
        val shot = DiscordAttachment("p2", "shot.png", 10L, "https://cdn.example/shot.png", contentType = "image/png")
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        val message = dm("m1", "look at these").copy(attachments = listOf(photo, shot, pdf))

        h.channel.handleIncoming(message)

        val task = h.received.single() as ChannelInput.Text
        assertEquals("look at these\n附件:/workspace/inbox/discord_m1_0.png(10 B)\n附件:/workspace/inbox/discord_m1_1.png(10 B)", task.text)
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        assertEquals("m1", h.store.catchUpCursor())

        h.channel.acknowledge("m1")
        h.channel.handleIncoming(message)
        assertEquals(1, h.received.size)
        assertEquals(1, h.notices.size)
    }

    /**
     * 回复一条带文件、语音的消息再写一句话:被回复的附件进不了任务,和这条消息自己带文件一样回一句提示,不丢下附件按那句话起任务;
     * 这条消息自己带了图时,图片本身就是内容,照常起任务。
     */
    @Test fun quotedFileWithATextReplyGetsTheNoticeInsteadOfATaskWithoutTheFile() = runTest {
        val h = harness(save = everyImageSaved())
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        val quoted = DiscordReferencedMessage("q", "the report", attachments = listOf(pdf))
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")

        h.channel.handleIncoming(dm("m1", "summarize this").copy(referencedMessage = quoted))
        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)

        h.channel.handleIncoming(dm("m2", "and this one").copy(attachments = listOf(photo), referencedMessage = quoted))
        val task = h.received.single() as ChannelInput.Text
        assertEquals("> the report\n\nand this one\n附件:/workspace/inbox/discord_m2_0.png(10 B)", task.text)
        assertEquals(1, h.notices.size)
    }

    /** 那句提示跟着这条消息的记录一起落盘:任务中心确认之前重投,提示和任务一起再交一遍。 */
    @Test fun mixedMessageIsReplayedTogetherWithItsNotice() = runTest {
        val h = harness()
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        h.channel.handleIncoming(dm("m1", "look at this").copy(attachments = listOf(photo, pdf)))
        h.channel.replayPending()
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)

        h.channel.acknowledge("m1")
        h.channel.replayPending()
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)
    }

    /**
     * 能不能起任务只看这条消息自己带没带图:回复一条带图的消息、自己只发了一个文件,整条只回提示,
     * 不拿引用里的图起任务(那样文件被丢、任务做的不是用户要的);只发文字时引用里的图照旧带进任务。
     */
    @Test fun quotedImagesDoNotExcuseAnUnsupportedFileButStillJoinATextReply() = runTest {
        val h = harness(save = everyImageSaved())
        val quotedPhoto = DiscordAttachment("q1", "old.png", 10L, "https://cdn.example/old.png", contentType = "image/png")
        val quote = DiscordReferencedMessage("q", "", attachments = listOf(quotedPhoto))
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")

        h.channel.handleIncoming(dm("m1", "summarize this file").copy(attachments = listOf(pdf), referencedMessage = quote))
        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)

        h.channel.handleIncoming(dm("m2", "what is in it").copy(referencedMessage = quote))
        val task = h.received.single() as ChannelInput.Text
        assertEquals("what is in it\n附件:/workspace/inbox/discord_m2_0.png(10 B)", task.text)
        assertEquals(1, h.notices.size)
    }

    @Test fun unacknowledgedMessagesAreReplayedAfterReconnect() = runTest {
        val h = harness()
        h.channel.handleIncoming(dm("m1", "first"))
        h.channel.replayPending()
        assertEquals(listOf("m1", "m1"), h.received.map { (it as ChannelInput.Text).messageId })

        h.channel.acknowledge("m1")
        h.channel.replayPending()
        assertEquals(2, h.received.size)
    }

    @Test fun resultGoesOutAsNewMessageAndDeletesItsRunsPlaceholder() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"dm1"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"m2","channel_id":"dm1"}"""))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Galaxy is thinking…"))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Galaxy is thinking…"))
            server.takeRequest(); server.takeRequest()

            server.enqueue(MockResponse().setBody("""{"id":"m3","channel_id":"dm1"}"""))
            server.enqueue(MockResponse().setResponseCode(204))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "All done")))

            val result = server.takeRequest()
            assertEquals("POST", result.method)
            assertTrue(result.body.readUtf8().contains("All done"))
            val delete = server.takeRequest()
            assertEquals("DELETE", delete.method)
            assertEquals("/api/v10/channels/dm1/messages/m1", delete.path)
        } finally {
            server.shutdown()
        }
    }

    @Test fun reconnectCatchesUpOwnerMessagesAfterTheLastOneSeen() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            channel.handleIncoming(guild("1004", owner, "<@bot1> another task"))
            channel.acknowledge("1004")
            received.clear()
            // 接口按新到旧给;机器人自己的、别人的都不收
            server.enqueue(MockResponse().setBody("""[
                {"id":"1003","channel_id":"dm1","author":{"id":"bot1","username":"mika","bot":true},"content":"reply"},
                {"id":"1002","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"second"},
                {"id":"999","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"old"},
                {"id":"1001","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"first"}
            ]"""))

            channel.catchUp()

            assertTrue(server.takeRequest().path!!.startsWith("/api/v10/channels/dm1/messages?after=1000"))
            assertEquals(listOf("1001", "1002"), received.map { (it as ChannelInput.Text).messageId })
        } finally {
            server.shutdown()
        }
    }

    // 离线期间积了不止一页(一次最多给 100 条):接着往前翻到上次收过的那条为止,更早的也照旧从旧到新收下
    @Test fun reconnectCatchesUpABacklogLongerThanOnePage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            received.clear()
            // 带 after 时接口给紧挨着那条之后的一页(从新到旧):第一页给满了,用这一页最新那条接着往后翻,第二页不满就是取完了
            server.enqueue(MockResponse().setBody(historyPage((1100 downTo 1001).toList())))
            server.enqueue(MockResponse().setBody(historyPage(listOf(1102, 1101))))

            channel.catchUp()

            assertEquals((1001..1102).map(Int::toString), received.map { (it as ChannelInput.Text).messageId })
            assertEquals("1102", store.catchUpCursor())
            val first = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/v10/channels/dm1/messages?after=1000&limit=100", first.path)
            val second = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/v10/channels/dm1/messages?after=1100&limit=100", second.path)
        } finally {
            server.shutdown()
        }
    }

    /** 接口给的一页私信历史(从新到旧):[ids] 依次是主人消息的编号。 */
    private fun historyPage(ids: List<Int>) = ids.joinToString(",", "[", "]") {
        """{"id":"$it","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"task $it"}"""
    }

    @Test fun freshBindingDoesNotReplayHistory() = runTest {
        val h = harness()
        h.channel.catchUp()
        assertTrue(h.received.isEmpty())
    }

    private val stranger = DiscordUser("stranger", "bob")

    private fun guild(id: String, author: DiscordUser, text: String, image: Boolean = false) =
        dm(id, text, image = image).copy(channelId = "chan1", guildId = "guild1", author = author)

    @Test fun guildMessagesAreIgnoredAndNotSavedWhileTogglesAreOff() = runTest {
        val h = harness()
        h.channel.handleIncoming(guild("g1", owner, "<@bot1> check battery"))
        assertTrue(h.received.isEmpty())
        assertFalse(h.store.hasMessage("g1"))

        // 开了以后,没 @ 的群消息也不记
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g2", owner, "just chatting"))
        assertTrue(h.received.isEmpty())
        assertFalse(h.store.hasMessage("g2"))
    }

    /** 群里一人一条对话线:主人的任务在等回答时,别人的话不会被当成回答,别人说「停」也只停自己那条。 */
    @Test fun guildMentionsAreKeyedPerSenderSoStrangersCannotAnswerOrStopOwnersTask() = runTest {
        val ownerThread = groupPeer(DiscordChannel.ID, "owner1", "chan1").threadId
        val ask = Delivery.Ask("d1", ownerThread, "ask-1", Delivery.Ask.Kind.Input, "Which one?")
        val h = harness(asks = { thread -> ask.takeIf { thread == ownerThread } })
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))

        h.channel.handleIncoming(guild("g1", stranger, "<@bot1> the second one"))
        h.channel.handleIncoming(guild("g2", stranger, "<@!bot1> /stop"))
        h.channel.handleIncoming(guild("g3", owner, "<@bot1> the first one"))

        val (a, b, c) = h.received.map { it as ChannelInput.Text }
        assertEquals("the second one", a.text)
        assertNull(a.replyToAskId)
        assertEquals("/stop", b.text)
        assertTrue(a.peer.threadId == b.peer.threadId && a.peer.threadId != ownerThread)
        assertEquals(ownerThread, c.peer.threadId)
        assertEquals("ask-1", c.replyToAskId)
        assertTrue(h.received.all { it.peer.group == "chan1" })
    }

    @Test fun ownerOnlyModeIgnoresOthersAndImageOnlyMentionStillCounts() = runTest {
        val h = harness()
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g1", stranger, "<@bot1> hi"))
        h.channel.handleIncoming(guild("g2", owner, "<@bot1>"))
        assertTrue(h.received.isEmpty())

        h.channel.handleIncoming(guild("g3", owner, "<@bot1>", image = true))
        assertEquals(1, h.received.size)
        assertTrue((h.received[0] as ChannelInput.Text).text.contains("/workspace/inbox/discord_g3.png"))
    }

    @Test fun groupRepliesGoToTheGuildChannel() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
            val peer = groupPeer(DiscordChannel.ID, "stranger", "chan1")
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"chan1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "Hello")))
            assertEquals("/api/v10/channels/chan1/messages", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    /** 频道里那一轮的图片结果和文字一样引用 @Mika 的那条;私聊里没有可引用的来源,不带。 */
    @Test fun anotherMentionDoesNotRetargetEarlierTextOrImage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            val sent = object : DiscordImages {
                override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> = emptyList()
                override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = true
                override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = byteArrayOf(1, 2, 3)
            }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, sent, { 1024L }, { "images failed" },
            )
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(guild("g9", owner, "<@bot1> 画只猫"))
            val inGuild = received.single().peer
            channel.handleIncoming(guild("g10", owner, "<@bot1> another task"))
            assertEquals(inGuild.threadId, received.last().peer.threadId)
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"chan1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(inGuild, Delivery.Result("result:first", inGuild.threadId, "First result")))
            val reply = server.takeRequest().body.readUtf8()
            assertTrue(reply, reply.contains("\"message_id\":\"g9\""))
            val image = Delivery.Image(RunDeliveryIds.result("run-1"), inGuild.threadId, "/workspace/out/cat.png", "cat.png", 3)
            repeat(2) { server.enqueue(MockResponse().setBody("""{"id":"m2","channel_id":"chan1"}""")) }

            assertEquals(SendOutcome.Delivered, channel.send(inGuild, image))
            val quoted = server.takeRequest().body.readUtf8()
            assertTrue(quoted, quoted.contains("\"message_reference\":{\"message_id\":\"g9\",\"fail_if_not_exists\":false}"))
            assertEquals(SendOutcome.Delivered, channel.send(peer, image.copy(threadId = peer.threadId)))
            assertFalse(server.takeRequest().body.readUtf8().contains("message_reference"))
        } finally {
            server.shutdown()
        }
    }
}
