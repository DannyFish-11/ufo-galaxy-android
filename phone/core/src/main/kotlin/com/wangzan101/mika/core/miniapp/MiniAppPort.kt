package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * 开局索引里的一个小应用（设计稿 §10.2）：[tables] 是各表行数，[foreign] 为 true 时说明是别人写的（导入、目录）。
 */
data class IndexApp(
    val id: String,
    val name: String,
    val forMika: String,
    val tables: Map<String, Int>,
    val usedMs: Long,
    val updatedMs: Long,
    val foreign: Boolean,
)

/**
 * 端口自己办不了、要宿主（App）办的事。核心只认这个接口，App 侧实现；测试里用假的。
 */
interface MiniAppHost {
    /** 这台手机能不能跑脚本动作（沙箱装好、是 arm64）。 */
    fun scriptsAvailable(): Boolean

    /** 把 [goal] 派给 Mika 当一个用户在场的任务；返回「已派出」的说明。 */
    suspend fun askMika(appId: String, goal: String): String

    /** 调一次轻量模型（没配用主模型）；返回模型原文。 */
    suspend fun ai(appId: String, prompt: String): String

    /**
     * [ai] 可以多久没有任何进展（发请求、收到回复、流里来数据）：这次要用的模型一次请求的读超时（用户可为慢速本地推理调大）
     * 加 [AI_QUIET_MARGIN_MS]。端口只截一直没动静的调用；在动的（重试、换密钥、组里转移、流式出字）不截，所以以前能答完的照样答完。
     * 默认按模型请求默认的读超时（120 秒）算。
     */
    fun aiQuietMs(appId: String): Long = DEFAULT_AI_QUIET_MS

    companion object {
        const val AI_QUIET_MARGIN_MS = 30_000L
        const val DEFAULT_AI_QUIET_MS = 120_000L + AI_QUIET_MARGIN_MS
    }

    /** 在这个小应用的沙箱工作区里跑 [file]，[input] 是输入 JSON；返回标准输出全文，失败抛异常。 */
    suspend fun script(appId: String, file: File, input: String): String
}

/**
 * 页面经桥发起的调用（设计稿 §8.3）。页面脚本想调就调：一打开就调、循环调、定时调都行，
 * 所以交给模型的活由端口按这一条看用户是不是真在场（§6：ask_mika 是「用户在场」的派活）。
 */
fun interface PageCaller {
    /**
     * 用户刚真的点过这个页面（原生收到的触摸、按键、无障碍点击，页面脚本造不出来）：有就拿走这一次并返回 true，
     * 同一下点按只放行一次派活；没有返回 false。
     */
    fun takeTouch(): Boolean
}

/**
 * 所有调用方（模型工具、界面的桥、MCP、数据来源）用小应用都经这里。
 * 找不到小应用时：读的返回 null，动作返回 `Rejected("no_app", …)`。
 */
interface MiniAppPort {
    /** 全部小应用，每个一项（开局索引、列表）。 */
    fun list(): List<IndexApp>

    /** 小应用的「名片」（[MiniAppCard]）；没有这个小应用为 null。 */
    fun card(id: String): String?

    /** 当前版本里一个文件的全文（含 app.json）；没有为 null。 */
    fun file(id: String, path: String): String?

    /**
     * 跑一个声明的 query/aggregate 动作（[action]），或一条只读 SQL（[sql]），二选一。
     * [forModel] 时最多 50 行，否则 1,000 行；[ActionResult.Rows.total] 是不截断时的行数。
     * 用 [sql] 时 [params] 只能是空的，或 `{"args":[…]}` 依次填 SQL 里的 `?`。
     */
    fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult

    /**
     * 跑一个声明的动作；写入的来源记 [source]。ask_mika、ai、script 也在这里办完；
     * [allowAsk] 为 false（调用方就是 Mika）时 ask_mika 被拒。
     * [page] 不为 null 表示是页面发起的（界面的桥）：ask_mika 要用户刚点过页面（不然 `needs_gesture`），
     * ai 同一个小应用同时只跑一个（不然 `busy`）。别的调用方给 null。
     */
    suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller? = null): ActionResult

    /** 按撤销编号撤销一批。 */
    fun undo(id: String, batch: Long, source: String): ActionResult

    /**
     * 插入了 [table] 里第 [row] 行的那一批（变化记录里最新的一次插入，撤销放回的也算）；
     * 界面上按行「撤销这条」靠它找撤销编号。变化记录里没有（超过 30 天被清掉、行是迁移带来的）或没有这个小应用为 null。
     */
    fun batchOf(id: String, table: String, row: Long): Long?

    /** 新建或存新版本（设计稿 §11）。 */
    suspend fun save(req: SaveRequest): SaveOutcome

    /** 绑定了这个对话的小应用；绑了几个时取最近建立或最近绑上的。 */
    fun boundTo(conversationId: String): String?

    /** 一次任务里这个小应用出现的改进信号（设计稿 §11.5），交给起草建议的一方。 */
    fun signals(id: String, signals: Set<String>)
}
