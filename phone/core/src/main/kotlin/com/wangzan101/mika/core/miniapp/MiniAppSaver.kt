package com.wangzan101.mika.core.miniapp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId

/** 试跑新版界面（设计稿 §11.3 第 4 步）：返回脚本错误、桥调用失败等的原文，空列表即没问题。 */
fun interface UiProbe {
    suspend fun probe(manifest: MiniAppManifest, files: Map<String, ByteArray>): List<String>
}

/**
 * miniapp_save 的一次保存。[id] 为 null 是新建：要整份 [manifest]，[files] 全是 content；
 * 改已有的要 [baseVersion] 等于当前版本，清单给整份、给 [manifestPatch] 或都不给（只改界面）。
 * app.json 只能经清单改，不能出现在 [files] 里。[conversationId] 只在新建时记成绑定的对话。
 */
data class SaveRequest(
    val id: String?,
    val baseVersion: Int?,
    val manifest: JsonObject?,
    val manifestPatch: JsonArray?,
    val files: List<FileChange>,
    val note: String,
    val confirmDestructive: Boolean,
    val conversationId: String?,
    val origin: AppOrigin = AppOrigin.Own,
)

sealed interface SaveOutcome {
    /** 建好或存成了新版本；[steps] 是做了的迁移，每步一句英文，没迁移为空。 */
    data class Saved(val entry: MiniAppEntry, val created: Boolean, val steps: List<String>) : SaveOutcome

    /** 请求本身或清单有错，逐条英文原话（补丁、清单检查的消息原样转出）。 */
    data class Invalid(val issues: List<String>) : SaveOutcome

    /** 会丢数据：先用 ask_user 问过用户，再带 confirmDestructive 重存。 */
    data class NeedsConfirm(val destructive: List<Destructive>) : SaveOutcome

    /** baseVersion 对不上：中途被别处改过，让模型重新 open。 */
    data class Conflict(val current: Int) : SaveOutcome

    /** 试跑出错，没生成新版本。 */
    data class ProbeFailed(val errors: List<String>) : SaveOutcome
}

/**
 * 保存流程（设计稿 §11.1、§11.3）：合成新清单与新文件 → [ManifestCheck] → [SchemaDiff.plan] →
 * 会丢数据且没确认就停 → 试跑 → [MiniAppStore.create] 或 [MiniAppStore.commit]（快照、迁移、写版本都在存储里）。
 * 迁移缺省值里的本地时间按 [zone] 解释。
 * 已有的小应用换了当前版本（存了新版本、回退成功）后调 [onVersionChanged]（app 侧据此按新清单重排数据来源）；
 * 它抛出只算它自己的：版本已经换了，结果照旧返回。
 */
class MiniAppSaver(
    private val store: MiniAppStore,
    private val probe: UiProbe,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val onVersionChanged: (id: String) -> Unit = {},
) {
    // 一次只存一个：两次保存都按同一个 baseVersion 算迁移、先后提交，第二次的迁移会作用在已经变了的库上。
    // 回退也拿这把锁：不然试跑后核对版本和提交之间回退进来，迁移就作用在回退后的库上
    private val mutex = Mutex()

    suspend fun save(req: SaveRequest): SaveOutcome = mutex.withLock {
        requestIssue(req)?.let { return SaveOutcome.Invalid(listOf(it)) }
        if (req.id == null) create(req) else edit(req.id, req)
    }

    /**
     * 装一个导入的包（设计稿 §12.2 第 3 步）：和新建走同一条路——路径检查、[ManifestCheck]（含文件在不在）、试跑、
     * [MiniAppStore.create]；不绑对话。文件按字节收（[FileChange] 只装得下文字，图标这类二进制文件走它会坏掉）。
     * 清单的绑定项由调用方先清掉。
     */
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome = mutex.withLock {
        files.keys.firstNotNullOfOrNull { p -> MiniAppStore.pathIssue(p)?.let { "files: bad path \"$p\": $it" } }
            ?.let { return invalid(it) }
        createChecked(m, files, origin, conversationId = null, note = note)
    }

    /** 回到第 [version] 版（[MiniAppStore.rollback]），和保存排队：正在存的那次存完才回退。 */
    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult = mutex.withLock {
        store.rollback(id, version, useSnapshot).also { if (it == RollbackResult.Done) versionChanged(id) }
    }

    /** 在锁里调：下一次保存或回退要等数据来源对齐了这一版。 */
    private fun versionChanged(id: String) {
        try {
            onVersionChanged(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 由回调自己记日志；版本已经换了，不能报成没换
        }
    }

    private suspend fun create(req: SaveRequest): SaveOutcome {
        val json = req.manifest
            ?: return invalid("manifest: required when creating a mini app (manifestPatch only changes an existing one)")
        req.files.firstOrNull { it.content == null || it.edits.isNotEmpty() || it.delete }
            ?.let { return invalid("files.${it.path}: only content is allowed when creating a mini app") }
        val m = decode(json).getOrElse { return invalid(it) }
        val files = PackagePatch.files(emptyMap(), req.files).getOrElse { return invalid(it) }
        return createChecked(m, files, req.origin, req.conversationId, req.note)
    }

    /** 新建和导入共用：清单检查 → 试跑 → 建。 */
    private suspend fun createChecked(
        m: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String,
    ): SaveOutcome {
        ManifestCheck.issues(m, files.keys).ifNotEmpty { return SaveOutcome.Invalid(it) }
        probe.probe(m, files).ifNotEmpty { return SaveOutcome.ProbeFailed(it) }
        val entry = store.create(m, files, origin, conversationId, note)
        return SaveOutcome.Saved(entry, created = true, steps = emptyList())
    }

    private suspend fun edit(id: String, req: SaveRequest): SaveOutcome {
        val entryAtStart = store.entry(id) ?: return invalid("id: no mini app \"$id\"")
        val current = entryAtStart.version
        if (req.baseVersion != current) return SaveOutcome.Conflict(current)
        val old = store.manifest(id, current).copy(name = entryAtStart.name)
        val (json, renames) = when {
            req.manifest != null -> req.manifest to emptyList()
            req.manifestPatch != null -> {
                val base = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), old).jsonObject
                PackagePatch.manifest(base, req.manifestPatch).getOrElse { return invalid(it) }
            }
            // 都不给：只改界面，清单照旧
            else -> null to emptyList()
        }
        val m = if (json == null) old else decode(json).getOrElse { return invalid(it) }
        val base = store.files(id, current).keys.associateWith { path ->
            store.read(id, path, current) ?: error("file $path of $id v$current vanished")
        }
        val files = PackagePatch.files(base, req.files).getOrElse { return invalid(it) }
        ManifestCheck.issues(m, files.keys).ifNotEmpty { return SaveOutcome.Invalid(it) }
        val plan = try {
            SchemaDiff.plan(old, m, renames, store.db(id))
        } catch (e: IllegalArgumentException) {
            return invalid(e)
        }
        if (plan.destructive.isNotEmpty() && !req.confirmDestructive) return SaveOutcome.NeedsConfirm(plan.destructive)
        probe.probe(m, files).ifNotEmpty { return SaveOutcome.ProbeFailed(it) }
        // 试跑那几秒里用户可能在版本列表里回退过：迁移是按旧版本算的，版本变了就不能用
        val now = store.entry(id)?.version ?: return invalid("id: no mini app \"$id\"")
        if (now != current) return SaveOutcome.Conflict(now)
        val entry = store.commit(id, m, files, plan, req.note, zone)
        versionChanged(id)
        return SaveOutcome.Saved(entry, created = false, steps = plan.steps.map(::describe))
    }

    /** 和新建、修改都有关的请求形状问题；null 表示没问题。 */
    private fun requestIssue(req: SaveRequest): String? {
        if (req.manifest != null && req.manifestPatch != null) return "give either manifest or manifestPatch, not both"
        if (req.files.any { it.path == APP_JSON }) return "files: app.json must be changed through manifest or manifestPatch"
        // 路径在试跑前就要查：试跑会把文件写到临时目录里
        return req.files.firstNotNullOfOrNull { c -> MiniAppStore.pathIssue(c.path)?.let { "files: bad path \"${c.path}\": $it" } }
    }

    /** 清单的 JSON 转成 [MiniAppManifest]；失败消息只留第一行（kotlinx 后面附的「改 Json 配置」之类的提示对模型没用）。 */
    private fun decode(json: JsonObject): Result<MiniAppManifest> = try {
        Result.success(MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), json))
    } catch (e: SerializationException) {
        Result.failure(IllegalArgumentException("manifest: " + (e.message?.lineSequence()?.first() ?: "cannot be read")))
    }

    private fun invalid(message: String) = SaveOutcome.Invalid(listOf(message))

    private fun invalid(e: Throwable) = invalid(e.message ?: e.toString())

    private inline fun List<String>.ifNotEmpty(block: (List<String>) -> Nothing) {
        if (isNotEmpty()) block(this)
    }

    private companion object {
        const val APP_JSON = "app.json"

        /** 一步迁移的英文说明。 */
        fun describe(step: SchemaStep): String = when (step) {
            is SchemaStep.AddTable -> "add table ${step.name}"
            is SchemaStep.AddColumn -> "add column ${step.table}.${step.column}"
            is SchemaStep.DropTable -> "drop table ${step.name}"
            is SchemaStep.Rebuild -> {
                val details = step.renames.map { (from, to) -> "rename $from→$to" } + step.dropped.map { "drop $it" }
                "rebuild table ${step.table}" + if (details.isEmpty()) "" else details.joinToString("; ", " (", ")")
            }
        }
    }
}
