package com.wangzan101.mika.core.learn.skills

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 导入的技能从哪儿来(存在 meta.json 的 `origin` 里):来源地址、分支或标签、commit、技能在来源里的路径、
 * 导入时的整棵目录指纹([SkillTree.hash])、许可、导入时做过的修正。以后查上游更新、在界面上写明来源都靠它。
 */
@Serializable
data class SkillOrigin(
    /** [KIND_GITHUB]、[KIND_URL]、[KIND_FILE]、[KIND_FOLDER]、[KIND_PASTE]、[KIND_SHARE]、[KIND_MARKET]、[KIND_CHAT]。 */
    val kind: String,
    /** 来源地址:GitHub 仓库地址、下载链接、文件名。 */
    val url: String? = null,
    val ref: String? = null,
    val commit: String? = null,
    /** 技能目录在来源里的路径(根目录为空)。 */
    val path: String? = null,
    val importedAt: Long = 0,
    val treeHash: String? = null,
    val license: String? = null,
    /** 导入时做过的修正([SkillDiscovery] 的修正码)。 */
    val adapters: List<String> = emptyList(),
    /** [FORMAT_STANDARD]:别家的标准技能,原样保存、读取时加附注;[FORMAT_MIKA]:本来就是 Mika 的格式。 */
    val format: String = FORMAT_STANDARD,
    /** 导入后用户在本机改过。 */
    val edited: Boolean = false,
    /** 来源里另写的显示名(Codex `agents/openai.yaml` 的 interface.display_name)。 */
    val display: String? = null,
    /** 原文标了只能手动调用(Claude `disable-model-invocation`、Codex `allow_implicit_invocation: false`):不进开局索引。 */
    val manualOnly: Boolean = false,
    /** 声明要用的 MCP 服务器。 */
    val mcp: List<String> = emptyList(),
) {
    val standard: Boolean get() = format == FORMAT_STANDARD

    /** 给人看的一行来源,如 `github.com/anthropics/skills · skills/pdf`。 */
    fun label(): String {
        val where = url?.removePrefix("https://")?.removePrefix("http://")?.removeSuffix(".git")?.trimEnd('/') ?: kind
        return listOfNotNull(where, path?.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val KIND_GITHUB = "github"
        const val KIND_URL = "url"
        const val KIND_FILE = "file"
        const val KIND_FOLDER = "folder"
        const val KIND_PASTE = "paste"
        const val KIND_SHARE = "share"
        const val KIND_MARKET = "market"
        const val KIND_CHAT = "chat"
        const val FORMAT_STANDARD = "standard"
        const val FORMAT_MIKA = "mika"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun decode(text: String): SkillOrigin? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}
