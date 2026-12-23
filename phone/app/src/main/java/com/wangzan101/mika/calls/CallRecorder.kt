package com.wangzan101.mika.calls

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.model.Pcm16
import android.content.Context
import android.os.SystemClock
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * AI 电话的本地双向录音(#820,设置里默认关)。录两路:对方的声音(送给语音服务的那份)和 AI 真正写进电话上行的声音
 * (打断时作废、没写进去的不录)。两路按通话开始后的时间对齐,没声音的地方补静音;挂断后合成一份双声道 WAV
 * (左声道对方、右声道 AI,16 kHz),分块加密存在本机([CallRecordings])。
 * 录音只在旁边排队写盘:队列满了就丢这一块,不挡通话。
 */
internal class CallRecorder(private val recordings: CallRecordings, private val id: String,
                            private val callerRate: Int, private val assistantRate: Int) {
    private class Chunk(val assistant: Boolean, val atNs: Long, val pcm: ByteArray)

    private val pending = recordings.begin(id)
    private val startNs = SystemClock.elapsedRealtimeNanos()
    private val queue = Channel<Chunk>(QUEUE_CHUNKS)
    private val callerRaw = File(recordings.dir, "$id.caller.tmp")
    private val assistantRaw = File(recordings.dir, "$id.ai.tmp")

    /** 对方的一帧,读完那一刻调:这帧的结尾就是现在。 */
    fun caller(pcm: ByteArray, count: Int = pcm.size) {
        queue.trySend(Chunk(false, SystemClock.elapsedRealtimeNanos() - durationNs(count, callerRate), pcm.copyOf(count)))
    }

    /** AI 的一块,开始写进上行那一刻调:这块从现在开始播。 */
    fun assistant(pcm: ByteArray, count: Int, atNs: Long) {
        queue.trySend(Chunk(true, atNs, pcm.copyOf(count)))
    }

    /** 通话期间一直写盘,直到 [finish] 关掉队列;然后合成、加密、删掉临时文件。 */
    suspend fun record() = withContext(Dispatchers.IO) {
        try {
            recordings.dir.mkdirs()
            Track(callerRaw, callerRate).use { callerOut ->
                Track(assistantRaw, assistantRate).use { assistantOut ->
                    for (c in queue) (if (c.assistant) assistantOut else callerOut).write(c.atNs - startNs, c.pcm)
                }
            }
            if (callerRaw.length() > 0 || assistantRaw.length() > 0) pending.save(callerRaw, callerRate, assistantRaw, assistantRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w(TAG, "call recording not saved", e)
        } finally {
            queue.cancel()
            callerRaw.delete()
            assistantRaw.delete()
        }
    }

    fun finish() { queue.close() }

    fun releaseRecording() = pending.close()

    /** 一路的原始 PCM16:按时间补静音再接上,不回头改。 */
    private class Track(file: File, private val rate: Int) : Closeable {
        private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
        private var samples = 0L

        fun write(offsetNs: Long, pcm: ByteArray) {
            val at = (offsetNs.coerceAtLeast(0) * rate / 1_000_000_000L)
            if (at > samples) {
                val gap = ByteArray(minOf(at - samples, MAX_GAP_SAMPLES).toInt() * 2)
                out.write(gap)
                samples += gap.size / 2
            }
            out.write(pcm, 0, pcm.size and 1.inv())
            samples += pcm.size / 2
        }

        override fun close() = out.close()
    }

    private companion object {
        const val TAG = "MikaCallRecorder"
        /** 约 20 秒的 20 ms 帧:写盘慢一阵也不丢,真卡住就丢,不挡通话。 */
        const val QUEUE_CHUNKS = 2_000
        /** 补静音一次最多补 10 分钟,时钟异常时不至于写出巨大的文件。 */
        const val MAX_GAP_SAMPLES = 24_000L * 600

        fun durationNs(bytes: Int, rate: Int) = bytes / 2 * 1_000_000_000L / rate
    }
}

/** 录音文件:`call-recordings/<通话记录 id>.rec`,内容是 WAV,按块用密钥库的密钥加密;跟通话记录一起删。 */
internal class CallRecordings(val dir: File, private val cipher: KeyCipher) {
    constructor(context: Context) : this(File(context.filesDir, "call-recordings"), KeystoreKeyCipher("mika-call-recordings"))

    private val lock = Any()
    private val pending = mutableMapOf<String, Pending>()

    inner class Pending internal constructor(internal val id: String) : AutoCloseable {
        // 只在持有 lock 时读写。删除后仍需等后台释放临时文件。
        internal var deleted = false

        fun save(callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) =
            this@CallRecordings.save(this, callerRaw, callerRate, assistantRaw, assistantRate)

        override fun close() {
            synchronized(lock) { if (pending[id] === this) pending.remove(id) }
        }
    }

    fun begin(id: String): Pending = synchronized(lock) {
        check(id !in pending)
        Pending(id).also { pending[id] = it }
    }

    private fun file(id: String) = File(dir, "$id.rec")

    fun exists(id: String) = file(id).isFile

    fun delete(id: String) {
        synchronized(lock) {
            pending[id]?.deleted = true
            file(id).delete()
        }
    }

    fun clear() {
        synchronized(lock) {
            pending.values.forEach { it.deleted = true }
            val inUse = pending.keys.flatMap { listOf("$it.caller.tmp", "$it.ai.tmp", "$it.rec.tmp") }.toSet()
            dir.listFiles()?.filterNot { it.name in inUse }?.forEach { it.delete() }
        }
    }

    /** 通话记录被挤掉(超过条数上限)时,对应的录音一起删。 */
    fun prune(keep: Set<String>, evicted: Set<String> = emptySet()) {
        synchronized(lock) {
            evicted.forEach { pending[it]?.deleted = true }
            dir.listFiles { f -> f.name.endsWith(".rec") }?.forEach { if (it.name.removeSuffix(".rec") !in keep) it.delete() }
        }
    }

    /** 两路合成双声道 WAV(左对方、右 AI,[OUT_RATE]),边合成边分块加密写盘。 */
    private fun save(recording: Pending, callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) {
        val id = recording.id
        val callerSamples = callerRaw.length() / 2
        val assistantSamples = assistantRaw.length() / 2
        val frames = maxOf(callerSamples * OUT_RATE / callerRate, assistantSamples * OUT_RATE / assistantRate)
        val tmp = File(dir, "$id.rec.tmp")
        try {
            writeEncrypted(tmp, frames, callerRaw, callerRate, assistantRaw, assistantRate)
            // 写的过程中这条记录被删了(或换了一份):不落盘,finally 里删掉临时文件
            synchronized(lock) {
                if (!recording.deleted && pending[id] === recording) check(tmp.renameTo(file(id))) { "could not store recording" }
            }
        } finally {
            tmp.delete()
        }
    }

    private fun writeEncrypted(tmp: File, frames: Long, callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) {
        ChunkedOutput(FileOutputStream(tmp), cipher).use { out ->
            out.write(wavHeader(frames))
            Resampler(callerRaw, callerRate).use { left ->
                Resampler(assistantRaw, assistantRate).use { right ->
                    val buf = ByteArray(4 * 4096)
                    var n = 0
                    for (i in 0 until frames) {
                        val l = left.at(i); val r = right.at(i)
                        buf[n++] = l.toByte(); buf[n++] = (l shr 8).toByte()
                        buf[n++] = r.toByte(); buf[n++] = (r shr 8).toByte()
                        if (n == buf.size) { out.write(buf); n = 0 }
                    }
                    if (n > 0) out.write(buf.copyOf(n))
                }
            }
        }
    }

    /** 解密成一个临时 WAV(放缓存目录,播完删)。没有录音时返回 null。 */
    fun decryptTo(id: String, target: File): File? {
        val source = file(id).takeIf { it.isFile } ?: return null
        DataInputStream(BufferedInputStream(FileInputStream(source))).use { input ->
            FileOutputStream(target).use { out ->
                while (true) {
                    val size = try { input.readInt() } catch (_: EOFException) { break }
                    val block = ByteArray(size).also { input.readFully(it) }
                    out.write(cipher.decrypt(block))
                }
            }
        }
        return target
    }

    /** 读原始 PCM16,按输出时间线性插值取样;只往前读。 */
    private class Resampler(file: File, private val rate: Int) : Closeable {
        private val input: InputStream = BufferedInputStream(FileInputStream(file), 64 * 1024)
        private var index = -1L
        private var prev = 0
        private var cur = 0
        private var ended = false

        private fun next() {
            prev = cur
            index++
            if (ended) { cur = 0; return }
            val lo = input.read(); val hi = input.read()
            if (lo < 0 || hi < 0) { ended = true; cur = 0 } else cur = (hi shl 8 or lo).toShort().toInt()
        }

        fun at(frame: Long): Int {
            val pos = frame * rate
            val whole = pos / OUT_RATE
            while (index < whole + 1) next()
            // index == whole + 1:prev 是 whole 处,cur 是下一个
            val frac = (pos % OUT_RATE).toInt()
            return prev + (cur - prev) * frac / OUT_RATE
        }

        override fun close() = input.close()
    }

    /** 每 [BLOCK] 字节加密一次,写成「长度 + 密文」;密钥库一次加密不了整段长录音。 */
    private class ChunkedOutput(stream: OutputStream, private val cipher: KeyCipher) : AutoCloseable {
        private val out = DataOutputStream(BufferedOutputStream(stream))
        private val pending = java.io.ByteArrayOutputStream(BLOCK)

        fun write(bytes: ByteArray) {
            var offset = 0
            while (offset < bytes.size) {
                val take = minOf(BLOCK - pending.size(), bytes.size - offset)
                pending.write(bytes, offset, take)
                offset += take
                if (pending.size() == BLOCK) flushBlock()
            }
        }

        private fun flushBlock() {
            if (pending.size() == 0) return
            val sealed = cipher.encrypt(pending.toByteArray())
            out.writeInt(sealed.size)
            out.write(sealed)
            pending.reset()
        }

        override fun close() {
            out.use { flushBlock() }
        }
    }

    companion object {
        const val OUT_RATE = 16_000
        private const val BLOCK = 256 * 1024

        /** 进程在通话或合成录音途中被杀留下的临时文件;启动时清掉,不留未加密的通话音频。 */
        fun cleanupTemp(dir: File) {
            dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
        }

        /** 双声道 16 位 [OUT_RATE] 的 WAV 头,[frames] 帧(每帧 4 字节)。 */
        internal fun wavHeader(frames: Long): ByteArray = Pcm16.wavHeader((frames * 4).toInt(), OUT_RATE, 2)
    }
}
