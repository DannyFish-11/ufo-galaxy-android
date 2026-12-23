package com.wangzan101.mika.core.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 16 位小端 PCM 和 WAV 的小工具,全仓库只此一份:声音模型(TTS)、通话引擎、语音识别、录音和系统声音采集共用。
 * WAV 一律写标准 44 字节头(PCM 格式 1、16 位);读的时候按块找 `fmt ` 和 `data`,前面有别的块也能读。
 */
object Pcm16 {
    /** 标准 WAV 头的长度。 */
    const val WAV_HEADER = 44

    fun toBytes(samples: ShortArray, count: Int = samples.size): ByteArray {
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            out[2 * i] = (s and 0xFF).toByte()
            out[2 * i + 1] = (s shr 8 and 0xFF).toByte()
        }
        return out
    }

    fun toSamples(bytes: ByteArray, count: Int = bytes.size): ShortArray {
        val n = count / 2
        return ShortArray(n) { i -> ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
    }

    /** Linear-interpolation resampling; good enough for speech between 8 and 48 kHz. */
    fun resample(samples: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || samples.isEmpty()) return samples
        val outSize = (samples.size.toLong() * to / from).toInt().coerceAtLeast(1)
        val step = from.toDouble() / to
        return ShortArray(outSize) { i ->
            val pos = i * step
            val left = pos.toInt().coerceAtMost(samples.size - 1)
            val right = (left + 1).coerceAtMost(samples.size - 1)
            val frac = pos - left
            (samples[left] * (1 - frac) + samples[right] * frac).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /**
     * 流式把 16 kHz 升到 24 kHz:每两个输入采样出三个,整数线性插值,跨块接着上一块的尾巴。
     * 和 [resample] 算法不同(整数取整、有状态),给实时通话边收边转用。
     */
    class Upsampler16To24 {
        private var previous = 0
        private var first: Int? = null

        fun convert(bytes: ByteArray, count: Int): ByteArray {
            val pairs = (count / 2 + if (first == null) 0 else 1) / 2
            val output = ByteArray(pairs * 6)
            var offset = 0
            fun write(value: Int) {
                output[offset++] = value.toByte()
                output[offset++] = (value shr 8).toByte()
            }
            for (i in 0 until count step 2) {
                val sample = (bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)
                val a = first
                if (a == null) first = sample else {
                    write((previous * 2 + a) / 3)
                    write(a)
                    write((a + 2 * sample) / 3)
                    previous = sample
                    first = null
                }
            }
            return output
        }
    }

    /** Averages interleaved channels down to mono. */
    fun downmix(samples: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return samples
        return ShortArray(samples.size / channels) { i ->
            var sum = 0
            for (c in 0 until channels) sum += samples[i * channels + c]
            (sum / channels).toShort()
        }
    }

    /**
     * 前 [count] 个采样的均方根,除以 [fullScale] 后落在 0..1(超出按 1)。[fullScale] 默认是 16 位满刻度;
     * 界面上的音量条各自用更小的刻度(说话声通常远到不了满刻度),刻度由调用方定。
     */
    fun level(samples: ShortArray, count: Int = samples.size, fullScale: Double = FULL_SCALE): Float {
        if (count <= 0) return 0f
        var sum = 0.0
        for (i in 0 until count) sum += samples[i].toDouble() * samples[i]
        return (kotlin.math.sqrt(sum / count) / fullScale).coerceIn(0.0, 1.0).toFloat()
    }

    /** 同 [level],输入是前 [byteCount] 字节的小端 PCM。 */
    fun level(pcm: ByteArray, byteCount: Int, fullScale: Double = FULL_SCALE): Float {
        val samples = byteCount / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        for (i in 0 until samples) {
            val sample = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
            sum += sample.toDouble() * sample
        }
        return (kotlin.math.sqrt(sum / samples) / fullScale).coerceIn(0.0, 1.0).toFloat()
    }

    /** 16 位满刻度。 */
    const val FULL_SCALE = 32768.0

    /** 标准 44 字节 WAV 头:PCM、16 位、[channels] 声道、[sampleRate],后面跟 [dataBytes] 字节数据。 */
    fun wavHeader(dataBytes: Int, sampleRate: Int, channels: Int = 1): ByteArray {
        val block = channels * 2
        return ByteBuffer.allocate(WAV_HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ascii("RIFF")); putInt(36 + dataBytes); put(ascii("WAVE"))
            put(ascii("fmt ")); putInt(16); putShort(1); putShort(channels.toShort()); putInt(sampleRate)
            putInt(sampleRate * block); putShort(block.toShort()); putShort(16)
            put(ascii("data")); putInt(dataBytes)
        }.array()
    }

    /** 小端 PCM 包成 WAV(标准 44 字节头 + 数据)。 */
    fun wav(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray = wavHeader(pcm.size, sampleRate, channels) + pcm

    /** Decoded 16-bit PCM WAV: mono samples and their rate. */
    class Decoded(val samples: ShortArray, val sampleRate: Int)

    /** Reads a 16-bit PCM WAV (any channel count, tolerant of streaming sizes); null when it is not one. */
    fun parseWav(bytes: ByteArray): Decoded? {
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(bytes, 8, 4, Charsets.ISO_8859_1) != "WAVE") return null
        val c = chunks(bytes) ?: return null
        if (c.rate <= 0 || c.bits != 16 || (c.format != 1 && c.format != 0xFFFE)) return null
        val length = c.dataLength
        val end = if (length == 0xFFFF_FFFFL || length == 0L || c.dataStart + length > bytes.size) bytes.size else (c.dataStart + length).toInt()
        return Decoded(downmix(toSamples(bytes.copyOfRange(c.dataStart, end)), c.channels), c.rate)
    }

    /**
     * 只取 `data` 块里的采样,原样读出:不看格式、不混音、不重采样,给自己录的 16 位单声道 WAV 用。
     * 找不到 `data` 块时按标准 44 字节头之后的数据处理;块长度超出文件(录音时没写回长度、或文件被截断)读到文件末尾。
     */
    fun rawSamples(wav: ByteArray): ShortArray {
        val c = chunks(wav)
        val start = c?.dataStart?.toLong() ?: WAV_HEADER.toLong()
        val end = wav.size.toLong()
        val stop = if (c == null || start + c.dataLength > end) end else start + c.dataLength
        if (start >= stop) return ShortArray(0)
        return toSamples(wav.copyOfRange(start.toInt(), stop.toInt()))
    }

    /** 从第 12 字节起按块走到 `data`:[dataLength] 是块头里写的长度(无符号),格式取 `data` 之前最后一个完整的 `fmt `。 */
    private class Chunks(val format: Int, val channels: Int, val rate: Int, val bits: Int, val dataStart: Int, val dataLength: Long)

    /** 找不到 `data` 块为 null。偏移按 Long 算:块长度是无符号 32 位,坏文件里的大长度不能溢出成负数或越界。 */
    private fun chunks(bytes: ByteArray): Chunks? {
        fun u32(at: Int): Long = (0..3).fold(0L) { acc, k -> acc or ((bytes[at + k].toLong() and 0xFF) shl (8 * k)) }
        fun u16(at: Int): Int = (bytes[at].toInt() and 0xFF) or (bytes[at + 1].toInt() and 0xFF shl 8)
        var format = 1
        var channels = 1
        var rate = 0
        var bits = 16
        var offset = 12L
        while (offset + 8 <= bytes.size) {
            val at = offset.toInt()
            val id = String(bytes, at, 4, Charsets.ISO_8859_1)
            val length = u32(at + 4)
            val start = at + 8
            if (id == "fmt " && start + 16 <= bytes.size) {
                format = u16(start)
                channels = u16(start + 2).coerceAtLeast(1)
                rate = u32(start + 4).toInt()
                bits = u16(start + 14)
            } else if (id == "data") {
                return Chunks(format, channels, rate, bits, start, length)
            }
            offset = start + length + (length and 1L)
        }
        return null
    }

    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
}
