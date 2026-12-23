package com.wangzan101.mika.core.learn.skills

import com.wangzan101.mika.core.learn.memory.SensitiveFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest

/** 一棵文件树:相对路径(`/` 分隔,不以 `/` 开头)→ 内容。 */
object SkillTree {
    /** 每份技能的上限,和 `npx skills` 一致。 */
    const val MAX_BYTES = 10L shl 20
    const val MAX_FILES = 1000

    /** 整棵目录的指纹:按路径排序,路径、长度、内容依次进 SHA-256。 */
    fun hash(files: Map<String, ByteArray>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for ((rel, bytes) in files.toSortedMap()) {
            md.update(rel.toByteArray(Charsets.UTF_8)); md.update(0)
            md.update(bytes.size.toString().toByteArray()); md.update(0)
            md.update(bytes)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 路径安全:相对、没有 `..`、没有空段、不是隐藏的版本库目录。 */
    fun safe(rel: String): Boolean =
        rel.isNotEmpty() && !rel.startsWith("/") && '\\' !in rel && '\u0000' !in rel &&
            rel.split('/').none { it.isEmpty() || it == "." || it == ".." } && !rel.startsWith(".git/")
}

/** 导入时找到的一份技能,预览、加入都用它。[files] 是技能目录里除 SKILL.md 之外的文件(相对技能目录)。 */
data class ImportCandidate(
    /** 规范化后的名字(也是存放目录名)。 */
    val name: String,
    /** 原文写的名字(规范化前)。 */
    val originalName: String?,
    /** 技能在来源树里的位置:目录,或单文件技能的文件路径;根目录为空串。 */
    val path: String,
    /** 原样的主文件内容,存成 SKILL.md。 */
    val markdown: String,
    val files: Map<String, ByteArray>,
    val meta: SkillMeta,
    /** 修正码:导入时按规则补、改了什么(原文不动的补法也记)。 */
    val fixes: List<String>,
    /** 提示码:不拦,只给用户看(敏感内容、正文很长、要 MCP……)。 */
    val warnings: List<String>,
    /** 标准写法(目录里有 SKILL.md);false 是命令、规则、README 这类适配来的。 */
    val standard: Boolean,
    /** 太大或没有正文,不能加入。 */
    val blocked: String? = null,
    /** Codex `agents/openai.yaml` 里写的显示名、是否只能手动调用、MCP 依赖。 */
    val codexDisplay: String? = null,
    val codexManualOnly: Boolean = false,
    val codexMcp: List<String> = emptyList(),
) {
    val display: String get() = meta.display ?: codexDisplay ?: originalName?.takeIf { it != name } ?: name
    val manualOnly: Boolean get() = meta.manualOnly || codexManualOnly
    val mcp: List<String> get() = (meta.mcp + codexMcp).distinct()
    val totalBytes: Long get() = markdown.toByteArray().size.toLong() + files.values.sumOf { it.size.toLong() }
    /** 整份技能(SKILL.md + 附件)的指纹。 */
    val treeHash: String get() = SkillTree.hash(files + (SKILL_FILE to markdown.toByteArray(Charsets.UTF_8)))

    companion object { const val SKILL_FILE = "SKILL.md" }
}

/**
 * 从一棵文件树里找技能,规则照 `npx skills`(和生态一致):
 * 1. `.claude-plugin/marketplace.json` / `plugin.json` 声明的技能目录;
 * 2. 根目录的 SKILL.md;
 * 3. 约定目录(`skills/`、`.claude/skills/`、`.agents/skills/`……)往下最多 3 层,浅的遮住深的;
 * 4. 全树递归找 SKILL.md(不分大小写,跳过 node_modules、.git、测试样例);
 * 5. 还没有:非标准写法逐个适配(Claude 命令和子代理、Cursor `.mdc` 规则、带头部的平铺 md、只有 README 的仓库)。
 * 每份技能按 [build] 补名字、描述,修正码记在 [ImportCandidate.fixes]。
 */
object SkillDiscovery {
    private val CONVENTIONAL = listOf(
        "skills", "skills/.curated", "skills/.experimental", "skills/.system", ".claude/skills", ".agents/skills", ".codex/skills",
        ".github/skills", ".cursor/skills", ".opencode/skills", ".gemini/skills", ".windsurf/skills", ".roo/skills", ".cline/skills",
        ".goose/skills", ".kiro/skills", ".trae/skills", ".qwen/skills", ".continue/skills", ".augment/skills", ".amp/skills",
        "agent-skills", "claude-skills", "plugins", "src/skills", "public/skills", "examples/skills", "document-skills",
    )
    private val SKIP_DIRS = setOf("node_modules", ".git", "__pycache__", ".venv", "venv", "dist", "build", "target", "test-fixtures", "fixtures", "__tests__")
    private val NOT_SKILL_MD = setOf("readme.md", "license.md", "changelog.md", "contributing.md", "code_of_conduct.md", "security.md", "claude.md", "agents.md", "gemini.md")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * [focus] 是来源指定的子路径(GitHub `/tree/<ref>/<路径>`、`/blob/.../SKILL.md`),只在它下面找;
     * 指到一个文件时就是那一份。
     */
    fun discover(tree: Map<String, ByteArray>, focus: String = ""): List<ImportCandidate> {
        val all = tree.filterKeys(SkillTree::safe)
        val f = focus.trim('/')
        if (f.isNotEmpty() && f in all) {
            val dir = f.substringBeforeLast('/', "")
            return if (f.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true)) listOf(build(all, dir, f, standard = true, taken = emptySet()))
            else listOf(build(all, f, f, standard = false, taken = emptySet()))
        }
        val scoped = if (f.isEmpty()) all else all.filterKeys { it.startsWith("$f/") }.mapKeys { it.key.removePrefix("$f/") }
        val dirs = declared(scoped) ?: rootSkill(scoped) ?: conventional(scoped) ?: recursive(scoped)
        val candidates = if (dirs.isNotEmpty()) {
            dirs.map { d -> d to skillFileIn(scoped, d)!! }.let { found ->
                val taken = found.map { it.first }.toSet()
                found.map { (d, file) -> build(scoped, d, file, standard = true, taken = taken, rootName = f.substringAfterLast('/')) }
            }
        } else nonStandard(scoped)
        val prefix = if (f.isEmpty()) "" else "$f/"
        return unique(candidates.map { it.copy(path = (prefix + it.path).trimEnd('/')) })
    }

    /** 同一次导入里重名的加序号。 */
    private fun unique(list: List<ImportCandidate>): List<ImportCandidate> {
        val seen = HashMap<String, Int>()
        return list.map { c ->
            val n = seen.merge(c.name, 1, Int::plus)!!
            if (n == 1) c else c.copy(name = "${c.name.take(60)}-$n", fixes = c.fixes + "name_deduplicated")
        }
    }

    private fun skillFileIn(tree: Map<String, ByteArray>, dir: String): String? {
        val p = if (dir.isEmpty()) "" else "$dir/"
        return tree.keys.firstOrNull { it.startsWith(p) && it.removePrefix(p).equals(ImportCandidate.SKILL_FILE, true) }
    }

    private fun hasSkill(tree: Map<String, ByteArray>, dir: String) = skillFileIn(tree, dir) != null

    private fun declared(tree: Map<String, ByteArray>): List<String>? {
        val dirs = linkedSetOf<String>()
        // 去掉空段和 `.` 段:`./`、`.` 是根目录,`./plugins/x/` 是 `plugins/x`
        fun norm(p: String) = p.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        fun addSkillsOf(root: String, skills: kotlinx.serialization.json.JsonElement?) {
            val base = norm(root)
            val listed = when (skills) {
                is JsonPrimitive -> listOfNotNull(skills.contentOrNull)
                is JsonArray -> skills.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                else -> emptyList()
            }
            val roots = listed.ifEmpty { listOf("skills") }.map { s -> listOf(base, norm(s)).filter { it.isNotEmpty() }.joinToString("/") }
            for (r in roots) {
                if (hasSkill(tree, r)) dirs += r else dirs += within(tree, r, 2)
            }
        }
        tree[".claude-plugin/marketplace.json"]?.let { bytes ->
            val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            (doc?.get("plugins") as? JsonArray)?.forEach { p ->
                val o = p as? JsonObject ?: return@forEach
                val src = when (val s = o["source"]) {
                    is JsonPrimitive -> s.contentOrNull
                    is JsonObject -> (s["path"] as? JsonPrimitive)?.contentOrNull
                    else -> null
                } ?: ""
                if (src.startsWith("http") || src.contains("github.com")) return@forEach
                addSkillsOf(src, o["skills"])
            }
        }
        tree[".claude-plugin/plugin.json"]?.let { bytes ->
            val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            addSkillsOf("", doc?.get("skills"))
        }
        return dirs.filter { hasSkill(tree, it) }.takeIf { it.isNotEmpty() }
    }

    private fun rootSkill(tree: Map<String, ByteArray>): List<String>? = if (hasSkill(tree, "")) listOf("") else null

    private fun conventional(tree: Map<String, ByteArray>): List<String>? =
        CONVENTIONAL.flatMap { within(tree, it, 3) }.distinct().let(::shadow).takeIf { it.isNotEmpty() }

    private fun recursive(tree: Map<String, ByteArray>): List<String> =
        tree.keys.filter { it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) }
            .map { it.substringBeforeLast('/', "") }
            .filter { d -> d.split('/').none { it in SKIP_DIRS } }
            .let(::shadow)

    /** [root] 下最多 [depth] 层里有 SKILL.md 的目录。 */
    private fun within(tree: Map<String, ByteArray>, root: String, depth: Int): List<String> {
        val p = if (root.isEmpty()) "" else "$root/"
        return tree.keys.filter { it.startsWith(p) && it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) }
            .map { it.substringBeforeLast('/', "") }
            .filter { d -> d.removePrefix(p).split('/').size <= depth && d != root && d.split('/').none { it in SKIP_DIRS } }
            .let(::shadow)
    }

    /** 浅的遮住深的:一个技能目录里面再嵌的 SKILL.md 算它的附件。 */
    private fun shadow(dirs: List<String>): List<String> = dirs.sortedBy { it.count { c -> c == '/' } }.fold(mutableListOf()) { acc, d ->
        if (acc.none { a -> a.isEmpty() || d.startsWith("$a/") }) acc += d
        acc
    }

    /** 没有 SKILL.md 时:带头部(有 description 或 name)的 md / mdc 各算一份;都没有时用 README。 */
    private fun nonStandard(tree: Map<String, ByteArray>): List<ImportCandidate> {
        val mds = tree.keys.filter { k ->
            val n = k.substringAfterLast('/').lowercase()
            (n.endsWith(".md") || n.endsWith(".mdc") || n.endsWith(".markdown")) && n !in NOT_SKILL_MD &&
                k.split('/').dropLast(1).none { it in SKIP_DIRS }
        }
        val withHeader = mds.filter { k ->
            val meta = SkillYaml.parse(tree[k]!!.decodeToString())
            meta.hadHeader && (meta.fields.containsKey("description") || meta.fields.containsKey("name"))
        }
        val picked = withHeader.ifEmpty {
            val readme = tree.keys.filter { it.substringAfterLast('/').equals("README.md", true) }.minByOrNull { it.count { c -> c == '/' } }
            listOfNotNull(readme ?: mds.singleOrNull())
        }
        return picked.map { file -> build(tree, file, file, standard = false, taken = emptySet()) }
    }

    /**
     * 一份技能:[dir] 是技能目录(单文件技能为文件路径本身,这时没有附件),[file] 是主文件。
     * [taken] 是同一次找到的其他技能目录:嵌在本目录里的那些不算本技能的附件。
     * [rootName] 是 [dir] 为空时的目录名(来源指到的那个目录;整个来源的根目录没有名字,为空串)。
     */
    private fun build(tree: Map<String, ByteArray>, dir: String, file: String, standard: Boolean, taken: Set<String>, rootName: String = ""): ImportCandidate {
        val fixes = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val single = dir == file
        val text = tree[file]!!.decodeToString().removePrefix("﻿")
        if (text.contains('\r')) fixes += "line_endings"
        val markdown = text.replace("\r\n", "\n").replace('\r', '\n')
        val meta = SkillMeta.of(markdown)
        val p = if (dir.isEmpty()) "" else "$dir/"
        val others = taken.filter { it != dir && (dir.isEmpty() || it.startsWith(p)) }
        val files = if (single) emptyMap() else tree.filterKeys { k ->
            k.startsWith(p) && k != file && others.none { o -> k.startsWith("$o/") }
        }.mapKeys { it.key.removePrefix(p) }
        if (!single && file.substringAfterLast('/') != ImportCandidate.SKILL_FILE) fixes += "skill_file_renamed"
        // 名字:原文的 name → 目录名(单文件为文件名)→ skill-<短指纹>
        val base = (if (single) file.substringAfterLast('/').substringBeforeLast('.') else dir.ifEmpty { rootName }.substringAfterLast('/'))
        val original = meta.name
        val fromName = original?.let(::normalizeName)?.takeIf { it.isNotEmpty() }
        val name = fromName ?: normalizeName(base).takeIf { it.isNotEmpty() && !it.equals("readme", true) }
            ?: "skill-" + SkillTree.hash(mapOf("" to markdown.toByteArray())).take(8)
        when {
            original == null -> fixes += "name_from_path"
            fromName == null -> fixes += "name_from_path"
            fromName != original -> fixes += "name_normalized"
        }
        if (!meta.hadHeader) fixes += "no_header"
        if (meta.lenient) fixes += "yaml_lenient"
        if (SkillYaml.text(meta.fields, "description") == null) fixes += if (SkillYaml.text(meta.fields, "summary", "desc") != null) "field_alias" else "description_from_body"
        if (SkillYaml.text(meta.fields, "title", "display_name", "displayName") != null) fixes += "field_alias"
        if (meta.whenToUse != null) fixes += "when_to_use_joined"
        val kind = sourceKind(file, single)
        kind?.let { fixes += it }
        if (meta.description.length > 1024) warnings += "description_long"
        if (meta.body.lines().size > 500) warnings += "body_long"
        if (SensitiveFilter.hit(markdown) != null) warnings += "sensitive"
        if (meta.mcp.isNotEmpty()) warnings += "needs_mcp"
        // Codex:agents/openai.yaml 写的显示名、能不能自动调用、MCP 依赖
        val openai = files["agents/openai.yaml"]?.decodeToString()?.let { SkillYaml.parse("---\n$it\n---\n").fields }.orEmpty()
        val iface = SkillYaml.map(openai, "interface")
        val policy = SkillYaml.map(openai, "policy")
        val deps = (SkillYaml.map(openai, "dependencies")["tools"] as? List<*>).orEmpty().mapNotNull { t ->
            @Suppress("UNCHECKED_CAST") (t as? Map<String, Any?>)?.let { m -> if (SkillYaml.text(m, "type") == "mcp") SkillYaml.text(m, "value", "name") else null }
        }
        if (openai.isNotEmpty()) fixes += "codex_metadata"
        val bytes = markdown.toByteArray().size.toLong() + files.values.sumOf { it.size.toLong() }
        val blocked = when {
            meta.body.isBlank() && meta.description.isBlank() -> "empty"
            bytes > SkillTree.MAX_BYTES -> "too_large"
            files.size + 1 > SkillTree.MAX_FILES -> "too_many_files"
            else -> null
        }
        return ImportCandidate(
            name = name, originalName = original, path = if (single) file else dir, markdown = markdown, files = files, meta = meta,
            fixes = fixes.distinct(), warnings = warnings.distinct(), standard = standard, blocked = blocked,
            codexDisplay = SkillYaml.text(iface, "display_name"),
            codexManualOnly = SkillYaml.flag(policy, "allow_implicit_invocation") == false,
            codexMcp = deps,
        )
    }

    /** 非标准来源的种类(修正码)。 */
    private fun sourceKind(file: String, single: Boolean): String? {
        if (!single) return null
        val lower = file.lowercase()
        return when {
            lower.endsWith(".mdc") -> "cursor_rule"
            "/commands/" in "/$lower" -> "claude_command"
            "/agents/" in "/$lower" -> "claude_agent"
            lower.substringAfterLast('/') == "readme.md" -> "readme_main"
            lower.substringAfterLast('/') == "skill.md" -> null
            else -> "single_markdown"
        }
    }

    /** 小写字母、数字、连字符;不含 ASCII 字母数字的(中文名)为空串,由调用方退到目录名。 */
    fun normalizeName(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(64).trim('-')
}
