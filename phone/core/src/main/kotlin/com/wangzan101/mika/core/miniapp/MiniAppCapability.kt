package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ToolContext

/** 小应用能力（设计稿 §10.1）：一组固定的工具，不随小应用的数量变；没有端口时不装。 */
const val MINIAPP = "miniapp"

/**
 * 一个任务的小应用能力。工具只经 [port]；[spec] 给出运行编号、对话、只读与 [RunSpec.miniappScope]。
 * [mentioned] 判断这次的话里有没有提到某个小应用的名字（开局是否展开这一组）。
 */
internal class MiniAppCapability(
    val port: MiniAppPort,
    val spec: RunSpec,
    private val mentioned: (String) -> Boolean,
) : Capability {
    // 小应用 id → 这次任务里出现的改进信号（设计稿 §11.5），任务结束时交给端口
    private val signals = LinkedHashMap<String, MutableSet<String>>()

    /** 工具记下一个改进信号：`rejected_params`（参数被拒）、`raw_sql`（用了只读 SQL）。 */
    @Synchronized fun note(id: String, signal: String) {
        signals.getOrPut(id) { linkedSetOf() } += signal
    }

    @Synchronized private fun drain(): Map<String, Set<String>> = signals.mapValues { it.value.toSet() }.also { signals.clear() }

    // 要删数据的保存被拒（miniapp_needs_confirm）之后用户答过话没有（设计稿 §11.3：模型用 ask_user 问过用户，才带
    // confirmDestructive 重存）。拒过、之后用户答过，这一次 confirmDestructive 才算数；算过一次就清掉，下一次删数据再问
    private var lossRefused = false
    private var answeredSinceRefusal = false

    /** 一次要删数据的保存被拒了：之后用户答过话，confirmDestructive 才算数。 */
    @Synchronized fun lossRefused() {
        lossRefused = true
        answeredSinceRefusal = false
    }

    /** confirmDestructive 这次算不算数：上一次要删数据的保存被拒之后，用户答过话。 */
    @Synchronized fun lossAgreed(): Boolean = lossRefused && answeredSinceRefusal

    /** 用户同意的那次删数据存成了：同意只用一次，下一次删数据再问。 */
    @Synchronized fun lossSaved() {
        lossRefused = false
        answeredSinceRefusal = false
    }

    /**
     * 这次任务写进小应用的行记在谁名下（`_source`）：为数据来源跑的记 `feed:<数据来源 id>`，和通知类数据来源直接写的一样，
     * 列表里显示「自动记的」；别的记 `mika:<运行编号>`。
     */
    val writer: String get() = spec.miniappFeed?.takeIf { spec.miniappScope != null }?.let { "feed:$it" } ?: "mika:${spec.id.value}"

    /**
     * 数据来源的 Run：目标里的固定收尾（英文、带小应用 id）不是用户的话，回复语言只按数据来源自己写的 goal 定。
     * 页面派的活（ask_mika）填进目标的值由 [com.wangzan101.mika.core.agent.UserWords] 统一去掉，这里不用管。
     */
    override fun userWords(text: String): String = if (spec.miniappScope != null) Feeds.ownGoal(text) else text

    /** 用户答过话（回答了 ask_user 一类的追问）。 */
    override fun onUserAnswered(ctx: ToolContext) {
        synchronized(this) { if (lossRefused) answeredSinceRefusal = true }
    }

    // 小应用 id → 名字、是不是别人写的：写入结果要说写进了哪个小应用，别人写的要套不可信标记；
    // 不必每次都列一遍（列表会数各表行数）
    private val known = HashMap<String, IndexApp>()

    /** 列过一遍时顺手记下。 */
    @Synchronized fun remember(apps: List<IndexApp>) {
        apps.forEach { known[it.id] = it }
    }

    /** 本任务里没见过时重新列一遍。 */
    @Synchronized private fun known(id: String): IndexApp? = known[id] ?: run {
        remember(port.list())
        known[id]
    }

    /** 小应用的名字；还没有就用 id。 */
    fun nameOf(id: String): String = known(id)?.name ?: id

    /**
     * 导入、目录来的小应用：它的说明、forMika、文件都是别人写的（设计稿 §4）。
     * 重新列过还查不到出处的，当别人写的：宁可多套一层标记，不把别人的话当自己的给。
     */
    fun foreign(id: String): Boolean = known(id)?.foreign ?: true

    /** 存过之后名字可能变了：记下新的；出处照存下来的那一条（[foreign]），不猜。 */
    @Synchronized fun named(id: String, name: String, foreign: Boolean) {
        known[id] = known[id]?.copy(name = name, foreign = foreign) ?: IndexApp(id, name, "", emptyMap(), 0, 0, foreign)
    }

    override val id = MINIAPP
    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = MiniAppGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(MINIAPP))) else emptyList()

    /** 开局就展开：数据来源的 Run、绑定了小应用的对话、这次的话提到了某个小应用的名字（设计稿 §10.1）。 */
    override fun preload(task: String): Boolean =
        spec.miniappScope != null || runCatching { port.boundTo(spec.threadId) != null || port.list().also(::remember).any { mentioned(it.name) } }.getOrDefault(false)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    /** 只有用户在场的任务（界面、渠道、MCP）才起草改进建议（设计稿 §11.5、§10.2）。 */
    override fun onTaskEnd(ctx: ToolContext) {
        val found = drain()
        if (spec.provenance.origin !in USER_PRESENT) return
        found.forEach { (app, s) -> runCatching { port.signals(app, s) } }
    }

    companion object {
        val KEY = CapabilityKey<MiniAppCapability>(MINIAPP)

        /** 用户在场的来源（设计稿 §10.2）：触发器（数据来源、定时）和子任务不算。 */
        val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)
    }
}
