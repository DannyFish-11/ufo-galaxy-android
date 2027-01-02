package com.wangzan101.mika.core.mcp

import com.wangzan101.mika.core.remote.ExternalDesk
import com.wangzan101.mika.core.remote.RemoteUploads
import com.wangzan101.mika.core.remote.Upload

/** 测试用的前台:记下交来的话、读的游标、开始的上传;[refuse] 不为空时每句都被拒。 */
class FakeDesk : ExternalDesk {
    private val latest = mutableMapOf<String, String>()
    private var nextId = 1
    val sent = mutableListOf<List<Any?>>()
    val reads = mutableListOf<List<Any?>>()
    var refuse: String? = null
    val created = mutableListOf<Pair<String, Long>>()

    override suspend fun send(caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): ExternalDesk.Reply {
        refuse?.let { throw ExternalDesk.Refused(it) }
        sent += listOf(caller, text, conversation, new, attachments, waitMs)
        val id = conversation ?: (if (new) null else latest[caller.key]) ?: "c${nextId++}"
        latest[caller.key] = id
        return ExternalDesk.Reply(id, "User (via ${caller.label}): $text\nGalaxy: 好的,我去查。", "cur1")
    }

    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
        reads += listOf(caller, conversation, cursor, waitMs)
        return ExternalDesk.Reply(conversation, "", "cur2")
    }

    override fun list(caller: ExternalDesk.Caller) = listOf(
        ExternalDesk.Line("c1", "比较扫地机器人", "Claude", 1L, "- task_id t1 · 比较 · running"),
        ExternalDesk.Line("c2", "早上的闹钟", null, 2L, null),
    )

    override fun file(conversation: String, id: String, offset: Long) =
        if (id == "img") ExternalDesk.FileChunk("图.png", "image/png", 3, null, 0, byteArrayOf(1, 2, 3), null)
        else ExternalDesk.FileChunk("对比.md", "text/markdown", 10, null, offset, "hello".toByteArray(), 5)

    override val uploads = object : RemoteUploads {
        override fun create(name: String, size: Long) = "u1".also { created += name to size }
        override fun append(id: String, offset: Long, bytes: ByteArray) = offset + bytes.size
        override fun discard(id: String) {}
        override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = use(emptyList())
    }
}
