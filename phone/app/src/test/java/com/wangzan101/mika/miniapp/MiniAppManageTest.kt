package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.FeedDecl
import com.wangzan101.mika.core.miniapp.FeedOn
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.core.miniapp.LogLine
import com.wangzan101.mika.core.miniapp.NotificationOn
import com.wangzan101.mika.core.miniapp.ScheduleOn
import com.wangzan101.mika.miniapp.ui.FeedControl
import com.wangzan101.mika.miniapp.ui.LogBatch
import com.wangzan101.mika.miniapp.ui.LogSource
import com.wangzan101.mika.miniapp.ui.UndoOutcome
import com.wangzan101.mika.miniapp.ui.feedControl
import com.wangzan101.mika.miniapp.ui.logBatches
import com.wangzan101.mika.miniapp.ui.logSource
import com.wangzan101.mika.miniapp.ui.shownApps
import com.wangzan101.mika.miniapp.ui.undoOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** 管理页（数据来源、变化记录）里不碰安卓的规则。 */
class MiniAppManageTest {
    @Test fun undoOutcomeIsHonest() {
        assertEquals(UndoOutcome.Done, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L))))
        // 跳过了之后又改过的字段：不能只说「已撤销」
        assertEquals(UndoOutcome.Partial, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L), "skipped later edits: amount")))
        // 撤销插入时那一行后来改过：行删了、改动跟着没了，不说成「之后又改过的没动」；和真跳过的混在一起时仍是一部分
        assertEquals(UndoOutcome.EditsRemoved, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L), "removed later edits: note")))
        assertEquals(UndoOutcome.Partial, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L, 2L), "skipped later edits: entries#2.amount; removed later edits: entries#1.note")))
        assertEquals(UndoOutcome.AlreadyUndone, undoOutcome(ActionResult.Rejected("already_undone", "x")))
        assertEquals(UndoOutcome.NothingLeft, undoOutcome(ActionResult.Rejected("nothing_to_undo", "x")))
        assertEquals(UndoOutcome.Failed, undoOutcome(ActionResult.Rejected("no_batch", "x")))
        assertEquals(UndoOutcome.Failed, undoOutcome(null))
    }

    @Test fun sourcesAreNamedByKind() {
        assertEquals(LogSource.You, logSource("user"))
        assertEquals(LogSource.Mika, logSource("mika:run-1"))
        assertEquals(LogSource.Computer, logSource("mcp"))
        assertEquals(LogSource.Feed, logSource("feed:bank"))
        assertEquals(LogSource.Script, logSource("script:categorize"))
        assertEquals(LogSource.Import, logSource("import"))
        assertEquals(LogSource.Other, logSource("something"))
    }

    @Test fun linesOfOneBatchBecomeOneRowAndOnlyOthersWritesCanBeUndone() {
        val lines = listOf(
            LogLine(4, 400, "feed:bank", "add", "insert", "entries", "entries +2"),
            LogLine(4, 400, "feed:bank", "tag", "insert", "tags", "tags +1"),
            LogLine(3, 300, "mika:r1", "add", "insert", "entries", "entries +1"),
            LogLine(2, 200, "user", "add", "insert", "entries", "entries +1"),
        )
        assertEquals(
            listOf(
                LogBatch(4, 400, "feed:bank", listOf("add", "tag"), listOf("entries +2", "tags +1"), undoable = true),
                // 已经撤销过的不再给撤销；用户自己写的本来就不给
                LogBatch(3, 300, "mika:r1", listOf("add"), listOf("entries +1"), undoable = false),
                LogBatch(2, 200, "user", listOf("add"), listOf("entries +1"), undoable = false),
            ),
            logBatches(lines, undone = setOf(3L)),
        )
    }

    @Test fun notificationFeedWithoutAccessAsksForItFirst() {
        assertEquals(FeedControl.GrantAccess, feedControl(notification = true, enabled = false, authorized = false))
        // 已经开着的照样能关掉
        assertEquals(FeedControl.Switch, feedControl(notification = true, enabled = true, authorized = false))
        assertEquals(FeedControl.Switch, feedControl(notification = true, enabled = false, authorized = true))
        assertEquals(FeedControl.Switch, feedControl(notification = false, enabled = false, authorized = false))
    }

    @Test fun boundAppsWinOverTheManifestsApps() {
        val feed = FeedDecl("notice", "取件码", FeedOn(notification = NotificationOn(listOf("com.courier"), "x")), "add")
        assertEquals(listOf("com.courier"), shownApps(null, feed))
        assertEquals(listOf("com.courier"), shownApps(FeedState(), feed))
        assertEquals(listOf("com.mine"), shownApps(FeedState(apps = listOf("com.mine")), feed))
        val timed = FeedDecl("daily", "每天", FeedOn(schedule = ScheduleOn(everyMinutes = 60)), "add")
        assertEquals(emptyList<String>(), shownApps(FeedState(apps = listOf("com.mine")), timed))
    }
}
