package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.FailureCode
import com.wangzan101.mika.core.agent.FailureTexts
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.agent.UserWords
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.DeskWords
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.frontdesk.StoppedByUser
import com.wangzan101.mika.core.model.ModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * 前台的一轮里和界面无关的部分,按对话一条 [DeskLine]:聊天页、悬浮胶囊的卡片和外部入口(别的 AI 经 MCP 交来的话)用的是同一条,
 * 所以同一段对话只有一个回话队列,说过的话、起没起过标题也只记一份。界面上的事(气泡、卡片、停止键)由各入口自己做,
 * 经 [DeskTurnSink] 知道这一轮说到哪、派了什么。
 * 对话删掉后它的那一条一并丢掉;删后复用编号时即使删除通知还没到,也换用新的一条。
 */
class DeskTurns(
    private val store: ConversationStore,
    /** 这条对话的前台工具执行器;[DeskWords] 由这里给(核对这段确实是用户在这条对话里说过的,交出所在的整句)。 */
    private val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /** 给还没有标题、也还没存过一轮的对话按第一句话起标题。 */
    private val title: suspend (conversationId: String, first: String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    private val lines = HashMap<String, DeskLine>()

    init {
        scope.launch {
            store.deletions.collect { id ->
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != store.epoch(id)) synchronized(lines) { if (lines[id] === line) lines.remove(id) }
            }
        }
    }

    /** 同一代会话的前台一轮共用一个。删后复用编号时,即使删除通知还没到,也不接着用旧入口。 */
    fun line(conversationId: String): DeskLine {
        val epoch = store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskLine(conversationId, epoch, store, executor, title, scope, io).also { lines[conversationId] = it }
        }
    }
}

/** 前台一轮里入口要知道的事;用不着的不用实现。 */
interface DeskTurnSink {
    /** 回话又说了一段:[now] 是到此刻说出的全部。 */
    suspend fun said(now: String) {}

    /** 派出了一件任务。 */
    fun dispatched(taskId: String) {}

    /** 对已有的任务补话、回话、取消成了([tool] 是哪个前台工具)。 */
    fun handled(tool: String, taskId: String?) {}

    /** 这一轮说完了,落库之前。[stopped]:被停下(说出的那部分照样留着);[failure]:没说成的原因。 */
    fun finished(spoken: String, failure: String?, stopped: Boolean) {}
}

/** 说了、还没存下的一句:[runId] 和存下后那一轮的编号相同,[spoken] 是到此刻答出的全部。 */
data class LiveTurn(val runId: String, val text: String, val startedAt: Long, val spoken: String = "")

/** 一轮说完的结果:说了什么、没说成的原因、这一轮派出去的任务。 */
data class DeskTurnOutcome(val spoken: String, val failure: String?, val tasks: List<String>)

/**
 * 一条对话的前台一轮。手机自己的回话和汇报一条一条来:都在 [queue] 里排着,前一句回完才回下一句。电脑答的不排([inTurn])。
 * 前台交给后台的原话要核对:是用户在这条对话里说过的话(这一句或之前的,整句或其中一段)才认,交给后台的是那一整句;
 * 取消只认用户正在回的这一句。汇报的一轮不是用户开的口,前台的工具一概不认原话。
 *
 * 前台跟着对话走:每一轮都按此刻的模型新造前台,用这条对话存下的轮次垫上([prepare]),
 * 所以别的入口写进来的轮次、兜底写下的汇报、设置里换的模型,下一句都已经算上;别处说过的话也认作用户的原话。
 */
class DeskLine internal constructor(
    val conversationId: String,
    /** 创建时这条对话的代次:删后旧入口的迟到写回带着它,由 [ConversationStore.append] 的 runEpoch 核对丢弃。 */
    val epoch: Long,
    private val store: ConversationStore,
    private val executorOf: (String, DeskWords) -> DeskToolExecutor,
    private val title: suspend (String, String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    /** 回话队列:这条对话的每一轮回话、汇报、带附件派单的落库都排在这里。 */
    val queue = Mutex()

    private val _live = MutableStateFlow<List<LiveTurn>>(emptyList())

    /** 说了、还没存下的几句,按说的先后:哪个窗口里说的都在,别的窗口照着画,同一段对话在哪儿看都一样。存下了就从这里拿掉。 */
    val live = _live.asStateFlow()

    /** 正在说的每一句各自的协程,停下时一起取消。 */
    private val saying = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()

    /** 停下这段对话里还没回完的话,不管是哪个窗口里说的;说出来的那部分照样存下。 */
    fun stop() = saying.toList().forEach { it.cancel(StoppedByUser()) }

    /** [turn] 这一句从开始到存下:看得见([live])、停得下([stop])。 */
    private suspend fun <T> heard(turn: LiveTurn, block: suspend () -> T): T {
        val job = currentCoroutineContext().job
        saying += job
        _live.update { now -> if (now.any { it.runId == turn.runId }) now else now + turn }
        try {
            return block()
        } finally {
            saying -= job
            _live.update { now -> now.filterNot { it.runId == turn.runId } }
        }
    }

    /** 用户在一个窗口里说的一句:马上看得见([live]),轮到了由 [brain] 回([inTurn]、[reply])。 */
    suspend fun say(brain: DeskBrain, text: String, runId: String, startedAt: Long, sink: DeskTurnSink = object : DeskTurnSink {}): DeskTurnOutcome {
        remember(text)
        name(text)
        return heard(LiveTurn(runId, text, startedAt)) { inTurn(brain) { reply(brain, text, runId, startedAt, sink) } }
    }

    /** 轮到这一句回话时做 [block]:由 [brain] 在别处回答的马上就做,前面那件还没做完也能接着说、能叫停它。 */
    suspend fun <T> inTurn(brain: DeskBrain, block: suspend () -> T): T = if (brain.alongside) block() else queue.withLock { block() }

    /** 本来由电脑答、临了交不过去的一句([text]),改由手机答:照样排队,也照样认作正在回的这一句。 */
    suspend fun onItsOwn(text: String, block: suspend () -> Unit) = queue.withLock {
        current = UserWords.saidToDesk(text).ifBlank { null }
        try { block() } finally { current = null }
    }

    private var executor: DeskToolExecutor? = null

    /** 汇报一轮用的执行器:不认任何原话(见 [DeskWords.None])。 */
    private var reportExecutor: DeskToolExecutor? = null

    /** 这条对话里用户说过的话:存下的(每一轮前重读,包括别的入口说的)和这次进程里发的。 */
    private val said = CopyOnWriteArrayList<String>()

    /** 前台正在回的这一句(用户自己说的部分);不在回话时为 null。取消只认它。 */
    @Volatile private var current: String? = null

    /** 起标题这件事做过没有。 */
    @Volatile private var named = false

    /** 原话核对:落在用户说过的哪一句里(先看正在回的这一句,再从近往远,按 [DeskWords.matches]),交出那一整句。 */
    val words = object : DeskWords {
        override fun said(fragment: String): String? {
            current?.takeIf { DeskWords.matches(it, fragment) }?.let { return it }
            return said.lastOrNull { DeskWords.matches(it, fragment) }
        }

        override fun saidNow(fragment: String): String? = current?.takeIf { DeskWords.matches(it, fragment) }
    }

    /**
     * 记下用户这句里他自己说的话([UserWords.saidToDesk]):引的 Mika 的回答、屏幕和页面的说明、附件行都不记,
     * 前台拿它们派单核对不过。返回记下的那份(可能为空)。
     */
    fun remember(text: String): String =
        UserWords.saidToDesk(text).also { if (it.isNotBlank()) said += it }

    /**
     * 这条对话的第一句:请模型给对话起标题(已有标题、已存过轮次的由 ensure 自己跳过)。
     * 和回话并行,这一轮落库前就已经查过「还没存过轮次」;只试一次,后面的话不再起。
     */
    fun name(first: String) {
        if (named) return
        named = true
        scope.launch(io) {
            try {
                title(conversationId, first)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 起不出标题就不记,界面照旧用第一句话
            }
        }
    }

    /**
     * 用户说的一句 [text](已带上引用)交给前台 [brain],回话经 [sink] 一段一段给出,说完存成 `status = desk` 的一轮,
     * 带这一轮派出的任务。调用方已轮到([inTurn])。被停下时说出的那部分照样存下,再抛出取消。
     * [via]:这句话是从哪个别的 AI 转来的(在 Mika 里说的为 null),记进这一轮。
     */
    suspend fun reply(brain: DeskBrain, text: String, runId: String, startedAt: Long, sink: DeskTurnSink, via: String? = null): DeskTurnOutcome {
        val shown = object : DeskTurnSink by sink {
            override suspend fun said(now: String) {
                _live.update { all -> all.map { if (it.runId == runId) it.copy(spoken = now) else it } }
                sink.said(now)
            }
        }
        return heard(LiveTurn(runId, text, startedAt)) { replied(brain, text, runId, startedAt, shown, via) }
    }

    private suspend fun replied(brain: DeskBrain, text: String, runId: String, startedAt: Long, sink: DeskTurnSink, via: String?): DeskTurnOutcome {
        val reply = StringBuilder()
        val tasks = mutableListOf<String>()
        var failure: String? = null
        try {
            prepare(brain)
            if (!brain.alongside) current = UserWords.saidToDesk(text).ifBlank { null }
            withContext(store.meter(conversationId)) {
                brain.reply(text, context(reply, tasks, executor(words), sink))
            }
        } catch (e: CancellationException) {
            if (!brain.alongside) current = null
            // 被停下:已经说出来的留着,这一轮收尾
            val spoken = reply.toString()
            sink.finished(spoken, null, stopped = true)
            // 派出去的任务得记进这一轮,下次打开对话才接得回来
            withContext(NonCancellable) { persist(Turn(text, spoken, DeskTurn.STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, via = via)) }
            throw e
        } catch (e: Exception) {
            failure = (e as? ModelError)?.let { FailureTexts.text(FailureCode.of(it)) } ?: e.message ?: e::class.simpleName ?: "error"
        }
        if (!brain.alongside) current = null
        val spoken = reply.toString()
        sink.finished(spoken, failure, stopped = false)
        persist(Turn(text, spoken, DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = via))
        return DeskTurnOutcome(spoken, failure, tasks.toList())
    }

    /**
     * 前台说一句汇报 [notice](关于任务 [taskId]):汇报一轮的工具不认原话。回话经 [sink] 给出;返回说出的话和这一轮涉及的任务
     * (第一件是 [taskId],前台顺手又派的排在后面)。不落库:说没说成、存不存由入口定。调用方已在 [queue] 里排到。
     */
    suspend fun notice(brain: DeskBrain, notice: String, taskId: String, reply: StringBuilder, tasks: MutableList<String>, sink: DeskTurnSink) {
        if (taskId !in tasks) tasks.add(0, taskId)
        prepare(brain)
        withContext(store.meter(conversationId)) {
            brain.notice(notice, context(reply, tasks, executor(DeskWords.None), sink))
        }
    }

    /**
     * 带着附件的一句不经前台模型,直接派成一件新的后台任务:[attach] 把文件放进子对话,返回交给它的那句话(放不成为 null,整件不派)。
     * 返回派出的任务(没派成为空)和没派成的原因。
     */
    suspend fun dispatchFiles(typed: String, title: String, attach: suspend (child: String) -> String?): Pair<List<String>, String?> {
        val result = try {
            executor(words).dispatchWithFiles(typed, title, attach)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val status = result?.string("status")
        val taskId = result?.string("task_id")?.takeIf { status == "started" || status == "queued" }
        val failure = if (taskId == null) result?.string("reason") ?: status ?: "dispatch_error" else null
        return listOfNotNull(taskId) to failure
    }

    /** 后台任务 [taskId](它的子对话)最近一轮的文件和小应用:汇报那一行跟着出文件卡片、小应用卡片。 */
    suspend fun taskOutput(taskId: String): TaskOutput = withContext(io) { DeskNotifier.taskOutput(store, taskId) }

    /**
     * 聊天页已有现场回复，存不成不抛(下次重读时以存下的为准)；外部入口只能读落盘的对话，
     * 写失败或对话已被删（代次过期没写进去）都要抛给调用方，由它回报给外部 AI。
     */
    suspend fun persist(turn: Turn, files: List<SharedFile> = emptyList()) {
        // 排队的回话可能等到删除后才开始,收尾时仍用发送时的代次。
        withContext(io) {
            try {
                val saved = store.append(conversationId, turn, files, runEpoch = epoch)
                if (!saved && turn.via != null) throw java.io.IOException("Conversation was deleted before the reply could be saved")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turn.via != null) throw e as? java.io.IOException ?: java.io.IOException("Could not save the external reply", e)
            }
        }
    }

    private fun context(reply: StringBuilder, tasks: MutableList<String>, exec: DeskToolExecutor, sink: DeskTurnSink) = object : ReplyContext {
        /** 新一步开始了、这一步还没说话:它一开口就换掉前面几步说的(一轮只留一句回话,见 [ReplyContext.nextRound])。 */
        private var fresh = false

        override suspend fun nextRound() {
            fresh = reply.isNotEmpty()
        }

        override suspend fun say(delta: String) {
            if (fresh && delta.isNotBlank()) {
                reply.setLength(0)
                fresh = false
            }
            if (fresh) return
            reply.append(delta)
            sink.said(reply.toString())
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            val result = exec.execute(name, arguments)
            val status = result.string("status")
            val taskId = result.string("task_id")
            if (name == DeskTools.DISPATCH && taskId != null && (status == "started" || status == "queued")) {
                tasks += taskId
                sink.dispatched(taskId)
            } else if (name != DeskTools.DISPATCH && status == "ok") {
                sink.handled(name, arguments.string("task_id"))
            }
            return result
        }
    }

    /** 每一轮回话、汇报前:重读这条对话存下的轮次(别的入口写进来的也在),垫给这一轮新造的前台,记下其中用户说过的话。 */
    private suspend fun prepare(brain: DeskBrain) {
        val prior = withContext(io) { runCatching { store.turns(conversationId) }.getOrDefault(emptyList()) }
        said.addAllAbsent(prior.map { UserWords.saidToDesk(it.userText) }.filter { it.isNotBlank() })
        brain.seed(prior)
    }

    /** 和前台共用账本的工具执行器:[check] 是用户开口的一轮用的 [words],或汇报一轮用的 [DeskWords.None];各建一次。 */
    private suspend fun executor(check: DeskWords): DeskToolExecutor {
        val report = check === DeskWords.None
        synchronized(this) { if (report) reportExecutor else executor }?.let { return it }
        val made = withContext(io) { executorOf(conversationId, check) }
        return synchronized(this) {
            if (report) reportExecutor ?: made.also { reportExecutor = it } else executor ?: made.also { executor = it }
        }
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
