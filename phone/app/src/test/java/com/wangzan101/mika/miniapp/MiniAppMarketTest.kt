package com.wangzan101.mika.miniapp

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.MessageDigest

/** 小应用目录（设计稿 §12.3）：照技能市场，一个公开仓库里的 miniapps/index.json 和各个包；哈希不对的包不收。 */
class MiniAppMarketTest {
    private val server = MockWebServer().apply { start() }
    private val market = MiniAppMarket(base = server.url("/"))

    @After fun stop() = server.shutdown()

    private val pkg = "PK\u0003\u0004 pretend package".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(pkg).joinToString("") { "%02x".format(it) }

    private fun entry(name: String = "ledger", bytes: Long = pkg.size.toLong(), hash: String = sha) =
        """{"name":"$name","title":"账本","description":"记日常花销","bytes":$bytes,"sha256":"$hash"}"""

    private fun index(vararg rows: String) = """{"version":1,"apps":[${rows.joinToString(",")}]}"""

    private fun reply(body: String) = server.enqueue(MockResponse().setBody(body))
    private fun reply(body: ByteArray) = server.enqueue(MockResponse().setBody(Buffer().write(body)))

    @Test fun listsEntries() {
        reply(index(entry(), entry(name = "price-watch")))
        val apps = market.list("author/apps")
        assertEquals(listOf(MarketApp("ledger", "账本", "记日常花销", pkg.size.toLong(), sha), MarketApp("price-watch", "账本", "记日常花销", pkg.size.toLong(), sha)), apps)
        assertEquals("/author/apps/main/miniapps/index.json", server.takeRequest().path)

        reply(pkg)
        assertArrayEquals(pkg, market.download("author/apps", apps.first()))
        assertEquals("/author/apps/main/miniapps/ledger.mikaapp", server.takeRequest().path)
    }

    @Test fun hashMismatchIsRejected() {
        reply(index(entry()))
        val app = market.list("a/b").single()
        // 内容被换过：大小一样、哈希不对
        reply(pkg.copyOf().also { it[it.size - 1] = 'X'.code.toByte() })
        assertThrows(IllegalArgumentException::class.java) { market.download("a/b", app) }
        // 比登记的大
        reply(pkg + pkg)
        assertThrows(IllegalArgumentException::class.java) { market.download("a/b", app) }
    }

    @Test fun invalidRepoRejected() {
        for (repo in listOf("", "a/..", "a/b/c", "https://evil.test/a/b", "a/%2e%2e", "a/repo?x")) {
            assertThrows(repo, IllegalArgumentException::class.java) { market.list(repo) }
            assertThrows(repo, IllegalArgumentException::class.java) { market.download(repo, MarketApp("ledger", "t", "d", 1, sha)) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun badIndexesAreRejected() {
        val tooBig = MiniAppMarket.MAX_PACKAGE_BYTES + 1
        for (bad in listOf(
            index(entry(name = "../outside")),
            index(entry(), entry()),
            index(entry(bytes = tooBig)),
            index(entry(hash = "nothex")),
            index(entry()).replace("\"version\":1", "\"version\":2"),
        )) {
            reply(bad)
            assertThrows(bad, IllegalArgumentException::class.java) { market.list("a/b") }
        }
        // 登记里写的名字不合规时连请求都不发
        assertThrows(IllegalArgumentException::class.java) { market.download("a/b", MarketApp("../x", "t", "d", 1, sha)) }
    }
}
