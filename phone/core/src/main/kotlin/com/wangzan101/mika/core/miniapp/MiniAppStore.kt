package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** 小应用从哪来：自己造的、导入的、从目录装的。 */
@Serializable
enum class AppOrigin { Own, Imported, Directory }

/** 一个小应用的一条数据来源的开关状态；[apps] 是通知类绑定的应用，[triggerId] 是排上的触发器。 */
@Serializable
data class FeedState(val enabled: Boolean = false, val apps: List<String> = emptyList(), val triggerId: String? = null)

/** Mika 起草的一条改进建议（设计稿 §11.5）：[text] 给人看，[goal] 可直接当迭代目标，[signal] 是起因。 */
@Serializable
data class Suggestion(val id: String, val text: String, val goal: String, val signal: String, val atMs: Long)

/**
 * index.json 里的一条登记；[version] 是当前版本，[feeds] 按数据来源 id。
 * [suggestions] 是还没处理的改进建议；[drafted] 是每种信号最近一次起草建议的时间（建议被删了也还记着，管 7 天不重复）。
 */
@Serializable
data class MiniAppEntry(
    val id: String,
    val name: String,
    val version: Int,
    val createdMs: Long,
    val updatedMs: Long,
    val usedMs: Long,
    val origin: AppOrigin,
    val conversationId: String? = null,
    val feeds: Map<String, FeedState> = emptyMap(),
    val suggestions: List<Suggestion> = emptyList(),
    val shortcut: Boolean = false,
    val drafted: Map<String, Long> = emptyMap(),
)

/** 版本列表里的一项，存在 `versions/<n>/note.json`。 */
data class VersionInfo(val version: Int, val atMs: Long, val note: String)

/** 回退的结果（设计稿 §11.4）。 */
sealed interface RollbackResult {
    data object Done : RollbackResult

    /** 那一版的表结构不是现在的子集：要恢复 [atMs] 时的快照，之后记的 [newerRows] 条会丢，用户同意了再带 useSnapshot 调。 */
    data class NeedsSnapshot(val atMs: Long, val newerRows: Int) : RollbackResult

    /** 不是子集，也没有能用的快照。 */
    data object NoSnapshot : RollbackResult
}

/**
 * 小应用的文件布局（设计稿 §6.1）：
 * ```
 * <root>/index.json                 全部登记
 * <root>/<id>/versions/<n>/         第 n 版：app.json、note.json、界面和脚本文件
 * <root>/<id>/current               当前版本号
 * <root>/<id>/data/app.db           数据库（不随版本走）
 * <root>/<id>/data/files/           file 列存的文件
 * <root>/<id>/data/snapshots/<n>.db 从第 n 版迁走前的快照
 * ```
 * 登记、文件和版本的读写都在一把锁里；动作写入走 [engine]，不经这把锁。
 */
class MiniAppStore(
    val root: File,
    private val opener: SqlOpener,
    /** 登记、版本、变化记录用的时钟；端口刷新「最近使用」也用它。 */
    val clock: () -> Long,
    private val random: Random = Random.Default,
) {
    /** 某个小应用的数据变了（动作写入、撤销、存新版本、回退）；打开着的界面靠它刷新。 */
    var onChange: (String) -> Unit = {}

    private val lock = Any()
    private val dbs = HashMap<String, SqlDb>()
    private val readDbs = HashMap<String, SqlDb>()
    private val dataVersions = ConcurrentHashMap<String, Long>()

    /** 备份恢复期间（[beginRestore] 到 [endRestore]）不为 null：要开库的人在这里等着，换完文件才开。 */
    @Volatile private var restoreGate: java.util.concurrent.CountDownLatch? = null

    // ---- 登记 ----

    fun list(): List<MiniAppEntry> = synchronized(lock) { loadIndex() }

    fun entry(id: String): MiniAppEntry? = if (!ID.matches(id)) null else list().firstOrNull { it.id == id }

    /**
     * 改一条登记（用过的时间、数据来源开关、建议等）；不能改 id。
     * 绑到了另一个对话时这条挪到登记末尾：登记的先后就是建立或绑定的先后，[boundTo] 靠它挑最近的。
     */
    fun update(id: String, f: (MiniAppEntry) -> MiniAppEntry): Unit = synchronized(lock) {
        known(id)
        val all = loadIndex()
        val old = all.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
        val new = f(old)
        require(new.id == id) { "update cannot change the id of $id" }
        val rebound = new.conversationId != null && new.conversationId != old.conversationId
        saveIndex(if (rebound) all.filter { it.id != id } + new else all.map { if (it.id == id) new else it })
    }

    /** 绑定了这个对话的小应用（迭代对话，设计稿 §11.2）；绑了几个时取最近建立或最近绑上的。 */
    fun boundTo(conversationId: String): String? = list().lastOrNull { it.conversationId == conversationId }?.id

    /** 名字里的拉丁字母、数字连成小写短横线串（没有就用 app），再加 4 位随机十六进制；和已有的不重。 */
    fun newId(name: String): String = synchronized(lock) {
        val slug = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-")
            .take(MAX_SLUG).trimEnd('-').ifEmpty { "app" }
        val taken = loadIndex().map { it.id }.toSet()
        generateSequence { "$slug-" + "%04x".format(random.nextInt(0x10000)) }
            .first { it !in taken && !root.resolve(it).exists() }
    }

    /**
     * 名字和别的小应用（[self] 自己不算）撞了就加上「 (2)」「 (3)」……，不撞原样返回；比较时不看两头空白和大小写。
     * 新建、导入、从目录装、改名都经这里：用户和模型靠名字认小应用，同名的两个分不清，会查错、写错那一个。
     */
    private fun distinctName(m: MiniAppManifest, self: String?): MiniAppManifest {
        fun key(n: String) = n.trim().lowercase()
        val taken = loadIndex().filter { it.id != self }.map { key(it.name) }.toSet()
        if (key(m.name) !in taken) return m
        val base = m.name.trim()
        val name = generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { key(it) !in taken }
        return m.copy(name = name)
    }

    // ---- 版本内容 ----

    /** 指定版本读原清单；当前清单用登记名（回退时旧名可能已被占用）。 */
    fun manifest(id: String, version: Int? = null): MiniAppManifest = synchronized(lock) {
        val n = version ?: currentVersion(known(id))
        val m = parseManifest(versionDir(known(id), n).resolve(APP_JSON).readText()).getOrThrow()
        val name = if (version == null) indexedName(id, n) else null
        if (name == null || name == m.name) m else m.copy(name = name)
    }

    private fun indexedName(id: String, version: Int): String? =
        loadIndex().firstOrNull { it.id == id && it.version == version }?.name

    /** 第 [version] 版的界面、脚本等文件：相对路径 → 字节数（不含 app.json）。 */
    fun files(id: String, version: Int? = null): Map<String, Long> {
        val dir = versionDir(known(id), version ?: currentVersion(id))
        return dir.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it.length() }
            .filter { (path, _) -> path != APP_JSON && path != NOTE_JSON }
            .toMap(sortedMapOf())
    }

    /** 读第 [version] 版里的一个文件；路径不合规或不存在时为 null。 */
    fun read(id: String, path: String, version: Int? = null): ByteArray? {
        if (!ID.matches(id) || (pathIssue(path) != null && path != APP_JSON)) return null
        if (path == APP_JSON && version == null) return synchronized(lock) {
            val n = currentVersion(id)
            val raw = read(id, path, n) ?: return@synchronized null
            val name = indexedName(id, n) ?: return@synchronized raw
            val m = parseManifest(raw.decodeToString()).getOrNull() ?: return@synchronized raw
            if (m.name == name) raw
            else MiniAppJson.encodeToString(MiniAppManifest.serializer(), m.copy(name = name)).toByteArray()
        }
        val f = versionDir(id, version ?: currentVersion(id)).resolve(path)
        return if (f.isFile) f.readBytes() else null
    }

    /** 当前版本的目录：界面地址 `https://app.mika.local/` 映射到这里，清单里的 ui 相对它。 */
    fun uiDir(id: String): File = versionDir(known(id), currentVersion(id))

    /** 版本列表，按版本号从小到大。 */
    fun versions(id: String): List<VersionInfo> = synchronized(lock) {
        versionNumbers(known(id)).map { n ->
            val note = JSON.decodeFromString(VersionNote.serializer(), versionDir(id, n).resolve(NOTE_JSON).readText())
            VersionInfo(n, note.atMs, note.note)
        }
    }

    // ---- 新建与存新版本 ----

    /**
     * 新建：写第 1 版（[note] 是这一版的变更说明）、建库、登记。任何一步失败都把这个小应用的目录删掉再抛出。
     * 名字撞上已有的小应用时存成 [requested] 加「 (2)」这样的名字，以返回的登记为准。
     */
    fun create(
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String = "",
    ): MiniAppEntry {
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, null)
            val id = newId(m.name)
            val now = clock()
            val dir = root.resolve(id)
            try {
                writeVersion(versionDir(id, 1), m, files, now, note)
                writeCurrent(id, 1)
                SchemaSql.init(db(id), m)
                MiniAppEntry(id, m.name, 1, now, now, now, origin, conversationId).also { saveIndex(loadIndex() + it) }
            } catch (e: Throwable) {
                closeDbs(id)
                dir.deleteRecursively()
                throw e
            }
        }
        return entry
    }

    /**
     * 存新版本（设计稿 §11.3 第 3、5 步）：有迁移时先快照 → [SchemaDiff.apply]（自带事务，也会把 schema_version 加 1）
     * → 写 `versions/<最大号+1>/` → 改 current 与登记；保留最近 20 个版本、3 份快照。
     * 任一步失败：库、文件、current、登记都回到调用前，再抛出。
     * 改的名字撞上别的小应用时存成 [requested] 加「 (2)」这样的名字，以返回的登记为准。
     */
    fun commit(
        id: String,
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        plan: SchemaPlan,
        note: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): MiniAppEntry {
        known(id)
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, id)
            val index = loadIndex()
            val old = index.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
            val oldVersion = currentVersion(id)
            val newVersion = (versionNumbers(id).maxOrNull() ?: 0) + 1
            val now = clock()
            val staging = versionsDir(id).resolve("$newVersion$TMP")
            val final = versionDir(id, newVersion)
            val snapshot = snapshotFile(id, oldVersion)
            val snapshotTmp = File(snapshot.path + TMP)
            val snapshotBak = File(snapshot.path + BAK)
            val updated = old.copy(name = m.name, version = newVersion, updatedMs = now)
            var migrated = false
            var snapshotMoved = false
            try {
                staging.deleteRecursively()
                writeVersion(staging, m, files, now, note)
                if (plan.steps.isNotEmpty()) takeSnapshot(id, snapshotTmp, now)
                SchemaDiff.apply(db(id), plan, zone)
                migrated = plan.steps.isNotEmpty()
                move(staging, final)
                if (plan.steps.isNotEmpty()) {
                    if (snapshot.exists()) move(snapshot, snapshotBak)
                    move(snapshotTmp, snapshot)
                    snapshotMoved = true
                }
                writeCurrent(id, newVersion)
                saveIndex(index.map { if (it.id == id) updated else it })
            } catch (e: Throwable) {
                runCatching {
                    if (migrated) restoreDb(id, if (snapshotMoved) snapshot else snapshotTmp)
                    if (snapshotMoved) {
                        snapshot.delete()
                        if (snapshotBak.exists()) move(snapshotBak, snapshot)
                    }
                    snapshotTmp.delete()
                    staging.deleteRecursively()
                    final.deleteRecursively()
                    writeCurrent(id, oldVersion)
                    saveIndex(index)
                }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
            snapshotBak.delete()
            pruneVersions(id, newVersion)
            pruneSnapshots(id)
            updated
        }
        bump(id)
        return entry
    }

    // ---- 回退 ----

    /**
     * 回到第 [version] 版（设计稿 §11.4）。那一版的表结构是库里现有结构的子集（只少了后来加的列或表）就直接回，
     * 多出来的列、表留着不显示；不是子集要恢复快照：[useSnapshot] 为 false 时只返回 [RollbackResult.NeedsSnapshot]。
     * 回退不新建版本，只把 current 指过去。
     */
    fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult {
        val result = synchronized(lock) {
            require(version in versionNumbers(known(id))) { "no version $version of $id" }
            val target = manifest(id, version)
            if (isSubset(id, target)) {
                pointTo(id, version, target)
                return@synchronized RollbackResult.Done
            }
            val (file, atMs) = findSnapshot(id, target) ?: return@synchronized RollbackResult.NoSnapshot
            if (!useSnapshot) return@synchronized RollbackResult.NeedsSnapshot(atMs, newerRows(id, atMs))
            restoreDb(id, file)
            pointTo(id, version, target)
            RollbackResult.Done
        }
        if (result == RollbackResult.Done) bump(id)
        return result
    }

    // ---- 库 ----

    /** 读写连接，每个小应用缓存一个；调用方不要关。 */
    fun db(id: String): SqlDb = synchronized(lock) {
        known(id)
        awaitRestore()
        dbs.getOrPut(id) { opener.open(dbFile(id).also { it.parentFile.mkdirs() }, false) }
    }

    /** 只读连接（只读 SQL 用），每个小应用缓存一个；调用方不要关。 */
    fun readDb(id: String): SqlDb = synchronized(lock) {
        // 先确保写连接打开过：库文件和 WAL 设置都由它建好
        db(id)
        readDbs.getOrPut(id) { opener.open(dbFile(id), true) }
    }

    /** 按当前版本清单执行动作的引擎；每次写入或撤销后数据版本号加一。回退或存新版本后要重新取。 */
    fun engine(id: String, zone: ZoneId): ActionEngine = ActionEngine(db(known(id)), manifest(id), clock, zone) { bump(id) }

    /** 通知写入和开关、换版共用这把锁，避免核对过的来源在写入前又变了。 */
    internal fun runIfNoticeFeedCurrent(
        id: String,
        version: Int,
        feed: FeedDecl,
        state: FeedState,
        write: () -> ActionResult,
    ): ActionResult? = synchronized(lock) {
        awaitRestore()
        val current = entry(id)
        if (current?.version != version || !state.enabled || current.feeds[feed.id] != state ||
            feed.on.notification == null || feed !in manifest(id).feeds
        ) return@synchronized null
        write()
    }

    /** file 列存的文件所在目录 `data/files/`（不随版本走；列里存的是相对它的路径）。 */
    fun filesDir(id: String): File = dataDir(known(id)).resolve("files")

    /** 内存里的数据版本号：动作写入、存新版本、回退后加一。 */
    fun dataVersion(id: String): Long = dataVersions[id] ?: 0L

    /**
     * 导入包里带的数据（设计稿 §12.2 第 3 步）：按当前清单把 [source] 里的行拷进这个小应用的库（[ImportedData.copy]：
     * 先查过，只拷清单声明的列，来源一律 import），拷完数据版本号加一。库文件本身不换，所以不用关连接；
     * [source] 是调用方的临时副本，这里会打开它。返回拷进去的行数；数据不能用时抛 [IllegalArgumentException]，库不变。
     */
    fun importData(id: String, source: File): Int {
        known(id)
        val n = synchronized(lock) { ImportedData.copy(source, db(id), manifest(id), opener) }
        bump(id)
        return n
    }

    /**
     * 关掉全部缓存的连接（备份恢复要换库文件前后）：开着的连接会接着读写已经被换掉的旧文件。
     * 下次 [db]、[readDb] 按盘上的文件重新打开。[reopened] 为真时（文件换完之后）每个登记着的小应用数据版本号加一，
     * 打开着的界面重读、重新取连接。
     */
    fun closeAll(reopened: Boolean = false) {
        val ids = synchronized(lock) {
            (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
            if (reopened) loadIndex().map { it.id } else emptyList()
        }
        ids.forEach(::bump)
    }

    /**
     * 备份恢复要换库文件了：关掉全部连接，并且在 [endRestore] 之前谁也开不了库（[db]、[readDb] 等着）。
     * 不拦的话，通知分发、数据来源这时开的连接抓着将被换掉的旧文件，换完关它时会按路径删掉恢复回来的 -wal、-shm。
     */
    fun beginRestore(): Unit = synchronized(lock) {
        restoreGate = java.util.concurrent.CountDownLatch(1)
        (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
    }

    /**
     * 恢复换完文件（或换到一半失败）：放开等着开库的人（他们开到的是盘上换好的文件），每个登记着的小应用数据版本号加一，
     * 打开着的界面重读。不再关一遍连接：门关着时没人开得了库，放开后开的连接都连着新文件，关掉反而断了正在用的人。
     * 放开不拿 [lock]：等着的人是在 [lock] 里等的。
     */
    fun endRestore() {
        restoreGate?.countDown()
        restoreGate = null
        synchronized(lock) { loadIndex().map { it.id } }.forEach(::bump)
    }

    /** 删掉这个小应用：关连接、删目录、去登记。 */
    fun delete(id: String): Unit = synchronized(lock) {
        if (!ID.matches(id)) return
        closeDbs(id)
        root.resolve(id).deleteRecursively()
        val all = loadIndex()
        if (all.any { it.id == id }) saveIndex(all.filter { it.id != id })
    }

    // ---- 内部 ----

    /**
     * id 要是 [newId] 造出来的样子，不合规的当没有这个小应用（和登记里找不到一样抛 NoSuchElementException），
     * 不拼进路径。纵深防御：调用方（工具、桥、MCP）都先查过登记，存储自己不靠这个。
     */
    private fun known(id: String): String = id.takeIf { ID.matches(it) } ?: throw NoSuchElementException("no mini app $id")

    private fun bump(id: String) {
        dataVersions.merge(id, 1L, Long::plus)
        onChange(id)
    }

    private fun versionsDir(id: String) = root.resolve(id).resolve("versions")
    private fun versionDir(id: String, n: Int) = versionsDir(id).resolve(n.toString())
    private fun dataDir(id: String) = root.resolve(id).resolve("data")
    private fun dbFile(id: String) = dataDir(id).resolve("app.db")
    private fun snapshotsDir(id: String) = dataDir(id).resolve("snapshots")
    private fun snapshotFile(id: String, n: Int) = snapshotsDir(id).resolve("$n.db")
    private fun indexFile() = root.resolve("index.json")

    private fun currentVersion(id: String): Int =
        root.resolve(id).resolve("current").readText().trim().toIntOrNull() ?: error("bad current version of $id")

    private fun writeCurrent(id: String, n: Int) {
        AtomicFiles.write(root.resolve(id).resolve("current"), n.toString(), durable = true)
    }

    /** 现有的版本号（目录名是纯数字的）。 */
    private fun versionNumbers(id: String): List<Int> =
        versionsDir(id).list().orEmpty().mapNotNull { it.toIntOrNull() }.sorted()

    private fun writeVersion(dir: File, m: MiniAppManifest, files: Map<String, ByteArray>, atMs: Long, note: String) {
        dir.mkdirs()
        files.forEach { (path, bytes) -> dir.resolve(path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        dir.resolve(APP_JSON).writeText(MiniAppJson.encodeToString(MiniAppManifest.serializer(), m))
        dir.resolve(NOTE_JSON).writeText(JSON.encodeToString(VersionNote.serializer(), VersionNote(atMs, note)))
    }

    /** current 指到第 [version] 版，登记用该版名字并按保存时的规则去重。 */
    private fun pointTo(id: String, version: Int, target: MiniAppManifest) {
        val name = distinctName(target, id).name
        val all = loadIndex()
        writeCurrent(id, version)
        saveIndex(all.map { if (it.id == id) it.copy(name = name, version = version, updatedMs = clock()) else it })
    }

    /** 只保留最近 20 个版本；当前版本不删。 */
    private fun pruneVersions(id: String, current: Int) {
        versionNumbers(id).dropLast(KEEP_VERSIONS).filter { it != current }.forEach { versionDir(id, it).deleteRecursively() }
    }

    /** 只保留最近 3 份快照（按快照时间）。 */
    private fun pruneSnapshots(id: String) {
        snapshots(id).sortedByDescending { it.second }.drop(KEEP_SNAPSHOTS).forEach { (f, _) -> (sidecars(f) + f).forEach(File::delete) }
    }

    /** 现有的快照：文件 → 快照时间。 */
    private fun snapshots(id: String): List<Pair<File, Long>> =
        snapshotsDir(id).listFiles().orEmpty().filter { it.isFile && SNAPSHOT_NAME.matches(it.name) }.map { it to snapshotAt(it) }

    /** VACUUM INTO 拷一份，再在拷出来的库里记下快照时间（回退提示「恢复 X 时的数据」要用）。 */
    private fun takeSnapshot(id: String, target: File, now: Long) {
        target.parentFile.mkdirs()
        target.delete()
        db(id).vacuumInto(target)
        opener.open(target, false).use { snap ->
            snap.exec("INSERT OR REPLACE INTO _mika_meta (key, value) VALUES (?, ?)", listOf(SNAPSHOT_AT, now.toString()))
            // 快照改回普通日志模式：之后只读打开（查快照时间）不会再留下 -wal、-shm，快照始终只有一个文件
            snap.exec("PRAGMA journal_mode=DELETE")
        }
        sidecars(target).forEach(File::delete)
    }

    private fun snapshotAt(file: File): Long = runCatching {
        opener.open(file, true).use { db ->
            (db.query("SELECT value FROM _mika_meta WHERE key = ?", listOf(SNAPSHOT_AT)).rows.single().single() as String).toLong()
        }
    }.getOrElse { file.lastModified() }

    /**
     * 用 [source] 换掉库：先关掉缓存的连接，删 WAL，拷过去再打开；快照时间那一条删掉。
     * 换之前记下发出过的最大撤销编号，换完写回新库（取两边较大的）：快照之后发给用户的编号不会再被发一次。
     */
    private fun restoreDb(id: String, source: File) {
        val high = BatchNumbers.high(db(id))
        closeDbs(id)
        val target = dbFile(id)
        (sidecars(target) + target).forEach(File::delete)
        source.copyTo(target)
        val db = db(id)
        db.tx {
            db.exec("DELETE FROM _mika_meta WHERE key = ?", listOf(SNAPSHOT_AT))
            BatchNumbers.record(db, maxOf(high, BatchNumbers.high(db)))
        }
    }

    /**
     * 恢复期间在这里等（在 [lock] 里调；[endRestore] 放开时不拿锁，所以不会互等）。
     * 等太久（恢复卡住了）就抛错，不让开库的人永远挂着。
     */
    private fun awaitRestore() {
        val gate = restoreGate ?: return
        check(gate.await(RESTORE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) { "正在恢复备份，小应用的库暂时打不开" }
    }

    private fun closeDbs(id: String) {
        listOfNotNull(readDbs.remove(id), dbs.remove(id)).forEach { runCatching { it.close() } }
    }

    private fun sidecars(db: File) = listOf(File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal"))

    /**
     * [target] 的表结构是否是库里现有结构的子集：每张表、每一列库里都有，存储类型一样；
     * 当前清单也声明了的列，列类型还得一样（money 和 time 都存整数，光看存储类型分不出来）。
     */
    private fun isSubset(id: String, target: MiniAppManifest): Boolean {
        val current = manifest(id)
        val db = db(id)
        return target.tables.all { (table, decl) ->
            val physical = db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
                val name = r.columns.indexOf("name")
                val type = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to it[type] as String }
            }
            physical.isNotEmpty() && decl.columns.all { (col, d) ->
                physical[col].equals(SchemaSql.sqlType(d.type), ignoreCase = true) &&
                    current.tables[table]?.columns?.get(col)?.let { it.type == d.type } ?: true
            }
        }
    }

    /**
     * 能把库换回 [target] 那一版结构的快照：快照所属版本的表声明和 [target] 一样（包括 [target] 那一版自己的快照），
     * 取最新的一份。版本目录已被清掉的快照认不出结构，不用。
     */
    private fun findSnapshot(id: String, target: MiniAppManifest): Pair<File, Long>? =
        snapshots(id).filter { (file, _) ->
            val n = file.name.removeSuffix(".db").toInt()
            n in versionNumbers(id) && manifest(id, n).tables == target.tables
        }.maxByOrNull { it.second }

    /** 快照之后新记或改过的行数（换回快照会丢的）。 */
    private fun newerRows(id: String, atMs: Long): Int {
        val db = db(id)
        val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '\\_mika\\_%' ESCAPE '\\'")
            .rows.map { it.single() as String }
        return tables.sumOf { t ->
            (db.query("SELECT count(*) FROM ${SchemaSql.quote(t)} WHERE _created > ? OR _updated > ?", listOf(atMs, atMs)).rows.single().single() as Long).toInt()
        }
    }

    private fun loadIndex(): List<MiniAppEntry> {
        val f = indexFile()
        if (!f.isFile) return emptyList()
        return runCatching { JSON.decodeFromString(Index.serializer(), f.readText()).apps }.getOrElse {
            // 坏了的登记留现场，不让整个功能起不来；各小应用的目录还在
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, clock())
            emptyList()
        }
    }

    private fun saveIndex(apps: List<MiniAppEntry>) {
        root.mkdirs()
        AtomicFiles.write(indexFile(), JSON.encodeToString(Index.serializer(), Index(apps)), durable = true)
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    @Serializable
    private data class Index(val apps: List<MiniAppEntry> = emptyList())

    @Serializable
    private data class VersionNote(val atMs: Long, val note: String)

    companion object {
        const val KEEP_VERSIONS = 20
        const val KEEP_SNAPSHOTS = 3
        /** 恢复期间开库最多等这么久；换文件是几次改名，正常远用不了。 */
        private const val RESTORE_WAIT_MS = 30_000L
        private const val APP_JSON = "app.json"
        private const val NOTE_JSON = "note.json"
        private const val TMP = ".tmp"
        private const val BAK = ".bak"
        private const val SNAPSHOT_AT = "snapshot_at"
        private const val MAX_SLUG = 32
        private val SNAPSHOT_NAME = Regex("^[0-9]+\\.db$")

        /** [newId] 造出来的 id：小写字母数字短横线串，加 4 位十六进制。 */
        val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        private val PATH = Regex("^[a-zA-Z0-9_\\-./]+$")
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** 版本里的文件路径哪里不合规；null 表示可以。app.json 由清单写出，note.json 是版本说明，都不收。 */
        fun pathIssue(path: String): String? = when {
            !PATH.matches(path) -> "only letters, digits, _ - . / are allowed"
            path.startsWith("/") -> "must be relative"
            ".." in path -> "must not contain .."
            path.split('/').any { it.isEmpty() || it == "." } -> "empty or . segment"
            path == APP_JSON || path == NOTE_JSON -> "$path is reserved"
            else -> null
        }

        private fun checkFiles(files: Map<String, ByteArray>) {
            files.keys.forEach { p -> pathIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        }
    }
}
