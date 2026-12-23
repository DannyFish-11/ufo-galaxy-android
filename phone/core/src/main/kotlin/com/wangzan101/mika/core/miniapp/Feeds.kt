package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.nextCalendarAt
import com.wangzan101.mika.core.trigger.normalizedCalendarTimes
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId

/**
 * 一条通知命中的一条数据来源：[params] 是 fill 加上正则取到的值；[complete] 为真时 then 动作的必填参数都有了。
 * [missing] 是 insert 收的列里还没有值、也没有缺省值的（必填、选填都算）：写了 ai 时由轻量模型补，不然写进去永远是空的。
 */
data class NoticeHit(val feed: FeedDecl, val params: JsonObject, val complete: Boolean, val missing: List<String> = emptyList())

/**
 * 数据来源的核心规则（设计稿 §9）：定时、网页条件变成一条普通计划（[trigger]），由无人在场的 Run 去办 [goal]；
 * 通知按包名和正则挑出数据来源、取参数（[matchNotice]），正则没取全时用轻量模型抽（[extractPrompt]、[parseExtract]）。
 * 排计划、监听通知、真正写入在 App 那边。
 */
object Feeds {
    // 算固定收尾时占位用的记号，不会出现在模板里
    private const val MARK = "\u0000"

    /**
     * 开启一条定时或网页条件数据来源时排的计划：goal 用 [goal] 拼好，来源记成用户（开关是用户拨的），
     * 带上所属小应用 [appId] 和数据来源 id。计划页「属于 <名字>」由 App 按 miniappId 现查名字，改名后也对，所以这里不存名字。
     *
     * 定时：写了 dailyAt 就按 [zone] 的当地钟点重复（weekdays 限定星期几，空为每天），否则按 everyMinutes 的间隔，
     * 第一次在 [nowMs] 一个间隔之后；两样都写时以 dailyAt 为准（计划只能是一种重复）。
     * 网页条件：按 everyMinutes 的间隔检查 condition，每次满足都去办（[ConditionNotify.EachTimeMet]），每次都是一个新值。
     * 通知类不排计划，传进来抛 IllegalArgumentException。
     */
    fun trigger(appId: String, feed: FeedDecl, threadId: String, id: String, nowMs: Long, zone: ZoneId): TriggerDefinition {
        val base = TriggerDefinition(id = id, threadId = threadId, goal = goal(appId, feed), nextAtMs = nowMs,
            source = TriggerSource.User, miniappId = appId, miniappFeed = feed.id)
        feed.on.schedule?.let { s ->
            if (s.dailyAt.isNotEmpty()) {
                val clocks = normalizedCalendarTimes(s.dailyAt)
                val days = s.weekdays.distinct().sorted()
                return base.copy(
                    nextAtMs = nextCalendarAt(clocks, zone.id, days, nowMs),
                    calendarTime = clocks.first(),
                    calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty(),
                    calendarZone = zone.id,
                    calendarDays = days,
                )
            }
            val interval = requireNotNull(s.everyMinutes) { "feed ${feed.id}: schedule needs everyMinutes or dailyAt" } * 60_000L
            return base.copy(nextAtMs = nowMs + interval, intervalMs = interval)
        }
        feed.on.webCheck?.let { w ->
            val interval = w.everyMinutes * 60_000L
            return base.copy(nextAtMs = nowMs + interval, intervalMs = interval, conditionGoal = w.condition,
                notifyWhen = ConditionNotify.EachTimeMet)
        }
        throw IllegalArgumentException("feed ${feed.id}: only schedule and webCheck feeds become plans")
    }

    /**
     * 无人在场的 Run 要办的目标：数据来源写的 goal 加一句固定的收尾（`miniapp.feed_goal`），
     * 说取到后经 miniapp_run 调 [appId] 的 then 动作写入，取不到就说明原因、不写。
     */
    fun goal(appId: String, feed: FeedDecl): String {
        val own = requireNotNull(feed.goal?.takeIf { it.isNotBlank() }) { "feed ${feed.id} has no goal" }
        return Feedback.format("miniapp.feed_goal", "goal" to own, "id" to appId, "then" to feed.then)
    }

    /**
     * 数据来源自己写的 goal：去掉 [goal] 加上的固定收尾（`miniapp.feed_goal`，英文、带小应用 id，不是用户的话）；
     * 没有这段收尾的原样返回。收尾的开头按模板现算（三个占位换成记号，取第一、二个记号之间那段），模板改了也跟着变。
     */
    fun ownGoal(text: String): String {
        val ending = Feedback.format("miniapp.feed_goal", "goal" to MARK, "id" to MARK, "then" to MARK)
            .split(MARK).getOrNull(1)?.takeIf { it.isNotBlank() } ?: return text
        return if (ending in text) text.substringBeforeLast(ending) else text
    }

    /**
     * 数据来源的 Run 在对话、通知里给人看的那句：[manifest] 里哪条数据来源的 [goal] 正是 [text]，就用它的名字；
     * 找不到（清单读不到、已经没有这条、名字空白）就用它自己写的 goal（[ownGoal]）。[text] 不是数据来源的目标时为 null，照旧显示原文。
     */
    fun runTitle(appId: String, manifest: MiniAppManifest?, text: String): String? {
        manifest?.feeds?.firstOrNull { f -> runCatching { goal(appId, f) }.getOrNull() == text }
            ?.title?.takeIf { it.isNotBlank() }?.let { return it }
        return ownGoal(text).takeIf { it != text && it.isNotBlank() }
    }

    /**
     * 计划页给人看的标题：排这条计划的数据来源自己的名字（[FeedDecl.title]）。计划存的 goal 是给无人在场的 Run 的，
     * 带着 `miniapp.feed_goal` 的固定收尾和小应用 id，不给人看；「属于 <名字>」计划页另外标。
     * 不是数据来源的计划、[manifest] 读不到、清单里已经没有这条数据来源（或名字空白）时为 null，由调用方照旧显示 goal。
     */
    fun planTitle(plan: TriggerDefinition, manifest: MiniAppManifest?): String? {
        val feedId = plan.miniappFeed ?: return null
        if (plan.miniappId == null) return null
        return manifest?.feeds?.firstOrNull { it.id == feedId }?.title?.takeIf { it.isNotBlank() }
    }

    /**
     * 一条通知（包名 [pkg]、正文 [text]）命中了 [manifest] 里哪些通知类数据来源；只看带 notification 的那几条，
     * 开没开（[FeedState.enabled]）由调用方先筛，这里不管。
     *
     * 包名：用户绑定的 [FeedState.apps] 优先（清单里的 apps 是绑定项，导出时清空），没绑定时用清单写的 apps，两边都空就所有包都算。
     * 正文：match 按 Kotlin 正则找第一处匹配（不要求整段匹配），没匹配上就不算命中。
     * 参数：先放 fill（缺省值和固定值），再用正则命名组取到的值（都是字符串）盖上去；没参与匹配的组不盖。
     * 只有 then 动作收的列才取，别的命名组只用来定位（如卡号尾号），不进参数。
     * [NoticeHit.complete]：then 动作的必填参数都在、且不是 null 或空白；[NoticeHit.missing]：还缺的列（见 [gaps]）。
     */
    fun matchNotice(feeds: List<Pair<FeedDecl, FeedState>>, pkg: String, text: String, manifest: MiniAppManifest): List<NoticeHit> =
        feeds.mapNotNull { (feed, state) ->
            val on = feed.on.notification ?: return@mapNotNull null
            val apps = state.apps.ifEmpty { on.apps }
            if (apps.isNotEmpty() && pkg !in apps) return@mapNotNull null
            // 清单检查已拒掉写坏的正则；万一漏进来也只当没命中
            val match = runCatching { Regex(on.match) }.getOrNull()?.find(text) ?: return@mapNotNull null
            val action = manifest.actions[feed.then]
            val accepted = action?.let { acceptedColumns(it, manifest) }.orEmpty().toSet()
            val params = LinkedHashMap<String, JsonElement>(feed.fill)
            // 只收 then 动作收的列：`尾号(?<card>\d{4})` 这类帮着定位的组不是参数，交给动作会被当成未知参数整次拒掉。
            // 组名是从正则原文里扫出来的，字符类里的 `(?<x>` 这类扫错的名字取不到，跳过
            groupNames(on.match).filter { it in accepted }.forEach { name ->
                runCatching { match.groups[name] }.getOrNull()?.let { params[name] = JsonPrimitive(it.value) }
            }
            val required = action?.let { requiredParams(it, manifest) }
            NoticeHit(feed, JsonObject(params), required != null && required.all { present(params[it]) }, action?.let { gaps(it, manifest, params) }.orEmpty())
        }

    /**
     * 正则没取全时给轻量模型的提示（`roles/miniapp_extract.md`）：列出 then 动作 [action] 收的参数、各自的列类型、哪些必填，
     * 通知正文 [text] 包在 `<untrusted source="notification">` 里，要求只输出一个 JSON 对象。
     */
    fun extractPrompt(action: ActionDecl, manifest: MiniAppManifest, text: String): String {
        val table = action.table?.let { manifest.tables[it] }
        val required = requiredParams(action, manifest).toSet()
        val fields = acceptedColumns(action, manifest).joinToString("\n") { col ->
            val d = table?.columns?.get(col)
            val type = when {
                d == null -> "text"
                d.type == ColType.enum -> "enum: " + d.values.joinToString(" | ")
                else -> d.type.name
            }
            "- $col${if (col in required) "*" else ""} ($type)"
        }
        return Prompts.fill(Prompts.role("miniapp_extract"), mapOf("fields" to fields, "notice" to Untrusted.wrap(text, "notification")))
    }

    /** 轻量模型回复里第一个 JSON 对象（可能包在说明或代码块里）；没有为 null。 */
    fun parseExtract(reply: String): JsonObject? = firstJsonObject(reply)

    /**
     * 用轻量模型抽到的 [extracted] 补 [hit] 缺的参数，重算 [NoticeHit.complete] 和 [NoticeHit.missing]：只补还没有（或是 null、空白）的，
     * 正则取到的和 fill 不被盖；只收 then 动作收的列，模型多给的键丢掉（交给动作会被当成未知参数整次拒掉）。
     */
    fun fillExtracted(hit: NoticeHit, extracted: JsonObject, manifest: MiniAppManifest): NoticeHit {
        val action = manifest.actions[hit.feed.then] ?: return hit
        val accepted = acceptedColumns(action, manifest).toSet()
        val params = LinkedHashMap<String, JsonElement>(hit.params)
        extracted.forEach { (k, v) -> if (k in accepted && !present(params[k]) && present(v)) params[k] = v }
        return hit.copy(
            params = JsonObject(params),
            complete = requiredParams(action, manifest).all { present(params[it]) },
            missing = gaps(action, manifest, params),
        )
    }

    /**
     * 还缺的列：insert 收的列里没有值、也没有缺省值的。update 不算（不给的列就是不改），delete 只要 `_id`，
     * 这两种只看 [NoticeHit.complete]。
     */
    private fun gaps(action: ActionDecl, manifest: MiniAppManifest, params: Map<String, JsonElement>): List<String> {
        if (action.kind != ActionKind.insert) return emptyList()
        val columns = action.table?.let { manifest.tables[it] }?.columns.orEmpty()
        return acceptedColumns(action, manifest).filter { col -> !present(params[col]) && columns[col]?.default == null }
    }

    /** 正则里的命名组 `(?<名字>`；Java 的组名只能是字母开头的字母数字。前面是反斜杠的 `\(` 是字面括号，不算。 */
    internal fun groupNames(pattern: String): List<String> = GROUP_NAME.findAll(pattern).map { it.groupValues[1] }.distinct().toList()

    private val GROUP_NAME = Regex("(?<!\\\\)\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")

    /** 写动作收哪些列：insert、update 是 params（没写时整张表的列），delete 不收列。 */
    internal fun acceptedColumns(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert, ActionKind.update ->
            action.params ?: action.table?.let { manifest.tables[it] }?.columns?.keys?.toList().orEmpty()
        else -> emptyList()
    }

    /**
     * 不给就被拒的参数，和动作引擎一致：insert 是表里必填且没有缺省值的列，update、delete 要 `_id`；
     * 其他种类不是数据来源能接的写动作，没有。
     */
    internal fun requiredParams(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert -> action.table?.let { manifest.tables[it] }?.columns.orEmpty()
            .filter { (_, d) -> d.required && d.default == null }.keys.toList()
        ActionKind.update, ActionKind.delete -> listOf("_id")
        else -> emptyList()
    }

    internal fun present(v: JsonElement?): Boolean = when (v) {
        null, JsonNull -> false
        is JsonPrimitive -> !v.isString || v.content.isNotBlank()
        else -> true
    }
}
