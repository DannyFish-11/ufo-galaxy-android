package com.wangzan101.mika.chat

import android.content.Context
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.NoticeTurn
import com.wangzan101.mika.core.run.record.RunMetricsStore
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.model.usage.ConversationUsage
import com.wangzan101.mika.core.remote.RemoteTaskService
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.PersonaStore
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.learn.memory.MemoryNote
import com.wangzan101.mika.core.learn.memory.NoteKind
import com.wangzan101.mika.core.learn.skills.SkillNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/** 每个对话一个小 JSON 文件,放在 App 私有目录;重启后仍在。 */
class ConversationStore private constructor(
    private val dir: File,
    private val clock: () -> Long,
    private val readConversation: (File) -> String,
    private val keptFiles: KeptFiles.History?,
) {
    constructor(dir: File, clock: () -> Long = System::currentTimeMillis, readConversation: (File) -> String = { it.readText() }) :
        this(dir, clock, readConversation, null)

    internal constructor(dir: File, keptFiles: KeptFiles.History) : this(dir, System::currentTimeMillis, { it.readText() }, keptFiles)

    constructor(context: Context) : this(File(context.filesDir, "conversations"), KeptFiles.history(context))

    fun newConversation(): String = UUID.randomUUID().toString()

    // Separate invalidation: model requests must not reload the transcript, reorder chats or reset auto-archive.
    private val usageRevision = MutableStateFlow(0L)
    private val metrics = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME))
    private val usageJson = Json { ignoreUnknownKeys = true }

    fun observeUsage(id: String): Flow<ConversationUsage> =
        usageRevision.map { usageSnapshot(id) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun meter(id: String) = ConversationMeter { change -> updateUsage(id, change) }

    private fun usageFile(id: String) = File(dir, "${file(id).name}.usage")

    @Synchronized
    internal fun usageSnapshot(id: String): ConversationUsage {
        val saved = usageFile(id)
        if (saved.isFile) return usageJson.decodeFromString(ConversationUsage.serializer(), saved.readText())
        val branch = branchOrigin(id)
        val inherited = branch?.let { it.parentTurn + if (it.afterTurn) 1 else 0 } ?: 0
        val history = turns(id).drop(inherited).filterNot(NoticeTurn::isNotice)
        if (history.isEmpty()) return ConversationUsage()
        val summaries = metrics.byIds(history.mapNotNull { it.runId }.toSet()).values
        // Historical summaries lack cache-report coverage and may omit calls made after a task ended.
        return ConversationUsage(input = summaries.sumOf { it.allInputTokens ?: it.inputTokens },
            output = summaries.sumOf { it.allOutputTokens ?: it.outputTokens }, partial = true)
    }

    @Synchronized
    private fun updateUsage(id: String, change: (ConversationUsage) -> ConversationUsage) {
        var changed = applyUsageUpdate(id, change)
        // 前台派出的子任务运行在隐藏子会话里,同步把用量和最近一次主模型请求记回所属前台对话。
        availableDeskParent(id)?.takeIf { it != safe(id) }?.let { parent ->
            if (applyUsageUpdate(parent, change)) changed = true
        }
        if (changed) usageRevision.value++
    }

    private fun applyUsageUpdate(id: String, change: (ConversationUsage) -> ConversationUsage): Boolean {
        if (safe(id) in deleted) return false
        val old = usageSnapshot(id)
        val next = change(old)
        if (old == next) return false
        dir.mkdirs()
        AtomicFiles.write(usageFile(id), usageJson.encodeToString(ConversationUsage.serializer(), next), durable = false)
        return true
    }

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * 写过的对话编号:存进一轮、改了某一轮、去掉记忆提示时各发一次,不管是谁写的(对话页、悬浮胶囊、定时任务)。
     * 对话页和侧栏据此重读,屏上的就是存下的那份。
     */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** 删掉的对话编号:[delete] 时发一次([changes] 也照发)。悬浮胶囊据此拿掉这个对话刚结束的任务、卡片不再接着它。 */
    val deletions: SharedFlow<String> = _deletions.asSharedFlow()

    /**
     * 用户此刻在哪个对话,见 [CurrentChat]。存在对话目录里的 `current` 文件(不是 `.json`,不进 [list]);
     * 进程重启后照样读得回来,胶囊不必等对话文件写下来才知道新开的是哪个。
     */
    private val _current = MutableStateFlow(readCurrent())

    val current: StateFlow<CurrentChat?> = _current.asStateFlow()

    fun currentChat(): CurrentChat? = _current.value

    /** 记下用户此刻在哪个对话;删掉的对话记不住。写进去了发一次 [current]。 */
    @Synchronized
    fun setCurrent(chat: CurrentChat?) {
        val target = when (chat) {
            is CurrentChat.Open -> if (safe(chat.id) in deleted) null else CurrentChat.Open(shownConversation(chat.id))
            else -> chat
        }
        if (target == _current.value) return
        dir.mkdirs()
        runCatching {
            when (target) {
                null -> currentFile().delete()
                CurrentChat.Fresh -> currentFile().writeText(CURRENT_FRESH)
                is CurrentChat.Open -> currentFile().writeText(safe(target.id))
            }
        }
        _current.value = target
    }

    private fun readCurrent(): CurrentChat? {
        val f = currentFile().takeIf { it.isFile } ?: return null
        val text = runCatching { f.readText().trim() }.getOrNull().orEmpty()
        return when {
            text.isEmpty() -> null
            text == CURRENT_FRESH -> CurrentChat.Fresh
            // 以前可能把子对话记成了当前对话:启动时换回它所属的那条聊天
            // (这时其余字段还没初始化,只看前台对话的文件还在不在)
            else -> safe(text).takeIf(String::isNotEmpty)?.let { id ->
                CurrentChat.Open(deskParent(id)?.takeIf { file(it).isFile } ?: id)
            }
        }
    }

    /**
     * 对话列表,最近改过的在前;[ConversationSummary.title] 是标题(用户改的或起好的),没有时是第一句话;
     * [ConversationSummary.pinnedAt] 是置顶的时间;[ConversationSummary.page] 是从哪一页开始的;
     * [ConversationSummary.branchOf] 是从哪个对话的第几轮分出来的;[ConversationSummary.archivedAt] 是归档的时间;
     * [ConversationSummary.restoredAt] 是最近一次手动取消归档的时间(自动归档据此给一段宽限)。
     * 没有内容的对话不列;归档的对话默认不列,见 [includeArchived]。
     */
    fun list(includeArchived: Boolean = false): List<ConversationSummary> =
        listPage(0, Int.MAX_VALUE, includeArchived = includeArchived)

    /**
     * 侧栏搜索用的正文索引:标题由调用方连同 [ConversationSummary] 一起传进来,正文按对话文件的修改时间缓存。
     * 读文件不占本类的锁,不挡正在收尾的任务补写。
     */
    val search: ConversationSearch = ConversationSearch(::file) { read(it)?.map { record -> record.first } }

    /** 尚未保存首轮的活动对话排在前面，与磁盘上的对话共用一套分页。归档的对话默认不列。 */
    fun listPage(
        offset: Int,
        limit: Int,
        pending: List<ConversationSummary> = emptyList(),
        includeArchived: Boolean = false,
    ): List<ConversationSummary> {
        ensureIndex()
        synchronized(this) {
            val idx = metas!!
            val unsaved = pending.asSequence()
                .filter { p -> idx[safe(p.id)]?.let { withBody(safe(p.id), it) }?.first == null }
                .filter { includeArchived || idx[safe(it.id)]?.archivedAt == null }
                .filterNot { hiddenIn(idx, it.id) }
            val saved = idx.entries.filter { it.value.saved }.map { it.key to it.value }
                .sortedWith(compareByDescending<Pair<String, Meta>> { it.second.updatedAt }.thenBy { "${it.first}.json" })
                .asSequence().mapNotNull { (id, stat) ->
                    // 正文摘要(首句)只在走到这一项时才读,读过记在表里;冷启动翻第一页只读这一页
                    val m = withBody(id, stat)
                    if (m.first == null) return@mapNotNull null
                    // 前台派活开的子对话在前台对话里看,前台对话没了就单独列。
                    if (hiddenIn(idx, id)) return@mapNotNull null
                    if (!includeArchived && m.archivedAt != null) return@mapNotNull null
                    ConversationSummary(id, m.title ?: m.first!!, m.updatedAt, m.pinnedAt, m.page, m.branch, m.archivedAt, m.restoredAt, m.projectId,
                        via = m.firstVia)
                }
            return (unsaved + saved).drop(offset).take(limit).toList()
        }
    }

    /** 只读控制台用:最近的对话(不含归档),连同轮数一起返回。 */
    fun listForConsole(limit: Int): List<ConversationSummary> {
        val page = listPage(0, limit)
        return synchronized(this) { page.map { s -> s.copy(turnCount = metas?.get(s.id)?.let { withBody(s.id, it) }?.turnCount ?: 0) } }
    }

    /**
     * 一个对话在列表、项目、子对话、模型引用、记忆清理里要用到的一切(进程内摘要表的一项)。
     * 首次用到时全量扫一遍目录([ensureIndex]),之后每次写入就地更新([touch]),列表只读这张表,不再每次列目录、读旁挂文件。
     */
    private data class Meta(
        val saved: Boolean = false,
        /** 下面三项(首句、轮数、引用的记忆)读过正文才有;表加载时只看文件时间,不读正文。 */
        val bodyKnown: Boolean = false,
        val first: String? = null,
        val turnCount: Int = 0,
        val updatedAt: Long = 0L,
        val memoryIds: Set<String> = emptySet(),
        val title: String? = null,
        val pinnedAt: Long? = null,
        val page: PageOrigin? = null,
        val branch: BranchOrigin? = null,
        val archivedAt: Long? = null,
        val restoredAt: Long? = null,
        val projectId: String? = null,
        val deskParent: String? = null,
        val mainConfigId: String? = null,
        /** 第一句是经哪个 AI 说的([Turn.via]);读过正文才有。 */
        val firstVia: String? = null,
    )

    /** 摘要表;null 表示还没加载。只在本类的锁内读写。 */
    private var metas: MutableMap<String, Meta>? = null
    /** 摘要表加载期间(锁外扫描)写过的对话;扫完在锁内重读这几个,扫描期间的写入不丢。 */
    private var touchedWhileLoading: MutableSet<String>? = null

    private fun Meta.withRecords(records: List<Pair<Turn, List<SharedFile>>>?, modified: Long) = copy(
        saved = true, bodyKnown = true, first = records?.firstOrNull()?.first?.userText, firstVia = records?.firstOrNull()?.first?.via,
        turnCount = records?.size ?: 0, updatedAt = modified,
        memoryIds = records.orEmpty().flatMapTo(mutableSetOf()) { (t, _) -> t.memoryNotes.map { it.memoryId } + t.usedMemory },
    )

    private fun mainConfigId(id: String) = (settings(id).main as? ModelChoice.Model)?.configId

    /**
     * 补上正文摘要(须在锁内调用):没读过就读一次记进表,顺带记下最后消息时间,自动归档不必再读一遍。
     * 读文件出错照原样抛出、不记进表,下次再读。
     */
    private fun withBody(id: String, m: Meta): Meta {
        if (m.bodyKnown || !m.saved) return m
        val f = file(id)
        val modified = f.lastModified()
        val size = f.length()
        val records = read(f)
        records?.takeIf { it.isNotEmpty() }?.maxOf { it.first.atMs ?: modified }?.let { time ->
            messageTimes[f.name] = MessageTime(modified, size, time)
        }
        return m.withRecords(records, modified).also { next -> metas?.let { if (it.containsKey(id)) it[id] = next } }
    }

    /** 从盘上读一个对话的旁挂文件和文件时间;不读正文(见 [withBody])。 */
    private fun readMeta(id: String): Meta {
        val f = file(id)
        val base = if (f.isFile) Meta(saved = true, updatedAt = f.lastModified()) else Meta()
        return base.copy(
            title = title(id), pinnedAt = pinnedAt(id), page = pageOrigin(id), branch = branchOrigin(id),
            archivedAt = archivedAt(id), restoredAt = restoredAt(id), projectId = projectId(id),
            deskParent = deskParent(id), mainConfigId = mainConfigId(id),
        )
    }

    /** 首次用到时在锁外全量扫一遍目录;不能在持锁时调用(否则扫描挡住写入)。 */
    private fun ensureIndex() {
        synchronized(this) {
            if (metas != null) return
            if (touchedWhileLoading == null) touchedWhileLoading = mutableSetOf()
        }
        val ids = dir.list().orEmpty().mapNotNullTo(sortedSetOf()) { n -> n.substringBefore('.', "").takeIf(String::isNotEmpty) }
        val built = mutableMapOf<String, Meta>()
        ids.forEach { id -> readMeta(id).takeIf { it != Meta() }?.let { built[id] = it } }
        synchronized(this) {
            if (metas != null) return
            touchedWhileLoading.orEmpty().forEach { id ->
                val m = if (id in deleted) Meta() else readMeta(id)
                if (m == Meta()) built.remove(id) else built[id] = m
            }
            touchedWhileLoading = null
            metas = built
        }
    }

    /** 写入后就地更新摘要表里这一项(须在锁内调用);表还没加载就记下,加载完再重读。 */
    private fun touch(id: String, change: (Meta) -> Meta) {
        val key = safe(id)
        touchedWhileLoading?.add(key)
        val map = metas ?: return
        val next = change(map[key] ?: Meta())
        if (next == Meta()) map.remove(key) else map[key] = next
    }

    /** [availableDeskParent] 的摘要表版本,列表用。 */
    private fun hiddenIn(idx: Map<String, Meta>, id: String): Boolean {
        val parent = idx[safe(id)]?.deskParent ?: return false
        return isDeskParentAvailable(parent) { idx[parent]?.saved == true }
    }

    /** 对话起好的标题(见 [ConversationTitler]);没有、读不到为 null。标题放在对话文件旁边的 `.title` 文件里,不动对话文件的格式。 */
    @Synchronized
    fun title(conversationId: String): String? =
        runCatching { titleFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    /**
     * 删掉过的对话。删之后才到的「补写」(后台起好的标题、任务收尾后补的结局和交代)不再把它写回来;
     * 再往里存进一轮([append])就是重新开始用这个编号,从这里拿掉。只记在进程里;
     * 任务运行带代次的写回还要过 [append] 的 runEpoch 一关,过期的不算重新开始。
     */
    private val deleted = mutableSetOf<String>()
    // 只在本进程、这把锁内使用，防止筛选后发生写入的对话被旧快照归档。
    private val archiveVersions = mutableMapOf<String, Long>()
    private data class MessageTime(val modified: Long, val size: Long, val time: Long?)
    private val messageTimes = mutableMapOf<String, MessageTime>()
    private fun bumpArchiveVersion(id: String) {
        val key = safe(id)
        archiveVersions[key] = (archiveVersions[key] ?: 0L) + 1L
    }

    /**
     * 这个对话的持久代次:每删一次加一,进程重启后照样读得到。
     * 任务创建/入队时记下当时的代次并随运行账本存下,收尾和恢复写回时带上(见 [append] 的 runEpoch);
     * 对不上就是那之后对话被删过,这次写回作废。从没删过(没有代次文件)为 0。
     */
    @Synchronized
    fun epoch(conversationId: String): Long = readEpoch(conversationId)

    private fun epochFile(id: String) = File(dir, "${safe(id)}.epoch")

    private fun readEpoch(conversationId: String): Long =
        runCatching { epochFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull() ?: 0L

    /** 把代次落盘(改名前落盘,断电也不会留下半个);落不了盘返回 false,调用方就不能接着删历史。 */
    private fun writeEpoch(conversationId: String, value: Long): Boolean {
        dir.mkdirs()
        return runCatching {
            AtomicFiles.write(epochFile(conversationId), value.toString(), durable = true, move = AtomicFiles.Move.Atomic)
        }.getOrDefault(false)
    }

    /**
     * 删掉一个对话存下的一切:对话文件、标题、置顶、网页来源、分支来源,以及写到一半的临时文件和挪到一边的损坏文件。
     * 删之前先把代次持久加一(和写入同一把锁):旧任务随后收尾或恢复补写的那一轮,因代次过期被丢弃,不会把对话写回来。
     * 代次写不进去就不删,不会出现「历史删了、代次还是旧的」;代次文件本身不在删除范围里,删完仍然留着。
     * 删完后清理已没有历史引用的私有文件，并发出 [changes] 和 [deletions]。
     * 对话的工作区、定时任务、在跑的任务不归这里管,见 [ConversationDeleter]。
     */
    @Synchronized
    fun delete(conversationId: String) {
        // 先推进代次再删文件(同一把锁内):文件删到一半失败时主文件还在(它最后删);
        // 反过来的顺序则可能出现历史已经没了、代次还是旧的,旧任务的补写就能把对话写回来
        if (!writeEpoch(conversationId, readEpoch(conversationId) + 1)) {
            throw IOException("Cannot persist conversation epoch")
        }
        bumpArchiveVersion(conversationId)
        val removedFiles = if (keptFiles == null) emptyList() else {
            runCatching { records(conversationId).flatMap { it.second } }.getOrDefault(emptyList())
        }
        val main = file(conversationId).name
        val metadata = setOf(titleFile(conversationId).name, pinFile(conversationId).name,
            pageFile(conversationId).name, branchFile(conversationId).name, branchFile(conversationId).name + ".tmp", archiveFile(conversationId).name,
            restoreFile(conversationId).name, personaFile(conversationId).name, personaFile(conversationId).name + ".tmp",
            projectFile(conversationId).name, projectFile(conversationId).name + ".tmp", deskParentFile(conversationId).name,
            settingsFile(conversationId).name, settingsFile(conversationId).name + ".tmp")
        val files = dir.listFiles { f -> f.name == main || f.name.startsWith("$main.") || f.name in metadata }
            ?: if (Files.notExists(dir.toPath())) emptyArray() else throw IOException("Cannot list conversation files")
        // Leave the history in place if any of its companion files cannot be removed.
        files.sortedBy { it.name == main }.forEach { file ->
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("Unexpected conversation directory: ${file.name}")
            Files.deleteIfExists(path)
        }
        cleanKeptFiles(conversationId, removedFiles, deleting = true)
        usageRevision.value++
        deleted += safe(conversationId)
        liveDeskParents.remove(safe(conversationId))
        pendingSettings.remove(safe(conversationId))
        messageTimes.remove(main)
        touchedWhileLoading?.add(safe(conversationId))
        metas?.remove(safe(conversationId))
        // 删掉的正是用户此刻在的那个:不再指着它,胶囊回落到最近那个
        if (_current.value == CurrentChat.Open(safe(conversationId))) setCurrent(null)
        _changes.tryEmit(conversationId)
        _deletions.tryEmit(conversationId)
    }

    /** 先写历史，再在同一把锁内检查剩下的引用；有对话读不到时保留候选文件。 */
    private fun cleanKeptFiles(conversationId: String, removed: List<SharedFile>, deleting: Boolean = false) {
        val kept = keptFiles ?: return
        runCatching {
            val candidates = removed.mapNotNullTo(mutableSetOf()) {
                kept.file(it.uri)?.takeIf { file -> deleting || !kept.isOwnedBy(file, conversationId) }
            }
            if (deleting) candidates += kept.owned(conversationId)
            // 远程回执在原对话删除时才清除；编辑重发截掉的轮次不影响电脑下载。
            candidates.removeAll { candidate ->
                val owner = kept.ownerId(candidate)
                RemoteTaskService.isConversation(owner) && !Files.notExists(file(owner).toPath(), LinkOption.NOFOLLOW_LINKS)
            }
            if (candidates.isEmpty()) return
            val remaining = allRecords()
            if (remaining.hasReadFailures) return
            for ((_, records) in remaining.conversations) {
                for ((_, files) in records) {
                    files.forEach { kept.file(it.uri)?.let(candidates::remove) }
                }
                if (candidates.isEmpty()) return
            }
            candidates.forEach { kept.delete(it) }
        }
    }

    /**
     * 给对话记下起好的标题(模型起的、派单时给的名字);已经有标题(起好的或用户改的)就不动(标题只起一次)。写进去了返回 true。
     * 所以后台起标题晚到时,用户先改的名字不会被盖掉。旁边记一个 `.title_auto` 标记,和用户改的名字分开([titleByModel])。
     */
    @Synchronized
    fun setTitle(conversationId: String, title: String): Boolean {
        if (title(conversationId) != null) return false
        val ok = writeTitle(conversationId, title)
        if (ok) runCatching { autoTitleFile(conversationId).writeText("") }
        return ok
    }

    /** 用户给对话改名:不管有没有标题都换成 [title];空的不改。写进去了返回 true。改过就不再算模型起的。 */
    @Synchronized
    fun rename(conversationId: String, title: String): Boolean {
        val ok = writeTitle(conversationId, title)
        if (ok) autoTitleFile(conversationId).delete()
        return ok
    }

    /** 这个标题是模型起的(或派单时给的),不是用户改的。分开记之前存下的旧标题两样都不是。 */
    @Synchronized
    fun titleByModel(conversationId: String): Boolean = autoTitleFile(conversationId).isFile

    private fun writeTitle(conversationId: String, title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || safe(conversationId) in deleted) return false
        dir.mkdirs()
        val ok = runCatching { titleFile(conversationId).writeText(t) }.isSuccess
        touch(conversationId) { it.copy(title = title(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** 对话置顶的时间;没置顶、读不到为 null。放在对话文件旁边的 `.pin` 文件里。 */
    @Synchronized
    fun pinnedAt(conversationId: String): Long? =
        runCatching { pinFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** 置顶([pinned] 为真,记下时间 [at])或取消置顶。删掉的对话不动。改了返回 true。 */
    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = pinFile(conversationId)
        val ok = if (pinned) {
            dir.mkdirs()
            runCatching { f.writeText(at.toString()) }.isSuccess
        } else !f.exists() || f.delete()
        touch(conversationId) { it.copy(pinnedAt = pinnedAt(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** 对话归档的时间;没归档、读不到为 null。放在对话文件旁边的 `.archive` 文件里。 */
    @Synchronized
    fun archivedAt(conversationId: String): Long? =
        runCatching { archiveFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /**
     * 最近一次手动取消归档的时间;没取消过、读不到为 null。放在 `.restored` 文件里。
     * 自动归档据此给手动恢复的对话一段宽限,不会刚恢复就又被收走。
     */
    @Synchronized
    fun restoredAt(conversationId: String): Long? =
        runCatching { restoreFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** 归档([archived] 为真,记下时间 [at])或取消归档。取消归档时另记下恢复时间,见 [restoredAt]。删掉的对话不动。改了返回 true。 */
    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = archiveFile(conversationId)
        val ok = if (archived) {
            dir.mkdirs()
            runCatching { f.writeText(at.toString()) }.isSuccess
        } else {
            val removed = !f.exists() || f.delete()
            // 手动恢复的时间单独记着
            if (removed && dir.isDirectory) runCatching { restoreFile(conversationId).writeText(at.toString()) }
            removed
        }
        touch(conversationId) { it.copy(archivedAt = archivedAt(conversationId), restoredAt = restoredAt(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** 消息时间缺失的旧记录使用文件时间；后台补写不应改变有时间记录的最后消息时间。 */
    private fun lastMessageAt(f: File): Long? {
        val records = read(f)?.takeIf { it.isNotEmpty() } ?: return null
        return records.maxOf { it.first.atMs ?: f.lastModified() }
    }

    /**
     * 对话是从哪一页开始的(用户在浏览器页上对着一页问 Mika);不是、读不到为 null。
     * 放在对话文件旁边的 `.page` 文件里(JSON:url、host、title),不动对话文件的格式;旧对话没有这个文件。
     */
    @Synchronized
    fun pageOrigin(conversationId: String): PageOrigin? = runCatching {
        val f = pageFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        PageOrigin(str(o, "url") ?: return@runCatching null, str(o, "host") ?: return@runCatching null, str(o, "title").orEmpty())
    }.getOrNull()

    /** 记下对话从哪一页开始(之后在同一页上接着问时换成最新的那一页)。删掉的对话不动。写进去了返回 true。 */
    @Synchronized
    fun setPageOrigin(conversationId: String, origin: PageOrigin): Boolean {
        if (safe(conversationId) in deleted) return false
        dir.mkdirs()
        val json = buildJsonObject { put("url", origin.url); put("host", origin.host); put("title", origin.title) }
        val ok = runCatching { pageFile(conversationId).writeText(json.toString()) }.isSuccess
        touch(conversationId) { it.copy(page = pageOrigin(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * 这个对话用的人格;没有、读不到、id 不合法为 null。放在 `<id>.persona` 里(JSON:version、current、history)。
     * 人格被删除后旁文件仍在:调用方拿 [PersonaBinding.personaId] 去 PersonaStore 找不到,就当缺失处理。
     */
    @Synchronized
    fun persona(conversationId: String): PersonaBinding? = runCatching {
        val f = personaFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val current = str(o, "current")?.takeIf(PersonaStore::isValidId) ?: return@runCatching null
        val history = objects(o, "history").mapNotNull { h ->
            val to = str(h, "to")?.takeIf(PersonaStore::isValidId) ?: return@mapNotNull null
            val at = (h["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            PersonaSwitch(at, str(h, "from")?.takeIf(PersonaStore::isValidId), to)
        }
        PersonaBinding(current, history.takeLast(MAX_PERSONA_HISTORY))
    }.getOrNull()

    /**
     * 换掉这个对话用的人格;null 表示回到默认(删掉旁文件)。写进去了返回 true。
     * 切换追加一条 history(最多 [MAX_PERSONA_HISTORY] 条),同一个人格重复写不追加;先写临时文件再改名。
     */
    @Synchronized
    fun setPersona(conversationId: String, personaId: String?, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = personaFile(conversationId)
        if (personaId == null) {
            val ok = !f.exists() || f.delete()
            if (ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!PersonaStore.isValidId(personaId)) return false
        val previous = persona(conversationId)
        val history = buildList {
            addAll(previous?.history.orEmpty())
            previous?.personaId?.takeIf { it != personaId }?.let { add(PersonaSwitch(at, it, personaId)) }
        }.takeLast(MAX_PERSONA_HISTORY)
        val json = buildJsonObject {
            put("version", 1)
            put("current", personaId)
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("at", h.at)
                        h.from?.let { put("from", it) }
                        put("to", h.to)
                    })
                }
            })
        }
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, json.toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** 前台派活开的子对话 [id] 属于哪个前台对话;不是子对话、读不到为 null。放在 `<id>.desk_parent` 里。 */
    @Synchronized
    fun deskParent(id: String): String? =
        runCatching { deskParentFile(id).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.let(::safe)?.takeIf(String::isNotEmpty)

    /**
     * 前台对话 [parent] 派活开的子对话(存下来了、没删掉的)。删前台对话不连带删它们,它们回到对话列表里;
     * 删除确认要照实写明会留下几个。
     */
    fun deskChildren(parent: String): List<String> {
        val p = safe(parent).ifEmpty { return emptyList() }
        ensureIndex()
        return synchronized(this) {
            metas!!.filter { (id, m) -> m.deskParent == p && m.saved && id !in deleted }.keys.sorted()
        }
    }

    /** 这个进程里派过活的前台对话:它的第一轮可能还没存下来,子对话照样藏在它下面。 */
    private val liveDeskParents = mutableSetOf<String>()

    /** 记下子对话 [child] 是前台对话 [parent] 派出去的;此后前台对话还在时 [child] 不进对话列表。删掉的对话不动。 */
    @Synchronized
    fun setDeskParent(child: String, parent: String) {
        if (safe(child) in deleted || safe(parent).isEmpty()) return
        dir.mkdirs()
        liveDeskParents += safe(parent)
        val ok = runCatching { deskParentFile(child).writeText(safe(parent)) }.isSuccess
        touch(child) { it.copy(deskParent = deskParent(child)) }
        if (ok) _changes.tryEmit(child)
    }

    /**
     * 给用户看的是哪条对话:前台派活开的子对话(前台对话还在时)换成它所属的那条聊天,其余原样。
     * 打开、切换、记住当前对话、侧栏「进行中」都只认这个,子对话不直接出现在界面上。
     */
    fun shownConversation(id: String): String = availableDeskParent(id) ?: id

    /**
     * 已保存或本进程已派活的前台对话。父对话删掉了,或重启后找不到它的记录,
     * 聊天、通话与用量都直接落在子对话本身。
     */
    @Synchronized
    internal fun availableDeskParent(id: String): String? =
        deskParent(id)?.takeIf { parent -> isDeskParentAvailable(parent) { exists(parent) } }

    private inline fun isDeskParentAvailable(parent: String, saved: () -> Boolean): Boolean =
        parent !in deleted && (parent in liveDeskParents || saved())

    /**
     * 这个对话所属的项目;没有、读不到、id 不合法为 null。放在 `<id>.project` 里。
     * 项目被删后如果旁文件意外还在,调用方经 [WorkspaceResolver] 核对后再用。
     */
    @Synchronized
    fun projectId(conversationId: String): String? =
        runCatching { projectFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf(ProjectStore::isValidId)

    /** 按项目旁文件找成员，包括已保存的隐藏子对话、归档对话，以及已派发但首轮还没落盘的对话。 */
    internal fun projectConversationIds(projectId: String, active: List<String>): List<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.filter { (id, meta) -> meta.saved && meta.projectId == projectId && id !in deleted }.keys
            (saved + active.filter { projectId(it) == projectId }).toList()
        }
    }

    /** 绑定对话所属的项目;null 表示解除绑定(删掉旁文件)。删掉的对话或非法项目编号不动。写进去了返回 true。 */
    @Synchronized
    fun setProject(conversationId: String, projectId: String?): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = projectFile(conversationId)
        if (projectId == null) {
            val existed = f.exists()
            val ok = !existed || f.delete()
            touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
            if (existed && ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!ProjectStore.isValidId(projectId)) return false
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, projectId, durable = false, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * 未物化对话的主模型选择；进程内保存，null 键表示尚未编号的新对话。
     * 与旁文件同属这个进程级存储，界面重建不会丢掉，也不会把 ViewModel 生命周期带进模型设置。
     */
    private val pendingSettings = mutableMapOf<String?, ConversationSettings>()

    @Synchronized internal fun hasPendingMainChoice(id: String?): Boolean = pendingSettings.containsKey(id)

    @Synchronized internal fun pendingMainChoice(id: String?): ModelChoice? = pendingSettings[id]?.main

    /** 未物化对话暂存的整份设置；没有为 null。 */
    @Synchronized internal fun pendingSettings(id: String?): ConversationSettings? = pendingSettings[id]

    @Synchronized internal fun setPendingSettings(id: String?, settings: ConversationSettings) {
        pendingSettings[id] = settings
    }

    @Synchronized internal fun setPendingMainChoice(id: String?, choice: ModelChoice?) {
        pendingSettings[id] = (pendingSettings[id] ?: ConversationSettings()).copy(main = choice)
    }

    @Synchronized internal fun clearPendingMainChoice(id: String?) {
        pendingSettings.remove(id)
    }

    @Synchronized internal fun movePendingMainChoice(from: String?, to: String?) {
        val settings = pendingSettings.remove(from) ?: return
        pendingSettings[to] = settings
    }

    /** 全局角色、备援或组成员变动时，对话直接引用的模型配置仍属于有效所有权。 */
    internal fun referencedModelConfigIds(): Set<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.values.mapNotNull { it.mainConfigId }
            val pending = pendingSettings.values.mapNotNull { (it.main as? ModelChoice.Model)?.configId }
            (saved + pending).toSet()
        }
    }

    /**
     * 这个对话下一次任务开局用的主模型。自己单独选过就用自己的;前台派出的子对话没选过时跟着所属前台对话,
     * 选择还没写进旁文件时先认那一份(和前台取模型时一样)。都没有时为 null,跟随全局。
     * 不往子对话写旁文件:子对话藏在前台对话下,写了的话这些配置会被 [referencedModelConfigIds] 一直算作在用。
     */
    fun runMainChoice(conversationId: String): ModelChoice? {
        settings(conversationId).main?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return if (hasPendingMainChoice(parent)) pendingMainChoice(parent) else settings(parent).main
    }

    /** 这个对话下一次任务主模型的思考档位，规则同 [runMainChoice]；还没写进旁文件的选择也算。null 跟随全局。 */
    fun runReasoningEffort(conversationId: String): String? {
        (pendingSettings(conversationId) ?: settings(conversationId)).effort?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return (pendingSettings(parent) ?: settings(parent)).effort
    }

    /** 这个对话自己的运行设置；没有旁文件或读不懂时全部跟随全局。 */
    @Synchronized
    fun settings(conversationId: String): ConversationSettings = runCatching {
        val f = settingsFile(conversationId).takeIf { it.isFile } ?: return@runCatching ConversationSettings()
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching ConversationSettings()
        val main = (o["main"] as? JsonObject)?.let { choice ->
            val id = str(choice, "id")?.takeIf(String::isNotEmpty) ?: return@let null
            when (str(choice, "kind")) {
                "model" -> ModelChoice.Model(id)
                "group" -> ModelChoice.Group(id)
                else -> null
            }
        }
        ConversationSettings(
            main, str(o, "effort")?.takeIf(String::isNotEmpty),
            autoRead = str(o, "autoRead")?.toBooleanStrictOrNull(),
        )
    }.getOrDefault(ConversationSettings())

    /**
     * 改这个对话下一次任务的运行设置；默认设置删掉旁文件，不留下空文件。
     * 非默认设置先写临时文件再原子替换，失败时保留此前完整的选择。
     */
    @Synchronized
    fun setSettings(conversationId: String, settings: ConversationSettings): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = settingsFile(conversationId)
        val ok = runCatching {
            if (settings == ConversationSettings()) {
                !f.exists() || Files.deleteIfExists(f.toPath()).let { true }
            } else {
                dir.mkdirs()
                val json = buildJsonObject {
                    settings.main?.let { choice ->
                        put("main", buildJsonObject {
                            put("kind", if (choice is ModelChoice.Model) "model" else "group")
                            put("id", when (choice) {
                                is ModelChoice.Model -> choice.configId
                                is ModelChoice.Group -> choice.groupId
                            })
                        })
                    }
                    settings.effort?.let { put("effort", it) }
                    settings.autoRead?.let { put("autoRead", it) }
                }
                AtomicFiles.write(f, json.toString(), durable = false)
                true
            }
        }.getOrDefault(false)
        touch(conversationId) { it.copy(mainConfigId = mainConfigId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * 把 [sourceId] 的轮次复制成新对话 [targetId],复制到 [throughTurn](0 起,含在内)为止。
     * 源不存在、源文件损坏、[throughTurn] 越界、目标已存在或历史写入失败时返回 false。
     * 已经丢失的私有文件不带进新对话，文件名经 [onMissingFiles] 返回。
     * [title] 非空白时写成新对话标题;[origin] 非空时写 `<targetId>.branch`。
     * 标题、网页来源、分支来源都是旁文件,写不进去不影响对话本身已复制好。
     */
    @Synchronized
    fun branch(
        sourceId: String,
        targetId: String,
        throughTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
        checkActive: () -> Unit = {},
        onMissingFiles: (List<String>) -> Unit = {},
    ): Boolean = copyBranch(sourceId, targetId, throughTurn, includeTurn = true, title, origin, checkActive, onMissingFiles)

    /**
     * 把 [sourceId] 在 [beforeTurn] 之前的轮次(不含这一轮)复制成新对话 [targetId],给「从用户消息重新问」用。
     * [beforeTurn] 为 0 时新对话还没有轮次(和刚新开的对话一样,不进侧栏列表),第一句话存进来后才算这个对话的第一轮。
     * 其余条件同 [branch]。
     */
    @Synchronized
    fun branchBefore(
        sourceId: String,
        targetId: String,
        beforeTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
        checkActive: () -> Unit = {},
        onMissingFiles: (List<String>) -> Unit = {},
    ): Boolean = copyBranch(sourceId, targetId, beforeTurn, includeTurn = false, title, origin, checkActive, onMissingFiles)

    /** [branch] 和 [branchBefore] 共用:复制 [sourceId] 的前 [turn] 轮([includeTurn] 时连这一轮),再写标题、网页来源、分支来源。 */
    private fun copyBranch(
        sourceId: String, targetId: String, turn: Int, includeTurn: Boolean, title: String?, origin: BranchOrigin?,
        checkActive: () -> Unit, onMissingFiles: (List<String>) -> Unit,
    ): Boolean {
        val source = file(sourceId)
        if (!source.isFile || file(targetId).exists()) return false
        val records = try { read(source) } catch (_: IOException) { null } ?: return false
        if (turn !in records.indices) return false
        val missing = mutableSetOf<String>()
        val present = mutableMapOf<String, Boolean>()
        val history = records.take(if (includeTurn) turn + 1 else turn).map { (savedTurn, files) ->
            checkActive()
            savedTurn to files.filter { shared ->
                val exists = present.getOrPut(shared.uri) {
                    // 权限或其他 I/O 问题不能证明文件丢失；只有确认不存在才跳过。
                    runCatching {
                        val kept = keptFiles?.file(shared.uri)
                        kept == null || !Files.notExists(kept.toPath(), LinkOption.NOFOLLOW_LINKS)
                    }.getOrDefault(true)
                }
                if (!exists) missing += shared.name
                exists
            }
        }
        checkActive()
        try { write(targetId, history, atomic = true) } catch (_: IOException) { return false }
        deleted -= safe(targetId)
        title?.let { writeTitle(targetId, it) }
        pageOrigin(sourceId)?.let { setPageOrigin(targetId, it) }
        // 人格与项目归属跟着对话走;切换记录不复制,新对话从当前这一份开始
        persona(sourceId)?.let { setPersona(targetId, it.personaId) }
        projectId(sourceId)?.let { setProject(targetId, it) }
        settings(sourceId).takeIf { it != ConversationSettings() }?.let { setSettings(targetId, it) }
        origin?.let { writeBranchOrigin(targetId, it) }
        onMissingFiles(missing.toList())
        return true
    }

    /** 分支来源:从哪个对话的第几轮分出来的;没有、读不到为 null。放在 `<id>.branch` 里。 */
    @Synchronized
    fun branchOrigin(conversationId: String): BranchOrigin? = runCatching {
        val f = branchFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val parentId = str(o, "parent")?.takeIf(String::isNotEmpty) ?: return@runCatching null
        val parentTurn = (o["turn"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 } ?: return@runCatching null
        val afterTurn = (o["after"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return@runCatching null
        val at = (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@runCatching null
        BranchOrigin(parentId, parentTurn, afterTurn, at)
    }.getOrNull()

    /** 写分支来源;先写临时文件再改名,写到一半被杀不会留下半个文件。 */
    private fun writeBranchOrigin(conversationId: String, origin: BranchOrigin) {
        dir.mkdirs()
        val json = buildJsonObject {
            put("parent", origin.parentId); put("turn", origin.parentTurn); put("after", origin.afterTurn); put("at", origin.at)
        }
        runCatching {
            AtomicFiles.write(branchFile(conversationId), json.toString(), durable = false,
                move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
        touch(conversationId) { it.copy(branch = branchOrigin(conversationId)) }
    }

    /** 文件损坏时当作空对话,不让它挡住新任务。 */
    @Synchronized
    fun turns(conversationId: String): List<Turn> = records(conversationId).map { it.first }

    private fun callsFile(id: String) = File(dir, "${file(id).name}.calls")
    private val callsJson = Json { ignoreUnknownKeys = true }

    /** 这个对话里的语音通话([ConversationCall]),按接通先后;没打过或读不懂时为空。 */
    fun calls(conversationId: String): List<ConversationCall> = runCatching {
        val f = callsFile(conversationId).takeIf { it.isFile } ?: return@runCatching emptyList()
        callsJson.decodeFromString(ListSerializer(ConversationCall.serializer()), f.readText())
    }.getOrDefault(emptyList())

    /** 记下(或更新同一编号的)一通通话;和对话文件一起删。写完发一次 [changes]。 */
    @Synchronized
    fun recordCall(conversationId: String, call: ConversationCall) {
        if (safe(conversationId) in deleted) return
        val next = calls(conversationId).upsert(call)
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(callsFile(conversationId), callsJson.encodeToString(ListSerializer(ConversationCall.serializer()), next), durable = false)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
    }

    /** 这个对话的通话记录,写过就重读一次。 */
    fun observeCalls(conversationId: String): Flow<List<ConversationCall>> =
        changes.filter { it == conversationId }.map { calls(conversationId) }
            .onStart { emit(calls(conversationId)) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** 这个对话存过内容(有对话文件);空编号、读不到为 false。 */
    @Synchronized
    fun exists(conversationId: String): Boolean = file(conversationId).isFile

    /** 每一轮连同这一轮导出的文件(文件卡片)。 */
    @Synchronized
    fun records(conversationId: String): List<Pair<Turn, List<SharedFile>>> {
        val f = file(conversationId)
        if (!f.isFile) return emptyList()
        return read(f).orEmpty()
    }

    internal data class RecordsSnapshot(
        val conversations: List<Pair<String, List<Pair<Turn, List<SharedFile>>>>>,
        val hasReadFailures: Boolean,
    )

    /** 读取所有已保存的对话；单个文件读不到时保留其余结果并标记失败。 */
    @Synchronized
    internal fun allRecords(): RecordsSnapshot {
        val exists = runCatching { dir.exists() }.getOrElse { return RecordsSnapshot(emptyList(), true) }
        if (!exists) return RecordsSnapshot(emptyList(), false)
        val files = runCatching { dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) } }.getOrNull()
            ?: return RecordsSnapshot(emptyList(), true)
        var failed = false
        val conversations = files.sortedBy { it.name }.mapNotNull { f ->
            val records = runCatching { read(f) }.getOrNull()
            if (records == null) {
                failed = true
                null
            } else f.nameWithoutExtension to records
        }
        return RecordsSnapshot(conversations, failed)
    }

    /** 读不懂(不是 JSON 数组)时返回 null。 */
    private fun read(f: File): List<Pair<Turn, List<SharedFile>>>? = try {
        ConversationCodec.decode(readConversation(f))
    } catch (e: SerializationException) {
        null
    }

    /** 从别处搬来的一整段对话一次写进来([turns] 按时间排好);这条对话已经有了就不动,返回 false。 */
    @Synchronized
    fun import(conversationId: String, turns: List<Turn>): Boolean {
        if (file(conversationId).isFile || turns.isEmpty()) return false
        deleted -= safe(conversationId)
        write(conversationId, turns.map { it to emptyList() })
        return true
    }

    /**
     * 往对话里存进一轮。有新的一轮就是又有动静了,归档的对话自动取消归档(和主流聊天软件一致);
     * 只改已有那一轮的 [updateTurn] 不算。
     *
     * 前台回话和任务运行带着发送或入队时记下的对话代次 [runEpoch],在这里(同一把锁内)和当前代次核对。
     * 对不上说明对话在运行中途被删过,静默丢弃这一轮,不解除墓碑,也不把对话文件重新写出来,返回 false。
     * 删掉之后新触发的计划取到的是新代次,照旧写入;提醒等没传 [runEpoch] 的写入不受影响。
     *
     * 返回是否真的把这一轮写进去了;调用方需要知道是否被代次检查丢掉时看返回值。
     */
    @Synchronized
    fun append(conversationId: String, turn: Turn, files: List<SharedFile> = emptyList(), runEpoch: Long? = null): Boolean {
        if (runEpoch != null && runEpoch != readEpoch(conversationId)) return false
        bumpArchiveVersion(conversationId)
        deleted -= safe(conversationId)
        // 先解除归档再写:write 发出的 changes 里读到的就是取消归档后的状态
        archiveFile(conversationId).delete()
        touch(conversationId) { it.copy(archivedAt = null) }
        val f = file(conversationId)
        val prior = if (f.isFile) read(f) else emptyList()
        if (prior == null) {
            // 损坏的文件挪到一边留着,不拿新内容覆盖掉
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, dedupe = false)
        }
        // 新的一轮记下存进来的时刻;自带时间戳的照原样保留
        val pendingEdit = pendingEditMetadata.remove(conversationId)
        val withEdit = if (pendingEdit != null && pendingEdit.first == turn.userText && pendingEdit.second.isNotEmpty()) {
            turn.copy(editHistory = pendingEdit.second.takeLast(MAX_EDIT_HISTORY))
        } else turn
        val stored = if (withEdit.atMs == null) withEdit.copy(atMs = clock()) else withEdit
        write(conversationId, insertByTime(prior.orEmpty(), stored to files))
        return true
    }

    private val pendingEditMetadata = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    /**
     * 编辑后重发:这条会话接下来存进来的那一轮(用户的话是 [expectedUserText])带上改前的版本 [history]。
     * 重发了就不再是「编辑过还没重发」,所以只留历史,不标 [Turn.edited]。
     */
    fun carryEditHistory(conversationId: String, expectedUserText: String, history: List<String>) {
        if (history.isEmpty()) pendingEditMetadata.remove(conversationId)
        else pendingEditMetadata[conversationId] = expectedUserText to history.takeLast(MAX_EDIT_HISTORY)
    }

    /**
     * 按说话的时刻插进会话:放在最后一条不晚于它的那一轮后面,同一时刻的按存进来的先后。
     * 寻常一轮(时刻就是现在)仍然接在最后;晚到的一轮(通话里那一轮挂断时才写、聊天回话说完才写)
     * 排回它被说出的位置,不跑到期间先写进来的任务汇报后面。没有时刻的老记录不挡位置。
     */
    private fun insertByTime(records: List<Pair<Turn, List<SharedFile>>>, record: Pair<Turn, List<SharedFile>>): List<Pair<Turn, List<SharedFile>>> {
        val at = record.first.atMs ?: return records + record
        val after = records.indexOfLast { (it.first.atMs ?: Long.MIN_VALUE) <= at }
        if (after == records.lastIndex) return records + record
        return records.take(after + 1) + record + records.drop(after + 1)
    }

    /** 改运行编号为 [runId] 的那一轮(任务结束后补上判的结局、记忆与技能提示);找不到就不动。 */
    @Synchronized
    fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn) {
        val f = file(conversationId)
        if (!f.isFile) return
        val records = read(f) ?: return
        if (records.none { it.first.runId == runId }) return
        write(conversationId, records.map { (t, fs) -> (if (t.runId == runId) transform(t) else t) to fs })
    }

    /** In-place edit of a sent user message at [turnIndex]; keeps reply and later turns intact. */
    @Synchronized
    fun editTurnUserText(conversationId: String, turnIndex: Int, newUserText: String): Boolean {
        if (safe(conversationId) in deleted) return false
        if (newUserText.isBlank()) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (turnIndex !in records.indices) return false
        if (records[turnIndex].first.userText == newUserText) return true
        val updated = records.toMutableList()
        updated[turnIndex] = updated[turnIndex].let { (t, fs) ->
            val history = (t.editHistory + t.userText).takeLast(MAX_EDIT_HISTORY)
            t.copy(userText = newUserText, edited = true, editHistory = history) to fs
        }
        write(conversationId, updated)
        return true
    }

    /** Truncate [conversationId] starting at [fromTurn] (inclusive), dropping that turn and all later turns. */
    @Synchronized
    fun truncateFrom(conversationId: String, fromTurn: Int): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (fromTurn !in records.indices) return false
        write(conversationId, records.take(fromTurn))
        cleanKeptFiles(conversationId, records.drop(fromTurn).flatMap { it.second })
        return true
    }

    /** 记忆删了或全部清除时:去掉指向这些条目的提示和「用到」记录;[ids] 为 null 时去掉全部。 */
    fun stripMemory(ids: Set<String>?) {
        ensureIndex()
        synchronized(this) {
            // 摘要表记着每个对话指向哪些记忆:只读写真正引用了它们的对话(没读过正文的先读一次)
            val targets = metas!!.entries.map { it.key to it.value }.filter { (id, stat) ->
                val m = runCatching { withBody(id, stat) }.getOrDefault(stat)
                m.saved && (!m.bodyKnown || m.memoryIds.isNotEmpty()) && (ids == null || !m.bodyKnown || m.memoryIds.any { it in ids })
            }.map { it.first }
            targets.forEach { id ->
                val records = read(file(id)) ?: return@forEach
                fun keep(m: String) = ids != null && m !in ids
                val stripped = records.map { (t, fs) -> t.copy(memoryNotes = t.memoryNotes.filter { keep(it.memoryId) }, usedMemory = t.usedMemory.filter(::keep)) to fs }
                if (stripped != records) write(id, stripped)
            }
        }
    }

    private fun write(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>, atomic: Boolean = false) {
        bumpArchiveVersion(conversationId)
        messageTimes.remove(file(conversationId).name)
        dir.mkdirs()
        // 先写临时文件再改名,写到一半被杀不会留下半个文件
        val target = file(conversationId)
        val text = ConversationCodec.encode(all)
        if (atomic) {
            // 分支失败时不留下半份历史。
            val temp = AtomicFiles.tempFor(target)
            try {
                AtomicFiles.write(target, text, durable = false)
            } finally {
                temp.delete()
            }
        } else {
            AtomicFiles.write(target, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
        touch(conversationId) { it.withRecords(all, file(conversationId).lastModified()) }
        _changes.tryEmit(conversationId)
    }

    private fun objects(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** 每条消息最多留下的改前版本数。 */
        const val MAX_EDIT_HISTORY = 10
        /** App 进程里共用的那一份(读写都在它的锁里串行)。 */
        fun shared(context: Context): ConversationStore = (context.applicationContext as com.wangzan101.mika.MikaApp).conversations

        /** `current` 文件里表示「新开还没说话的对话」的那个值(对话编号只会是字母数字、`-`、`_`,不会撞上)。 */
        private const val CURRENT_FRESH = "fresh"

        /** 人格切换记录最多留这么多条。 */
        private const val MAX_PERSONA_HISTORY = 50
        /** 对话自己的运行设置；不是一轮对话，不进入列表、归档或导出。 */
        private const val SETTINGS_SUFFIX = ".settings.json"
        private const val DESK_PARENT_SUFFIX = ".desk_parent"
    }

    // id 来自 newConversation 或外部传入,只留安全字符,免得拼出目录外的路径
    private fun file(id: String) = File(dir, "${safe(id)}.json")
    private fun titleFile(id: String) = File(dir, "${safe(id)}.title")
    /** 标题是模型起的标记;跟在对话文件名后面,删对话时一起删。 */
    private fun autoTitleFile(id: String) = File(dir, "${safe(id)}.json.title_auto")
    private fun pinFile(id: String) = File(dir, "${safe(id)}.pin")
    private fun pageFile(id: String) = File(dir, "${safe(id)}.page")
    private fun branchFile(id: String) = File(dir, "${safe(id)}.branch")
    private fun archiveFile(id: String) = File(dir, "${safe(id)}.archive")
    private fun restoreFile(id: String) = File(dir, "${safe(id)}.restored")
    private fun personaFile(id: String) = File(dir, "${safe(id)}.persona")
    private fun projectFile(id: String) = File(dir, "${safe(id)}.project")
    private fun deskParentFile(id: String) = File(dir, "${safe(id)}$DESK_PARENT_SUFFIX")
    private fun settingsFile(id: String) = File(dir, "${safe(id)}$SETTINGS_SUFFIX")

    /** 用户此刻在哪个对话,见 [CurrentChat];不是 `.json`,不进 [list]。 */
    private fun currentFile() = File(dir, "current")
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val pinnedAt: Long? = null,
    val page: PageOrigin? = null,
    val branchOf: BranchOrigin? = null,
    val archivedAt: Long? = null,
    /** 最近一次手动取消归档的时间;自动归档给它一段宽限。 */
    val restoredAt: Long? = null,
    /** 所属项目编号;独立对话为 null。 */
    val projectId: String? = null,
    /** 这个对话已有的轮数;只读控制台查询时填,普通列表为 0。 */
    val turnCount: Int = 0,
    /** 第一句是经哪个 AI 说的(别的 AI 开的对话);在 Mika 里开的为 null。 */
    val via: String? = null,
) {
    /** 侧栏副标题、「别的 AI 的对话」里写的来源:别的 AI 开的写「经 …」,CLI 开的(`mcp-` 对话)写「电脑交来」;都不是为 null。 */
    val origin: Origin? get() = via?.takeIf { it.isNotBlank() }?.let { Origin.Via(it) }
        ?: Origin.Computer.takeIf { com.wangzan101.mika.core.remote.RemoteTaskService.isConversation(id) }

    sealed interface Origin {
        data class Via(val name: String) : Origin
        data object Computer : Origin
    }
}

/** 对话用的人格和切换记录;人格本身在 PersonaStore 里,这里只存 id。 */
data class PersonaBinding(val personaId: String, val history: List<PersonaSwitch> = emptyList())

/** 一次人格切换:[from] 为 null 表示从默认换过来。 */
data class PersonaSwitch(val at: Long, val from: String?, val to: String)

/** 分支来源:从 [parentId] 的第 [parentTurn] 轮(0 起)分出来的;[afterTurn] 为 false 时是复制到这一轮之前(第 2 阶段从用户消息重新问)。 */
data class BranchOrigin(val parentId: String, val parentTurn: Int, val afterTurn: Boolean, val at: Long)

/**
 * 用户此刻在哪个对话:App 里新开、还没说过话的是 [Fresh],正在看的(或在悬浮胶囊里刚开始、接着说的)是 [Open];没有记录(没进过 Mika、旧版本)为 null。
 * 悬浮胶囊据此接着该接的那个,而不是按「哪个对话文件最后被写过」去猜——新开的对话还没有文件,猜出来的会是上一个。
 */
sealed interface CurrentChat {
    data object Fresh : CurrentChat

    data class Open(val id: String) : CurrentChat
}

/** 对话从哪一页开始:网址、主机名、页面标题(没有为空串)。 */
data class PageOrigin(val url: String, val host: String, val title: String = "")
