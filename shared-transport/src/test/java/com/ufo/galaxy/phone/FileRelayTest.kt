package com.ufo.galaxy.phone

import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 和电脑互传文件:断了从断的地方接着,回执丢了不重收,进程重启后没发完的还在。 */
class FileRelayTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 中心的口子(V2 `core/routes/files.py`)。 */
    private class Center : Dispatcher() {
        var file = ByteArray(0)
        val got = Buffer()
        val offsets = mutableListOf<Long>()
        val finished = mutableListOf<JSONObject>()
        val asked = mutableListOf<JSONObject>()
        var outcome = ""
        /** 收到这几次之前先出事。 */
        var cutDownloads = 0
        var losePosts = 0
        var refuse = 0

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.getHeader("Authorization") != "Bearer tok") return MockResponse().setResponseCode(401)
            if (refuse != 0) return MockResponse().setResponseCode(refuse)
            val url = request.requestUrl!!
            val offset = url.queryParameter("offset")?.toLong() ?: 0
            val state = url.encodedPath.endsWith("/state")
            return when {
                request.method == "GET" && state -> json("""{"received":${got.size},"outcome":"$outcome"}""")
                request.method == "GET" -> {
                    offsets += offset
                    val rest = Buffer().write(file, offset.toInt(), file.size - offset.toInt())
                    MockResponse().setBody(rest).apply {
                        if (cutDownloads-- > 0) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                    }
                }
                request.method == "PUT" -> {
                    offsets += offset
                    if (offset != got.size) return MockResponse().setResponseCode(409)
                    got.writeAll(request.body)
                    json("""{"received":${got.size}}""")
                }
                state -> {
                    if (losePosts-- > 0) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    finished += JSONObject(request.body.readUtf8())
                    outcome = "done"
                    json("{}")
                }
                else -> {
                    asked += JSONObject(request.body.readUtf8())
                    json("""{"id":"from-center"}""")
                }
            }
        }

        private fun json(s: String) = MockResponse().setBody(s)
    }

    private val center = Center()
    private val server = MockWebServer()
    private val published = mutableListOf<Pair<String, ByteArray>>()
    private val sent = mutableListOf<Pair<String, String?>>()
    private var token = "tok"

    @Before
    fun up() {
        server.dispatcher = center
        server.start()
    }

    @After
    fun down() = server.shutdown()

    private fun relay() = FileRelay(
        dir = tmp.root,
        base = { "http://127.0.0.1:${server.port}" },
        token = { token },
        deviceId = { "phone-1" },
        publish = { f, name -> published += name to f.readBytes(); "下载/Galaxy/$name" },
        sent = { name, why -> sent += name to why },
        http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
        pauseMs = 1,
    )

    private fun order(bytes: ByteArray, sha: String? = null): FileRelay.Order {
        center.file = bytes
        val f = File(tmp.root, "src").apply { writeBytes(bytes) }
        return FileRelay.Order("t1", "报告.pdf", bytes.size.toLong(), sha ?: FileRelay.sha256(f))
    }

    @Test
    fun `a dropped download goes on from where it was`() = runBlocking {
        val bytes = Random.nextBytes(900_000)
        center.cutDownloads = 1
        relay().save(order(bytes))
        assertArrayEquals(bytes, published.single().second)
        assertEquals(0L, center.offsets[0])
        assertTrue("断了以后从头收了: ${center.offsets}", center.offsets[1] > 0)
        assertEquals("下载/Galaxy/报告.pdf", center.finished.single().getString("saved_as"))
    }

    @Test
    fun `a lost receipt does not save the file twice`() = runBlocking {
        center.losePosts = 1
        relay().save(order(ByteArray(10) { 1 }))
        assertEquals(1, published.size)
        assertEquals(1, center.finished.size)
    }

    @Test
    fun `what does not match is never put in downloads`() = runBlocking {
        relay().save(order(ByteArray(10) { 1 }, sha = "不对"))
        assertTrue(published.isEmpty() && center.finished.isEmpty())
    }

    @Test
    fun `an empty file still arrives`() = runBlocking {
        relay().save(order(ByteArray(0)))
        assertEquals(0, published.single().second.size)
    }

    @Test
    fun `a file picked while offline is sent by the next process`() = runBlocking {
        val bytes = Random.nextBytes(300_000)
        relay().keep(null, "照片.jpg", ByteArrayInputStream(bytes))
        token = "old"
        relay().sendAll()
        assertTrue("令牌不对时那一份要留着", sent.isEmpty())
        token = "tok"
        relay().sendAll()
        assertArrayEquals(bytes, center.got.readByteArray())
        assertEquals("照片.jpg" to null, sent.single())
        assertEquals("from-center", center.finished.single().getString("id"))
        relay().sendAll()
        assertEquals("发过的不再发", 1, sent.size)
    }

    @Test
    fun `an upload goes on from what the center already has`() = runBlocking {
        val bytes = Random.nextBytes(1000)
        center.got.write(bytes, 0, 400)
        assertFalse(relay().holds("t9"))
        relay().keep("t9", "a.bin", ByteArrayInputStream(bytes))
        assertTrue("人选过了,重连后不用再问", relay().holds("t9"))
        relay().sendAll()
        assertFalse(relay().holds("t9"))
        assertEquals(listOf(400L), center.offsets)
        assertArrayEquals(bytes, center.got.readByteArray())
    }

    @Test
    fun `a transfer the center no longer has is dropped and said`() = runBlocking {
        center.refuse = 404
        relay().keep("t9", "a.bin", ByteArrayInputStream(ByteArray(3)))
        relay().sendAll()
        assertTrue(sent.single().second!!.contains("没有这一单"))
        assertNull(File(tmp.root, "outgoing").listFiles()!!.firstOrNull())
    }

    @Test
    fun `a file handed over with a sentence is there before the sentence goes, or it says so`() = runBlocking {
        val bytes = Random.nextBytes(300_000)
        val file = File(tmp.root, "hand1").apply { writeBytes(bytes) }
        center.losePosts = 1
        assertEquals("from-center", relay().hand(file, "照片.jpg"))
        assertArrayEquals(bytes, center.got.readByteArray())
        assertEquals("中心不用另说一声", true, center.asked.single().getBoolean("with_words"))
        assertEquals("照片.jpg", center.finished.single().getString("name"))
        assertTrue("不是后台发的那种,不留、不另报", sent.isEmpty() && file.exists())
        center.refuse = 404
        assertTrue(runCatching { relay().hand(file, "照片.jpg") }.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun `a name with a path in it stays a name`() = runBlocking {
        relay().keep("t9", "../../x/a.txt", ByteArrayInputStream(ByteArray(3)))
        relay().sendAll()
        assertTrue('/' !in sent.single().first)
    }

    @Test
    fun `the http address is the one the socket is on`() {
        assertEquals("http://192.168.1.5:8080", FileRelay.httpBase("ws://192.168.1.5:8080/ws/device/phone-1"))
        assertEquals("https://pc.tail.ts.net", FileRelay.httpBase("wss://pc.tail.ts.net/ws/device/x"))
        assertEquals("http://10.0.0.2:9000", FileRelay.httpBase("ws://10.0.0.2:9000"))
    }
}
