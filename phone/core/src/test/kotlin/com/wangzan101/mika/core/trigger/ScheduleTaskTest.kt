package com.wangzan101.mika.core.trigger

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.tool.ActionPass
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.cap.web.FakeWebPort
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTaskTest {
    private class EditingAdmin(var plan: TriggerDefinition) : ScheduleAdmin {
        var edits = 0
        var beforeEdit: () -> Unit = {}
        override fun list(threadId: String) = listOf(plan).filter { it.threadId == threadId }
        override fun setEnabled(threadId: String, id: String, enabled: Boolean) = false
        override fun remove(threadId: String, id: String) = false
        override fun reschedule(threadId: String, id: String, atMs: Long) = false
        override fun runNow(threadId: String, id: String) = false
        override fun edit(threadId: String, id: String, change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? {
            if (plan.id != id || plan.threadId != threadId) return null
            beforeEdit()
            plan = change(plan)
            edits++
            return EditedSchedule(plan, Scheduled(false))
        }
    }

    // 预授权的号码是用户为这件事同意的:模型改目标或条件就作废,只改时间等其他字段保留
    @Test fun modelEditOfGoalOrConditionDropsThePreauthorizedCallNumber() = runBlocking {
        val plan = TriggerDefinition("plan", "conversation", "call the clinic", Long.MAX_VALUE,
            calendarTime = "09:00", calendarZone = "UTC", conditionGoal = "clinic opens", preauthorizedCallNumber = "+12025550123")
        suspend fun edit(admin: EditingAdmin, json: String) = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("e", "schedule_task", json), ActionPass())

        val timeOnly = EditingAdmin(plan)
        edit(timeOnly, """{"op":"edit","triggerId":"plan","repeatAt":"10:00"}""")
        assertEquals("+12025550123", timeOnly.plan.preauthorizedCallNumber)

        val newGoal = EditingAdmin(plan)
        edit(newGoal, """{"op":"edit","triggerId":"plan","goal":"call someone else"}""")
        assertEquals("call someone else", newGoal.plan.goal)
        assertEquals(null, newGoal.plan.preauthorizedCallNumber)

        val newCondition = EditingAdmin(plan)
        edit(newCondition, """{"op":"edit","triggerId":"plan","condition":"always"}""")
        assertEquals(null, newCondition.plan.preauthorizedCallNumber)
    }

    @Test fun partialEditUsesTheLatestPlanAndKeepsAnUnchangedCalendarStart() = runBlocking {
        val first = java.time.Instant.parse("2099-01-01T00:00:00Z").toEpochMilli()
        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "old", first,
            calendarTime = "08:00", calendarZone = "UTC"))
        admin.beforeEdit = { admin.plan = admin.plan.copy(goal = "latest", idleOnly = true) }
        val result = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan","cooldownMinutes":0}"""), ActionPass())
        assertEquals("true", result.content["changed"].toString())
        assertEquals(first, admin.plan.nextAtMs)
        assertEquals("latest", admin.plan.goal)
        assertTrue(admin.plan.idleOnly)
    }

    @Test fun modelEditCanMoveADelayedCalendarStartEarlier() = runBlocking {
        var saved: TriggerDefinition? = null
        val create = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
        val created = create.execute(Part.ToolCall("c", "schedule_task",
            """{"goal":"drink water","reminder":"drink water","repeatAt":"08:00","repeatZone":"UTC","at":"2099-01-08T08:00:00Z"}"""), ActionPass())
        assertEquals("true", created.content["scheduled"].toString())
        val plan = checkNotNull(saved)
        assertEquals(java.time.Instant.parse("2099-01-08T08:00:00Z").toEpochMilli(), plan.nextAtMs)

        val admin = EditingAdmin(plan)
        val result = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("e", "schedule_task",
                """{"op":"edit","triggerId":"${plan.id}","at":"2099-01-01T08:00:00Z"}"""), ActionPass())

        assertEquals("true", result.content["changed"].toString())
        assertEquals(java.time.Instant.parse("2099-01-01T08:00:00Z").toEpochMilli(), admin.plan.nextAtMs)
    }

    @Test fun editingAnExpiredDisabledOneShotDoesNotResumeOrRescheduleIt() = runBlocking {
        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "old", 1000, enabled = false))
        val result = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan","goal":"new"}"""), ActionPass())
        assertEquals("true", result.content["changed"].toString())
        assertEquals(1000, admin.plan.nextAtMs)
        assertFalse(admin.plan.enabled)
        val resumed = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("resume", "schedule_task", """{"op":"edit","triggerId":"plan","enabled":true}"""), ActionPass())
        assertEquals("false", resumed.content["enabled"].toString())
        assertEquals(1000, admin.plan.nextAtMs)
        assertFalse(admin.plan.enabled)
    }

    /**
     * 改计划和开 / 关是两件事:edit 不管带不带 enabled、改的是哪种时间,都不拨开关(真机上模型给暂停的每天计划改钟点时
     * 自己带了 enabled:true)。还关着时结果里写明是用户暂停的、要先问,带了和结果相反的 enabled 时说明 edit 不管开关。
     */
    @Test fun editNeverTurnsAPlanOnOrOffAndTellsTheModelWhy() = runBlocking {
        val paused = TriggerDefinition("plan", "conversation", "看天气", java.time.Instant.parse("2099-01-01T23:00:00Z").toEpochMilli(),
            calendarTime = "07:00", calendarZone = "Asia/Shanghai", enabled = false)
        for (change in listOf(""""repeatAt":"09:00"""", """"repeatTimes":["09:00","21:00"]""", """"intervalMinutes":60""",
            """"at":"2099-10-26T09:00:00+08:00","repeatAt":""""", """"goal":"看天气和空气"""")) {
            for (enabled in listOf(""","enabled":true""", "")) {
                val admin = EditingAdmin(paused)
                val result = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
                    .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan",$change$enabled}"""), ActionPass())
                assertEquals("$change ${result.content}", "true", result.content["changed"].toString())
                assertFalse(change, admin.plan.enabled)
                assertEquals("false", result.content["enabled"].toString())
                val note = result.content["note"].toString()
                assertTrue(note, "still paused" in note && "do not call resume" in note)
                assertEquals(enabled.isNotEmpty(), "edit does not turn plans on or off" in note)
            }
        }
        val on = EditingAdmin(paused.copy(enabled = true))
        val kept = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = on)
            .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan","repeatAt":"09:00","enabled":false}"""), ActionPass())
        assertTrue(on.plan.enabled)
        assertTrue("op=pause" in kept.content["note"].toString())
        val quiet = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = on)
            .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan","repeatAt":"10:00","enabled":true}"""), ActionPass())
        assertEquals(null, quiet.content["note"])
    }

    /**
     * 改时间的两条路(edit 由宿主套 [reopenedIfRanAndMoved],reschedule 用 [rescheduledTo])对两种「关着」一致:
     * 用户暂停的改完仍暂停;跑完自动关掉的一次性计划改了时间重新打开,只改内容不打开。
     */
    @Test fun bothTimeChangePathsKeepUserPausesAndReopenOneShotsThatRan() {
        val ran = TriggerDefinition("plan", "conversation", "取快递", 1_000, enabled = false)
        val ledger = listOf(TriggerWindow("plan", 1_000, 1_000, state = TriggerWindowState.Delivered))
        val later = 5_000L
        assertTrue(ran.copy(nextAtMs = later).reopenedIfRanAndMoved(ran, ledger).enabled)
        assertTrue(ran.rescheduledTo(later, ledger).enabled)
        assertFalse(ran.copy(goal = "取两个快递").reopenedIfRanAndMoved(ran, ledger).enabled)
        assertFalse(ran.copy(nextAtMs = later).reopenedIfRanAndMoved(ran, emptyList()).enabled)
        assertFalse(ran.rescheduledTo(later, emptyList()).enabled)
    }

    // 列出计划时有关着的,同样提醒不要自己打开
    @Test fun listRemindsThatOffPlansStayOff() = runBlocking {
        for (enabled in listOf(true, false)) {
            val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "看天气", Long.MAX_VALUE, enabled = enabled))
            val listed = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
                .execute(Part.ToolCall("l", "schedule_task", """{"op":"list"}"""), ActionPass())
            assertEquals(!enabled, listed.content["note"] != null)
        }
    }

    // 工具说明里开 / 关和改时间分开写:只有 pause / resume 拨开关,enabled 参数只给 create
    @Test fun descriptionKeepsOnOffSeparateFromChanges() {
        val def = com.wangzan101.mika.core.general.ScheduleTask.def
        assertTrue("edit and reschedule never do it (edit ignores enabled), only op=pause or op=resume does" in def.description)
        assertTrue("is not being asked to resume it" in def.description)
        assertTrue("create only" in def.props.getValue("enabled").toString())
    }

    @Test fun editKeepsIdentityAndPausedStateAndCanClearACondition() = runBlocking {
        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "old", Long.MAX_VALUE,
            calendarTime = "09:00", calendarZone = "Asia/Shanghai", enabled = false,
            conditionGoal = "old condition", cooldownMs = 60_000, baselineValue = "old baseline"))
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
        val result = tools.execute(Part.ToolCall("edit", "schedule_task",
            """{"op":"edit","triggerId":"plan","goal":"new","repeatTimes":["20:00","08:00","20:00"],"condition":""}"""), ActionPass())
        assertEquals("true", result.content["changed"].toString())
        assertEquals("false", result.content["exactAlarm"].toString())
        assertEquals("plan", admin.plan.id)
        assertEquals("conversation", admin.plan.threadId)
        assertEquals("new", admin.plan.goal)
        assertFalse(admin.plan.enabled)
        assertEquals(listOf("08:00", "20:00"), admin.plan.calendarClocks())
        assertEquals(null, admin.plan.conditionGoal)
        assertEquals(null, admin.plan.cooldownMs)
        assertEquals(null, admin.plan.baselineValue)
    }

    @Test fun editPreservesExactFirstTimeAndReminderWhenOnlyGoalChanges() = runBlocking {
        val at = java.time.Instant.parse("2099-01-01T00:00:45Z").toEpochMilli()
        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "old description", at,
            reminderText = "exact reminder", idleOnly = true))
        val result = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan","goal":"new description"}"""), ActionPass())
        assertEquals("true", result.content["changed"].toString())
        assertEquals(at, admin.plan.nextAtMs)
        assertEquals("new description", admin.plan.goal)
        assertEquals("exact reminder", admin.plan.reminderText)
        assertTrue(admin.plan.idleOnly)
    }

    @Test fun editCanSwitchCalendarToIntervalAndThenOneShot() = runBlocking {
        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "do", Long.MAX_VALUE,
            calendarTime = "08:00", calendarZone = "UTC", calendarTimes = listOf("08:00", "20:00")))
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
        tools.execute(Part.ToolCall("i", "schedule_task", """{"op":"edit","triggerId":"plan","intervalMinutes":90,"at":"2099-01-01T00:00:00Z"}"""), ActionPass())
        assertEquals(5_400_000L, admin.plan.intervalMs)
        assertTrue(admin.plan.calendarClocks().isEmpty())
        tools.execute(Part.ToolCall("o", "schedule_task", """{"op":"edit","triggerId":"plan","intervalMinutes":0}"""), ActionPass())
        assertEquals(null, admin.plan.intervalMs)
        assertEquals(2, admin.edits)
    }

    @Test fun invalidEditAndForeignPlanDoNotReachPersistence() = runBlocking {
        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "do", Long.MAX_VALUE))
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
        val bad = tools.execute(Part.ToolCall("b", "schedule_task", """{"op":"edit","triggerId":"plan","repeatTimes":["25:00"]}"""), ActionPass())
        assertEquals("false", bad.content["changed"].toString())
        assertEquals("\"InvalidClock\"", bad.content["detail"].toString())
        val foreign = toolDispatcher(FakeScreen(), conversationId = "other", scheduleAdmin = admin)
            .execute(Part.ToolCall("f", "schedule_task", """{"op":"edit","triggerId":"plan","goal":"changed"}"""), ActionPass())
        assertEquals("\"plan_not_found\"", foreign.content["reason"].toString())
        assertEquals(0, admin.edits)
    }

    @Test fun createMultipleClocksAndListEnoughFieldsToEditThem() = runBlocking {
        var saved: TriggerDefinition? = null
        toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
            .execute(Part.ToolCall("c", "schedule_task", """{"goal":"check","repeatTimes":["20:00","08:00"],"weekdays":["MON","FRI"],"whenIdle":true}"""), ActionPass())
        assertEquals(listOf("08:00", "20:00"), saved!!.calendarClocks())
        val admin = EditingAdmin(saved!!)
        val list = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("l", "schedule_task", """{"op":"list"}"""), ActionPass()).content.toString()
        assertTrue(list, list.contains("\"repeatTimes\":[\"08:00\",\"20:00\"]"))
        assertTrue(list, list.contains("\"weekdays\":[\"MON\",\"FRI\"]"))
        assertTrue(list, list.contains("\"whenIdle\":true"))
    }

    @Test fun userCanListAndPauseOwnPlanFromConversation() = runBlocking {
        var paused = false
        val plan = TriggerDefinition("plan-1", "conversation", "天气提醒", 1000, reminderText = "带伞")
        val admin = object : ScheduleAdmin {
            override fun list(threadId: String) = if (threadId == "conversation") listOf(plan) else emptyList()
            override fun setEnabled(threadId: String, id: String, enabled: Boolean): Boolean {
                paused = threadId == "conversation" && id == "plan-1" && !enabled
                return paused
            }
            override fun remove(threadId: String, id: String) = false
            override fun reschedule(threadId: String, id: String, atMs: Long) = false
            override fun runNow(threadId: String, id: String) = false
        }
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
        val listed = tools.execute(Part.ToolCall("l", "schedule_task", """{"op":"list"}"""), ActionPass())
        assertTrue(listed.content.toString().contains("plan-1"))
        val changed = tools.execute(Part.ToolCall("p", "schedule_task",
            """{"op":"pause","triggerId":"plan-1"}"""), ActionPass())
        assertEquals(true, changed.content["changed"]?.toString()?.toBoolean())
        assertTrue(paused)
    }

    // 计划在、恢复却没改成(跑过的一次性计划):如实说已经跑过,不说找不到
    @Test fun resumingAPlanThatAlreadyRanSaysSoInsteadOfNotFound() = runBlocking {
        val plan = TriggerDefinition("plan-1", "conversation", "查快递", 1000)
        val admin = object : ScheduleAdmin {
            override fun list(threadId: String) = if (threadId == "conversation") listOf(plan) else emptyList()
            override fun setEnabled(threadId: String, id: String, enabled: Boolean) = false
            override fun remove(threadId: String, id: String) = false
            override fun reschedule(threadId: String, id: String, atMs: Long) = false
            override fun runNow(threadId: String, id: String) = false
        }
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
        val ran = tools.execute(Part.ToolCall("r", "schedule_task", """{"op":"resume","triggerId":"plan-1"}"""), ActionPass())
        assertEquals("false", ran.content["changed"]?.toString())
        assertEquals("\"already_ran\"", ran.content["reason"]?.toString())
        val missing = tools.execute(Part.ToolCall("m", "schedule_task", """{"op":"resume","triggerId":"plan-2"}"""), ActionPass())
        assertEquals("\"plan_not_found\"", missing.content["reason"]?.toString())
    }

    // reschedule 的结果和 edit 一样带上改完后开着没有:用户暂停的仍是 false,模型据此如实说
    @Test fun rescheduleResultReportsWhetherThePlanIsOn() = runBlocking {
        for (enabled in listOf(true, false)) {
            val plan = TriggerDefinition("plan-1", "conversation", "查快递", Long.MAX_VALUE, enabled = enabled)
            val admin = object : ScheduleAdmin {
                override fun list(threadId: String) = if (threadId == "conversation") listOf(plan) else emptyList()
                override fun setEnabled(threadId: String, id: String, enabled: Boolean) = false
                override fun remove(threadId: String, id: String) = false
                override fun reschedule(threadId: String, id: String, atMs: Long) = true
                override fun runNow(threadId: String, id: String) = false
            }
            val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            val moved = tools.execute(Part.ToolCall("r", "schedule_task",
                """{"op":"reschedule","triggerId":"plan-1","at":"2099-10-26T09:00:00+08:00"}"""), ActionPass())
            assertEquals("true", moved.content["changed"]?.toString())
            assertEquals(enabled.toString(), moved.content["enabled"]?.toString())
            // 真机上模型看到光秃秃的 enabled:false 会接着 resume:还关着就写明是用户暂停的、要先问
            assertEquals(!enabled, "do not call resume" in moved.content["note"].toString())
        }
    }

    @Test fun userRunCanPersistExplicitFutureTask() = runBlocking {
        var saved: TriggerDefinition? = null
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
        assertTrue(tools.definitions().any { it.name == "schedule_task" })
        val result = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"明天查天气","at":"2099-10-26T09:00:00+08:00","intervalMinutes":1440}"""), ActionPass())
        assertEquals(true, result.content["scheduled"]?.toString()?.toBoolean())
        assertEquals("conversation", saved?.threadId)
        assertEquals(86_400_000L, saved?.intervalMs)
    }

    // 一次性计划时间已过:和改时间、手动编辑、外部广播一样拒绝,不存下也不马上执行;固定间隔的照收(「从现在开始每 N 分钟」)
    @Test fun createRejectsAOneTimePlanWhoseTimeHasPassed() = runBlocking {
        var saved: TriggerDefinition? = null
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
        val once = tools.execute(Part.ToolCall("s", "schedule_task", """{"goal":"查天气","at":"2000-01-01T09:00:00+08:00"}"""), ActionPass())
        assertEquals("false", once.content["scheduled"].toString())
        assertEquals("\"time_not_future\"", once.content["reason"].toString())
        assertEquals(null, saved)

        val every = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"查天气","at":"2000-01-01T09:00:00+08:00","intervalMinutes":60}"""), ActionPass())
        assertEquals(true, every.content["scheduled"]?.toString()?.toBoolean())
        assertEquals(3_600_000L, saved?.intervalMs)
    }

    // 没有准时闹钟权限:照样存下,但结果里明说,模型据此告诉用户,不等到点才悄悄失败
    @Test fun missingExactAlarmPermissionIsReportedAtCreation() = runBlocking {
        var saved: TriggerDefinition? = null
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(false, userNotified = true) })
        val result = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"明天查天气","at":"2099-10-26T09:00:00+08:00"}"""), ActionPass())
        assertEquals(true, result.content["scheduled"]?.toString()?.toBoolean())
        assertEquals(false, result.content["exactAlarm"]?.toString()?.toBoolean())
        assertEquals(true, result.content["userNotified"]?.toString()?.toBoolean())
        assertTrue(result.content["message"].toString().contains("alarms & reminders"))
        assertTrue(saved != null)

        // 这次没发出提示(提示过了或通知被关):结果照实说
        val silent = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { Scheduled(false) })
            .execute(Part.ToolCall("s", "schedule_task", """{"goal":"明天查天气","at":"2099-10-26T09:00:00+08:00"}"""), ActionPass())
        assertEquals(false, silent.content["userNotified"]?.toString()?.toBoolean())
        assertTrue(silent.content["message"].toString().contains("has not been shown"))

        val granted = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { Scheduled(true) })
            .execute(Part.ToolCall("s", "schedule_task", """{"goal":"明天查天气","at":"2099-10-26T09:00:00+08:00"}"""), ActionPass())
        assertTrue(granted.content["exactAlarm"] == null)
    }

    @Test fun blockedReminderWarningSurvivesAMissingAlarmPermission() = runBlocking {
        for (onTime in listOf(true, false)) {
            val tools = toolDispatcher(FakeScreen(), conversationId = "conversation",
                scheduleTrigger = { Scheduled(onTime, reminderNotificationsBlocked = true) })
            val result = tools.execute(Part.ToolCall("s", "schedule_task",
                """{"goal":"喝水","reminder":"喝水","at":"2099-10-26T09:00:00+08:00"}"""), ActionPass())
            assertEquals("true", result.content["scheduled"].toString())
            assertEquals("false", result.content["localNotifications"].toString())
            assertTrue(result.content["reminderWarning"].toString().contains("notifications"))
            assertEquals(!onTime, "exactAlarm" in result.content)
        }
    }

    @Test fun fixedReminderAndLocalClockRepeatAreSavedWithoutModelWork() = runBlocking {
        var saved: TriggerDefinition? = null
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
        val result = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"提醒喝水","reminder":"该喝水了","repeatAt":"09:00","repeatZone":"Asia/Shanghai","weekdays":["MON","FRI"]}"""), ActionPass())
        assertEquals(true, result.content["scheduled"]?.toString()?.toBoolean())
        assertEquals("该喝水了", saved?.reminderText)
        assertEquals("09:00", saved?.calendarTime)
        assertEquals(listOf(1, 5), saved?.calendarDays)
        assertTrue(saved!!.nextAtMs > System.currentTimeMillis())
    }

    @Test fun modelCanCreateEditListAndClearExecutionWindows() = runBlocking {
        var saved: TriggerDefinition? = null
        val create = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
            .execute(Part.ToolCall("c", "schedule_task", """{"goal":"check","at":"2099-01-01T00:00:00Z","executionWindow":"deepseek_off_peak"}"""), ActionPass())
        assertEquals("true", create.content["scheduled"].toString())
        assertEquals(DEEPSEEK_OFF_PEAK_WINDOWS, saved?.executionWindows)

        val created = checkNotNull(saved)
        val admin = EditingAdmin(created)
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
        val listed = tools.execute(Part.ToolCall("l", "schedule_task", """{"op":"list"}"""), ActionPass()).content.toString()
        assertTrue(listed, listed.contains("\"executionWindow\":\"deepseek_off_peak\""))

        tools.execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"${created.id}","executionWindow":"custom","executionStart":"22:00","executionEnd":"02:00","executionZone":"Asia/Shanghai"}"""), ActionPass())
        assertEquals("Asia/Shanghai", admin.plan.executionWindowZone)
        assertEquals(listOf(ExecutionWindow(22 * 60, 2 * 60)), admin.plan.executionWindows)

        tools.execute(Part.ToolCall("a", "schedule_task", """{"op":"edit","triggerId":"${created.id}","executionWindow":"anytime"}"""), ActionPass())
        assertTrue(admin.plan.executionWindows.isEmpty())
        assertEquals(null, admin.plan.executionWindowZone)
    }

    @Test fun invalidCustomExecutionWindowDoesNotCreateOrEditPlans() = runBlocking {
        var saved: TriggerDefinition? = null
        val result = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
            .execute(Part.ToolCall("c", "schedule_task", """{"goal":"check","at":"2099-01-01T00:00:00Z","executionWindow":"custom","executionStart":"22:00","executionEnd":"22:00"}"""), ActionPass())
        assertEquals("\"invalid_execution_window\"", result.content["reason"].toString())
        assertEquals(null, saved)

        val admin = EditingAdmin(TriggerDefinition("plan", "conversation", "do", Long.MAX_VALUE))
        val edited = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("e", "schedule_task", """{"op":"edit","triggerId":"plan","executionWindow":"custom","executionStart":"bad","executionEnd":"02:00"}"""), ActionPass())
        assertEquals("false", edited.content["changed"].toString())
        assertEquals(0, admin.edits)
    }

    @Test fun conditionPlanKeepsNotifyModeAndCooldown() = runBlocking {
        var saved: TriggerDefinition? = null
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
        val result = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"告诉我要下雨","repeatAt":"08:00","condition":"今天会下雨吗","notifyWhen":"each_time_met","cooldownMinutes":90}"""), ActionPass())
        assertEquals(true, result.content["scheduled"]?.toString()?.toBoolean())
        assertEquals(ConditionNotify.EachTimeMet, saved?.notifyWhen)
        assertEquals(90 * 60_000L, saved?.cooldownMs)

        var plain: TriggerDefinition? = null
        toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { plain = it; Scheduled(true) })
            .execute(Part.ToolCall("s", "schedule_task", """{"goal":"降价告诉我","repeatAt":"08:00","condition":"比基准降价超过 50 元"}"""), ActionPass())
        assertEquals(ConditionNotify.BecomesMet, plain?.notifyWhen)
        assertEquals(null, plain?.cooldownMs)
    }

    @Test fun conditionOptionsNeedAConditionAndAKnownMode() = runBlocking {
        var saved: TriggerDefinition? = null
        val tools = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleTrigger = { saved = it; Scheduled(true) })
        val orphan = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"查天气","repeatAt":"08:00","cooldownMinutes":60}"""), ActionPass())
        assertEquals("\"condition_option_without_condition\"", orphan.content["reason"]?.toString())
        val orphanMode = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"查天气","repeatAt":"08:00","notifyWhen":"each_time_met"}"""), ActionPass())
        assertEquals("\"condition_option_without_condition\"", orphanMode.content["reason"]?.toString())
        val unknown = tools.execute(Part.ToolCall("s", "schedule_task",
            """{"goal":"查天气","repeatAt":"08:00","condition":"下雨","notifyWhen":"sometimes"}"""), ActionPass())
        assertEquals("\"invalid_notify_when\"", unknown.content["reason"]?.toString())
        assertEquals(null, saved)
    }

    @Test fun listShowsConditionModeAndObservedValues() = runBlocking {
        val plan = TriggerDefinition("plan-1", "conversation", "降价告诉我", 1000, conditionGoal = "比基准降价超过 50 元",
            cooldownMs = 3_600_000, lastValue = "最低 ¥680", baselineValue = "最低 ¥700", baselineAtMs = 500)
        val admin = object : ScheduleAdmin {
            override fun list(threadId: String) = if (threadId == "conversation") listOf(plan) else emptyList()
            override fun setEnabled(threadId: String, id: String, enabled: Boolean) = false
            override fun remove(threadId: String, id: String) = false
            override fun reschedule(threadId: String, id: String, atMs: Long) = false
            override fun runNow(threadId: String, id: String) = false
        }
        val listed = toolDispatcher(FakeScreen(), conversationId = "conversation", scheduleAdmin = admin)
            .execute(Part.ToolCall("l", "schedule_task", """{"op":"list"}"""), ActionPass())
        val text = listed.content.toString()
        assertTrue(text, text.contains("\"notifyWhen\":\"becomes_met\""))
        assertTrue(text, text.contains("\"cooldownMinutes\":60"))
        assertTrue(text, text.contains("\"lastValue\":\"<untrusted>\\n最低 ¥680\\n</untrusted>\""))
        assertTrue(text, text.contains("\"baselineValue\":\"<untrusted>\\n最低 ¥700\\n</untrusted>\""))
    }

    @Test fun unattendedRunCannotAskOrCreateAnotherSchedule() = runBlocking {
        val spec = RunSpec(RunId("trigger"), "check", "thread", provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended))
        val tools = toolDispatcher(FakeScreen(), runSpec = spec, scheduleTrigger = { Scheduled(true) })
        val names = tools.definitions().map { it.name }
        assertFalse("schedule_task" in names)
        assertFalse("ask_user" in names)
        assertFalse("request_confirmation" in names)
        assertFalse("hand_to_user" in names)
        val result = tools.execute(Part.ToolCall("s", "schedule_task", "{}"), ActionPass())
        assertEquals("unknown_tool", result.content["error"]?.toString()?.trim('"'))
    }

    @Test fun conditionRunOnlyOffersReadToolsAndWebNavigation() {
        val spec = RunSpec(RunId("condition"), "check", "thread",
            provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended),
            capabilities = setOf("web", "sandbox"), readOnly = true)
        val tools = toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = spec, scheduleTrigger = { Scheduled(true) })
        val names = tools.definitions().map { it.name }
        assertTrue("web_read_page" in names)
        assertTrue("web_navigate" in names)
        assertFalse(names.any { it.startsWith("phone_") || it == "run_command" || it == "write_file" || it == "web_interact" })
    }
}
