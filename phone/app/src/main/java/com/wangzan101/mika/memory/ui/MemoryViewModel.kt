package com.wangzan101.mika.memory.ui

import java.util.Locale
import com.wangzan101.mika.settings.ui.models.edit
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.learn.memory.MemoryIndex
import com.wangzan101.mika.core.learn.memory.MemoryItem
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemoryRejected
import com.wangzan101.mika.core.learn.memory.MemorySource
import com.wangzan101.mika.core.learn.memory.MemoryStatus
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.core.learn.knowledge.FrontMatter
import com.wangzan101.mika.core.learn.skills.SkillDrafter
import com.wangzan101.mika.core.learn.skills.SkillMeta
import com.wangzan101.mika.skills.SkillImportFlow
import com.wangzan101.mika.core.assembly.knownToolNames
import com.wangzan101.mika.core.learn.skills.PersonalSkill
import com.wangzan101.mika.core.learn.skills.PersonalSkills
import com.wangzan101.mika.core.learn.skills.SkillStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.core.assembly.knownTools
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.voice.ui.nameOf

/** 列表里的一条记忆;[source] 是「你在 10 月 23 日说:『…』」或「你手写的」。 */
data class Row(
    val id: String, val kind: MemoryKind, val content: String, val keywords: List<String>, val source: String,
    val pinned: Boolean, val pending: Boolean, val replaces: String?,
)

/** [message] 是一次性的提示(比如「这类信息我不会记」)。 */
data class MemoryUi(
    val query: String = "",
    val rows: List<Row> = emptyList(),
    val brokenNotice: String? = null,
    val message: String? = null,
    val skills: SkillsUi = SkillsUi(),
)

/**
 * 记忆页、技能页的状态:搜索(空查询按更新时间倒序)、编辑、置顶、删除、手写新增。技能见 [SkillsUi]。
 */
class MemoryViewModel(
    private val store: MemoryStore,
    private val skills: PersonalSkills?,
    scope: CoroutineScope,
    brokenNotice: StateFlow<String?> = MutableStateFlow(null),
    private val clock: () -> Long = System::currentTimeMillis,
    /** 删掉了一条记忆:对话里指向它的提示也去掉。 */
    private val onForgotten: (String) -> Unit = {},
    /** 收下改过的技能时校验提到的工具名。 */
    private val toolNames: Set<String> = knownToolNames(),
    /** 跑技能脚本的工具名。 */
    private val scriptTool: String? = knownTools().nameOf(Verb.RunBundledScript),
    /** 收下改过的技能时:提到跑脚本的工具的,脚本得是清单里标为可运行的。 */
    private val runnableScripts: Set<String> = emptySet(),
    /** 内置技能的名字:导入的技能不能用。 */
    private val builtinSkillNames: Set<String> = emptySet(),
    /** 示范草稿收下、拒绝或删除后清掉本机轨迹。 */
    private val onSkillRetired: (PersonalSkill) -> Unit = {},
) {
    private val local = MutableStateFlow(MemoryUi())
    private val skillsVersion = MutableStateFlow(0)

    val ui: StateFlow<MemoryUi> = combine(local, store.items, brokenNotice, skillsVersion) { l, items, broken, _ ->
        val all = filtered(items, l.query)
        l.copy(
            rows = all.filter { it.status == MemoryStatus.active }.map(::row),
            brokenNotice = broken,
            skills = skillsUi(),
        )
    }.stateIn(scope, SharingStarted.Eagerly, MemoryUi())

    fun search(q: String) = local.update { it.copy(query = q) }
    fun dismissMessage() = local.update { it.copy(message = null) }

    /** 手写新增([id] 为 null)或改一条([id] 给出):过了返回 null,没过返回原因给输入框自己显示(框还开着,打的字不丢)。 */
    fun save(id: String?, kind: MemoryKind, content: String, keywords: List<String>): String? {
        val source = MemorySource("manual", atMs = clock())
        // 用户自己手写的:他写什么存什么
        val result = if (id == null) store.add(kind, content, keywords, source, userAsked = true) else store.update(id, content, keywords, source, userAsked = true)
        return when ((result.exceptionOrNull() as? MemoryRejected)?.code) {
            null -> null
            "too_long" -> tr(R.string.memory_too_long)
            "memory_full" -> tr(R.string.memory_full)
            "unavailable" -> tr(R.string.memory_unavailable)
            else -> tr(R.string.memory_not_changed)
        }
    }

    fun setPinned(id: String, pinned: Boolean) = store.setPinned(id, pinned)
    fun delete(id: String) {
        if (store.forget(id).isSuccess) onForgotten(id)
    }


    private fun filtered(items: List<MemoryItem>, query: String): List<MemoryItem> =
        if (query.isBlank()) items.sortedByDescending { it.updatedAt }
        // 用户主动查找:内容或检索词里包含所搜词语的都列出来
        else MemoryIndex(items).lookup(query, items.size.coerceAtLeast(1), includePending = true).map { it.first }

    private fun row(m: MemoryItem) = Row(m.id, m.kind, m.content, m.keywords, sourceLine(m.source), m.pinned, m.status == MemoryStatus.pending, m.replaces)

    // ---- 技能分段 ----
    private fun skillsUi(): SkillsUi = skills?.let { SkillsUi.of(it) } ?: SkillsUi()
    private fun skillsChanged() = skillsVersion.update { it + 1 }

    /** 「导入技能」页用的流程(找技能、加入试用、查更新、导出 zip)。 */
    val importFlow: SkillImportFlow? by lazy {
        skills?.let { SkillImportFlow(it, builtinSkillNames, toolNames, scriptTool, runnableScripts, clock = clock) }
    }

    /** 导入页加入了 [count] 份:刷新列表并说一声。 */
    fun importedSkills(count: Int) {
        skillsChanged()
        if (count > 0) local.update { it.copy(message = tr(R.string.skill_import_added, count)) }
    }

    fun skill(name: String): PersonalSkill? = skills?.get(name)

    fun say(message: String) = local.update { it.copy(message = message) }

    fun suspendSkill(name: String) = changeSkill(name) { it.copy(status = SkillStatus.suspended) }

    /** 恢复时清掉旧结果,免得下一次一不顺又马上被停用。 */
    fun restoreSkill(name: String) = changeSkill(name) {
        it.copy(status = it.restoredStatus(), outcomes = emptyList())
    }

    fun deleteSkill(name: String) {
        val before = skills?.get(name)
        skills?.remove(name)
        before?.let(onSkillRetired)
        skillsChanged()
    }

    /**
     * 直接改一份已收下技能的全文(#956):过和收下、导入同一道校验,不过返回原因(编辑框里显示,字不丢);
     * 头部名字对齐目录名,来源、结果、状态都不动;旧版由 update 先归档,「恢复上一版」照常可用。
     */
    fun editSkill(name: String, text: String): String? {
        val p = skills ?: return tr(R.string.skill_bad_format)
        // 导入的标准技能:原文怎么改都照存,标「本机改过」(查上游更新时提醒会被换掉)
        if (p.get(name)?.standardImport == true) {
            p.update(name) { it.copy(markdown = text, origin = it.origin?.copy(edited = true)) } ?: return tr(R.string.skill_changed)
            skillsChanged()
            return null
        }
        SkillDrafter.validate(text, toolNames, scriptTool, runnableScripts, userAsked = true)?.let { return SKILL_PROBLEMS[it] ?: tr(R.string.skill_bad_format) }
        p.update(name) { it.copy(markdown = PersonalSkills.withName(text, name)) } ?: return tr(R.string.skill_changed)
        skillsChanged()
        return null
    }

    fun restorePreviousSkill(name: String) {
        val p = skills ?: return
        val revision = p.revisions(name).firstOrNull() ?: return
        if (!p.restore(revision.id)) local.update { it.copy(message = tr(R.string.skill_restore_failed)) }
        skillsChanged()
    }

    private fun changeSkill(name: String, change: (PersonalSkill) -> PersonalSkill) {
        val p = skills ?: return
        p.get(name)?.let { p.put(change(it)) }
        skillsChanged()
    }

    companion object {
        private val SKILL_PROBLEMS get() = mapOf(
            "invalid_name" to tr(R.string.skill_invalid_name),
            "missing_description" to tr(R.string.skill_missing_description),
            "missing_section" to tr(R.string.skill_missing_section),
            "too_long" to tr(R.string.skill_too_long),
            "unknown_tool" to tr(R.string.skill_unknown_tool),
            "builtin_name" to tr(R.string.skill_builtin_name),
            "draft_pending" to tr(R.string.skill_draft_pending),
        )

        fun sourceLine(s: MemorySource): String =
            if (s.type == "manual") tr(R.string.memory_manual)
            else SimpleDateFormat(tr(R.string.date_pattern_md), uiLocale()).format(Date(s.atMs)).let { day ->
                // Mika 自己归纳出来的:引的是用户提出要求的那句话,不能说成「你说的」
                if (s.type == com.wangzan101.mika.core.learn.memory.MemoryContext.INFERRED) tr(R.string.memory_inferred, day, s.quote.orEmpty())
                else if (s.channel != null && s.channel != "Ui") tr(R.string.memory_said_via, day, s.channel, s.quote.orEmpty())
                else tr(R.string.memory_said, day, s.quote.orEmpty())
            }
    }
}

/** 技能页的内容:已收下的个人技能(在用的在前)。 */
data class SkillsUi(val installed: List<SkillRow> = emptyList()) {
    companion object {
        fun of(skills: PersonalSkills): SkillsUi =
            SkillsUi(skills.list().sortedBy { it.status == SkillStatus.suspended }.map { row(it.name, it, skills) })

        private fun row(id: String, s: PersonalSkill, skills: PersonalSkills? = null): SkillRow {
            val origin = s.origin
            if (s.standardImport && origin != null) {
                val meta = SkillMeta.of(s.markdown)
                return SkillRow(
                    id, s.name, origin.display ?: meta.display ?: meta.name?.takeIf { it != s.name } ?: s.name, meta.description,
                    s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                    canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                    recent = s.outcomes.takeLast(3).map(::outcomeLabel), imported = true,
                    standard = true, origin = origin.label().takeIf { origin.url != null }, fixes = origin.adapters, edited = origin.edited,
                    files = skills?.files(s.name).orEmpty(), canUpdate = origin.url?.startsWith("http") == true,
                )
            }
            val meta = FrontMatter.parse(s.markdown).first
            return SkillRow(
                id, s.name, (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name, meta["description"] as? String ?: "",
                s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                recent = s.outcomes.takeLast(3).map(::outcomeLabel),
                userCreated = s.createdByUser,
                imported = s.imported,
                origin = origin?.label()?.takeIf { origin.url != null },
                canUpdate = origin?.url?.startsWith("http") == true,
            )
        }

        /** 更新草稿相对原来那份(技能或 App 知识补充):「+ 」新增的行、「- 」去掉的行(不比空行)。 */
        fun changedLines(old: String, new: String): List<String> {
            val before = old.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            val after = new.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            return after.filter { it !in before }.map { "+ $it" } + before.filter { it !in after }.map { "- $it" }
        }

        private fun outcomeLabel(o: String) = when (o) {
            "verified" -> tr(R.string.verify_passed)
            "unverified" -> tr(R.string.verify_unverified)
            "verifier_rejected" -> tr(R.string.verify_returned)
            else -> tr(R.string.capsule_failed)
        }
    }
}

/** [id] 是草稿编号(已收下的为技能名);[changedLines] 是更新草稿相对原技能改了的行。 */
data class SkillRow(
    val id: String, val name: String, val display: String, val description: String, val markdown: String,
    val suspended: Boolean = false, val trial: Boolean = false, val canRestore: Boolean = false,
    val recent: List<String> = emptyList(), val changedLines: List<String> = emptyList(),
    /** 用户在任务里要求写下的(不是从办成的任务里学来的)。 */
    val userCreated: Boolean = false,
    /** 从别人分享的全文导入的。 */
    val imported: Boolean = false,
    /** 别家标准格式、原样保存的导入技能。 */
    val standard: Boolean = false,
    /** 来源(如 `github.com/anthropics/skills · skills/pdf`)。 */
    val origin: String? = null,
    /** 导入时做过的修正码。 */
    val fixes: List<String> = emptyList(),
    /** 导入后在本机改过。 */
    val edited: Boolean = false,
    /** SKILL.md 之外的附件。 */
    val files: List<String> = emptyList(),
    /** 从链接导入,能查上游更新。 */
    val canUpdate: Boolean = false,
)
