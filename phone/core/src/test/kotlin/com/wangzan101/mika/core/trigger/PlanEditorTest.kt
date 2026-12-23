package com.wangzan101.mika.core.trigger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PlanEditorTest {
    private val now = Instant.parse("2026-11-06T00:00:00Z").toEpochMilli()
    private val zone = "Asia/Shanghai"

    private fun draft() = newPlanDraft(now, java.time.ZoneId.of(zone)).copy(content = "check the weather")

    @Test fun copyingWeeklyPlanKeepsRulesAndStartsEnabledWithFreshHistory() {
        val original = TriggerDefinition(
            "plan", "thread", "goal", now, conditionGoal = "condition", idleOnly = true,
            calendarTime = "08:00", calendarTimes = listOf("08:00", "20:00"),
            calendarDays = listOf(1, 5), calendarZone = zone, notifyWhen = ConditionNotify.EachTimeMet,
            cooldownMs = 300_000, lastConditionMet = true, lastValue = "observed", baselineValue = "base",
            baselineAtMs = now, lastFiredAtMs = now, source = TriggerSource.External,
        )
        val copy = editedTrigger(original.toCopyPlanDraft(now), null, "copy", original.threadId, now)

        assertEquals("copy", copy.id)
        assertEquals(original.threadId, copy.threadId)
        assertEquals(original.goal, copy.goal)
        assertEquals(original.conditionGoal, copy.conditionGoal)
        assertEquals(original.calendarClocks(), copy.calendarClocks())
        assertEquals(original.calendarDays, copy.calendarDays)
        assertEquals(original.calendarZone, copy.calendarZone)
        assertEquals(original.notifyWhen, copy.notifyWhen)
        assertEquals(original.cooldownMs, copy.cooldownMs)
        assertEquals(TriggerSource.User, copy.source)
        assertTrue(copy.idleOnly)
        assertTrue(copy.enabled)
        assertNull(copy.lastConditionMet)
        assertNull(copy.lastValue)
        assertNull(copy.baselineValue)
        assertNull(copy.baselineAtMs)
        assertNull(copy.lastFiredAtMs)
    }

    @Test fun copyingAnExpiredReminderSuggestsAFutureTime() {
        val original = TriggerDefinition("plan", "thread", "remind me", now - 1, reminderText = "remind me")
        val copy = editedTrigger(original.toCopyPlanDraft(now), null, "copy", original.threadId, now)

        assertTrue(copy.nextAtMs > now)
        assertEquals(original.reminderText, copy.reminderText)
        assertTrue(copy.enabled)
    }

    @Test fun copyingAFutureIntervalKeepsItsFirstTimeAndCadence() {
        val original = TriggerDefinition("plan", "thread", "goal", now + 180_000, intervalMs = 900_000)
        val copy = editedTrigger(original.toCopyPlanDraft(now), null, "copy", original.threadId, now)

        assertEquals(original.nextAtMs, copy.nextAtMs)
        assertEquals(original.intervalMs, copy.intervalMs)
        assertTrue(copy.enabled)
    }

    /** 复制页面的「首次执行」要显示成当地时间,不能把 UTC 的 ISO 字符串塞进 yyyy-MM-dd HH:mm 输入框。 */
    @Test fun copyingAFutureOncePlanShowsLocalTimeInsteadOfIso() {
        val original = TriggerDefinition("plan", "thread", "goal", now + 600_000)
        val draft = original.toCopyPlanDraft(now)

        assertEquals(formatPlanEditorTime(original.nextAtMs, draft.zone), draft.firstAt)
        assertFalse(draft.firstAt.contains('T'))
        val copy = editedTrigger(draft, null, "copy", original.threadId, now)
        assertEquals(original.nextAtMs, copy.nextAtMs)
    }

    /** 带秒的计划向上取整到下一分钟:截掉秒后不能落到当前时刻之前,否则保存会被判成「时间不在将来」。 */
    @Test fun copyingAPlanWithSecondsRoundsUpToAWholeLocalMinute() {
        val original = TriggerDefinition("plan", "thread", "goal", now + 30_000)
        val draft = original.toCopyPlanDraft(now)
        val copy = editedTrigger(draft, null, "copy", original.threadId, now)

        assertTrue(copy.nextAtMs > now)
        assertTrue(copy.nextAtMs <= now + 90_000)
        assertEquals(formatPlanEditorTime(copy.nextAtMs, draft.zone), draft.firstAt)
        assertFalse(draft.firstAt.contains('T'))
    }

    /** 过期的固定间隔计划从下一次排期开始,同样不能把 ISO 字符串塞进输入框。 */
    @Test fun copyingAnExpiredIntervalStartsAtItsNextOccurrenceInLocalTime() {
        val original = TriggerDefinition("plan", "thread", "goal", now - 60_000, intervalMs = 300_000)
        val draft = original.toCopyPlanDraft(now)
        val copy = editedTrigger(draft, null, "copy", original.threadId, now)

        assertEquals(now + 240_000, copy.nextAtMs)
        assertEquals(original.intervalMs, copy.intervalMs)
        assertEquals(formatPlanEditorTime(copy.nextAtMs, draft.zone), draft.firstAt)
        assertFalse(draft.firstAt.contains('T'))
    }

    @Test fun copyingAnExpiredIntervalWithAnExecutionWindowKeepsItsCadence() {
        val original = editedTrigger(draft().copy(
            repeat = PlanRepeat.Interval,
            firstAt = "2026-11-06 08:30",
            intervalMinutes = "60",
            executionWindow = PlanExecutionWindow.Custom,
            windowStart = "08:00",
            windowEnd = "18:00",
            enabled = false,
        ), null, "plan", "thread", now)
        val copiedAt = now + 40 * 60_000L
        val draft = original.toCopyPlanDraft(copiedAt)
        val copy = editedTrigger(draft, null, "copy", original.threadId, copiedAt)

        assertEquals("2026-11-06 09:30", draft.firstAt)
        assertEquals(original.nextAtMs + 60 * 60_000L, copy.nextAtMs)
        assertEquals(original.intervalMs, copy.intervalMs)
        assertEquals(original.executionWindows, copy.executionWindows)
        assertEquals(original.executionWindowZone, copy.executionWindowZone)
        assertTrue(copy.enabled)
    }

    @Test fun copyingAnExpiredIntervalKeepsTheLaterOccurrenceOfARepeatedClockTime() {
        val zone = "America/New_York"
        val original = editedTrigger(draft().copy(
            repeat = PlanRepeat.Interval,
            firstAt = "2026-11-01 00:30",
            intervalMinutes = "60",
            zone = zone,
            executionZone = zone,
            executionWindow = PlanExecutionWindow.Custom,
            windowStart = "00:00",
            windowEnd = "08:00",
            enabled = false,
        ), null, "plan", "thread", Instant.parse("2026-11-01T04:00:00Z").toEpochMilli())
        val copiedAt = Instant.parse("2026-11-01T05:40:00Z").toEpochMilli()
        val expected = Instant.parse("2026-11-01T06:30:00Z").toEpochMilli()
        val savedAt = copiedAt + 60_000
        val draft = original.toCopyPlanDraft(copiedAt)
        val preview = editedTrigger(draft, null, "copy", original.threadId, copiedAt)
        val saved = editedTrigger(draft, null, "copy", original.threadId, savedAt)
        val previewedRuns = upcoming(preview, copiedAt, 3)

        assertEquals("2026-11-01 01:30", draft.firstAt)
        assertEquals(expected, saved.nextAtMs)
        assertEquals(listOf(expected, expected + 3_600_000, expected + 7_200_000), previewedRuns)
        assertEquals(previewedRuns, upcoming(saved, savedAt, 3))
        assertEquals(original.intervalMs, saved.intervalMs)
        assertEquals(original.executionWindows, saved.executionWindows)
        assertEquals(original.executionWindowZone, saved.executionWindowZone)
        assertTrue(saved.enabled)
    }

    /** 下一次还在将来的固定间隔计划：它恰好是回拨后重复的钟点时，同样按后一次的偏移保存，不早一小时，也不被判成「时间不在将来」。 */
    @Test fun copyingAFutureIntervalKeepsTheLaterOccurrenceOfARepeatedClockTime() {
        val zone = "America/New_York"
        // 每小时的计划 00:30(夏令时)起跑，跑过两班后下一次是回拨后的 01:30
        val nextAt = Instant.parse("2026-11-01T06:30:00Z").toEpochMilli()
        val original = editedTrigger(draft().copy(
            repeat = PlanRepeat.Interval,
            firstAt = "2026-11-01 00:30",
            intervalMinutes = "60",
            zone = zone,
            executionZone = zone,
            executionWindow = PlanExecutionWindow.Custom,
            windowStart = "00:00",
            windowEnd = "08:00",
            enabled = false,
        ), null, "plan", "thread", Instant.parse("2026-11-01T04:00:00Z").toEpochMilli()).copy(nextAtMs = nextAt)
        val copiedAt = Instant.parse("2026-11-01T05:40:00Z").toEpochMilli()
        val savedAt = copiedAt + 60_000
        val draft = original.toCopyPlanDraft(copiedAt)
        val preview = editedTrigger(draft, null, "copy", original.threadId, copiedAt)
        val saved = editedTrigger(draft, null, "copy", original.threadId, savedAt)

        assertEquals("2026-11-01 01:30", draft.firstAt)
        assertEquals(nextAt, saved.nextAtMs)
        assertEquals(listOf(nextAt, nextAt + 3_600_000), upcoming(saved, savedAt, 2))
        assertEquals(upcoming(preview, copiedAt, 2), upcoming(saved, savedAt, 2))
    }

    /** 模型用 ISO 时间建的一次性计划可以落在回拨后重复的钟点上：复制、保存都还是那一刻，不早一小时，也不被判成「时间不在将来」。 */
    @Test fun copyingAOncePlanKeepsTheLaterOccurrenceOfARepeatedClockTime() {
        val zone = "America/New_York"
        // 回拨后的 01:30(EST)；早的那次 01:30(EDT) 是 05:30Z
        val at = Instant.parse("2026-11-01T06:30:00Z").toEpochMilli()
        val original = editedTrigger(draft().copy(
            firstAt = "2026-11-01T06:30:00Z",
            zone = zone,
            executionZone = zone,
            executionWindow = PlanExecutionWindow.Custom,
            windowStart = "00:00",
            windowEnd = "08:00",
        ), null, "plan", "thread", Instant.parse("2026-11-01T04:00:00Z").toEpochMilli())
        assertEquals(at, original.nextAtMs)

        // 两个 01:30 之前复制，和两个 01:30 之间复制
        for (copiedAt in listOf("2026-11-01T05:00:00Z", "2026-11-01T05:40:00Z").map { Instant.parse(it).toEpochMilli() }) {
            val draft = original.toCopyPlanDraft(copiedAt)
            val preview = editedTrigger(draft, null, "copy", original.threadId, copiedAt)
            val saved = editedTrigger(draft, null, "copy", original.threadId, copiedAt + 60_000)

            assertEquals("2026-11-01 01:30", draft.firstAt)
            assertEquals(at, preview.nextAtMs)
            assertEquals(at, saved.nextAtMs)
            assertNull(saved.intervalMs)
        }
    }

    @Test fun createsOneShotWithIndependentIdentityAndMatchingPreview() {
        val input = draft().copy(firstAt = "2026-11-07 08:30")
        val plan = editedTrigger(input, null, "new-plan", "new-thread", now)

        assertEquals("new-plan", plan.id)
        assertEquals("new-thread", plan.threadId)
        assertEquals("check the weather", plan.goal)
        assertEquals(Instant.parse("2026-11-07T00:30:00Z").toEpochMilli(), plan.nextAtMs)
        assertNull(plan.intervalMs)
        assertNull(plan.calendarTime)
        assertTrue(plan.enabled)
        assertEquals(listOf(plan.nextAtMs), upcoming(plan, now, 3))
    }

    @Test fun createsIntervalAndCalendarRulesInTheirOwnZone() {
        val interval = editedTrigger(draft().copy(
            repeat = PlanRepeat.Interval,
            firstAt = "2026-11-07 08:30",
            intervalMinutes = "90",
        ), null, "interval", "thread", now)
        assertEquals(90 * 60_000L, interval.intervalMs)
        assertEquals(
            listOf(interval.nextAtMs, interval.nextAtMs + 90 * 60_000L, interval.nextAtMs + 180 * 60_000L),
            upcoming(interval, now, 3),
        )

        val weekly = editedTrigger(draft().copy(
            repeat = PlanRepeat.Weekly,
            clock = "09:15",
            weekdays = setOf(1, 5),
            zone = "America/New_York",
        ), null, "weekly", "thread", now)
        assertEquals("09:15", weekly.calendarTime)
        assertEquals("America/New_York", weekly.calendarZone)
        assertEquals(listOf(1, 5), weekly.calendarDays)
        assertEquals(3, upcoming(weekly, now, 3).size)
        assertNull(weekly.intervalMs)
    }

    @Test fun calendarEditsRecalculateChangedSchedulesAndElapsedStarts() {
        val first = Instant.parse("2026-11-20T01:00:00Z").toEpochMilli()
        val original = TriggerDefinition(
            "plan", "thread", "goal", first,
            calendarTime = "09:00", calendarZone = zone, calendarDays = listOf(5),
        )
        val draft = original.toPlanDraft()
        val changes = listOf(
            draft.copy(clock = "10:00") to "2026-11-06T02:00:00Z",
            draft.copy(zone = "UTC") to "2026-11-06T09:00:00Z",
            draft.copy(weekdays = setOf(1)) to "2026-11-09T01:00:00Z",
            draft.copy(repeat = PlanRepeat.Daily) to "2026-11-06T01:00:00Z",
        )
        for ((changed, expected) in changes) {
            val edited = editedTrigger(changed, original, "unused", "unused", now)
            assertEquals(Instant.parse(expected).toEpochMilli(), edited.nextAtMs)
        }

        val edited = editedTrigger(draft.copy(content = "new goal"), original, "unused", "unused", first)
        assertEquals(Instant.parse("2026-11-27T01:00:00Z").toEpochMilli(), edited.nextAtMs)
    }

    @Test fun contentEditsKeepTheIdleWaitOfPlansWithoutAnExecutionWindow() {
        // 随时执行、只在空闲时执行:到点时忙,没被认领,排期停在今天 08:00
        val due = Instant.parse("2026-11-20T00:00:00Z").toEpochMilli()
        val savedAt = due + 30 * 60_000
        val original = TriggerDefinition(
            "plan", "thread", "goal", due, idleOnly = true,
            calendarTime = "08:00", calendarZone = zone,
        )
        assertNull(original.executionWindowZone)

        val edited = editedTrigger(original.toPlanDraft().copy(content = "new goal"), original, "plan", "thread", savedAt)
        assertEquals(due, edited.nextAtMs)
        assertTrue(edited.idleOnly)

        // 明确改了时段(随时 → 低价时段)仍按新规则重算到明天
        val windowed = editedTrigger(original.toPlanDraft().copy(
            content = "new goal", executionWindow = PlanExecutionWindow.DeepSeekOffPeak,
        ), original, "plan", "thread", savedAt)
        assertEquals(Instant.parse("2026-11-21T00:00:00Z").toEpochMilli(), windowed.nextAtMs)
    }

    @Test fun editsWithoutChangingOwnershipOrUnrelatedConditionHistory() {
        val original = TriggerDefinition(
            "plan", "thread", "old", now + 60_000,
            conditionGoal = "price is below 10",
            enabled = false,
            idleOnly = true,
            lastConditionMet = false,
            lastValue = "12",
            baselineValue = "11",
            baselineAtMs = 123,
            lastFiredAtMs = 100,
            cooldownMs = 300_000,
        )
        val edited = editedTrigger(original.toPlanDraft().copy(
            content = "new goal",
            firstAt = "2026-11-08 10:00",
        ), original, "ignored", "ignored", now)

        assertEquals("plan", edited.id)
        assertEquals("thread", edited.threadId)
        assertEquals("new goal", edited.goal)
        assertFalse(edited.enabled)
        assertTrue(edited.idleOnly)
        assertEquals(false, edited.lastConditionMet)
        assertEquals("12", edited.lastValue)
        assertEquals("11", edited.baselineValue)
        assertEquals(123L, edited.baselineAtMs)
        assertEquals(100L, edited.lastFiredAtMs)
    }

    @Test fun changedConditionStartsWithFreshComparisonState() {
        val original = TriggerDefinition(
            "plan", "thread", "goal", now + 60_000,
            conditionGoal = "old condition",
            lastConditionMet = true,
            lastValue = "old",
            baselineValue = "base",
            baselineAtMs = 123,
            lastFiredAtMs = 100,
        )
        val edited = editedTrigger(original.toPlanDraft().copy(condition = "new condition"), original, "x", "y", now)

        assertEquals("new condition", edited.conditionGoal)
        assertNull(edited.lastConditionMet)
        assertNull(edited.lastValue)
        assertNull(edited.baselineValue)
        assertNull(edited.baselineAtMs)
        assertNull(edited.lastFiredAtMs)
    }

    @Test fun fixedReminderUsesOneTextAndRejectsCondition() {
        val reminder = editedTrigger(draft().copy(
            content = "take a break",
            reminder = true,
            firstAt = "2026-11-07 08:30",
        ), null, "reminder", "thread", now)
        assertEquals("take a break", reminder.goal)
        assertEquals("take a break", reminder.reminderText)
        assertNull(reminder.conditionGoal)

        assertInvalid(draft().copy(reminder = true, condition = "something changed"), PlanValidation.ReminderWithCondition)
    }

    @Test fun executionWindowPresetsAndCustomTimesSurviveEditing() {
        val offPeak = editedTrigger(draft().copy(
            executionWindow = PlanExecutionWindow.DeepSeekOffPeak,
        ), null, "off-peak", "thread", now)
        assertEquals("UTC", offPeak.executionWindowZone)
        assertEquals(DEEPSEEK_OFF_PEAK_WINDOWS, offPeak.executionWindows)
        assertEquals(PlanExecutionWindow.DeepSeekOffPeak, offPeak.toPlanDraft().executionWindow)

        val custom = editedTrigger(draft().copy(
            executionWindow = PlanExecutionWindow.Custom,
            windowStart = "22:00", windowEnd = "02:00",
        ), null, "custom", "thread", now)
        assertEquals(zone, custom.executionWindowZone)
        assertEquals(listOf(ExecutionWindow(22 * 60, 2 * 60)), custom.executionWindows)
        assertEquals("22:00", custom.toPlanDraft().windowStart)
        assertEquals("02:00", custom.toPlanDraft().windowEnd)

        val copy = editedTrigger(custom.toCopyPlanDraft(now), null, "copy", "thread", now)
        assertEquals(custom.executionWindows, copy.executionWindows)
        assertEquals(custom.executionWindowZone, copy.executionWindowZone)
    }

    @Test fun unchangedOneShotKeepsSecondsWithIndependentCustomZone() {
        val customZone = if (java.time.ZoneId.systemDefault().id == "UTC") "Asia/Shanghai" else "UTC"
        val nextAt = Instant.parse("2026-11-07T01:30:45.123Z").toEpochMilli()
        val original = TriggerDefinition(
            "plan", "thread", "goal", nextAt,
            executionWindowZone = customZone, executionWindows = listOf(ExecutionWindow(22 * 60, 2 * 60)),
        )

        val edited = editedTrigger(original.toPlanDraft().copy(content = "new goal"), original, "ignored", "ignored", now)

        assertEquals(nextAt, edited.nextAtMs)
        assertEquals(customZone, edited.executionWindowZone)
    }

    @Test fun calendarAndCustomExecutionZonesSurviveEditingIndependently() {
        val original = TriggerDefinition(
            "plan", "thread", "goal", now,
            calendarTime = "09:00", calendarZone = "UTC",
            executionWindowZone = "Asia/Shanghai", executionWindows = listOf(ExecutionWindow(22 * 60, 2 * 60)),
        )

        val edited = editedTrigger(original.toPlanDraft(), original, "ignored", "ignored", now)

        assertEquals("UTC", edited.calendarZone)
        assertEquals("Asia/Shanghai", edited.executionWindowZone)
    }

    @Test fun remindersClearExecutionWindowsAndInvalidCustomTimesAreRejected() {
        val original = editedTrigger(draft().copy(
            executionWindow = PlanExecutionWindow.Custom,
            windowStart = "22:00", windowEnd = "02:00",
        ), null, "windowed", "thread", now)
        val reminder = editedTrigger(original.toPlanDraft().copy(reminder = true), original, "ignored", "ignored", now)
        assertTrue(reminder.executionWindows.isEmpty())
        assertNull(reminder.executionWindowZone)

        assertInvalid(draft().copy(executionWindow = PlanExecutionWindow.Custom, windowStart = "22:00", windowEnd = "22:00"), PlanValidation.InvalidExecutionWindow)
        assertInvalid(draft().copy(executionWindow = PlanExecutionWindow.Custom, windowStart = "24:00"), PlanValidation.InvalidExecutionWindow)
        assertInvalid(draft().copy(executionWindow = PlanExecutionWindow.Custom, windowEnd = "25:00"), PlanValidation.InvalidExecutionWindow)
    }

    @Test fun rejectsInvalidTimesRangesAndWeekdays() {
        assertInvalid(draft().copy(content = " "), PlanValidation.MissingContent)
        assertInvalid(draft().copy(firstAt = "2026-02-30 08:30"), PlanValidation.InvalidFirstTime)
        assertInvalid(draft().copy(firstAt = "2026-11-05 08:30"), PlanValidation.TimeNotFuture)
        assertInvalid(draft().copy(zone = "not/a zone"), PlanValidation.InvalidZone)
        assertInvalid(draft().copy(repeat = PlanRepeat.Interval, intervalMinutes = "0"), PlanValidation.InvalidInterval)
        assertInvalid(draft().copy(repeat = PlanRepeat.Daily, clock = "25:00"), PlanValidation.InvalidClock)
        assertInvalid(draft().copy(repeat = PlanRepeat.Weekly, weekdays = emptySet()), PlanValidation.InvalidWeekdays)
        assertInvalid(draft().copy(condition = "ready", cooldownMinutes = "-1"), PlanValidation.InvalidCooldown)
    }

    @Test fun conditionOptionsAreClearedWithCondition() {
        val original = TriggerDefinition(
            "plan", "thread", "goal", now + 60_000,
            conditionGoal = "ready",
            notifyWhen = ConditionNotify.EachTimeMet,
            cooldownMs = 600_000,
            lastValue = "yes",
        )
        val edited = editedTrigger(original.toPlanDraft().copy(condition = ""), original, "x", "y", now)

        assertNull(edited.conditionGoal)
        assertNull(edited.cooldownMs)
        assertNull(edited.lastValue)
    }

    @Test fun preauthorizedCallNumberIsNormalizedAndRejectsCodesOrJunk() {
        val base = draft().copy(firstAt = "2026-11-07 08:30")
        assertEquals("+12025550123", editedTrigger(base.copy(preauthorizedCallNumber = " +1 (202) 555-0123 "), null, "id", "t", now).preauthorizedCallNumber)
        assertNull(editedTrigger(base.copy(preauthorizedCallNumber = "  "), null, "id", "t", now).preauthorizedCallNumber)
        assertNull(editedTrigger(base.copy(reminder = true, preauthorizedCallNumber = "+12025550123"), null, "id", "t", now).preauthorizedCallNumber)
        assertInvalid(base.copy(preauthorizedCallNumber = "*#06#"), PlanValidation.InvalidCallNumber)
        assertInvalid(base.copy(preauthorizedCallNumber = "call mom"), PlanValidation.InvalidCallNumber)
    }

    private fun assertInvalid(input: PlanDraft, expected: PlanValidation) {
        val error = runCatching { editedTrigger(input, null, "id", "thread", now) }.exceptionOrNull()
        assertTrue("expected $expected but got $error", error is PlanValidationException)
        assertEquals(expected, (error as PlanValidationException).reason)
    }
}
