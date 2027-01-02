package com.wangzan101.mika.core.general

import com.wangzan101.mika.core.action.ActionRisk
import com.wangzan101.mika.core.action.Risk as ApprovalRisk
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ArgError
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.bool
import com.wangzan101.mika.core.tool.int
import com.wangzan101.mika.core.tool.okObj
import com.wangzan101.mika.core.tool.str
import com.wangzan101.mika.core.tool.strArray
import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.DEEPSEEK_OFF_PEAK_WINDOWS
import com.wangzan101.mika.core.trigger.DEEPSEEK_OFF_PEAK_ZONE
import com.wangzan101.mika.core.trigger.ExecutionWindow
import com.wangzan101.mika.core.trigger.PlanExecutionWindow
import com.wangzan101.mika.core.trigger.PlanRepeat
import com.wangzan101.mika.core.trigger.PlanValidation
import com.wangzan101.mika.core.trigger.PlanValidationException
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.customExecutionWindow
import com.wangzan101.mika.core.trigger.editedTrigger
import com.wangzan101.mika.core.trigger.nextCalendarAt
import com.wangzan101.mika.core.trigger.normalizedCalendarTimes
import com.wangzan101.mika.core.trigger.toPlanDraft
import com.wangzan101.mika.core.trigger.upcoming
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import com.wangzan101.mika.core.trigger.Scheduled
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun JsonObjectBuilder.reminderWarning(saved: Scheduled) {
    if (!saved.reminderNotificationsBlocked) return
    put("localNotifications", false)
    put("reminderWarning", "Tell the user Galaxy cannot post local reminder notifications. " +
        "Without a connected messaging channel, the reminder will only appear in chat. Check notification settings.")
}

internal object ScheduleTask : AgentTool {
    override val verb = Verb.ScheduleTask
    override val risk = Risk.External
    override val approvalRisk = ApprovalRisk(ActionRisk.External)
    override val offScreen = true
    override val logged = true
    override val def = ToolDef("schedule_task", Prompts.tool("schedule_task"), mapOf(
        "op" to str("create (default), list, edit, pause, resume, delete, run_now, or reschedule.",
            listOf("create", "list", "edit", "pause", "resume", "delete", "run_now", "reschedule")),
        "triggerId" to str("Plan ID returned by list or create; required for edit/pause/resume/delete/run_now/reschedule."),
        "goal" to str("What to do when the time arrives."),
        "at" to str("Optional first time as ISO 8601 with timezone. Required on create unless repeatAt or repeatTimes is given."),
        "intervalMinutes" to int("Repeat interval in minutes. For edit only, 0 clears the interval and makes it a one-time plan.", 0, 525600),
        "repeatAt" to str("Daily local clock HH:mm, e.g. 09:00. Alternative to repeatTimes. For edit only, an empty string clears calendar repetition."),
        "repeatTimes" to strArray("Daily local clocks HH:mm, e.g. [\"08:00\",\"20:00\"]. Alternative to repeatAt; duplicates are merged. For edit, [] clears calendar repetition.", 1440),
        "repeatZone" to str("IANA time zone for repeatAt/repeatTimes, e.g. Asia/Shanghai; defaults to this device's zone."),
        "weekdays" to strArray("Optional days for repeatAt/repeatTimes: MON,TUE,WED,THU,FRI,SAT,SUN. Omit for every day.", 7),
        "condition" to str("Read only condition checked before the goal. For edit, an empty string removes it."),
        "notifyWhen" to str("With condition: becomes_met (default) runs the goal only when the condition changes from not met to met; each_time_met runs it on every check that finds it met.",
            listOf("becomes_met", "each_time_met")),
        "cooldownMinutes" to int("With condition: minimum minutes between goal runs. For edit, 0 clears the cooldown.", 0, 525600),
        "reminder" to str("Fixed reminder text, delivered without a model. For edit, an empty string switches back to a normal task."),
        "whenIdle" to bool("If true, run only while no foreground task is active; the watchdog retries while busy."),
        "executionWindow" to str("When model work may run: anytime (default), deepseek_off_peak, or custom. Due runs wait for the next opening; run_now and fixed reminders bypass it.", listOf("anytime", "deepseek_off_peak", "custom")),
        "executionStart" to str("With custom: local window start HH:mm. Windows may cross midnight."),
        "executionEnd" to str("With custom: local window end HH:mm, or 24:00. Must differ from executionStart."),
        "executionZone" to str("With custom: IANA time zone; defaults to the device's zone. DeepSeek off-peak always uses UTC and avoids weekday 01:00-04:00 and 06:00-10:00 peak hours; weekends are all day."),
        "enabled" to bool("create only: false saves the new plan paused. edit and reschedule never turn a plan on or off; use op=pause/resume for that."),
    ), emptyList())

    override fun available(ctx: ToolContext) = ctx.config.scheduleTrigger != null || ctx.config.scheduleAdmin != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val thread = ctx.config.conversationId ?: return ToolExecution(okObj { put("scheduled", false); put("reason", "no_thread") })
        val op = a.str("op") ?: "create"
        if (op != "create") {
            val admin = ctx.config.scheduleAdmin ?: return ToolExecution(okObj { put("ok", false); put("reason", "unavailable") })
            if (op == "list") return ToolExecution(okObj {
                val plans = admin.list(thread)
                put("plans", buildJsonArray { plans.forEach { plan ->
                    add(buildJsonObject {
                        put("id", plan.id); put("threadId", plan.threadId); put("goal", plan.goal); put("enabled", plan.enabled)
                        put("nextAtMs", plan.nextAtMs); put("nextAt", Instant.ofEpochMilli(plan.nextAtMs).toString())
                        plan.reminderText?.let { put("reminder", it) }
                        plan.intervalMs?.let { put("intervalMinutes", it / 60_000) }
                        if (plan.calendarTimes.isNotEmpty()) {
                            put("repeatTimes", buildJsonArray { plan.calendarClocks().forEach { add(JsonPrimitive(it)) } })
                        } else plan.calendarTime?.let { put("repeatAt", it) }
                        plan.calendarZone?.let { put("repeatZone", it) }
                        put("weekdays", buildJsonArray { plan.calendarDays.forEach { add(JsonPrimitive(java.time.DayOfWeek.of(it).name.take(3))) } })
                        put("whenIdle", plan.idleOnly)
                        val execution = plan.toPlanDraft()
                        put("executionWindow", windowWire(execution.executionWindow))
                        if (execution.executionWindow != PlanExecutionWindow.Anytime) {
                            put("executionZone", plan.executionWindowZone)
                            if (execution.executionWindow == PlanExecutionWindow.Custom) {
                                put("executionStart", execution.windowStart)
                                put("executionEnd", execution.windowEnd)
                            }
                        }
                        plan.conditionGoal?.let { put("condition", it); put("notifyWhen", plan.notifyWhen.wire) }
                        plan.cooldownMs?.let { put("cooldownMinutes", it / 60_000) }
                        plan.lastValue?.let { put("lastValue", Untrusted.wrap(it)) }
                        plan.baselineValue?.let { put("baselineValue", Untrusted.wrap(it)) }
                    })
                } })
                if (plans.any { !it.enabled }) put("note", OFF_PLANS_NOTE)
            })
            val id = a.str("triggerId") ?: return ToolExecution(okObj { put("changed", false); put("reason", "missing_trigger_id") })
            if (op == "edit") {
                val edited = try { admin.edit(thread, id) { current -> editedPlan(a, current) } } catch (e: PlanValidationException) {
                    return ToolExecution(okObj { put("changed", false); put("reason", "invalid_plan"); put("detail", e.reason.name) })
                } ?: return ToolExecution(okObj { put("changed", false); put("reason", "plan_not_found") })
                val updated = edited.plan
                val saved = edited.scheduled
                return ToolExecution(committed = true, content = okObj {
                    put("changed", true); put("triggerId", id); put("enabled", updated.enabled)
                    // 报出实际存下的内容,让模型能核对「改好了」是不是真的落了盘,而不是凭自己的回执臆断
                    put("goal", updated.goal)
                    updated.reminderText?.let { put("reminder", it) }
                    listOfNotNull(
                        stillOffNote(a.o["enabled"]?.takeIf { it !is JsonNull }?.let { a.bool("enabled", updated.enabled) }, updated.enabled),
                        // 固定提醒的卡片按 reminderText 显示:只改 goal、没改 reminder 时,用户看到的文字不会变
                        if (updated.reminderText != null && a.o["goal"] != null && (a.o["reminder"] == null || a.o["reminder"] is JsonNull))
                            "This plan is a fixed reminder, so the text the user sees is its reminder, which was not changed. " +
                            "Pass reminder= to change what it delivers; goal alone does not change what the user sees."
                        else null,
                    ).joinToString(" ").ifEmpty { null }?.let { put("note", it) }
                    put("nextAt", Instant.ofEpochMilli(updated.nextAtMs).toString())
                    put("upcoming", buildJsonArray { upcoming(updated, System.currentTimeMillis(), 3).forEach { add(JsonPrimitive(Instant.ofEpochMilli(it).toString())) } })
                    reminderWarning(saved)
                    if (!saved.onTime) { put("exactAlarm", false); put("userNotified", saved.userNotified)
                        put("message", "Saved, but the phone has not granted alarms & reminders permission; this plan may run late or not start. Tell the user plainly.") }
                })
            }
            val changed = when (op) {
                "pause" -> admin.setEnabled(thread, id, false)
                "resume" -> admin.setEnabled(thread, id, true)
                "delete" -> admin.remove(thread, id)
                "run_now" -> admin.runNow(thread, id)
                "reschedule" -> {
                    val at = runCatching { Instant.parse(a.str("at") ?: error("missing time")).toEpochMilli() }.getOrNull()
                        ?: return ToolExecution(okObj { put("changed", false); put("reason", "invalid_time") })
                    if (at <= System.currentTimeMillis()) return ToolExecution(okObj { put("changed", false); put("reason", "time_not_future") })
                    admin.reschedule(thread, id, at)
                }
                else -> return ToolExecution(okObj { put("changed", false); put("reason", "invalid_op") })
            }
            // 立即跑一次(run_now)只是让计划现在开跑,不是改了计划本身
            return ToolExecution(committed = changed && op != "run_now", content = okObj {
                put("changed", changed)
                // 改时间不一定动开关(用户暂停的仍暂停,跑完的一次性计划重新打开):和 edit 一样说清现在开着没有
                if (changed && op == "reschedule") admin.list(thread).firstOrNull { it.id == id }?.let { plan ->
                    put("enabled", plan.enabled)
                    stillOffNote(null, plan.enabled)?.let { put("note", it) }
                }
                // 计划在、却没改成:只有恢复认领过(跑过或正在跑)的一次性计划会这样
                if (!changed) put("reason", if (op == "resume" && admin.list(thread).any { it.id == id }) "already_ran" else "plan_not_found")
            })
        }
        val goal = a.str("goal", max = 4000) ?: return ToolExecution(okObj { put("scheduled", false); put("reason", "missing_goal") })
        val first = a.str("at")
        val repeatAt = a.str("repeatAt")
        val repeatTimes = a.strList("repeatTimes", 1, 1440, itemMax = 8)
        if (repeatAt != null && repeatTimes != null) return ToolExecution(okObj { put("scheduled", false); put("reason", "repeat_clock_conflict") })
        val clocks = runCatching { (repeatTimes ?: repeatAt?.let(::listOf))?.let(::normalizedCalendarTimes) }
            .getOrElse { return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_time") }) }
        val interval = a.int("intervalMinutes", 1, 525600)?.toLong()?.times(60_000)
        if (clocks != null && interval != null) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "repeat_and_interval_conflict")
        })
        val zone = a.str("repeatZone") ?: ZoneId.systemDefault().id
        val days = a.strList("weekdays", 1, 7)?.map { day ->
            listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").indexOf(day.uppercase()) + 1
        }.orEmpty()
        if (days.any { it == 0 } || (clocks == null && days.isNotEmpty())) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "invalid_weekdays")
        })
        val at = runCatching {
            val firstMs = first?.let { Instant.parse(it).toEpochMilli() }
            if (clocks == null) firstMs ?: error("missing time")
            else {
                ZoneId.of(zone)
                nextCalendarAt(clocks, zone, days, maxOf(System.currentTimeMillis(), (firstMs ?: 0) - 1))
            }
        }.getOrElse { return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_time") }) }
        // 一次性计划的时间已过就拒绝,和 reschedule、手动编辑、外部广播一致;否则存下后马上执行。
        // 固定间隔的照收:模型常把 `at` 填成现在表示「从现在开始每 N 分钟」,马上跑第一次正是用户要的
        if (clocks == null && interval == null && at <= System.currentTimeMillis()) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "time_not_future")
        })
        val condition = a.str("condition", max = 2000)
        val reminder = a.str("reminder", max = 2000)
        if (reminder != null && condition != null) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "reminder_and_condition_conflict")
        })
        val execution = try { executionSpec(a) } catch (e: PlanValidationException) {
            return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_execution_window") })
        }
        if (reminder != null && execution.mode != PlanExecutionWindow.Anytime) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "reminder_execution_window_conflict")
        })
        val notifyRaw = a.str("notifyWhen")
        val cooldown = a.int("cooldownMinutes", 1, 525600)?.toLong()?.times(60_000)
        if ((notifyRaw != null || cooldown != null) && condition == null) return ToolExecution(okObj {
            put("scheduled", false); put("reason", "condition_option_without_condition")
        })
        val notifyWhen = if (notifyRaw == null) ConditionNotify.BecomesMet else ConditionNotify.ofWire(notifyRaw)
            ?: return ToolExecution(okObj { put("scheduled", false); put("reason", "invalid_notify_when") })
        val trigger = TriggerDefinition(UUID.randomUUID().toString(), thread, goal, at, interval, condition,
            idleOnly = a.bool("whenIdle", false), reminderText = reminder,
            calendarTime = clocks?.first(), calendarZone = if (clocks != null) zone else null, calendarDays = days,
            notifyWhen = notifyWhen, cooldownMs = cooldown, enabled = a.bool("enabled", true),
            calendarTimes = clocks?.takeIf { it.size > 1 }.orEmpty(),
            executionWindowZone = execution.zone, executionWindows = execution.windows)
        val create = ctx.config.scheduleTrigger ?: return ToolExecution(okObj {
            put("scheduled", false); put("reason", "unavailable")
        })
        val saved = create(trigger)
        return ToolExecution(committed = true, content = okObj {
            put("scheduled", true); put("triggerId", trigger.id); put("atMs", at)
            reminderWarning(saved)
            if (!saved.onTime) {
                put("exactAlarm", false)
                put("userNotified", saved.userNotified)
                put("message", "Saved, but the phone has not granted Galaxy the alarms & reminders permission, so this task may run late or not start at all. " +
                    (if (saved.userNotified) "Galaxy has just shown the user a notification that opens the setting. "
                    else "The user has not been shown a prompt for it this time. ") +
                    "Tell the user plainly that scheduled tasks need this permission and that it can be turned on from Galaxy's scheduled tasks page.")
            }
        })
    }

    /**
     * 改完(edit / reschedule)计划仍关着时给模型的话:对话里先前的回复可能还说它开着(用户是在计划页暂停的),
     * 光一个 enabled:false 会被当成自己改坏了、接着去 resume。[requested] 是模型在 edit 里带的 enabled(没带为 null),
     * 和结果不一致时说明 edit 不管开关。开着且没带 enabled 时不说话。
     */
    private fun stillOffNote(requested: Boolean?, enabled: Boolean): String? = buildList {
        if (requested != null && requested != enabled) add("edit does not turn plans on or off, so enabled was not changed; " +
            "use op=${if (requested) "resume" else "pause"} only if the user asked for exactly that.")
        if (!enabled) add("This plan is still paused: changing it did not turn it on. The user may have paused it on the plans page, " +
            "so earlier messages here can still describe it as on. Tell the user it stays paused and will not run until turned on, " +
            "and ask whether to turn it on; do not call resume unless the user says to.")
    }.joinToString(" ").ifEmpty { null }

    private const val OFF_PLANS_NOTE = "Plans with enabled=false are off: paused by the user, or one-time plans that already ran. " +
        "Leave them off when changing them; resume one only if the user asks to turn it on."

    private data class ExecutionSpec(
        val mode: PlanExecutionWindow,
        val zone: String?,
        val windows: List<ExecutionWindow>,
        val start: String,
        val end: String,
    )

    private fun invalidWindow(): Nothing = throw PlanValidationException(PlanValidation.InvalidExecutionWindow)

    /** 省略时编辑保留原窗口；自定义时间、时区与手动编辑器共用解析规则。 */
    private fun executionSpec(a: Args, original: TriggerDefinition? = null): ExecutionSpec {
        val previous = original?.toPlanDraft()
        val raw = a.str("executionWindow")
        if (original == null && raw == null && listOf("executionStart", "executionEnd", "executionZone").any { a.o[it] != null }) invalidWindow()
        val mode = when (raw) {
            null -> previous?.executionWindow ?: PlanExecutionWindow.Anytime
            "anytime" -> PlanExecutionWindow.Anytime
            "deepseek_off_peak" -> PlanExecutionWindow.DeepSeekOffPeak
            "custom" -> PlanExecutionWindow.Custom
            else -> invalidWindow()
        }
        val start = a.str("executionStart") ?: previous?.windowStart ?: "22:00"
        val end = a.str("executionEnd") ?: previous?.windowEnd ?: "02:00"
        return when (mode) {
            PlanExecutionWindow.Anytime -> ExecutionSpec(mode, null, emptyList(), start, end)
            PlanExecutionWindow.DeepSeekOffPeak -> ExecutionSpec(mode, DEEPSEEK_OFF_PEAK_ZONE, DEEPSEEK_OFF_PEAK_WINDOWS, start, end)
            PlanExecutionWindow.Custom -> {
                val zone = a.str("executionZone") ?: original?.executionWindowZone?.takeIf {
                    previous?.executionWindow == PlanExecutionWindow.Custom
                } ?: ZoneId.systemDefault().id
                val window = try {
                    ZoneId.of(zone)
                    customExecutionWindow(start, end)
                } catch (e: Exception) {
                    invalidWindow()
                }
                ExecutionSpec(mode, zone, listOf(window), start, end)
            }
        }
    }

    private fun windowWire(mode: PlanExecutionWindow): String = when (mode) {
        PlanExecutionWindow.Anytime -> "anytime"
        PlanExecutionWindow.DeepSeekOffPeak -> "deepseek_off_peak"
        PlanExecutionWindow.Custom -> "custom"
    }

    /** 缺省字段保留；清空钟点/间隔、条件、提醒和冷却有显式的空值语义。验证与页面共用。 */
    private fun editedPlan(a: Args, original: TriggerDefinition): TriggerDefinition {
        val goal = a.str("goal", max = 4000) ?: original.goal
        val reminder = a.str("reminder", min = 0, max = 2000)?.trim()?.ifEmpty { null }
            .let { if (a.o["reminder"] == null || a.o["reminder"] is JsonNull) original.reminderText else it }
        val condition = a.str("condition", min = 0, max = 2000)?.trim() ?: original.conditionGoal.orEmpty()
        val execution = executionSpec(a, original)
        if (reminder != null && a.str("executionWindow") != null && execution.mode != PlanExecutionWindow.Anytime) invalidWindow()
        val clock = a.str("repeatAt", min = 0)
        val times = a.strList("repeatTimes", 0, 1440, itemMax = 8)
        if (clock != null && times != null) throw ArgError("repeatTimes", "use repeatAt or repeatTimes, not both")
        var clocks = times ?: clock?.let { if (it.isBlank()) emptyList() else listOf(it) } ?: original.calendarClocks()
        val minutes = a.int("intervalMinutes", 0, 525600)
        var interval = minutes?.toLong()?.times(60_000)?.takeIf { it > 0 } ?: original.intervalMs.takeIf { minutes == null }
        if ((times != null || clock != null) && clocks.isNotEmpty()) {
            if (minutes != null && minutes > 0) throw ArgError("intervalMinutes", "cannot combine interval and calendar clocks")
            interval = null
        } else if (minutes != null && minutes > 0) clocks = emptyList()
        val weekdays = a.strList("weekdays", 0, 7)?.map { day ->
            listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").indexOf(day.uppercase()) + 1
        } ?: original.calendarDays
        if (weekdays.any { it == 0 } || (clocks.isEmpty() && a.o["weekdays"] != null && weekdays.isNotEmpty()))
            throw ArgError("weekdays", "requires calendar clocks and valid weekdays")
        val notify = a.str("notifyWhen")?.let { ConditionNotify.ofWire(it) ?: throw ArgError("notifyWhen", "unknown mode") }
            ?: original.notifyWhen
        val cooldown = a.int("cooldownMinutes", 0, 525600)
        if (condition.isBlank() && (a.str("notifyWhen") != null || (cooldown ?: 0) > 0))
            throw ArgError("condition", "notifyWhen and cooldown require a condition")
        val at = a.str("at") ?: Instant.ofEpochMilli(original.nextAtMs).toString()
        val now = System.currentTimeMillis()
        val draft = original.toPlanDraft().copy(
            content = reminder ?: goal, reminder = reminder != null, condition = condition,
            firstAt = at, intervalMinutes = ((interval ?: 0) / 60_000).toString(),
            clock = clocks.joinToString(", "), zone = a.str("repeatZone") ?: original.calendarZone ?: ZoneId.systemDefault().id,
            weekdays = weekdays.toSet(),
            repeat = when { clocks.isNotEmpty() -> if (weekdays.isEmpty()) PlanRepeat.Daily else PlanRepeat.Weekly
                interval != null -> PlanRepeat.Interval; else -> PlanRepeat.Once },
            // 开关不归 edit 管:模型常按对话里过时的「已启用」把 enabled 一并带上,用户在计划页暂停的计划就被悄悄打开。
            // 开 / 关只走 pause / resume;跑完自动关掉的一次性计划改了时间要重新打开,由宿主按执行账本判断(rescheduledTo 同一规则)
            whenIdle = a.bool("whenIdle", original.idleOnly), enabled = original.enabled, notifyWhen = notify,
            cooldownMinutes = cooldown?.takeIf { it > 0 }?.toString() ?: if (cooldown == null) original.cooldownMs?.let { (it / 60_000).toString() }.orEmpty() else "",
            executionWindow = execution.mode, windowStart = execution.start, windowEnd = execution.end,
            executionZone = execution.zone ?: original.toPlanDraft().executionZone,
        )
        val floor = if (clocks.isNotEmpty() && a.str("at") != null) {
            val first = runCatching { Instant.parse(at).toEpochMilli() }.getOrElse { throw ArgError("at", "must be ISO 8601 with timezone") }
            maxOf(now, first - 1)
        } else now
        // 预授权的号码是用户为这件事、这个时机同意的:模型改了目标或条件就作废,要用户回编辑界面重新开
        val keepsCallAuthorization = goal == original.goal && reminder == null && draft.condition.trim().ifEmpty { null } == original.conditionGoal
        // 模型编辑根据是否提交了排期字段决定是否重算，显式的 at 可以把首次时段提前。
        val updated = editedTrigger(draft, original, original.id, original.threadId, floor, preserveFutureCalendarStart = false)
            .copy(
                goal = goal, reminderText = reminder,
                preauthorizedCallNumber = original.preauthorizedCallNumber.takeIf { keepsCallAuthorization },
            )
        val timingChanged = listOf("at", "intervalMinutes", "repeatAt", "repeatTimes", "repeatZone", "weekdays")
            .any { a.o[it] != null && a.o[it] !is JsonNull }
        return if (timingChanged) updated else updated.copy(nextAtMs = original.nextAtMs)
    }
}
