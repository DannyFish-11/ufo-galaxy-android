package com.wangzan101.mika.chat.ui
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.cap.sandbox.ImportResult
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.task.SteerNote
import com.wangzan101.mika.task.SteerState
import com.wangzan101.mika.task.unconsumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.wangzan101.mika.chat.ui.ChatReduce.state
import com.wangzan101.mika.chat.ui.ChatReduce.withAttachments

/** 发出去:交给前台、回答、带附件开任务、引用,排队条、停止、接管等任务按钮和画中画。 */
internal class ChatSendOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val libraryImports = session.libraryImports
    private var sharedDraftSerial by session::sharedDraftSerial
    private val _deleted = session._deleted
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val scope = vm.scope
    private val actions = vm.actions
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val importAttachments = vm.importAttachments
    private val clock = vm.clock
    private val branchWorkspace = vm.branchWorkspace
    private val sharedDrafts = vm.sharedDrafts
    private val teaching = vm.teaching
    private val onTeachingBlocked = vm.onTeachingBlocked
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** 滑动消息或长按选「引用」:引的内容追加进输入框上方的待发列表,随下一句话发出去。空的不引。 */
    fun quote(from: QuoteMessage.From, text: String) = addAnnotated(from, text)

    /** 选文字「引用并批注」:把选中的一段和批注追加进待发列表;空文本不追加。 */
    fun addAnnotated(from: QuoteMessage.From, text: String, note: String = "") {
        val t = text.trim()
        if (t.isEmpty()) return
        session.draftConversation()
        _ui.update { it.copy(quote = it.quote.append(from, t, note.trim())) }
    }

    fun removeQuote(index: Int) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            val items = q.items.filterIndexed { i, _ -> i != index }
            ui.copy(quote = if (items.isEmpty()) null else q.copy(items = items))
        }
    }

    /** 批注框每敲一个字都调一次:[note] 原样存——输入时就去首尾空白的话,受控的输入框会把刚敲的空格当场删掉;拼进消息时才去(见 [QuoteMessage.compose])。 */
    fun updateNote(index: Int, note: String) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            if (index !in q.items.indices) return@update ui
            ui.copy(quote = q.copy(items = q.items.mapIndexed { i, it -> if (i == index) it.withNote(note) else it }))
        }
    }

    fun clearQuote() = _ui.update { it.copy(quote = null) }

    /** 追加一段;引的和已有列表不是同一条消息(来源不同)时,整张列表换成新来源的这一段。 */
    private fun QuoteMessage.Quotes?.append(from: QuoteMessage.From, text: String, note: String): QuoteMessage.Quotes =
        if (this == null || this.from != from) QuoteMessage.Quotes(from, listOf(QuoteMessage.AnnotatedQuote(text, note)))
        else copy(items = items + QuoteMessage.AnnotatedQuote(text, note))

    /**
     * 发送输入框里的话;有引用时引用写在话的前面(见 [QuoteMessage]),发出去后清掉。返回 false 表示没发出去(条件不满足)。
     * 去向按先后:通话在等主人回话时交给通话;任务在等回答时是回答;带附件时派成前台跟着的一件新任务(不经前台模型);
     * 其余都交给这条会话的前台(前台在回话时照样能发,不变成「任务在跑」)。正在跟用户学习时一律不发。
     * 前台派出的子任务的对话不走前台(见 [ChatDesk.handles]):任务在跑时这句插给它,空着时开新的一件,带附件时随新任务开。
     */
    fun send(text: String, check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        if (ui.editing != null) return false
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (ui.importing) return false
        // 输入框里的字(打的、说的、粘贴的):去掉小应用页面值的标记,见 PageValues
        val routed = route(PageValues.plain(text).trim(), ui, check)
        if (routed == Routed.Sent) {
            _ui.value.conversationId?.let(vm::flushPendingMainModel)
            clearSent(ui, text)
        }
        return routed != Routed.NotSent
    }

    private enum class Routed { NotSent, Sent, Importing }

    /** 走前台的一句话此刻由电脑答时(跨设备连着),手机自己没有模型不挡它。 */
    private fun forWords(check: Prerequisites.Check, desk: ChatDesk?) =
        if (desk?.answeredElsewhere == true) Prerequisites.Check(check.problems - Problem.NoModel) else check

    private fun withConversationMainModel(check: Prerequisites.Check): Prerequisites.Check {
        if (Problem.NoModel !in check.problems) return check
        val choice = vm.effectiveMainModelChoice(_ui.value.conversationId)
        if (vm.mainModels?.usable(choice) == null) return check
        return Prerequisites.Check(check.problems.filterNot { it == Problem.NoModel })
    }

    /** 引用写在话的前面;没有引用或列表为空时就是原话。 */
    private fun composeGoal(quotes: QuoteMessage.Quotes?, words: String): String =
        if (quotes == null || quotes.items.isEmpty()) words else QuoteMessage.compose(quotes, words)

    private fun route(words: String, ui: ChatUi, check: Prerequisites.Check): Routed {
        val goal = composeGoal(ui.quote, words)
        val desk = vm.deskFor(ui.conversationId)
        // 通话里在等主人回话:这句就是回话,交给通话(它会记进这个对话);带着附件也先交给通话,附件留在输入框
        if (words.isNotEmpty() && ui.conversationId?.let { vm.ownerAnswer(it, goal) } == true) return Routed.Sent
        // 任务在等回答:这句就是回答
        if (words.isNotEmpty() && ui.composer == ComposerMode.Answer) {
            act { actions.answerIn(it, goal) }
            return Routed.Sent
        }
        // 只有「没主模型」可以由本对话的有效选择补足；其余前置条件原样保留。
        val check = withConversationMainModel(check)
        // 带附件:先复制进这条会话的工作区,再派成前台跟着的一件新任务(文件随它复制进子会话),有没有任务在跑都一样;
        // 不走前台时照旧随新任务直接开,任务在跑时不发
        if (ui.attachments.isNotEmpty()) {
            if (desk == null && ui.composer != ComposerMode.Idle) return Routed.NotSent
            return if (sendWithAttachments(goal, ui.attachments, check)) Routed.Importing else Routed.NotSent
        }
        // 只有引用、没写话时不发
        if (words.isEmpty()) return Routed.NotSent
        val start = forWords(check, desk)
        if (!start.canStartTask) {
            _ui.update { it.copy(blocked = start.blockers) }
            return Routed.NotSent
        }
        val id = ui.conversationId ?: store.newConversation()
        if (ui.conversationId == null) vm.bindPendingMainModel(id)
        val accepted = deliver(id, goal, ui.composer)
        if (!accepted && desk != null && ui.conversationId == null) {
            vm.unbindPendingMainModel(id)
            vm.refreshMainModel()
        }
        return if (accepted) Routed.Sent else Routed.NotSent
    }

    /**
     * 不带新附件的一句 [goal] 交出去(输入框发送和编辑后重发共用):接了前台交给前台;
     * 不走前台时任务在跑就插给它(不另开),空着时开新任务。[editHistory] 是编辑重发时这句改前的版本。
     * 重发的 [beforeSend] 在入口确认接得下这句后才截断旧轮次。
     */
    private fun deliver(
        id: String,
        goal: String,
        composer: ComposerMode,
        editHistory: List<String> = emptyList(),
        beforeSend: (() -> Boolean)? = null,
    ): Boolean {
        val desk = vm.deskFor(id)
        if (desk != null) {
            claim(id)
            return desk.line(id).send(goal, editHistory, beforeSend)
        }
        if (composer == ComposerMode.Busy && beforeSend == null) return steer(id, goal)
        if (composer != ComposerMode.Idle || beforeSend?.invoke() == false) return false
        begin(goal, id, editHistory = editHistory)
        return true
    }

    /**
     * 插话给这条会话正在跑的任务:挂在进行中的那一问下面(先显示「待送达」),交给服务。
     */
    private fun steer(id: String, text: String): Boolean {
        if (liveIndex !in _ui.value.exchanges.indices) return false
        val note = SteerNote(java.util.UUID.randomUUID().toString(), text, SteerState.Pending)
        _ui.update { ui ->
            if (liveIndex !in ui.exchanges.indices) return@update ui
            val exchanges = ui.exchanges.toMutableList()
            exchanges[liveIndex] = exchanges[liveIndex].let { it.copy(steers = it.steers + note) }
            ui.copy(exchanges = exchanges)
        }
        actions.steer(id, note.id, text)
        return true
    }

    /** 发出去了:清掉输入框里这句话和引用;系统分享的草稿没有附件就整份丢掉,有附件只清文字。 */
    private fun clearSent(ui: ChatUi, text: String) {
        val shared = ui.sharedDraft
        if (shared != null) {
            if (shared.attachments.isEmpty()) {
                vm.drafting.discardSharedDraft(shared)
            } else {
                val textCleared = shared.copy(text = "")
                sharedDrafts?.save(textCleared)
                _ui.update { if (it.sharedDraft == shared) it.copy(sharedDraft = textCleared) else it }
            }
        }
        _ui.update {
            it.copy(input = if (it.input == text) "" else it.input, quote = null)
        }
    }

    /** 这个对话的编号定下来了:绑上草稿时选的项目,告诉悬浮胶囊此刻在这个对话(新开的对话到这一刻才有编号)。 */
    private fun claim(id: String) {
        val boundProject = (_ui.value.projectId ?: store.projectId(id))?.takeIf { projectStore == null || projectStore.get(it) != null }
        if (boundProject != null && store.projectId(id) != boundProject) {
            runCatching { store.setProject(id, boundProject) }
        }
        workspaceResolver?.setDraftProject(id, null)
        session.markCurrent(CurrentChat.Open(id))
    }

    /**
     * 带着附件发出去:先把附件复制进对话工作区的 inbox/(期间输入框上方显示正在添加),
     * 全部复制成功后,把每个附件写成一行「附件:<路径>(<大小>)」接在话后面,交给前台派成一件新任务
     * (见 [DeskChatOps.sendFiles]);没接前台时照旧在这条会话里开始任务。
     * 有附件没收下时保留草稿并列出失败项,由用户重试或移除后再发送。
     * 复制期间换了对话、对话被删或开始了别的任务就不发了,草稿和附件选择留着;
     * 凡是复制成功却没发出去的路,都删掉这次新建的副本([ImportResult.discard]),用户再发时不会多出一份。
     * 编辑后重发([fromDraft] 为 false)走同一条路:附件是这条会话工作区里已有的文件,不动输入框里的草稿;
     * 它把截掉旧轮次的 [commit] 留给这里:确定要发了(附件都收下了、还在这个对话里)才做,返回 false 就不发。
     */
    private fun sendWithAttachments(
        text: String,
        items: List<PendingAttachment>,
        check: Prerequisites.Check,
        fromDraft: Boolean = true,
        editHistory: List<String> = emptyList(),
        commit: () -> Boolean = { true },
    ): Boolean {
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return false
        }
        val id = session.draftConversation()
        val submitted = _ui.value.draft()
        val serialBefore = sharedDraftSerial
        val importingFileNames = if (fromDraft) submitted.sharedDraft?.attachments?.map { it.fileName }.orEmpty() else emptyList()
        sharedDrafts?.setImporting(importingFileNames, true)
        val importedUris = items.map { it.uri }.distinct()
        importedUris.forEach { uri -> libraryImports[uri] = (libraryImports[uri] ?: 0) + 1 }
        _ui.update { it.copy(importing = true, rejectedAttachments = emptyList(), overLimit = 0) }
        val desk = vm.deskFor(id)
        val preparing = scope.launch(start = if (desk != null) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
            val r = try {
                val workspaceItems = items.filter { it.workspacePath != null }
                val checks = if (workspaceItems.all { it.workspaceConversationId == id }) {
                    branchWorkspace?.checkInboxAttachments(id, workspaceItems.map { it.workspacePath!! }).orEmpty()
                } else emptyList()
                if (workspaceItems.isEmpty()) {
                    importAttachments(id, items.map { it.uri })
                } else if (checks.size != workspaceItems.size || checks.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) {
                    ImportResult(emptyList(), workspaceItems.map { it.name })
                } else {
                    val uris = items.filter { it.workspacePath == null }.map { it.uri }
                    val imported = if (uris.isEmpty()) ImportResult(emptyList(), emptyList()) else importAttachments(id, uris)
                    if (imported.rejected.isNotEmpty()) {
                        imported
                    } else {
                        val checked = checks.iterator()
                        val added = imported.added.iterator()
                        imported.copy(added = items.map { item ->
                            if (item.workspacePath == null) added.next()
                            else checked.next().let { it.path to it.sizeBytes!! }
                        })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportResult(emptyList(), items.map { it.name })
            } finally {
                sharedDrafts?.setImporting(importingFileNames, false)
                importedUris.forEach { uri ->
                    val count = (libraryImports[uri] ?: 1) - 1
                    if (count == 0) libraryImports.remove(uri) else libraryImports[uri] = count
                }
                session.updateDraft(id) { it.copy(importing = false) }
                session.releaseUnusedLibraryCopies()
            }
            session.updateDraft(id) { it.copy(importing = false, rejected = r.failures) }
            // 没发出去的每条路都落到 sent = false:草稿留着,删掉这次新建的副本
            val sent = run send@{
                if (r.rejected.isNotEmpty()) return@send false
                val goal = withAttachments(text, r.added)
                val now = _ui.value
                if (goal.isEmpty() || now.conversationId != id || id in _deleted.value) return@send false
                // 交给前台时不看有没有任务在跑;不走前台时照旧:复制期间开始了别的任务就不发了,草稿和附件留着
                if (desk == null && now.composer != ComposerMode.Idle) return@send false
                // 编辑后重发到这里才截掉旧轮次,编辑前输入框里的草稿也在那一步放回来:当前的附件等它做完再读
                if (!commit()) return@send false
                val currentAttachments = _ui.value.attachments
                val draftReplaced = !fromDraft || sharedDraftSerial != serialBefore
                val keepNewerAttachments = draftReplaced || currentAttachments != submitted.attachments
                if (desk != null) {
                    if (!keepNewerAttachments) vm.drafting.discardSharedDraft()
                    claim(id)
                    desk.line(id).sendFiles(text, goal, r.added, deskTitle(text, items), editHistory)
                } else {
                    begin(goal, id, clearDraftAttachments = !keepNewerAttachments, editHistory = editHistory)
                }
                vm.flushPendingMainModel(id)
                if (!draftReplaced) vm.drafting.discardSharedDraft()
                _ui.update {
                    it.copy(
                        input = if (!draftReplaced && it.input == submitted.input) "" else it.input,
                        quote = if (!draftReplaced && it.quote == submitted.quote) null else it.quote,
                        attachments = if (keepNewerAttachments) currentAttachments else emptyList(),
                    )
                }
                session.releaseUnusedLibraryCopies()
                true
            }
            if (!sent) r.discard()
        }
        desk?.line(id)?.trackAttachmentImport(preparing)
        return true
    }

    /** 带附件那件任务卡片上的标题:用户的话(不带引用);只发了文件时是文件名。 */
    private fun deskTitle(text: String, items: List<PendingAttachment>): String =
        QuoteMessage.words(text).trim().ifBlank { items.joinToString("、") { it.name } }

    /** 在对话 [id] 里开始新任务 [goal]:界面上加一问一答,交给服务。 */
    private fun begin(
        goal: String,
        id: String,
        clearDraftAttachments: Boolean = true,
        editHistory: List<String> = emptyList(),
    ) {
        lingerJob?.cancel()
        // 真正开始任务后,草稿附件已在工作区,可以清掉私有暂存副本。
        if (clearDraftAttachments) vm.drafting.discardSharedDraft()
        claim(id)
        // 上一个任务收尾时先撤屏再报结束,这里读到的就是新任务开始前的样子;
        // 并行时那是别的对话的任务的屏,新任务还没有屏
        // 新消息开始时不能继承上一次运行的屏；真正建好本次的屏后由 screenOpen 打开小窗。
        screenSeen = false
        pipClosed = false
        _ui.update {
            liveIndex = it.exchanges.size
            val nextAttachments = if (clearDraftAttachments) emptyList() else it.attachments
            it.copy(
                conversationId = id,
                exchanges = it.exchanges + Exchange(
                    goal,
                    emptyList(),
                    ExchangeStatus.Working,
                    live = true,
                    startedAt = clock(),
                    editHistory = editHistory,
                ),
                blocked = null,
                attachments = nextAttachments,
                pip = session.gated(PipUi(visible = true)),
                composer = ComposerMode.Busy,
                // 这一句如果本来在排队条上乐观挂着、现在已经开始,就不能再显示一行
                queued = it.queued.filterNot { q -> q.text == goal },
            )
        }
        // 服务忙着(别的对话的任务在跑)也直接交给它
        actions.start(goal, id)
    }

    /** 当前没有任务在跑时,把排队的第一件开始(排队条上的「现在开始」)。 */
    fun startQueued() {
        val id = _ui.value.conversationId ?: return
        actions.drainFollowUps(id)
    }

    /** 取消一条还没开始的持久排队;已经轮到了返回 false。 */
    fun cancelQueued(id: String): Boolean {
        val conversationId = _ui.value.conversationId ?: return false
        if (!actions.cancelFollowUp(conversationId, id)) return false
        _ui.update { it.copy(queued = it.queued.filterNot { q -> q.id == id }) }
        return true
    }

    /**
     * 取回一条排队:先取消,成功才把文字放回输入框(引用照旧解析)。带屏幕/页面标记的只能取消,不能编辑。
     */
    fun editQueued(id: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val item = ui.queued.firstOrNull { it.id == id } ?: return null
        if (!editableSteer(item.text)) return null
        if (!cancelQueued(id)) return null
        val parsed = QuoteMessage.parseQuotes(item.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quotes) }
        return parsed.words
    }

    fun withdrawSteer(messageId: String): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return false
        if (!note.state.unconsumed || note.remote) return false
        if (!actions.withdrawSteer(id, messageId)) return false
        _ui.update { now -> now.copy(exchanges = now.exchanges.map { ex ->
            ex.copy(steers = ex.steers.map { if (it.id == messageId) it.copy(state = SteerState.Withdrawn) else it })
        }) }
        return true
    }

    fun editSteer(messageId: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return null
        if (!editableSteer(note.text) || !withdrawSteer(messageId)) return null
        val parsed = QuoteMessage.parseQuotes(note.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quotes) }
        return parsed.words
    }

    fun editBlocked(): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return true
        if (id in activeConversations.value || id in _deleted.value || id in session.deleting) return true
        if (session.busy() || ui.importing || ui.queued.isNotEmpty()) return true
        if (ui.deskTasks.any { it.inProgress } || ui.exchanges.any { it.deskReply != null && it.status == ExchangeStatus.Working }) return true
        return false
    }

    fun editableTurn(key: String): Int? =
        retryableTurn(_ui.value.exchanges, key, editBlocked())

    fun startEditMessage(turnIndex: Int): Boolean {
        if (editBlocked()) return false
        val ui = _ui.value
        if (!canRetryAt(ui.exchanges, turnIndex, false)) return false
        val ex = ui.exchanges[turnIndex]
        val parts = EditableMessageParts.parse(ex.goal)
        val stashed = ui.editing?.stashedDraft ?: ui.draft()
        val hasReply = when (val st = ex.status) {
            is ExchangeStatus.Done -> st.answer.isNotBlank()
            is ExchangeStatus.Failed -> true
            is ExchangeStatus.Cancelled -> st.summary != null
            else -> false
        } || ex.deskReply?.isNotBlank() == true || ex.deskTasks.isNotEmpty()
        val preview = parts.words.ifBlank { parts.quote?.items?.firstOrNull()?.text.orEmpty() }.trim()
        val editing = EditingMessage(
            turnIndex = turnIndex,
            originalGoal = ex.goal,
            previewText = preview,
            hasLaterTurns = turnIndex < ui.exchanges.lastIndex,
            hasReply = hasReply,
            hasNonTextPayload = parts.hasNonTextPayload,
            stashedDraft = stashed,
        )
        _ui.update {
            it.copy(
                editing = editing,
                input = parts.words,
                quote = parts.quote,
                attachments = emptyList(),
                sharedDraft = null,
                rejectedAttachments = emptyList(),
                overLimit = 0,
                blocked = null,
            )
        }
        return true
    }

    fun cancelEditMessage() {
        val ui = _ui.value
        val editing = ui.editing ?: return
        _ui.update {
            editing.stashedDraft.applyTo(it).copy(editing = null, blocked = null)
        }
    }

    fun hasPendingEditChanges(): Boolean {
        val ui = _ui.value
        val editing = ui.editing ?: return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        return parts.compose(ui.input, ui.quote) != editing.originalGoal
    }

    fun saveEditOnly(): Boolean {
        if (editBlocked()) return false
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val editing = ui.editing ?: return false
        if (editing.turnIndex !in ui.exchanges.indices) return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        val newGoal = parts.compose(ui.input, ui.quote)
        val changed = newGoal != editing.originalGoal
        if (changed && !store.editTurnUserText(id, editing.turnIndex, newGoal)) {
            return false
        }
        _ui.update { now ->
            val updatedExchanges = if (editing.turnIndex in now.exchanges.indices) {
                now.exchanges.toMutableList().also { list ->
                    val current = list[editing.turnIndex]
                    list[editing.turnIndex] = current.copy(
                        goal = newGoal,
                        edited = current.edited || changed,
                        editHistory = if (changed) (current.editHistory + current.goal).takeLast(ConversationStore.MAX_EDIT_HISTORY) else current.editHistory,
                    )
                }
            } else now.exchanges
            editing.stashedDraft.applyTo(now).copy(
                exchanges = updatedExchanges,
                editing = null,
                blocked = null,
            )
        }
        return true
    }

    /** 气泡下的「重发」:把编辑过、还没重发的第 [turnIndex] 轮按现在的样子重新发出去。 */
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean {
        val ex = _ui.value.exchanges.getOrNull(turnIndex) ?: return false
        return resend(turnIndex, ex.goal, ex.editHistory, check) { it }
    }

    /** 编辑框里点「保存并重发」:改好的话替换这一轮,丢掉它的回复和之后的轮次,重新发出去。 */
    fun saveEditAndResend(check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        val editing = ui.editing ?: return false
        val current = ui.exchanges.getOrNull(editing.turnIndex) ?: return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        val newGoal = parts.compose(ui.input, ui.quote)
        val history = if (newGoal != editing.originalGoal) (current.editHistory + editing.originalGoal).takeLast(ConversationStore.MAX_EDIT_HISTORY)
            else current.editHistory
        return resend(editing.turnIndex, newGoal, history, check) { editing.stashedDraft.applyTo(it) }
    }

    /**
     * 两个重发入口共用:截掉第 [turnIndex] 轮及以后,再把 [goal] 交给和输入框发送同一套分发([dispatchResend])。
     * 截断跟着分发走:带附件时要等文件核对过、确定要发了才截,不然附件已经不在工作区时这一轮和后面的轮次就白删了。
     * 重发后这一轮不再是「编辑过还没重发」,改前的版本 [history] 跟着新的一轮留下。[restore] 放回编辑前的输入框草稿。
     */
    private fun resend(turnIndex: Int, goal: String, history: List<String>, check: Prerequisites.Check, restore: (ChatUi) -> ChatUi): Boolean {
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (editBlocked()) return false
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        if (!canRetryAt(ui.exchanges, turnIndex, false)) return false
        val effectiveCheck = withConversationMainModel(check)
            .let { if (EditableMessageParts.parse(goal).files.isEmpty()) forWords(it, vm.deskFor(id)) else it }
        if (!effectiveCheck.canStartTask) {
            _ui.update { it.copy(blocked = effectiveCheck.blockers) }
            return false
        }
        fun commit(): Boolean {
            if (!store.truncateFrom(id, turnIndex)) return false
            store.carryEditHistory(id, goal, history)
            _ui.update { now ->
                restore(now).copy(exchanges = now.exchanges.take(turnIndex), editing = null, blocked = null)
            }
            vm.flushPendingMainModel(id)
            return true
        }
        return dispatchResend(id, goal, history, effectiveCheck, commit = ::commit)
    }

    /**
     * 重发和输入框发送走同一条分发:原话带着这条会话工作区里的附件时照带附件发送([sendWithAttachments]:
     * 接了前台时派成带文件的后台任务,文件复制进子会话),否则照普通一句([deliver])。
     * 带附件时文件要先核对,截掉旧轮次的 [commit] 跟着交给 [sendWithAttachments]:附件已经不在工作区时
     * 这一轮和后面的轮次都留着,不发,停在编辑状态并列出没收下的文件。
     */
    private fun dispatchResend(id: String, goal: String, history: List<String>, check: Prerequisites.Check, commit: () -> Boolean): Boolean {
        val parts = EditableMessageParts.parse(goal)
        if (parts.files.isEmpty()) return deliver(id, goal, _ui.value.composer, history, beforeSend = commit)
        val items = parts.files.map { (path, _) ->
            PendingAttachment("workspace:$id:$path", path.substringAfterLast('/'), 0L, workspaceConversationId = id, workspacePath = path)
        }
        return sendWithAttachments(parts.withoutFiles(), items, check, fromDraft = false, editHistory = history, commit = commit)
    }

    fun dismissBlocked() = _ui.update { it.copy(blocked = null) }

    /** 停止:任务连同还没交到它手里的插话一起作废(插话不再当成下一件事)。 */
    fun cancel() {
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].let { ex ->
                ex.copy(steers = ex.steers.map { if (it.state.unconsumed) it.copy(state = SteerState.Cancelled) else it })
            }
            ui.copy(exchanges = exchanges)
        }
        // 这个对话在服务里有任务(在跑或排着队)就只停它;没有就不发
        act { actions.cancelIn(it) }
    }

    fun resume() = act { actions.resumeIn(it) }

    fun takeOver() = act { actions.takeOverIn(it) }

    fun handBack() = act { actions.handBackIn(it) }

    fun finishedMyself() = act { actions.finishedMyselfIn(it) }

    fun skip() = act { actions.skipIn(it) }

    fun answer(text: String) = act { actions.answerIn(it, text) }

    fun approve(key: Int) = act { actions.approveIn(it, key) }

    fun approveForTask(key: Int) = act { actions.approveForTaskIn(it, key) }

    fun decline(key: Int) = act { actions.declineIn(it, key) }

    /** 应用内的按钮:带上按下那一刻屏上的对话,只作用于它的任务,这个对话没有任务就不发。 */
    private inline fun act(scoped: (String) -> Unit) {
        val id = _ui.value.conversationId ?: return
        if (id in activeConversations.value) scoped(id)
    }

    fun expandPip() = _ui.update { if (it.pip.visible) it.copy(pip = it.pip.copy(expanded = true)) else it }

    /** 要你处理时点画中画:收起它,由界面滚到要你处理的那张卡片。 */
    fun attendPip() = collapsePip()

    fun collapsePip() = _ui.update { it.copy(pip = it.pip.copy(expanded = false)) }

    /** 用户关掉这个任务的小画面:只留右下角的小按钮,这个任务结束前不再自己浮出来。 */
    fun closePip() {
        if (liveIndex < 0) return
        pipClosed = true
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** 点小按钮:把这个任务的小画面再打开。 */
    fun reopenPip() {
        pipClosed = false
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** 浮层的声音开关:只发真实音频动作,方向由任务里的真实记录定,不在界面伪造开关状态。 */
    fun togglePipSound() {
        val id = _ui.value.conversationId ?: return
        actions.togglePipSoundIn(id)
    }
}
