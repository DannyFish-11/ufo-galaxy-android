package com.wangzan101.mika.core.remote

/**
 * 别的 AI(经 MCP)交给 Mika 的话走这里:进的是一段对话的前台,和用户在 Mika 里打字是同一条路、同一个回话队列,
 * 派出去的任务、说的话、文件都在那段对话里,手机上打开就接着聊。实现在 app。
 * 授权过的来源就是机主本人:能做的事和在手机上一样。
 */
interface ExternalDesk {
    /**
     * 交一句话 [text](用户的原话)。[conversation] 为空时接着这个 AI 最近的那段对话([new] 为 true 时开一段新的)。
     * 等这一轮前台说完再返回,最多等 [waitMs](由 [holdMs] 定);没说完时 [Reply.replying] 为 true,用 [read] 接着拿。
     * [attachments] 是传完的上传编号,带附件的一句和 Mika 里一样直接派成一件任务。
     */
    suspend fun send(caller: Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): Reply

    /**
     * 一段对话在游标 [cursor] 之后的新东西;没带游标时给整段。没有值得说的新东西就等,最多 [waitMs]:
     * Mika 说了话、有事等用户、做完了时立刻返回;普通的一步步进展不单独叫醒,随下一次一起给,一步不少。
     */
    suspend fun read(caller: Caller, conversation: String, cursor: String?, waitMs: Long): Reply

    /** 最近的对话(含手机上开的),新的在前。 */
    fun list(caller: Caller): List<Line>

    /** 对话里的一个文件,从 [offset] 起读一段。 */
    fun file(conversation: String, id: String, offset: Long): FileChunk

    /** 传文件进来:和任务 API 同一份分块上传;手机不支持文件时为 null。 */
    val uploads: RemoteUploads?

    /** [caller] 的一次调用最多攥多久不回(见 [ClientHolds]);不由对方填。 */
    fun holdMs(caller: Caller): Long = ClientHolds.START_MS

    /** [caller] 的客户端在一次调用等了 [afterMs] 时放弃了(关掉了连接)。 */
    fun gaveUp(caller: Caller, afterMs: Long) {}

    /** 谁在说:[key] 认是哪个 AI(接它最近的对话),[label] 是给人看的名字(「经 Claude」)。 */
    data class Caller(val key: String, val label: String)

    /**
     * 一次返回:[conversation] 是对话编号;[text] 是这段时间对话里的新东西(写法见 DeskTranscript);[cursor] 下次带回来。
     * [note] 是要原样转给用户的一句(比如之前那段对话已被删除)。
     */
    data class Reply(
        val conversation: String,
        val text: String,
        val cursor: String,
        val replying: Boolean = false,
        val note: String? = null,
    )

    /** 列表里的一段对话:标题、从哪来的(手机上开的为 null)、最近变化的时刻、在办的事(任务板那几行)。 */
    data class Line(val conversation: String, val title: String, val via: String?, val updatedAt: Long?, val active: String?)

    /** 读出的一段:[nextOffset] 为 null 时读完了;[mime] 是图片时整个文件一次给出,对方 AI 直接当图看。 */
    class FileChunk(val name: String, val mime: String, val size: Long, val sha256: String?, val offset: Long, val data: ByteArray, val nextOffset: Long?)

    /** 能原样转给用户的一句话(没配模型、对话找不到……)。 */
    class Refused(message: String) : Exception(message)
}
