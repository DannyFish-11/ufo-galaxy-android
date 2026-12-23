package com.wangzan101.mika.browser

import com.wangzan101.mika.cap.web.DataUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** 内置浏览器里 blob:/data: 下载的路由、取名与内容解码;不在设备上跑。 */
class PageDownloadsTest {
    @Test
    fun routesOnlyWebBlobAndDataAddresses() {
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("https://example.com/a.pdf"))
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("HTTP://example.com/a.pdf"))
        assertEquals(PageDownloads.Kind.BLOB, PageDownloads.kind("blob:https://example.com/1a2b"))
        assertEquals(PageDownloads.Kind.DATA, PageDownloads.kind("DATA:text/plain,hi"))
        assertNull(PageDownloads.kind("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(PageDownloads.kind("file:///sdcard/a.pdf"))
        assertNull(PageDownloads.kind("content://com.example/a.pdf"))
        assertNull(PageDownloads.kind(""))
    }

    @Test
    fun schemeCaseIsNormalizedBeforeRouting() {
        assertEquals("http://example.com/a.pdf", PageDownloads.normalized("HTTP://example.com/a.pdf"))
        assertEquals("https://example.com/a.pdf", PageDownloads.normalized("HtTpS://example.com/a.pdf"))
        assertEquals("data:text/plain,hi", PageDownloads.normalized("DATA:text/plain,hi"))
        assertEquals("blob:https://a/1", PageDownloads.normalized("blob:https://a/1"))
        // 认不出的协议、没有协议的原样给回
        assertEquals("not a url", PageDownloads.normalized("not a url"))
        assertEquals("", PageDownloads.normalized(""))
        assertEquals("intent://scan/#Intent;scheme=zxing;end", PageDownloads.normalized("intent://scan/#Intent;scheme=zxing;end"))
        // 只动协议名,不动后面的主机名、路径
        assertEquals("http://Example.COM/A?B=C", PageDownloads.normalized("HTTP://Example.COM/A?B=C"))
        // 分流与解码用同一个地址:大写协议认成 WEB,再规范化就是小写
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("HtTpS://example.com/a.pdf"))
        assertEquals("https://example.com/a.pdf", PageDownloads.normalized("HtTpS://example.com/a.pdf"))
    }

    @Test
    fun pickedNameFollowsHeaderThenPageThenMime() {
        assertEquals("from-header.pdf", PageDownloads.name("attachment; filename=\"from-header.pdf\"", "page.csv", "text/plain"))
        assertEquals("page.csv", PageDownloads.name(null, "page.csv", "text/plain"))
        // 页面给的名字照样清洗:去掉路径
        assertEquals("x.sh", PageDownloads.name(null, "../../x.sh", null))
        // 都没有时用 download,没有扩展名时按类型补一个
        assertEquals("download", PageDownloads.name(null, null, null))
        assertEquals("download.csv", PageDownloads.name(null, "", "text/csv"))
        assertEquals("report.csv", PageDownloads.name(null, "report", "text/csv"))
        // 已经很长的名字被截短,保留扩展名
        val capped = PageDownloads.name(null, "a".repeat(200) + ".pdf", null)
        assertTrue(capped, capped.length <= 80 && capped.endsWith(".pdf"))
    }

    @Test
    fun overlongPageDownloadNameStaysBounded() {
        // <a download> 给的超长名字最终仍有界,且保留扩展名
        val name = PageDownloads.name(null, "a".repeat(5_000) + ".pdf", null)
        assertTrue(name, name.length <= 100)
        assertTrue(name, name.endsWith(".pdf"))
    }

    @Test
    fun contentTypeIsKeptOnlyWhenItLooksLikeOne() {
        assertEquals("text/csv", PageDownloads.mimeOf("text/csv; charset=utf-8"))
        assertEquals("image/png", PageDownloads.mimeOf("IMAGE/PNG"))
        assertNull(PageDownloads.mimeOf(""))
        assertNull(PageDownloads.mimeOf(null))
        // 网页报的奇怪类型不往下载库交
        assertNull(PageDownloads.mimeOf("<script>"))
        assertNull(PageDownloads.mimeOf("text"))
        assertNull(PageDownloads.mimeOf("text/"))
    }

    @Test
    fun dataUrlDecodesBase64AndPercentPayloads() {
        val base64 = DataUrl.decode("data:text/plain;base64,aGVsbG8=", 1024) as DataUrl.Content.Ok
        assertEquals("text/plain", base64.mime)
        assertArrayEquals("hello".toByteArray(), base64.bytes)

        val raw = DataUrl.decode("data:application/octet-stream,%FF%80+a", 1024) as DataUrl.Content.Ok
        assertEquals("application/octet-stream", raw.mime)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0x2B, 0x61), raw.bytes)

        // 没有类型头时没有类型,内容仍是原文
        val plain = DataUrl.decode("data:,abc", 1024) as DataUrl.Content.Ok
        assertNull(plain.mime)
        assertEquals("abc", String(plain.bytes))

        // 协议名大小写都认;类型不会把 "DATA:" 一起带进名字
        val upper = DataUrl.decode("DATA:text/csv;base64,YSxi", 1024) as DataUrl.Content.Ok
        assertEquals("text/csv", upper.mime)
        assertArrayEquals("a,b".toByteArray(), upper.bytes)
        assertEquals("download.csv", PageDownloads.name(null, null, upper.mime))
    }

    @Test
    fun dataUrlRejectsBadPayloadsAndOversizedContent() {
        for (payload in listOf("%", "%0", "%GG", "%G0", "abc%2")) {
            val failed = DataUrl.decode("data:application/octet-stream,$payload", 1024) as DataUrl.Content.Failed
            assertEquals(payload, DataUrl.BAD, failed.error)
        }
        assertEquals(DataUrl.BAD, (DataUrl.decode("data:text/plain;base64,!!!!", 1024) as DataUrl.Content.Failed).error)
        // 按长度判断,超长的 base64 在解码之前就拒掉
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain;base64," + "A".repeat(200), 30) as DataUrl.Content.Failed).error)
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain," + "a".repeat(100), 30) as DataUrl.Content.Failed).error)
        // 解出来之后仍核一次实际大小:64 字节的内容在上限 60 时按长度放行,解码后拒掉
        val b64 = Base64.getEncoder().encodeToString(ByteArray(64))
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain;base64,$b64", 60) as DataUrl.Content.Failed).error)
        // 失败记录里仍带着类型,方便起名字
        assertEquals("text/plain", (DataUrl.decode("data:text/plain;base64,!!!!", 1024) as DataUrl.Content.Failed).mime)
    }

    @Test
    fun dataUrlStopsAtByteLimitWhileDecoding() {
        // 非 Base64:按长度放行(300 字 < 上限 200 的 3 倍),但解出来的字节超过 200,写到 200 多就停
        val payload = "雪".repeat(100) // 每个字 3 字节,共 300 字节
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain,$payload", 200) as DataUrl.Content.Failed).error)
        // 上限内的小内容照旧
        assertEquals(300, (DataUrl.decode("data:text/plain,$payload", 400) as DataUrl.Content.Ok).bytes.size)
        // 正好等于上限也放行
        assertEquals(300, (DataUrl.decode("data:text/plain,$payload", 300) as DataUrl.Content.Ok).bytes.size)
        // 混着百分号转义与多字节字:32 字按长度能过(上限 60 时最多允 180 字),实际解出的字节超过上限,写到一半停下
        assertEquals(
            DataUrl.TOO_LARGE,
            (DataUrl.decode("data:text/plain,%41" + "雪".repeat(30), 60) as DataUrl.Content.Failed).error,
        )
    }
}
