package com.ufo.galaxy.phone

import com.ufo.galaxy.network.LanSockets
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject

/**
 * 和电脑互传文件(中心那边是 V2 `core/file_passing.py`)。
 *
 * 文件走 HTTP,和指令不挤一条连接。断了从断的地方接着:收的一方有多少字节,就从那里往下。
 *
 * - 收:先落到 `incoming/<单号>.part`,核对过 SHA-256 才交给 [publish] 放进「下载」。
 * - 发:要发的先在 `outgoing/<单号>/` 里留一份(别的应用给的读权限过一会儿就没了),交完就删。
 *   所以还没发完的就是这个目录里的,进程重启、重新连上后 [sendAll] 接着发。手机自己发起的还没有单号,
 *   目录名以 [NEW] 开头,发的时候先跟中心要一个。
 * - 跟着一句话走的([hand]):现在就交,交到了这句话才过去;没交成当场说,不留到以后。
 *
 * 纯 JVM,不碰 Android。
 */
class FileRelay(
    private val dir: File,
    private val base: () -> String,
    private val token: () -> String,
    private val deviceId: () -> String,
    private val publish: (file: File, name: String) -> String,
    /** 一份发完了;[why] 非空 = 没发成,原因。 */
    private val sent: (name: String, why: String?) -> Unit = { _, _ -> },
    private val http: OkHttpClient = defaultClient(),
    private val pauseMs: Long = 2_000,
) {
    data class Order(val id: String, val name: String, val size: Long, val sha256: String)

    /** 再试也没用。 */
    private class GiveUp(message: String) : Exception(message)

    private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val outgoing get() = File(dir, "outgoing")

    // ── 收 ──────────────────────────────────────────────────────────────────

    suspend fun save(order: Order) {
        if (!busy.add(order.id)) return // 中心又说了一遍,这边正收着
        try {
            keepAtIt({ partOf(order.id).length() }, once = { fetch(order) }) { why ->
                partOf(order.id).delete()
                state(JSONObject().put("id", order.id).put("error", why))
            }
        } finally {
            busy.remove(order.id)
        }
    }

    /** 收好了、但还没能告诉中心的(单号 → 存在哪):重试时只补说一声,不重收一遍。 */
    private val saved = ConcurrentHashMap<String, String>()

    private fun partOf(id: String) = File(dir, "incoming/${safe(id)}.part")

    private fun fetch(o: Order) {
        saved[o.id]?.let { return state(JSONObject().put("id", o.id).put("saved_as", it)) }
        val part = partOf(o.id).apply { parentFile?.mkdirs() }
        if (dir.usableSpace < o.size + SPARE_BYTES) throw GiveUp("手机存储空间不够")
        if (part.length() > o.size) part.delete()
        val have = part.length()
        if (have < o.size) {
            call("GET", "$TRANSFER?id=${o.id}&offset=$have").use { r ->
                val body = r.body ?: throw IOException("空的回应")
                java.io.FileOutputStream(part, true).use { out -> body.byteStream().copyTo(out, BUFFER) }
            }
        } else if (!part.exists()) {
            part.createNewFile()
        }
        if (part.length() < o.size) throw IOException("没收全")
        if (sha256(part) != o.sha256) {
            part.delete()
            throw IOException("收到的和发出的对不上")
        }
        val savedAs = publish(part, o.name)
        saved[o.id] = savedAs
        part.delete()
        state(JSONObject().put("id", o.id).put("saved_as", savedAs))
    }

    // ── 发 ──────────────────────────────────────────────────────────────────

    /** 留一份要发的。[id] 是中心给的单号;null = 手机自己发起的。 */
    fun keep(id: String?, name: String, input: InputStream) {
        val box = File(outgoing, id?.let(::safe) ?: (NEW + java.util.UUID.randomUUID()))
        // 先写到临时名字,写完再改名:写到一半被杀掉的不会被当成要发的
        val tmp = File(dir, "copying/${box.name}").apply { deleteRecursively(); mkdirs() }
        input.use { i -> File(tmp, name.replace(Regex("[/\\\\\\u0000]"), "_").takeLast(MAX_NAME).ifBlank { "文件" }).outputStream().use { i.copyTo(it, BUFFER) } }
        box.deleteRecursively()
        outgoing.mkdirs()
        if (!tmp.renameTo(box)) throw IOException("存不下这个文件")
    }

    /** 这一单的文件已经在手里、还没交完:中心重发这一单时不用再问人。 */
    fun holds(id: String) = File(outgoing, safe(id)).exists()

    private val oneAtATime = Mutex()

    /** 把还没发完的都发掉,一份一份来。 */
    suspend fun sendAll() = oneAtATime.withLock {
        outgoing.listFiles().orEmpty().sortedBy { it.lastModified() }.forEach { kept ->
            var box = kept
            var there = 0L
            keepAtIt({ there }, once = {
                box = numbered(box)
                there = received(box.name)
                send(box, there) { there = it }
            }) { why ->
                val name = box.list()?.firstOrNull().orEmpty()
                box.deleteRecursively()
                sent(name, why)
                state(JSONObject().put("id", box.name).put("error", why))
            }
        }
    }

    /** 手机自己发起的先跟中心要一个单号,目录改成那个名字。 */
    private fun numbered(box: File): File {
        if (!box.name.startsWith(NEW)) return box
        val file = box.listFiles()?.singleOrNull() ?: throw GiveUp("要发的那份不见了")
        return File(outgoing, safe(number(file, file.name))).also { if (!box.renameTo(it)) throw GiveUp("存不下这个文件") }
    }

    /** 跟中心要一个单号。[withWords] = 跟着一句话来的,中心不用另说一声「收到了」。 */
    private fun number(file: File, name: String, withWords: Boolean = false): String {
        val about = JSONObject().put("device_id", deviceId()).put("name", name).put("size", file.length()).put("with_words", withWords)
        return call("POST", TRANSFER, about.toString().toRequestBody(JSON)).use { json(it).getString("id") }
    }

    /** 中心已经收到多少;[ALL] = 其实交到了,只是没听到回执。 */
    private fun received(id: String): Long = call("GET", "$STATE?id=$id").use { r ->
        json(r).let { if (it.optString("outcome").isNotEmpty()) ALL else it.getLong("received") }
    }

    private fun send(box: File, have: Long, moved: (Long) -> Unit) {
        val file = box.listFiles()?.singleOrNull() ?: throw GiveUp("要发的那份不见了")
        push(box.name, file, file.name, have, moved)
        box.deleteRecursively()
        sent(file.name, null)
    }

    private fun push(id: String, file: File, name: String, have: Long, moved: (Long) -> Unit) {
        if (have == ALL) return
        if (have < file.length()) {
            call("PUT", "$TRANSFER?id=$id&offset=$have", from(file, have)).use { moved(json(it).getLong("received")) }
        }
        state(JSONObject().put("id", id).put("name", name).put("sha256", sha256(file)))
    }

    /** 把 [file] 跟着一句话交过去,返回中心给的单号;没交成抛 [IOException]。 */
    suspend fun hand(file: File, name: String): String {
        var id: String? = null
        var there = 0L
        var arrived = false
        var refused: String? = null
        keepAtIt({ there }, once = {
            val order = id ?: number(file, name, withWords = true).also { id = it }
            there = received(order)
            push(order, file, name, there) { there = it }
            arrived = true
        }) { refused = it }
        return id?.takeIf { arrived } ?: throw IOException(refused ?: "没交过去")
    }

    private fun from(file: File, offset: Long) = object : RequestBody() {
        override fun contentType() = BYTES
        override fun contentLength() = file.length() - offset
        override fun writeTo(sink: BufferedSink) {
            RandomAccessFile(file, "r").use { f ->
                f.seek(offset)
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = f.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                }
            }
        }
    }

    // ── 一直试到传完 ─────────────────────────────────────────────────────────

    /** 断了等一会儿接着;连着 [MAX_MISSES] 次一个字节都没动就先停,重新连上时再来。 */
    private suspend fun keepAtIt(done: () -> Long, once: () -> Unit, giveUp: (why: String) -> Unit) = withContext(Dispatchers.IO) {
        var misses = 0
        while (misses < MAX_MISSES) {
            val before = done()
            try {
                once()
                break
            } catch (e: GiveUp) {
                try {
                    giveUp(e.message.orEmpty())
                } catch (_: Exception) {
                    // 说不出去也没有别的办法:中心那边的单子一天后自己过期
                }
                break
            } catch (e: IOException) {
                misses = if (done() > before) 0 else misses + 1
                delay(pauseMs)
            }
        }
    }

    private fun state(body: JSONObject) = call("POST", STATE, body.toString().toRequestBody(JSON)).close()

    private fun call(method: String, path: String, body: RequestBody? = null): Response {
        val req = Request.Builder().url("${base()}$path").header("Authorization", "Bearer ${token()}").method(method, body).build()
        val r = http.newCall(req).execute()
        if (r.isSuccessful) return r
        r.close()
        throw when (r.code) {
            404 -> GiveUp("电脑那边没有这一单了")
            410 -> GiveUp("电脑上的文件变了")
            else -> IOException("HTTP ${r.code}") // 401 也在这里:重新配对、连上以后还能接着传
        }
    }

    private fun json(r: Response): JSONObject = try {
        JSONObject(r.body?.string().orEmpty())
    } catch (e: org.json.JSONException) {
        throw IOException("看不懂电脑的回应", e)
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    companion object {
        const val NEW = "new-"
        private const val TRANSFER = "/api/v1/files/transfer"
        private const val STATE = "/api/v1/files/transfer/state"
        private const val ALL = Long.MAX_VALUE
        private const val BUFFER = 256 * 1024
        private const val MAX_MISSES = 6
        private const val MAX_NAME = 120
        private const val SPARE_BYTES = 100L * 1024 * 1024
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val BYTES = "application/octet-stream".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder().socketFactory(LanSockets)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()

        /** 连着的那条 WebSocket 地址 → 同一个入口的 http 地址。 */
        fun httpBase(wsUrl: String): String =
            wsUrl.replaceFirst("ws", "http").substringBefore("/ws/").trimEnd('/').removeSuffix("/ws")

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { i ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
