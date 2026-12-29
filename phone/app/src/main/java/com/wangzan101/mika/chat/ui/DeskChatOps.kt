package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.chat.BranchWorkspace
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskEvent
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.core.frontdesk.DeskSurface
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.DeskWords
import com.wangzan101.mika.core.frontdesk.FrontDesk
import com.wangzan101.mika.core.frontdesk.StoppedByUser
import com.wangzan101.mika.frontdesk.DeskLine
import com.wangzan101.mika.frontdesk.DeskNotifier
import com.wangzan101.mika.frontdesk.DeskTurnSink
import com.wangzan101.mika.frontdesk.DeskTurns
import com.wangzan101.mika.frontdesk.LiveTurn
import com.wangzan101.mika.frontdesk.TaskOutput
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 聊天页接前台要的三样东西,由 app 装配,测试换成假的。 */
class DeskChatDeps(
    /** 这条会话常驻的前台;第一次要时会读会话记录,在 io 上调。 */
    val desk: (conversationId: String) -> FrontDesk,
    /** 聊天页用的前台工具执行器;[DeskWords] 由聊天页给(核对这段确实是用户在这条会话里打过的,交出所在的整句)。 */
    val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /**
     * 按此刻设置里的模型新造一个这条会话的文字前台;没配模型时为 null(发出去拦下,引导去模型设置)。
     * 每一轮(回话、汇报)都新造一个,所以设置里换了模型,下一句就用新的。
     */
    val brain: (conversationId: String, mainOverride: ModelChoice?) -> DeskBrain?,
    /** 此刻的话由电脑上的智能体答(跨设备连着),不用手机自己的模型。 */
    val answeredElsewhere: () -> Boolean = { false },
    /** 给还没有标题、也还没存过一轮的会话按第一句话起标题(见 [com.wangzan101.mika.chat.ConversationTitler.ensure])。 */
    val title: suspend (conversationId: String, first: String) -> Unit = { _, _ -> },
    /** 和外部入口共用的前台一轮(同一段对话一个回话队列);为 null 时聊天页按上面几样自己建一份(测试用)。 */
    val turns: DeskTurns? = null,
)

/**
 * 聊天页和前台之间的一层,跟着屏上的会话:收这条会话的任务板(卡片和「在办」条看它);
 * 页面开着时接上这条会话的前台,后台的汇报由这里说;页面不在时不接,汇报交给兜底(写回会话、发通知),这里不另做节流。
 */
internal class ChatDesk(private val vm: ChatViewModel, private val session: ChatSession, private val deps: DeskChatDeps) {
    private val _ui = session._ui
    private val turns = deps.turns ?: DeskTurns(vm.store, deps.executor, deps.title, vm.scope, vm.io)
    private val lines = HashMap<String, DeskChatOps>()
    val answeredElsewhere: Boolean get() = deps.answeredElsewhere()
    private val _pendingTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    val pendingTitles = _pendingTitles.asStateFlow()
    private val shown = MutableStateFlow(false)
    private val children = ConcurrentHashMap<String, Boolean>()

    /** 聊天页在不在屏上(界面按生命周期报);默认不在,汇报都交给兜底。 */
    fun pageShown(value: Boolean) {
        shown.value = value
    }

    /** 页面开着,而且屏上就是这条会话。 */
    fun showing(conversationId: String) = shown.value && _ui.value.conversationId == conversationId

    /**
     * 这条会话由前台接。前台派出去的子任务的对话([com.wangzan101.mika.chat.ConversationStore.deskParent])不另起前台:
     * 在那里打的字照旧直接对它的任务说(在跑时插话、等回答时回答、空着时开新的一件)。还没有编号的新对话由前台接。
     * 是不是子对话在派出时就定了,记一次。
     */
    fun handles(conversationId: String?): Boolean =
        conversationId == null || !children.getOrPut(conversationId) { vm.store.deskParent(conversationId) != null }

    /** 同一代会话共用一个入口。删后复用编号时,即使删除通知还没到,也不接着用旧入口。 */
    fun line(conversationId: String): DeskChatOps {
        val epoch = vm.store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskChatOps(conversationId, vm, session, deps, this, turns.line(conversationId)).also {
                    lines[conversationId] = it
                    _pendingTitles.update { titles -> titles - conversationId }
                }
        }
    }

    /** 侧栏用第一条待回复的原话认出还没落盘的聊天。旧代次的收尾不能改它。 */
    fun pendingTitleChanged(conversationId: String, line: DeskChatOps, title: String?) = synchronized(lines) {
        if (lines[conversationId] === line) {
            _pendingTitles.update { if (title == null) it - conversationId else it + (conversationId to title) }
        }
    }

    /** 确认删除时就丢掉等回复的文字，批量删除也不等轮到它清理文件。 */
    fun discardTextReplies(conversationId: String) {
        val line = synchronized(lines) { lines[conversationId] }
        line?.discardTextReplies()
    }

    /** 接上还没写进历史的文字回复（含排队消息）；[tracked] 是屏上其余尚未匹配到历史的行。 */
    fun withPendingReplies(conversationId: String, saved: List<Exchange>, tracked: List<Exchange> = emptyList()): List<Exchange> {
        val line = synchronized(lines) { lines[conversationId] } ?: return saved + tracked
        if (line.epoch != vm.store.epoch(conversationId)) return saved + tracked
        val pending = line.pendingReplies() + line.elsewhere()
        if (pending.isEmpty()) return saved + tracked
        // 写完后回话协程才退出，重读历史时可能同时拿到两份。
        val savedIds = saved.mapTo(HashSet()) { it.runId }
        val pendingIds = pending.mapTo(HashSet()) { it.runId }
        val merged = saved.toMutableList()
        for (reply in pending) {
            if (reply.runId in savedIds) continue
            // 和落盘一样按发言时刻插回去，同一时刻保留已在列表里的顺序。
            val after = merged.indexOfLast { (it.timeMs ?: Long.MIN_VALUE) <= reply.startedAt }
            merged.add(after + 1, reply)
        }
        return merged + tracked.filterNot { it.runId in pendingIds }
    }

    /** 问题卡上点了一个选项:原话直接回给屏上这条会话派出的任务 [taskId],不经前台模型。 */
    fun answer(taskId: String, words: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).answer(taskId, words) }
    }

    /** 进度条或问题卡上点了停止:停下屏上这条会话派出的任务 [taskId]。 */
    fun cancel(taskId: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).cancel(taskId) }
    }

    /** 输入框的停止键:停下屏上这条会话里前台还没回完的话,和它派出去、还在跑的每一件。 */
    fun stopAll() {
        val id = _ui.value.conversationId ?: return
        line(id).stopReplies()
        _ui.value.deskTasks.forEach { cancel(it.taskId) }
    }

    fun start() {
        vm.scope.launch {
            combine(_ui.map { it.conversationId }.distinctUntilChanged(), shown) { id, s -> id to s }
                .distinctUntilChanged()
                .collectLatest { (id, s) -> if (id != null) follow(id, s) }
        }
        // 只丢掉旧入口,别把复用编号的新回话和它的停止键断开。后台任务不碰。
        vm.scope.launch(vm.io) {
            vm.store.deletions.collect { id ->
                children.remove(id)
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != vm.store.epoch(id)) {
                    synchronized(lines) {
                        if (lines[id] === line) {
                            lines.remove(id)
                            _pendingTitles.update { it - id }
                        }
                    }
                    line.discardTextReplies()
                }
            }
        }
    }

    private suspend fun follow(id: String, attach: Boolean) = coroutineScope {
        // 子任务的对话不造前台,也不接上
        if (!withContext(vm.io) { handles(id) }) return@coroutineScope
        val desk = withContext(vm.io) { deps.desk(id) }
        val surface = line(id)
        var handle: AutoCloseable? = null
        try {
            // 页面开着才接上前台;别的入口(比如通话)正接着时不抢,它断开、空出来了再接回
            if (attach) launch { desk.attached.collect { if (it == null) handle = desk.attach(surface) } }
            // 别的窗口(悬浮胶囊的卡片、别的 AI)在这段对话里说的话:当场看得见,答的字跟着长
            launch { surface.watchElsewhere() }
            // 和界面状态一起看:换对话重建界面时任务板清空了,编号没变也要补回去
            combine(desk.active, _ui) { views, _ -> views }.collect { views ->
                _ui.update { if (it.conversationId == id && it.deskTasks != views) it.copy(deskTasks = views) else it }
            }
        } finally {
            handle?.close()
        }
    }
}

/**
 * 聊天页里一条会话的前台:用户打的字交给这条会话的前台一轮([DeskLine],和外部入口共用),它的回话一段一段流进那一问一答
 * ([Exchange.deskReply]),派出的任务挂成同一轮下面的卡片([Exchange.deskTasks])。
 * 后台有该说的变化、页面正开着这条会话时,由前台说一句,存成一行 `desk_report`;页面不在时返回 false,交给兜底。
 *
 * 手机自己的回话和汇报一条一条来(前一句回完才回下一句,见 [DeskLine.queue]),跨设备时电脑答的不用等前一句([DeskLine.inTurn]):前台还在回的时候输入框照样能发,发出去的排在后面,派单不会因为抢话丢掉。
 * 带附件的一句不经前台模型,直接派成一件新任务([sendFiles])。
 */
internal class DeskChatOps(
    private val conversationId: String,
    private val vm: ChatViewModel,
    session: ChatSession,
    private val deps: DeskChatDeps,
    private val page: ChatDesk,
    private val line: DeskLine,
) : DeskSurface {
    private val _ui = session._ui

    /** 这条入口所用前台一轮的对话代次;删后复用编号时换新入口([ChatDesk.line])。 */
    val epoch: Long get() = line.epoch

    /** 还没回完的话(含汇报、排队回复)和附件派发;输入框的停止键一起停掉。 */
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    private val textReplies = ConcurrentHashMap.newKeySet<Job>()

    /** 文字发送按发送顺序留在这一代对话的入口，切走时继续收回复片段，等回话协程收尾后释放。 */
    private val pendingText = linkedMapOf<String, Exchange>()

    fun pendingReplies(): List<Exchange> = synchronized(pendingText) { pendingText.values.toList() }

    /** 别的窗口在这段对话里说了、还没存下的几句(这里自己发的不算)。 */
    fun elsewhere(now: List<LiveTurn> = line.live.value): List<Exchange> {
        val mine = synchronized(pendingText) { pendingText.keys.toSet() }
        return now.filter { it.runId !in mine }.map {
            Exchange(it.text, emptyList(), ExchangeStatus.Working, live = false, runId = it.runId, startedAt = it.startedAt, deskReply = it.spoken)
        }
    }

    /** 把 [elsewhere] 画在屏上:新的一句接在后面,答的字跟着长;存下以后由重读历史换成存下的那份。 */
    suspend fun watchElsewhere(): Unit = line.live.collect { now ->
        val others = elsewhere(now)
        if (others.isEmpty()) return@collect
        _ui.update { ui ->
            if (ui.conversationId != conversationId) return@update ui
            val known = ui.exchanges.mapTo(HashSet()) { it.runId }
            ui.copy(exchanges = ui.exchanges.map { row ->
                others.firstOrNull { it.runId == row.runId && row.status == ExchangeStatus.Working }?.let { row.copy(deskReply = it.deskReply) } ?: row
            } + others.filter { it.runId !in known })
        }
    }

    /** 停下这条会话的前台工作,不取消常驻前台的汇报投递循环。 */
    fun stopReplies() {
        replies.toList().forEach { it.cancel(StoppedByUser()) }
        line.stop()
    }

    /** 先让排队轮次失效，再取消模型；已经派出的任务仍由原来的删除流程处理。 */
    fun discardTextReplies() {
        synchronized(pendingText) {
            pendingText.clear()
            page.pendingTitleChanged(conversationId, this, null)
        }
        // 回复可能同时收尾；toList 会在读到大小为 1 后直接取首项。
        textReplies.toTypedArray().forEach { it.cancel() }
    }

    private fun acceptsReply(runId: String): Boolean =
        synchronized(pendingText) { runId in pendingText } && epoch == vm.store.epoch(conversationId)

    private fun <T : Job> tracked(job: T): T = job.also {
        replies += job
        job.invokeOnCompletion { replies -= job }
    }

    /** 附件还在导入当前会话、尚未派给子任务时也属于这次发送。 */
    fun trackAttachmentImport(job: Job) { tracked(job) }

    /**
     * 把 [text](已带上引用)交给前台:马上加一行用户气泡和「在想」,回话在后台流进来。
     * 没配模型时不发,界面上拦下并引导去模型设置,返回 false。
     * 编辑重发的 [beforeSend] 在找到这次用的模型后执行,截断旧轮次失败时也不发。
     */
    fun send(
        text: String,
        editHistory: List<String> = emptyList(),
        beforeSend: (() -> Boolean)? = null,
        /** 起标题用的话;带附件时不算附件行。 */
        named: String = text,
    ): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId))
        if (brain == null) {
            _ui.update { it.copy(blocked = listOf(Problem.NoModel)) }
            return false
        }
        if (beforeSend?.invoke() == false) return false
        line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(named)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(
            text,
            emptyList(),
            ExchangeStatus.Working,
            live = true,
            runId = runId,
            startedAt = startedAt,
            deskReply = "",
            editHistory = editHistory,
        )
        synchronized(pendingText) {
            pendingText[runId] = row
            if (pendingText.size == 1) page.pendingTitleChanged(conversationId, this, named)
        }
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        val job = vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val replyContext = currentCoroutineContext()
            // 先按发送顺序排上队;停止只取消回话,不取消等待落库的位置。
            withContext(NonCancellable) {
                line.inTurn(brain) {
                    var answering = false
                    try {
                        // 模型仍在原来的可取消上下文里运行。
                        withContext(replyContext) {
                            if (acceptsReply(runId)) {
                                answering = true
                                answer(brain, text, runId, startedAt)
                            }
                        }
                    } catch (e: CancellationException) {
                        if (!answering && acceptsReply(runId)) {
                            line.persist(Turn(text, "", DeskTurn.STATUS, runId = runId, atMs = startedAt))
                        }
                        throw e
                    }
                }
            }
        }
        replies += job
        textReplies += job
        job.invokeOnCompletion { cause ->
            replies -= job
            textReplies -= job
            // 停在排队里、还没开始回的一句:这一轮也收尾,不一直转圈
            if (cause != null) update(runId) { if (it.status == ExchangeStatus.Working) it.copy(status = ExchangeStatus.Done(it.deskReply.orEmpty(), null)) else it }
            synchronized(pendingText) {
                pendingText.remove(runId)
                page.pendingTitleChanged(conversationId, this, pendingText.values.firstOrNull()?.goal)
            }
        }
        return true
    }

    /**
     * 带着附件发来的一句:[goal] 是 [text] 加上文件行,文件已在这条会话的工作区里(气泡和「重新问」看的是这里)。
     * 不经前台模型(前台的工具不收文件),直接派成一件新的后台任务:文件复制进它的子会话,卡片挂在这一轮下面。
     * 有没有任务在跑都一样,输入框不因此变忙。[title] 是卡片上的标题。
     * 话由电脑答时(跨设备连着)和别的话一样交过去,文件跟着走。
     */
    fun sendFiles(text: String, goal: String, files: List<Pair<String, Long>>, title: String, editHistory: List<String> = emptyList()) {
        if (page.answeredElsewhere && send(goal, editHistory, named = title)) return
        val typed = line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, runId = runId, startedAt = startedAt, deskReply = "",
            editHistory = editHistory)
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        // 发送返回前就进入 finally 的保护范围,紧接着点停止也会保存用户这一句。
        tracked(vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var tasks = emptyList<String>()
            var failure: String? = null
            try {
                currentCoroutineContext().ensureActive()
                val (dispatched, reason) = line.dispatchFiles(typed, title) { child -> copyFiles(child, files)?.let { ChatReduce.withAttachments(text, it) } }
                failure = reason
                tasks = dispatched
            } finally {
                withContext(NonCancellable) {
                    update(runId) { it.copy(deskTasks = tasks, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done("", null)) }
                    // 停止附件准备也要收尾;已经派出的任务编号不能因等待回话锁而丢掉。
                    line.queue.withLock { line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks)) }
                }
            }
        })
    }

    /**
     * 把这条会话工作区里的文件复制进子会话 [child] 的工作区;有一个没复制成就整件不派(返回 null)。
     * 这批文件导入时已按单个文件的上限收下,总量至少给到它们导入时大小的合计;合计不到默认总量时,剩下的额度照旧用来复制其余历史附件。
     */
    private suspend fun copyFiles(child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val workspace = vm.branchWorkspace ?: return null
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = workspace.copyInboxForRetry(conversationId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * 页面开着这条会话时说一句汇报。开始、排队、进度在进度条里实时看得到,要你处理在对话里有问题卡,都不另说一句;
     * 办好了把后台的完整结果原文写成一行汇报,停下的把任务补写的交代原文写成一行,都不经前台模型转述;没办成由前台说(原因、已做到哪、下一步),写成一行汇报。
     * 页面不在、没配模型、前台什么也没说时返回 false(交给兜底);前台说失败时去掉这一行、抛出,也交给兜底。
     * 停止键只停前台说的那一句:说出一部分的写下,一个字没说的交给兜底;办好了的结果原文不经模型,不随停止取消。
     */
    override suspend fun deliver(report: DeskReport): Boolean {
        if (!page.showing(conversationId)) return false
        when (val event = report.event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress,
            is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> return true
            // 等回话锁时被停掉会让结果既不进对话也不交兜底,所以不进 [replies]
            is DeskEvent.Succeeded -> return line.queue.withLock { result(event.taskId, DeskNotifier.rowText(report).orEmpty()) }
            // 停下的:任务补写的交代原文写成一行,和办好了一样不经前台模型转述
            is DeskEvent.Cancelled -> return event.note?.let { note -> line.queue.withLock { result(event.taskId, note) } } ?: true
            else -> Unit
        }
        return supervisorScope {
            var kept = false
            // 单条汇报独立取消,不能把 FrontDesk 常驻的投递协程也停掉。
            val reply = tracked(async(start = CoroutineStart.LAZY) { notice(report) { kept = true } })
            try {
                reply.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (e is StoppedByUser) kept else throw e
            }
        }
    }

    /** 没办成由前台说一句;停止时说出一部分就写下并调 [kept]。 */
    private suspend fun notice(report: DeskReport, kept: () -> Unit): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId)) ?: return false
        return line.queue.withLock {
            if (!page.showing(conversationId)) return@withLock false
            val taskId = report.event.taskId
            val runId = newRunId()
            val startedAt = vm.clock()
            _ui.update {
                if (it.conversationId != conversationId) it
                else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Working, live = true, runId = runId,
                    startedAt = startedAt, deskReply = "", deskTasks = listOf(taskId)))
            }
            val reply = StringBuilder()
            val tasks = mutableListOf(taskId)
            suspend fun finishNotice(text: String, stopped: Boolean) = withContext(NonCancellable) {
                val output = line.taskOutput(taskId)
                update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null), files = output.files, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos, audios = output.audios) }
                if (!stopped) autoRead(runId)
                line.persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos, audios = output.audios), output.files)
            }
            try {
                line.notice(brain, noticeText(report), taskId, reply, tasks, sink(runId))
            } catch (e: CancellationException) {
                val text = reply.toString()
                if (e is StoppedByUser && text.isNotBlank()) {
                    finishNotice(text, stopped = true)
                    kept()
                } else remove(runId)
                throw e
            } catch (e: Throwable) {
                remove(runId)
                throw e
            }
            val text = reply.toString()
            if (text.isBlank() && tasks.size == 1) {
                remove(runId)
                return@withLock false
            }
            kept()
            finishNotice(text, stopped = false)
            true
        }
    }

    /** 办好了的结果原文写成一行汇报(页面换走了就不写,返回 false 交给兜底)。 */
    private suspend fun result(taskId: String, text: String): Boolean {
        if (!page.showing(conversationId) || text.isBlank()) return false
        val runId = newRunId()
        val at = vm.clock()
        _ui.update {
            if (it.conversationId != conversationId) it
            else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Done(text, null), live = true, runId = runId,
                startedAt = at, deskReply = text, deskTasks = listOf(taskId)))
        }
        autoRead(runId)
        withContext(NonCancellable) {
            // 文件卡片、小应用卡片、照片和音视频后补:读子会话要走 IO,不能挡在结果原文前面,也不随停止丢掉
            val output = line.taskOutput(taskId)
            if (output != TaskOutput()) update(runId) {
                it.copy(files = output.files, miniapps = output.miniapps, photos = output.photos, videos = output.videos, audios = output.audios)
            }
            line.persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = at, deskTasks = listOf(taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos, audios = output.audios), output.files)
        }
        return true
    }

    private suspend fun answer(brain: DeskBrain, text: String, runId: String, startedAt: Long) {
        line.reply(brain, text, runId, startedAt, sink(runId))
    }

    /** 前台这一轮说到哪、派了什么,画进 [runId] 那一问一答。 */
    private fun sink(runId: String) = object : DeskTurnSink {
        override suspend fun said(now: String) {
            update(runId) { it.copy(deskReply = now) }
        }

        override fun dispatched(taskId: String) {
            update(runId) { it.copy(deskTasks = it.deskTasks + taskId) }
        }

        override fun handled(tool: String, taskId: String?) {
            toolLabel(tool, taskId)?.let { label -> update(runId) { it.copy(deskTool = label) } }
        }

        override fun finished(spoken: String, failure: String?, stopped: Boolean) {
            update(runId) { it.copy(deskReply = spoken, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done(spoken, null)) }
            if (!stopped) autoRead(runId)
        }
    }

    /** 给前台的一条汇报:带上任务编号(它要接着回话、补话时用),后面是这件任务这次的变化。 */
    private fun noticeText(report: DeskReport): String {
        val head = "task_id ${report.event.taskId} · " + tr(R.string.desk_report_line, report.title, DeskNotifier.line(report.event))
        // 没办成:失败前已确认做完的进度一起交给前台,它才说得出做到了哪一步
        val progress = (report.event as? DeskEvent.Failed)?.progress ?: return head
        return head + "\n" + progress
    }

    /** 前台给已有任务补话、回话、取消后,那一行上的小标签。 */
    private fun toolLabel(name: String, taskId: String?): String? {
        val title = _ui.value.deskTasks.firstOrNull { it.taskId == taskId }?.title.orEmpty()
        return when (name) {
            DeskTools.ADD -> tr(R.string.desk_tool_added, title)
            DeskTools.ANSWER -> tr(R.string.desk_tool_answered, title)
            DeskTools.CANCEL -> tr(R.string.desk_tool_cancelled, title)
            else -> null
        }
    }

    private fun update(runId: String, change: (Exchange) -> Exchange) {
        synchronized(pendingText) { pendingText[runId]?.let { pendingText[runId] = change(it) } }
        _ui.update { ui ->
            if (ui.conversationId != conversationId) ui
            else ui.copy(exchanges = ui.exchanges.map { if (it.runId == runId) change(it) else it })
        }
    }

    /**
     * 正常说完的这一轮按设置自动朗读;停下的不读(任务路径停下的一轮为 Cancelled,也不读)。
     * 只派了任务、没说话的一轮不读:迁移后的朗读入口对空文本也会先解析朗读模型,解析失败会报错。
     * 汇报在后台线程上收尾;去重键和任务路径一样在 [ChatViewModel.scope] 里读写,所以切回那里再做。
     */
    private fun autoRead(runId: String) {
        vm.scope.launch {
            val ui = _ui.value
            if (ui.conversationId != conversationId) return@launch
            ui.exchanges.firstOrNull { it.runId == runId && !it.deskReply.isNullOrBlank() }?.let(vm.live::maybeAutoRead)
        }
    }

    private fun remove(runId: String) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui else ui.copy(exchanges = ui.exchanges.filterNot { it.runId == runId })
    }

    private fun newRunId() = DeskTurn.RUN_PREFIX + UUID.randomUUID()

    companion object {
        /** 前台那一轮的编号前缀(见 [DeskTurn.RUN_PREFIX]):只用来认这一轮,没有运行记录可看。 */
        const val RUN_PREFIX = DeskTurn.RUN_PREFIX
    }
}
