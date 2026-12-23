package com.wangzan101.mika.cap.web

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * data: 网址里的内容:头部的类型,后面是 Base64 或百分号编码的正文。
 * 解之前先按长度判上限(Base64 每 4 个字是 3 个字节,百分号编码每个字节至少 1 个字),超出的不解;
 * 解的途中每写一段就核一次已解出的大小,超出立刻停下,不把整份内容先解出来再拒;解完再核一次实际大小。
 * 解不出来(坏的 Base64、不完整的百分号)给 [BAD]。
 */
internal object DataUrl {
    /** 与下载那边记的原因同一套写法。 */
    const val TOO_LARGE = WebDownloads.TOO_LARGE
    const val BAD = "bad_data_url"

    /** 输出缓冲先按这么多字留,不按网址里正文的长度一次留足(正文最长可到 60 MiB)。 */
    private const val INITIAL_CAPACITY = 65_536
    /** 未转义的普通字按这么多一截写,免得为一整段长正文先编出一份大的 UTF-8 临时数组。 */
    private const val PLAIN_CHUNK = 8_192

    sealed interface Content {
        data class Ok(val mime: String?, val bytes: ByteArray) : Content

        /** [mime] 尽量从头部解出来,给失败记录起名字用。 */
        data class Failed(val mime: String?, val error: String) : Content
    }

    fun decode(url: String, maxBytes: Long): Content {
        val comma = url.indexOf(',')
        val header = if (comma < 0) "" else url.substring(0, comma)
        // 协议名大小写都可能(下载监听给的通常是 data:);去掉它再取类型
        val meta = header.dropWhile { it != ':' }.drop(1)
        val mime = meta.substringBefore(';').ifBlank { null }
        val base64 = header.endsWith(";base64", true)
        val payloadLength = if (comma < 0) 0L else (url.length - comma - 1).toLong()
        val limit = if (base64) maxBytes * 4 / 3 + 8 else maxBytes * 3
        if (payloadLength > limit) return Content.Failed(mime, TOO_LARGE)
        val bytes = try {
            if (base64) {
                Base64.getDecoder().decode(if (comma < 0) "" else url.substring(comma + 1))
            } else {
                // 直接从整个网址上按范围读,不为正文再复制一份
                decodePayload(url, if (comma < 0) url.length else comma + 1, url.length, maxBytes)
            }
        } catch (_: TooLarge) {
            return Content.Failed(mime, TOO_LARGE)
        } catch (_: Exception) {
            return Content.Failed(mime, BAD)
        }
        if (bytes.size > maxBytes) return Content.Failed(mime, TOO_LARGE)
        return Content.Ok(mime, bytes)
    }

    /** 解到一半超过上限:[decode] 记成 [TOO_LARGE],与坏内容区分开。 */
    private class TooLarge : Exception()

    /**
     * 非 Base64 内容:+ 和空格原样保留,%HH 直接给出一个字节,未转义 Unicode 按 UTF-8 编码。
     * [from] 起、到 [to] 止(不含)是正文;每写一段就核一次大小,超出 [maxBytes] 立刻停下。
     */
    private fun decodePayload(url: String, from: Int, to: Int, maxBytes: Long): ByteArray {
        fun hex(c: Char) = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
        val out = ByteArrayOutputStream(minOf(to - from, INITIAL_CAPACITY))
        fun check() {
            if (out.size().toLong() > maxBytes) throw TooLarge()
        }
        fun write(bytes: ByteArray) {
            out.write(bytes)
            check()
        }
        var start = from
        while (start < to) {
            if (url[start] != '%') {
                val end = url.indexOf('%', start).let { if (it < 0 || it > to) to else it }
                var i = start
                while (i < end) {
                    var j = minOf(end, i + PLAIN_CHUNK)
                    // 代理对不拆开:拆开的话两半各自编码成 ?
                    if (j < end && Character.isHighSurrogate(url[j - 1]) && Character.isLowSurrogate(url[j])) j++
                    write(url.substring(i, j).toByteArray(Charsets.UTF_8))
                    i = j
                }
                start = end
            } else {
                require(start + 2 < to) { "incomplete percent escape" }
                val high = hex(url[start + 1])
                val low = hex(url[start + 2])
                require(high >= 0 && low >= 0) { "invalid percent escape" }
                write(byteArrayOf(((high shl 4) or low).toByte()))
                start += 3
            }
        }
        return out.toByteArray()
    }
}
