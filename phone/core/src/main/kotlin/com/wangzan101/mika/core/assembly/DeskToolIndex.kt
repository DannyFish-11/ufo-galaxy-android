package com.wangzan101.mika.core.assembly

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.AgentTool

/**
 * 前台看得到的任务工具索引:一件任务能用的工具,按能力分组(顺序同 [allTools])。
 * 直接从工具声明现生成,工具的增删、改名、换说明自动跟上,不另手抄一份。
 *
 * 索引住在装配层:前台那边(core/frontdesk)按规矩不认识能力,只有这里同时认识几种能力。
 * 前台提示词 [com.wangzan101.mika.core.frontdesk.DeskPrompt.user] 由调用方把这段字传进去。
 *
 * 某一件任务手里的工具是开局按它自己的 [com.wangzan101.mika.core.tool.ToolDispatcher.definitions] 现算的,
 * 前台没有某一件任务,用的是声明处的全集 [allTools](也就是 definitions 的来源):这是「能做什么」,
 * 某件任务具体拿到哪几件由任务按自己的设置定。
 *
 * 每组只给入口工具(调用它就把整组带出来)一句短说明,其余只列名字:全部带说明要三四千 token,
 * 前台每次请求都带着不值当(见 #1092 的一两千 token)。入口的短说明取 `prompts/entries/<工具名>.md`
 * 的第一句,和后台任务收着那一组时看到的是同一份。
 *
 * 同一份工具表永远生成同样的字:系统提示词的前缀稳定,提示词缓存不受影响。
 */
object DeskToolIndex {
    /** 这段是知识,不是前台能调的工具;标题把这一点再说一次。 */
    private const val HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"

    /** 一句说明最多这么长;入口的短说明都很短,这里防以后写长。 */
    private const val MAX_LINE_CHARS = 300

    /**
     * 各能力在索引里的说法。新加能力时测试会指出漏了哪个;漏了也会退回能力 id,不会没有标题。
     * 能力 id 见各能力的常量(手机、网页、沙箱……),核心自己的工具没有能力 id(null)。
     */
    private val LABELS: Map<String?, String> = mapOf(
        null to "General (task basics: questions, memory, knowledge, web search, scheduling, Galaxy itself)",
        "phone" to "Phone (apps on the phone's virtual display)",
        "web" to "Web (Galaxy's built-in browser)",
        "sandbox" to "Linux sandbox (shell, files, scripts)",
        "audio" to "Audio (speech and sound files)",
        "transcribe" to "Transcription",
        "image" to "Images",
        "video" to "Video",
        "miniapp" to "Mini apps",
        "root" to "Root commands (rooted phones only)",
        "calls" to "Phone calls",
        "phonedata" to "Phone data (SMS, contacts, calendar, health, files)",
        "device_files" to "Device folders (folders the user granted)",
        "channel_owner" to "Owner chat push: WeChat / Telegram / Discord / Slack (only when the task is asked to send to the user)",
        "skydive" to "ChatGPT Skydive (hands phone-screen work to the user's ChatGPT Skydive; only when signed in)",
    )

    /** 整段索引;第一次用到时生成,之后逐字节一样。给别的模块用,所以是公开的。 */
    val text: String by lazy { render(allTools()) }

    /** 按 [tools] 现算(测试用别的工具表);分组按能力第一次出现的先后。 */
    internal fun render(tools: List<AgentTool>): String {
        val groups = LinkedHashMap<String?, MutableList<AgentTool>>()
        tools.forEach { groups.getOrPut(it.capability) { mutableListOf() } += it }
        return buildString {
            append(HEADING)
            groups.forEach { (capability, members) ->
                append("\n\n").append(label(capability)).append(':')
                members.forEach { tool ->
                    append("\n- ").append(tool.name)
                    entryLine(tool)?.let { append(" — ").append(it) }
                }
            }
        }
    }

    /** 测试核对每个能力都有说法。 */
    internal fun label(capability: String?): String = LABELS[capability] ?: capability ?: "Other"

    internal fun knownCapabilities(): Set<String?> = LABELS.keys

    /** 入口工具用它的短说明;其余工具只列名字。 */
    private fun entryLine(tool: AgentTool): String? =
        if (tool.entry == null) null else firstSentence(Prompts.entry(tool.name))

    /** 第一句;没有句号一类结尾时整段(仍不超过 [MAX_LINE_CHARS])。 */
    private fun firstSentence(text: String): String {
        val sentence = SENTENCE.find(text)?.groupValues?.get(1) ?: text
        val line = sentence.replace(WHITESPACE, " ").trim()
        if (line.length <= MAX_LINE_CHARS) return line
        val cut = line.takeWhole(MAX_LINE_CHARS)
        return cut.substringBeforeLast(' ', cut).trimEnd() + "…"
    }

    /** 句号、问号、叹号后面是空白或结尾;小数、路径里的点不算。 */
    private val SENTENCE = Regex("""^(.+?[.!?])(?:\s|$)""", RegexOption.DOT_MATCHES_ALL)
    private val WHITESPACE = Regex("""\s+""")
}
