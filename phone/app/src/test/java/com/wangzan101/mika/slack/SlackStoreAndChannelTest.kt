package com.wangzan101.mika.slack

import com.wangzan101.mika.channel.ChannelGroupPolicy
import com.wangzan101.mika.channel.groupPeer
import com.wangzan101.mika.core.cap.slack.SLACK_MENTION
import com.wangzan101.mika.core.cap.slack.SlackApi
import com.wangzan101.mika.core.cap.slack.SlackFile
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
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

class SlackStoreAndChannelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.wangzan101.mika.i18n.ChineseTexts()

    private val passthroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    private val peer = ChannelPeer(SlackChannel.ID, "U_OWNER", "D_DM")

    private fun sampleAccount() = SlackAccount(
        botToken = "xoxb-test",
        appToken = "xapp-test",
        botUserId = "U_BOT",
        botName = "Galaxy",
        teamId = "T1",
        teamName = "Acme",
        ownerUserId = "U_OWNER",
        dmChannelId = "D_DM",
        enabled = true,
    )

    private fun images(fail: Boolean) = object : SlackImages {
        override suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage> =
            if (fail) throw IOException("too large") else listOf(SavedSlackImage("/workspace/inbox/slack_${message.eventId}.png", 10L))
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private class Harness(val store: SlackStore, val channel: SlackChannel) {
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
    }

    private fun harness(
        ask: Delivery.Ask? = null,
        failImages: Boolean = false,
        store: SlackStore = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) },
    ): Harness {
        lateinit var h: Harness
        val channel = SlackChannel(
            SlackApi(OkHttpClient()), store, images(failImages), { 1024L }, { "images failed" },
            activeAsk = { ask },
            reportImageFailure = { _, notice -> h.notices += notice },
        )
        h = Harness(store, channel)
        channel.start(ChannelInputSink { h.received += it })
        return h
    }

    private suspend fun Harness.receive(message: SlackMessage) {
        val account = checkNotNull(store.current())
        channel.stageIncoming(message, account)
        channel.drainIncoming(account)
    }

    private fun dm(id: String, text: String, threadTs: String? = null, image: Boolean = false) = SlackMessage(
        eventId = id,
        channelId = "D_DM",
        channelType = "im",
        userId = "U_OWNER",
        teamId = "T1",
        text = text,
        threadTs = threadTs,
        files = if (image) listOf(SlackFile("F$id", "photo.png", "image/png", 10L, "https://files.slack.com/photo.png")) else emptyList(),
    )

    @Test fun storePersistsAccountUnlockChecksAndDeduplicatesMessages() {
        val dir = tmp.newFolder()
        val store = SlackStore(dir, passthroughCipher)
        assertNull(store.current())
        assertFalse(store.canUnlock(peer))

        store.saveAccount(sampleAccount())
        assertTrue(store.isOwner("U_OWNER", "D_DM"))
        assertFalse(store.isOwner("U_OTHER", "D_DM"))

        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(ChannelPeer(SlackChannel.ID, "U_OWNER", "other_dm")))
        // 群里的消息不能解锁，主人本人发的也不行
        assertFalse(store.canUnlock(ChannelPeer(SlackChannel.ID, "U_OWNER", "D_DM", group = "G1")))
        assertFalse(store.canUnlock(ChannelPeer(SlackChannel.ID, "U_OTHER", "D_DM")))
        assertFalse(store.canUnlock(ChannelPeer("wechat", "U_OWNER", "D_DM")))

        val event = SlackIncoming(dm("Ev1", "hello"), null)
        val account = checkNotNull(store.current())
        assertTrue(store.stage(event, peer, account))
        assertFalse(store.stage(event, peer, account))
        store.acknowledge("Ev1")
        assertTrue(store.hasMessage("Ev1"))

        val reloaded = SlackStore(dir, passthroughCipher)
        assertNotNull(reloaded.current())
        assertTrue(reloaded.canUnlock(peer))
        assertTrue(reloaded.hasMessage("Ev1"))

        // 关掉接收后不再解锁
        reloaded.setEnabled(false)
        assertFalse(reloaded.canUnlock(peer))

        reloaded.clear()
        assertFalse(reloaded.canUnlock(peer))
    }

    @Test fun leftoverPerChannelGrantFileIsRemovedOnOpen() {
        val dir = tmp.newFolder()
        val grantFile = File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        SlackStore(dir, passthroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test fun channelFiltersNonOwnerAndRoutesStopAndText() = runTest {
        val h = harness()
        h.receive(dm("e1", "hi").copy(userId = "U_OTHER"))
        h.receive(dm("e2", "hi").copy(channelId = "C_CHAN", channelType = "channel"))
        h.receive(dm("e3", "!pair ABC123"))
        assertTrue(h.received.isEmpty())

        h.receive(dm("e4", "check status"))
        h.receive(dm("e4", "check status"))
        h.receive(dm("e5", "/stop"))

        assertEquals(listOf("check status", "/stop"), h.received.map { (it as ChannelInput.Text).text })
    }

    /** 任务在等回答时,私信里的回复要带上提问编号;不在消息列里的「停止」不带,停整条线。 */
    @Test fun replyWhileAskIsOpenCarriesAskIdExceptBareStop() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "D_DM", "ask-1", Delivery.Ask.Kind.Input, "Which one?"))
        h.receive(dm("e1", "the blue one"))
        h.receive(dm("e2", "stop"))
        h.receive(dm("e3", "stop", threadTs = "100.1"))
        h.receive(dm("e4", "this", image = true))

        val texts = h.received.map { it as ChannelInput.Text }
        assertEquals(listOf("ask-1", null, "ask-1", "ask-1"), texts.map { it.replyToAskId })
        assertEquals(listOf(false, false, false, true), texts.map { it.requireMatchingAsk })
    }

    /** 图片收不下来:只回一条提示并确认,不把提示当成用户的话起任务。 */
    @Test fun imageFailureSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness(failImages = true)
        h.receive(dm("e1", "look at this", image = true))

        assertTrue(h.received.isEmpty())
        assertEquals("images failed", h.notices.single().text)
        assertTrue(h.store.hasMessage("e1"))
        assertTrue(h.store.pending().isEmpty())
    }

    /** 图片和文件混在一条消息里:图片照常起任务,收不了的文件另回一句提示,不整条判成不支持(同 Telegram 相册里混着视频)。 */
    @Test fun imagesMixedWithAnotherFileStillStartTheTaskAndNoticeTheFile() = runTest {
        val h = harness()
        val photo = SlackFile("F1", "photo.png", "image/png", 10L, "https://files.slack.com/photo.png")
        val shot = SlackFile("F2", "shot.png", "image/png", 10L, "https://files.slack.com/shot.png")
        val pdf = SlackFile("F3", "report.pdf", "application/pdf", 10L, "https://files.slack.com/report.pdf")
        val message = dm("e1", "look at these").copy(files = listOf(photo, shot, pdf))

        h.receive(message)

        val task = h.received.single() as ChannelInput.Text
        assertEquals("look at these\n附件:/workspace/inbox/slack_e1.png(10 B)", task.text)
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)

        h.channel.acknowledge("e1")
        h.receive(message)
        assertEquals(1, h.received.size)
        assertEquals(1, h.notices.size)
    }

    /** 那句提示跟着这条消息的记录一起落盘:任务中心确认之前重投,提示和任务一起再交一遍。 */
    @Test fun mixedMessageIsReplayedTogetherWithItsNotice() = runTest {
        val h = harness()
        val photo = SlackFile("F1", "photo.png", "image/png", 10L, "https://files.slack.com/photo.png")
        val pdf = SlackFile("F2", "report.pdf", "application/pdf", 10L, "https://files.slack.com/report.pdf")
        val account = checkNotNull(h.store.current())
        h.receive(dm("e1", "look at this").copy(files = listOf(photo, pdf)))
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)

        h.channel.acknowledge("e1")
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)
    }

    /** 只有文字和文件、没有图片:仍然整条只回一句提示,不起任务(不能丢下附件开跑)。 */
    @Test fun fileWithoutImagesSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness()
        val pdf = SlackFile("F1", "report.pdf", "application/pdf", 10L, "https://files.slack.com/report.pdf")
        h.receive(dm("e1", "summarize this").copy(files = listOf(pdf)))

        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        assertTrue(h.store.pending().isEmpty())
    }

    @Test fun unacknowledgedMessagesAreReplayedAfterReconnect() = runTest {
        val h = harness()
        val account = checkNotNull(h.store.current())
        h.receive(dm("e1", "first"))
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(listOf("e1", "e1"), h.received.map { (it as ChannelInput.Text).messageId })

        h.channel.acknowledge("e1")
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(2, h.received.size)
    }

    @Test fun stagedImageSurvivesRestartBeforeDownload() = runTest {
        val dir = tmp.newFolder()
        val store = SlackStore(dir, passthroughCipher).apply { saveAccount(sampleAccount()) }
        val h = harness(store = store)
        val message = dm("e1", "look at this", threadTs = "100.1", image = true)
        h.channel.stageIncoming(message, checkNotNull(store.current()))
        assertTrue(h.received.isEmpty())
        assertTrue(store.pending().isEmpty())

        val reopened = SlackStore(dir, passthroughCipher)
        val resumed = harness(store = reopened)
        resumed.channel.drainIncoming(checkNotNull(reopened.current()), replayPending = true)

        val delivery = resumed.received.single() as ChannelInput.Text
        assertEquals("e1", delivery.messageId)
        assertTrue("/workspace/inbox/slack_e1.png" in delivery.text)
        assertEquals("100.1", reopened.lastThread(peer))
        assertTrue(reopened.incoming().isEmpty())
        assertEquals("e1", reopened.pending().single().messageId)

        resumed.channel.acknowledge("e1")
        resumed.receive(message)
        assertEquals(1, resumed.received.size)
    }

    @Test fun askGoesOutAsNewMessageAndDeletesItsRunsPlaceholder() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"200.1"}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"200.2"}"""))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Galaxy is thinking…"))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Galaxy is thinking…"))
            server.takeRequest(); server.takeRequest()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"200.3"}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer,
                Delivery.Ask(RunDeliveryIds.ask("run-2", "a1"), peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Which one?")))

            val ask = server.takeRequest()
            assertEquals("/api/chat.postMessage", ask.path)
            assertTrue(ask.body.readUtf8().contains("Which one?"))
            val delete = server.takeRequest()
            assertEquals("/api/chat.delete", delete.path)
            assertTrue(delete.body.readUtf8().contains("\"ts\":\"200.2\""))
        } finally {
            server.shutdown()
        }
    }

    @Test fun reconnectCatchesUpOwnerMessagesAfterTheLastOneSeenAndDedupesByTs() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "seen live").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            channel.stageIncoming(mention("EvGroup", "U_OWNER", "<@U_BOT> another task", "1700000003.001000"), account)
            channel.drainIncoming(account)
            received.clear()
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"reply","ts":"1700000002.000100"},
                {"type":"message","user":"U_OWNER","text":"second","ts":"1700000001.000200"},
                {"type":"message","user":"U_OWNER","text":"first","ts":"1700000001.000100"},
                {"type":"message","subtype":"message_changed","ts":"1700000001.000300"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)
            // 同一条之后又从 Socket 到了(事件编号不同),按 ts 不再收
            channel.stageIncoming(dm("Ev9", "first").copy(ts = "1700000001.000100"), account)
            channel.drainIncoming(account)

            val request = server.takeRequest()
            assertTrue(request.path!!.startsWith("/api/conversations.history?channel=D_DM&oldest=1700000000.000100"))
            assertEquals(1, server.requestCount)
            assertEquals(listOf("first", "second"), received.map { (it as ChannelInput.Text).text })
        } finally {
            server.shutdown()
        }
    }

    /** 断线期间用户在私信消息列里回复追问:重连补收拉回列里回复,与顶层私信按时间合并、带上提问编号,并按 ts 去重不重复扫列。 */
    @Test fun reconnectCatchesUpOfflineThreadReplyToAskInOrderAndDedupes() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val ask = Delivery.Ask(RunDeliveryIds.ask("run-1", "a1"), peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Which one?")
            var openAsk: Delivery.Ask? = ask
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { openAsk },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "start task").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000001.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, ask))
            assertEquals("/api/chat.postMessage", server.takeRequest().path)

            // 断线期间用户先在追问的消息列里回复,随后又发了一条顶层私信
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"afterward","ts":"1700000003.000100"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"1700000001.000100","thread_ts":"1700000001.000100","reply_count":1,"latest_reply":"1700000002.000100"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"1700000001.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_OWNER","text":"the blue one","ts":"1700000002.000100","thread_ts":"1700000001.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)
            // 同一条列回复随后从 Socket 重到(不同 eventId),按 ts 去重不重复投递
            channel.stageIncoming(dm("EvDup", "the blue one", threadTs = "1700000001.000100").copy(ts = "1700000002.000100"), account)
            channel.drainIncoming(account)

            assertEquals(listOf("the blue one", "afterward"), received.map { it.text })
            assertEquals("ask-1", received.first().replyToAskId)
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000001.000100&oldest=1700000001.000100&limit=100",
                server.takeRequest().path,
            )

            // 追问结束后再次重连且没有新消息,仅查 history,不再重复拉消息列
            openAsk = null
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[]}"""))
            channel.catchUp(account)
            channel.drainIncoming(account)
            assertEquals(2, received.size)
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000003.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(4, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** 追问发在早于顶层游标的既有消息列里时,history 返回为空,重连仍按列游标补回断线回复且不推进顶层游标。 */
    @Test fun reconnectCatchesUpReplyInOlderActiveAskThreadNotInHistory() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val ask = Delivery.Ask(RunDeliveryIds.ask("run-2", "a2"), peer.threadId, "ask-2", Delivery.Ask.Kind.Input, "Confirm?")
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { ask },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("EvTop", "recent top").copy(ts = "1700000010.000100"), account)
            channel.stageIncoming(dm("EvThread", "follow up", threadTs = "1700000001.000100").copy(ts = "1700000011.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000012.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, ask))
            val sentAsk = server.takeRequest()
            assertTrue(sentAsk.body.readUtf8().contains("\"thread_ts\":\"1700000001.000100\""))

            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"old root","ts":"1700000001.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Confirm?","ts":"1700000012.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_OWNER","text":"yes please","ts":"1700000013.000100","thread_ts":"1700000001.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)

            assertEquals(listOf("yes please"), received.map { it.text })
            assertEquals("ask-2", received.single().replyToAskId)
            assertEquals("1700000010.000100", store.catchUpCursor())
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000010.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000001.000100&oldest=1700000011.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** 追踪的旧消息列已被删除(thread_not_found)时不拖垮顶层私信补收,并清掉失效引用避免后续反复请求。 */
    @Test fun reconnectSkipsDeletedThreadWithoutDroppingTopLevelDm() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("EvTop", "recent top").copy(ts = "1700000010.000100"), account)
            channel.stageIncoming(dm("EvThread", "in deleted thread", threadTs = "1700000001.000100").copy(ts = "1700000011.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"normal dm","ts":"1700000012.000100"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":false,"error":"thread_not_found"}"""))

            channel.catchUp(account)
            assertNull(store.lastThread(peer))
            assertNull(store.catchUpState(account).threadCursor("1700000001.000100"))
            channel.drainIncoming(account)

            assertEquals(listOf("normal dm"), received.map { it.text })
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** 确认类提问(Kind.Confirm)挂在旧消息列里时,断线补收仍追回该列回复,且保持 replyToAskId 为空走确认路由。 */
    @Test fun reconnectCatchesUpConfirmAskThreadReplyWithoutBindingInputAskId() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val confirmAsk = Delivery.Ask(
                RunDeliveryIds.ask("run-3", "c1"),
                peer.threadId,
                "ask-confirm-1",
                Delivery.Ask.Kind.Confirm,
                "要拨打电话吗？回 1 确认",
            )
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { confirmAsk },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            // 先在旧消息列里收过一条消息,再发确认类提问(落在该旧列里),随后又有更新的顶层私信推进游标
            channel.stageIncoming(dm("EvThread", "call mom", threadTs = "1700000001.000100").copy(ts = "1700000002.000100"), account)
            channel.drainIncoming(account)
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000003.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, confirmAsk))
            assertTrue(server.takeRequest().body.readUtf8().contains("\"thread_ts\":\"1700000001.000100\""))

            // 清除 recentThreads 对旧列的指向(如又收到一条顶层私信),确保本用例验证的是活跃 Confirm 提问的追踪列
            channel.stageIncoming(dm("EvTop", "ping").copy(ts = "1700000010.000100"), account)
            channel.drainIncoming(account)
            received.clear()
            assertNull(store.lastThread(peer))

            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"old root","ts":"1700000001.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_OWNER","text":"1","ts":"1700000011.000100","thread_ts":"1700000001.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)

            val reply = received.single()
            assertEquals("1", reply.text)
            assertNull(reply.replyToAskId)
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000010.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000001.000100&oldest=1700000002.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** 追问正开着时,用户在自己上一条顶层私信下开消息列回复且期间又发了新顶层私信:即使已收集到顶层消息也补查该父消息列并按时间合并。 */
    @Test fun reconnectChecksPreviousTopLevelThreadWhenAskOpenEvenWithNewTopLevelDm() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val ask = Delivery.Ask(RunDeliveryIds.ask("run-4", "a4"), peer.threadId, "ask-4", Delivery.Ask.Kind.Input, "Which city?")
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { ask },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "check weather").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000001.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, ask))
            server.takeRequest()

            // 断线期间:追问消息本身没有回复;用户在自己上一条顶层私信(1700000000.000100)下开了消息列回复,随后又发了一条新顶层私信
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"also set alarm","ts":"1700000003.000100"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which city?","ts":"1700000001.000100"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"check weather","ts":"1700000000.000100","thread_ts":"1700000000.000100"},
                {"type":"message","user":"U_OWNER","text":"Shanghai","ts":"1700000002.000100","thread_ts":"1700000000.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)

            assertEquals(listOf("Shanghai", "also set alarm"), received.map { it.text })
            assertEquals(listOf("ask-4", "ask-4"), received.map { it.replyToAskId })
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000000.000100&oldest=1700000000.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    // 离线期间积了不止一页(has_more 为真):把这一页最旧那条的 ts 当 latest 接着往前翻,更早的也照旧从旧到新收下
    @Test fun reconnectCatchesUpABacklogLongerThanOnePage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "seen live").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            received.clear()
            // 接口按新到旧给;第 n 条消息的 ts 是 1700000000+n 秒
            fun historyPage(numbers: List<Int>, more: Boolean) =
                """{"ok":true,"has_more":$more,"messages":[""" + numbers.joinToString(",") { n ->
                    """{"type":"message","user":"U_OWNER","text":"task $n","ts":"${1700000000L + n}.000000"}"""
                } + "]}"
            server.enqueue(MockResponse().setBody(historyPage((102 downTo 3).toList(), more = true)))
            server.enqueue(MockResponse().setBody(historyPage(listOf(2, 1), more = false)))

            channel.catchUp(account)
            channel.drainIncoming(account)

            assertEquals((1..102).map { "task $it" }, received.map { (it as ChannelInput.Text).text })
            assertEquals("1700000102.000000", store.catchUpCursor())
            val first = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100", first.path)
            val second = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100&latest=1700000003.000000",
                second.path,
            )
        } finally {
            server.shutdown()
        }
    }

    private fun mention(id: String, user: String, text: String, ts: String) =
        dm(id, text).copy(channelId = "C_TEAM", channelType = SLACK_MENTION, userId = user, ts = ts)

    @Test fun channelMentionsAreIgnoredAndNotSavedWhileTogglesAreOff() = runTest {
        val h = harness()
        h.receive(mention("Ev1", "U_OWNER", "<@U_BOT> check battery", "300.1"))
        assertTrue(h.received.isEmpty())
        assertTrue(h.store.pending().isEmpty())
    }

    /** 频道里一人一条对话线(别人回答不了、停不了主人的任务),回复发回频道、挂在那条消息下面。 */
    @Test fun channelMentionsAreKeyedPerSenderAndRepliesGoBackToTheChannelThread() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
            val received = mutableListOf<ChannelInput.Text>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(mention("Ev1", "U_OWNER", "<@U_BOT> check battery", "300.1"), account)
            channel.stageIncoming(mention("Ev2", "U_BOB", "<@U_BOT> /stop", "300.2"), account)
            channel.stageIncoming(mention("Ev3", "U_BOB", "<@U_BOT>", "300.3"), account)
            channel.drainIncoming(account)

            assertEquals(listOf("check battery", "/stop"), received.map { it.text })
            val (owner, bob) = received.map { it.peer }
            assertTrue(owner.group == "C_TEAM" && bob.group == "C_TEAM" && owner.threadId != bob.threadId)

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"301.1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(owner, Delivery.Result(RunDeliveryIds.result("run-1"), owner.threadId, "All good")))
            val post = server.takeRequest().body.readUtf8()
            assertTrue(post, post.contains("\"channel\":\"C_TEAM\"") && post.contains("\"thread_ts\":\"300.1\""))
        } finally {
            server.shutdown()
        }
    }

    /** 频道里那一轮的图片结果和文字一样挂进消息列;私聊里没有消息列,不带。 */
    @Test fun anotherMentionDoesNotRetargetEarlierTextOrImage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            val sent = object : SlackImages {
                override suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage> =
                    emptyList()
                override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = true
                override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = byteArrayOf(1, 2, 3)
            }
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, sent, { 1024L }, { "images failed" },
            )
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(mention("Ev1", "U_OWNER", "<@U_BOT> 画只猫", "300.1").copy(threadTs = "299.1"), account)
            channel.drainIncoming(account)
            val owner = received.single().peer
            channel.stageIncoming(mention("Ev2", "U_OWNER", "<@U_BOT> another task", "300.2"), account)
            channel.drainIncoming(account)
            assertEquals(owner.threadId, received.last().peer.threadId)
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"301.1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(owner, Delivery.Result("result:first", owner.threadId, "First result")))
            val reply = server.takeRequest().body.readUtf8()
            assertTrue(reply, reply.contains("\"thread_ts\":\"299.1\""))
            val image = Delivery.Image(RunDeliveryIds.result("run-1"), owner.threadId, "/workspace/out/cat.png", "cat.png", 3)

            // 两次发图,各三步:取上传地址、传二进制、确认
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"ok":true,"upload_url":"${server.url("/upload")}","file_id":"F1"}"""))
                server.enqueue(MockResponse().setResponseCode(200))
                server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            }
            assertEquals(SendOutcome.Delivered, channel.send(owner, image))
            assertEquals(SendOutcome.Delivered, channel.send(peer, image.copy(threadId = peer.threadId)))

            assertEquals("/api/files.getUploadURLExternal", server.takeRequest().path)
            assertEquals("/upload", server.takeRequest().path)
            val inThread = server.takeRequest()
            assertEquals("/api/files.completeUploadExternal", inThread.path)
            val inThreadBody = inThread.body.readUtf8()
            assertTrue(inThreadBody, inThreadBody.contains("\"thread_ts\":\"299.1\""))
            repeat(2) { server.takeRequest() }
            val inDm = server.takeRequest()
            assertEquals("/api/files.completeUploadExternal", inDm.path)
            assertFalse(inDm.body.readUtf8().contains("thread_ts"))
        } finally {
            server.shutdown()
        }
    }
}
