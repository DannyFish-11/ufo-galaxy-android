package com.wangzan101.mika.telegram

import com.wangzan101.mika.core.cap.telegram.TelegramAccount
import com.wangzan101.mika.core.cap.telegram.TelegramApi
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.channel.ChannelGroupPolicy
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TelegramStoreAndChannelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.wangzan101.mika.i18n.ChineseTexts()

    private lateinit var server: MockWebServer
    private lateinit var store: TelegramStore
    private lateinit var channel: TelegramChannel

    private val passThroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(cipher: ByteArray): ByteArray = cipher
    }

    private val testAccount = TelegramAccount(
        botToken = "123456:ABCdefGHIjklMNOpqrsTUVwxyz",
        botId = 123456L,
        botUsername = "mika_test_bot",
        botName = "Galaxy",
        ownerUserId = 777L,
        ownerChatId = 777L,
        ownerUsername = "owner",
        ownerDisplayName = "Owner",
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = TelegramStore(tmp.newFolder("tg"), passThroughCipher)
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        channel = TelegramChannel(store, api, log = {})
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `only the bound owner in the private thread can unlock`() {
        assertFalse(store.canUnlock(ChannelPeer(TelegramChannel.ID, "1", "t")))
        store.saveAccount(testAccount)
        assertFalse(store.canUnlock(ChannelPeer(TelegramChannel.ID, testAccount.ownerUserId.toString(), "t")))
        store.setEnabled(true)
        val peer = store.messagePeer(testAccount)!!
        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(peer.copy(peerId = "999")))
        assertFalse(store.canUnlock(peer.copy(threadId = "other-thread")))
        assertFalse(store.canUnlock(peer.copy(channelId = "wechat")))
        // 群里的消息不能解锁，主人本人发的也不行
        assertFalse(store.canUnlock(peer.copy(group = "-100")))

        // 关掉接收立刻停止解锁
        store.setEnabled(false)
        assertFalse(store.canUnlock(peer))

        // 换了主人，旧线程不能再解锁
        store.setEnabled(true)
        assertTrue(store.canUnlock(peer))
        store.saveAccount(testAccount.copy(ownerUserId = 888L, ownerChatId = 888L))
        assertFalse(store.canUnlock(peer))

        store.clear()
        assertFalse(store.canUnlock(peer))
    }

    @Test
    fun `leftover per-channel grant file is removed on open`() {
        val dir = tmp.newFolder("tg-legacy")
        val grantFile = java.io.File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        TelegramStore(dir, passThroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test
    fun `channel accepts private owner messages and ignores strangers and groups`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)

        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(object : ChannelInputSink {
            override suspend fun receive(input: ChannelInput) {
                if (input is ChannelInput.Text) received += input
            }
        })

        server.enqueue(
            MockResponse().setBody(
                """{
                    "ok": true,
                    "result": [
                        {"update_id": 10, "message": {"message_id": 1, "from": {"id": 999, "is_bot": false}, "chat": {"id": 999, "type": "private"}, "text": "stranger"}},
                        {"update_id": 11, "message": {"message_id": 2, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "group"}, "text": "group msg"}},
                        {"update_id": 12, "message": {"message_id": 3, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "text": "/start PAIR123"}},
                        {"update_id": 13, "message": {"message_id": 4, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "text": "check my schedule"}}
                    ]
                }""",
            ),
        )

        channel.pollOnce()
        assertEquals(1, received.size)
        assertEquals("check my schedule", received[0].text)
        assertEquals(14L, store.offset())

        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":5,"chat":{"id":777,"type":"private"}}}"""))
        val outcome = channel.send(received[0].peer, Delivery.Result("r1", received[0].peer.threadId, "All clear"))
        assertEquals(SendOutcome.Delivered, outcome)
        reg.close()
    }

    @Test
    fun `owner's voice and file get one unsupported notice while strangers stay ignored`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })
        server.enqueue(
            MockResponse().setBody(
                """{
                    "ok": true,
                    "result": [
                        {"update_id": 20, "message": {"message_id": 1, "from": {"id": 999, "is_bot": false}, "chat": {"id": 999, "type": "private"}, "voice": {"file_id": "v0"}}},
                        {"update_id": 21, "message": {"message_id": 2, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "voice": {"file_id": "v1"}}},
                        {"update_id": 22, "message": {"message_id": 3, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "caption": "summarize", "document": {"file_id": "d1", "mime_type": "application/pdf"}}}
                    ]
                }""",
            ),
        )
        channel.pollOnce()
        assertTrue(received.isEmpty())
        assertEquals(listOf("这类消息暂不支持，请发文字或图片。", "这类消息暂不支持，请发文字或图片。"), notices.map { it.text })
        assertTrue(store.pending().isEmpty())
        reg.close()
    }

    @Test
    fun `result and ask go out as new messages and delete their own run's placeholder`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val peer = store.messagePeer(testAccount)!!
        fun sent(id: Int) = MockResponse().setBody("""{"ok":true,"result":{"message_id":$id,"chat":{"id":777,"type":"private"}}}""")

        // 同一对话里两件任务先后登记,各有一条占位
        server.enqueue(sent(101)); server.enqueue(sent(102))
        channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Galaxy is thinking…"))
        channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Galaxy is thinking…"))
        server.takeRequest(); server.takeRequest()

        // 第一件的结果:新发一条,再删第一件自己的占位(101),不是后登记的 102
        server.enqueue(sent(103)); server.enqueue(MockResponse().setBody("""{"ok":true,"result":true}"""))
        assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "Done!")))
        val result = server.takeRequest()
        assertTrue(result.path!!.endsWith("/sendMessage"))
        assertTrue(result.body.readUtf8().contains("Done!"))
        val delete = server.takeRequest()
        assertTrue(delete.path!!.endsWith("/deleteMessage"))
        assertTrue(delete.body.readUtf8().contains("\"message_id\":101"))

        // 第二件的提问同样新发,删 102;删不掉也算送达
        server.enqueue(sent(104))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"ok":false,"error_code":400,"description":"message can't be deleted"}"""))
        assertEquals(SendOutcome.Delivered, channel.send(peer,
            Delivery.Ask(RunDeliveryIds.ask("run-2", "a1"), peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Which one?")))
        assertTrue(server.takeRequest().path!!.endsWith("/sendMessage"))
        val askDelete = server.takeRequest()
        assertTrue(askDelete.path!!.endsWith("/deleteMessage"))
        assertTrue(askDelete.body.readUtf8().contains("\"message_id\":102"))

        // 占位已取走:同一任务之后的结果只新发,不再删
        server.enqueue(sent(105))
        channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-2"), peer.threadId, "Final"))
        assertTrue(server.takeRequest().path!!.endsWith("/sendMessage"))
        assertEquals(7, server.requestCount)
    }

    /** 一次相册的几张图按每个附件一行的写法交给任务,不真的下载、不碰工作区。 */
    private class RecordingImageFiles : TelegramImageFiles {
        val batches = mutableListOf<List<TelegramImageSource>>()

        override suspend fun receive(
            botToken: String,
            peer: ChannelPeer,
            images: List<TelegramImageSource>,
            accept: (List<SavedTelegramImage>) -> Boolean,
        ): Boolean {
            batches += images
            return accept(images.mapIndexed { index, _ ->
                SavedTelegramImage("/workspace/inbox/telegram-${index + 1}.jpg", 1024, "sha$index")
            })
        }

        override suspend fun read(image: Delivery.Image): ByteArray = ByteArray(0)
    }

    private fun albumUpdate(updateId: Long, messageId: Long, fileId: String, caption: String? = null): String {
        val captionPart = if (caption == null) "" else ",\"caption\":\"$caption\""
        return """{"update_id":$updateId,"message":{"message_id":$messageId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}$captionPart,"media_group_id":"13657445564091206","photo":[{"file_id":"$fileId","width":100,"height":100}]}}"""
    }

    /** 相册里的一条视频(和 [albumUpdate] 同一个 media_group_id);[caption] 是整组的说明时可能挂在它上面。 */
    private fun videoUpdate(updateId: Long, messageId: Long, caption: String? = null): String {
        val captionPart = if (caption == null) "" else ",\"caption\":\"$caption\""
        return """{"update_id":$updateId,"message":{"message_id":$messageId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}$captionPart,"media_group_id":"13657445564091206","video":{"file_id":"v1","width":640,"height":480,"duration":5}}}"""
    }

    private fun updatesBody(vararg updates: String): String =
        "{\"ok\":true,\"result\":[${updates.joinToString(",")}]}"

    @Test
    fun `an album sent at once becomes one task with every image`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })

        val album = updatesBody(
            albumUpdate(90, 1, "p1", caption = "compare these three"),
            albumUpdate(91, 2, "p2"),
            albumUpdate(92, 3, "p3"),
        )
        server.enqueue(MockResponse().setBody(album))
        // 相册最后一张之后还会再看一眼有没有余下的几张
        server.enqueue(MockResponse().setBody(album))

        channel.pollOnce()

        // 三张图只算一次请求:一句话带三行附件,不是三个任务
        assertEquals(1, received.size)
        assertEquals(1, images.batches.size)
        assertEquals(listOf("p1", "p2", "p3"), images.batches.single().map { (it as DownloadTelegramImage).fileId })
        val text = received[0].text
        assertTrue(text, text.startsWith("compare these three"))
        assertTrue(text, text.contains("/workspace/inbox/telegram-1.jpg"))
        assertTrue(text, text.contains("/workspace/inbox/telegram-3.jpg"))
        assertEquals(1, store.pending().size)
        assertEquals(93L, store.offset())
        reg.close()
    }

    @Test
    fun `an album split across two polls still becomes one task`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })

        // 第一轮只取到相册的第一张,余下两张在下一轮更新里(连同第一张一起重发)
        val first = albumUpdate(90, 1, "p1", caption = "compare these three")
        val all = updatesBody(first, albumUpdate(91, 2, "p2"), albumUpdate(92, 3, "p3"))
        server.enqueue(MockResponse().setBody(updatesBody(first)))
        server.enqueue(MockResponse().setBody(all))
        // 收齐后再确认一次没有新的
        server.enqueue(MockResponse().setBody(all))

        channel.pollOnce()

        assertEquals(1, received.size)
        assertEquals(1, images.batches.size)
        assertEquals(3, images.batches.single().size)
        assertTrue(received[0].text.startsWith("compare these three"))
        assertEquals(93L, store.offset())
        // 余下两张也跟着第一条记成已处理,更新重发时不会再各起一个任务
        assertTrue(store.hasMessage("tg-777-2"))
        assertTrue(store.hasMessage("tg-777-3"))
        reg.close()
    }

    @Test
    fun `unrelated updates do not split a Telegram album`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val reg = channel.start(ChannelInputSink {
            if (it is ChannelInput.Text) {
                received += it
                channel.acknowledge(it.messageId)
            }
        })
        val first = albumUpdate(90, 1, "p1", caption = "compare these")
        val unrelated = """{"update_id":91,"message":{"message_id":3,"from":{"id":789,"is_bot":false},"chat":{"id":789,"type":"private"},"text":"other chat"}}"""
        val second = albumUpdate(92, 2, "p2")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = kotlinx.serialization.json.Json.parseToJsonElement(request.body.readUtf8())
                val offset = (body as kotlinx.serialization.json.JsonObject)["offset"]?.toString()?.toLongOrNull() ?: 0L
                val available = if (server.requestCount == 1) listOf(90L to first, 91L to unrelated)
                    else listOf(90L to first, 91L to unrelated, 92L to second)
                return MockResponse().setBody(updatesBody(*available.filter { it.first >= offset }.map { it.second }.toTypedArray()))
            }
        }

        channel.pollOnce()

        assertEquals(93L, store.offset())
        assertEquals(listOf(listOf("p1", "p2")), images.batches.map { batch -> batch.map { (it as DownloadTelegramImage).fileId } })
        assertEquals(1, received.size)
        reg.close()
    }

    @Test
    fun `album on consecutive full and partial pages survives reopening the store`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val sink = ChannelInputSink { if (it is ChannelInput.Text) received += it }
        val firstChannel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val firstReg = firstChannel.start(sink)
        val firstPage = listOf(albumUpdate(1, 1, "p1", caption = "both photos")) +
            (2..100).map { """{"update_id":$it}""" }
        server.enqueue(MockResponse().setBody(updatesBody(*firstPage.toTypedArray())))

        firstChannel.pollOnce()
        assertEquals(101L, store.offset())
        assertTrue(received.isEmpty())
        firstReg.close()

        val reopened = TelegramStore(tmp.root.resolve("tg"), passThroughCipher)
        val nextChannel = TelegramChannel(reopened, api, log = {}, imageFiles = images)
        val reg = nextChannel.start(sink)
        val nextPage = updatesBody(albumUpdate(101, 2, "p2"))
        repeat(2) { server.enqueue(MockResponse().setBody(nextPage)) }
        nextChannel.pollOnce()

        assertEquals(1, received.size)
        assertTrue(received.single().text.startsWith("both photos"))
        assertEquals(listOf("p1", "p2"), images.batches.single().map { (it as DownloadTelegramImage).fileId })
        assertEquals(102L, reopened.offset())
        reg.close()
    }

    /** 相册里混着视频:照片和说明照常合成一个任务,视频那一条只回一句「暂不支持」,不把整组照片也判成不支持。 */
    @Test
    fun `a video among the album photos does not sink the photos`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })

        // 相册的说明挂在组里的第一条上,混发时第一条可能正是视频
        val album = updatesBody(
            videoUpdate(90, 1, caption = "compare these two"),
            albumUpdate(91, 2, "p1"),
            albumUpdate(92, 3, "p2"),
        )
        server.enqueue(MockResponse().setBody(album))
        server.enqueue(MockResponse().setBody(album))

        channel.pollOnce()

        assertEquals(listOf("这类消息暂不支持，请发文字或图片。"), notices.map { it.text })
        val texts = received.filterIsInstance<ChannelInput.Text>()
        assertEquals(1, texts.size)
        assertTrue(texts[0].text, texts[0].text.startsWith("compare these two"))
        assertEquals(listOf("p1", "p2"), images.batches.single().map { (it as DownloadTelegramImage).fileId })
        assertEquals(93L, store.offset())
        // 视频那一条记成已处理;待确认的只剩任务那一条
        assertTrue(store.hasMessage("tg-777-1"))
        assertEquals(1, store.pending().size)
        reg.close()
    }

    /**
     * 回复一条语音、文件、视频再写一句话:被回复的附件 Mika 收不了,和这条消息自己带附件一样回一句提示,
     * 不丢下附件按那句话起任务(#1535 给微信修的同一形态);只点回复不写字也一样有提示。回复文字消息照旧带引用起任务。
     */
    @Test
    fun `replying to a voice, file or video message gets an unsupported notice instead of a task without the attachment`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })
        fun replied(updateId: Int, messageId: Int, text: String?, repliedId: Int, repliedFields: String) =
            """{"update_id":$updateId,"message":{"message_id":$messageId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}${if (text == null) "" else ",\"text\":\"$text\""},"reply_to_message":{"message_id":$repliedId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}$repliedFields}}}"""
        server.enqueue(MockResponse().setBody(updatesBody(
            replied(30, 6, "summarize", 5, ",\"voice\":{\"file_id\":\"v5\"}"),
            replied(31, 8, "summarize", 7, ",\"caption\":\"the report\",\"document\":{\"file_id\":\"d7\",\"mime_type\":\"application/pdf\"}"),
            replied(32, 10, null, 9, ",\"video\":{\"file_id\":\"v9\"}"),
            replied(33, 12, "and this?", 11, ",\"text\":\"hello\""),
        )))

        channel.pollOnce()

        val texts = received.filterIsInstance<ChannelInput.Text>()
        assertEquals(1, texts.size)
        assertEquals("and this?\n\n[Quoted: hello]", texts[0].text)
        assertEquals(List(3) { "这类消息暂不支持，请发文字或图片。" }, notices.map { it.text })
        assertEquals(34L, store.offset())
        // 三条提示发出去就确认;待确认的只剩回复文字消息起的那一件任务
        assertEquals(listOf("tg-777-12"), store.pending().map { it.messageId })
        reg.close()
    }

    /** 这条消息自己带了图、又回复了一条语音:图片本身就是内容,照常起任务(引用里的附件进不来,和改动之前一样)。 */
    @Test
    fun `a photo sent while replying to a voice message still starts the task`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })
        server.enqueue(MockResponse().setBody(updatesBody(
            """{"update_id":40,"message":{"message_id":14,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"},"caption":"look at this","photo":[{"file_id":"p14","width":100,"height":100}],"reply_to_message":{"message_id":13,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"},"voice":{"file_id":"v13"}}}}""",
        )))

        channel.pollOnce()

        val texts = received.filterIsInstance<ChannelInput.Text>()
        assertEquals(1, texts.size)
        assertTrue(texts[0].text, texts[0].text.startsWith("look at this"))
        assertTrue(notices.isEmpty())
        assertEquals(41L, store.offset())
        reg.close()
    }

    private fun groupUpdates(first: Int) = MockResponse().setBody(
        """{
            "ok": true,
            "result": [
                {"update_id": $first, "message": {"message_id": 1, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@Mika_Test_Bot check battery"}},
                {"update_id": ${first + 1}, "message": {"message_id": 2, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@mika_test_bot hi"}},
                {"update_id": ${first + 2}, "message": {"message_id": 3, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "random chat"}},
                {"update_id": ${first + 3}, "message": {"message_id": 4, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "and this?", "reply_to_message": {"message_id": 9, "from": {"id": 123456, "is_bot": true}, "chat": {"id": -100, "type": "supergroup"}, "text": "earlier answer"}}}
            ]
        }""",
    )

    @Test
    fun `groups stay ignored and unsaved until the toggle is on`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val received = mutableListOf<ChannelInput>()
        val reg = channel.start(ChannelInputSink { received += it })
        server.enqueue(groupUpdates(30))
        channel.pollOnce()
        assertTrue(received.isEmpty())
        assertTrue(store.pending().isEmpty())
        reg.close()
    }

    @Test
    fun `group mentions reply in the group and each sender gets their own conversation`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(groupUpdates(40))
        channel.pollOnce()

        // 没 @ 的那条不收;@ 了的、回复机器人的收下,去掉 @ 标记
        assertEquals(listOf("check battery", "hi"), received.take(2).map { it.text })
        assertTrue(received[2].text, received[2].text.startsWith("and this?"))
        assertTrue(received.all { it.peer.group == "-100" })
        val owner = received[0].peer
        val stranger = received[1].peer
        assertEquals("777", owner.peerId)
        assertEquals("999", stranger.peerId)
        assertTrue(owner.threadId != stranger.threadId)
        assertEquals(stranger.threadId, received[2].peer.threadId)

        // 回复发回群里,不发到主人的私聊
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":50,"chat":{"id":-100,"type":"supergroup"}}}"""))
        assertEquals(SendOutcome.Delivered, channel.send(stranger, Delivery.Result("r1", stranger.threadId, "Hello")))
        val sent = generateSequence { server.takeRequest() }.first { it.path!!.endsWith("/sendMessage") }
        assertTrue(sent.body.readUtf8().contains("\"chat_id\":-100"))
        reg.close()
    }

    @Test
    fun `owner-only group mode ignores everyone else`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(groupUpdates(50))
        channel.pollOnce()
        assertEquals(listOf("777"), received.map { it.peer.peerId })
        reg.close()
    }

    /** 群消息记进收件簿之后、任务侧确认之前进程被杀，随后主人关掉群聊开关：这几条不再收，但也不能卡住每一次轮询。 */
    @Test
    fun `pending group messages that are no longer accepted are dropped instead of stalling every poll`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        // 收件口收下了、任务侧还没确认:收件簿里留着三条
        val first = channel.start(ChannelInputSink { })
        server.enqueue(groupUpdates(60))
        channel.pollOnce()
        assertEquals(3, store.pending().size)
        first.close()

        // 之后主人关掉群聊开关,重新开始监听;主人的私信在这之后到了
        store.groups.set(ChannelGroupPolicy())
        val received = mutableListOf<ChannelInput>()
        val second = channel.start(ChannelInputSink { received += it })
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"result":[{"update_id":70,"message":{"message_id":7,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"},"text":"check my schedule"}}]}""",
            ),
        )
        val updates = channel.pollOnce()
        assertEquals(1, updates?.size)
        assertEquals(listOf("check my schedule"), received.map { (it as ChannelInput.Text).text })
        // 收件簿里只剩刚收到的这条私信,群里的三条不在了
        assertEquals(listOf("check my schedule"), store.pending().map { it.text })
        second.close()
    }

    @Test
    fun `turning off anyone keeps the owner's pending group messages and drops the others`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        val first = channel.start(ChannelInputSink { })
        server.enqueue(groupUpdates(80))
        channel.pollOnce()
        assertEquals(listOf("777", "999", "999"), store.pending().map { it.peer.peerId })
        first.close()

        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val received = mutableListOf<ChannelInput.Text>()
        val second = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":[]}"""))
        channel.pollOnce()
        // 主人的那条照常交给任务(还没确认),别人的两条确认丢弃
        assertEquals(listOf("777"), received.map { it.peer.peerId })
        assertEquals(listOf("777"), store.pending().map { it.peer.peerId })
        second.close()
    }

    @Test
    fun `a bare group mention with nothing attached is ignored without an unsupported notice`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val received = mutableListOf<ChannelInput.Text>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(
            MockResponse().setBody(
                """{
                    "ok": true,
                    "result": [
                        {"update_id": 60, "message": {"message_id": 1, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@mika_test_bot"}},
                        {"update_id": 61, "message": {"message_id": 2, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@mika_test_bot", "reply_to_message": {"message_id": 9, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "look at this"}}}
                    ]
                }""",
            ),
        )
        channel.pollOnce()
        // 只 @ 了一下什么也没带:不回「暂不支持」,也不落盘;@ 的同时引用了别人的消息,照常收下引用的内容
        assertTrue(notices.map { it.text }.toString(), notices.isEmpty())
        assertEquals(listOf("look at this"), received.map { it.text })
        assertEquals(62L, store.offset())
        reg.close()
    }

    @Test
    fun `pollOnce passes explicit timeoutSeconds for instant initial probe`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val reg = channel.start(ChannelInputSink { })

        server.enqueue(MockResponse().setBody("""{"ok":true,"result":[]}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":[]}"""))

        assertEquals(emptyList<Any>(), channel.pollOnce(timeoutSeconds = 0))
        assertEquals(emptyList<Any>(), channel.pollOnce())

        val probeBody = server.takeRequest().body.readUtf8()
        val longPollBody = server.takeRequest().body.readUtf8()
        assertTrue(probeBody, probeBody.contains("\"timeout\":0"))
        assertTrue(longPollBody, longPollBody.contains("\"timeout\":30"))
        reg.close()
    }
}
