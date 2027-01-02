package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskTranscriptTest {
    private val asked = Turn("帮我比较三款扫地机器人", "好的,我去查。", DeskTurn.STATUS, deskTasks = listOf("t1"), via = "Claude")
    private val report = Turn("", "比完了:石头 P10 最合适。", DeskTurn.REPORT_STATUS, deskTasks = listOf("t1"))
    private val typed = Turn("再查一下价格", "", DeskTurn.STATUS, note = "模型没有回应")

    private fun running(steps: Int) = DeskTaskView(
        "t2", "查价格", DeskTaskPhase.Running, "打开京东", null,
        steps = (1..steps).map { DeskStep("第 $it 步", it.toLong()) },
    )

    @Test fun wholeConversationGolden() {
        val text = DeskTranscript.render(
            listOf(
                DeskTranscript.Row(asked),
                DeskTranscript.Row(report, listOf(DeskTranscript.Item("f1", "扫地机器人对比.md", 18_432), DeskTranscript.Item("p1", "图.png", 2_400_000, "image"))),
                DeskTranscript.Row(typed),
            ),
            listOf(running(2)),
        )
        assertEquals(
            """
            User (via Claude): 帮我比较三款扫地机器人
            Galaxy: 好的,我去查。
              started task_id t1
            Galaxy: 比完了:石头 P10 最合适。
            [task_id t1]
              file f1: 扫地机器人对比.md (18 KB)
              image p1: 图.png (2.3 MB)
            User: 再查一下价格
            Galaxy could not reply: 模型没有回应

            In progress:
            - task_id t2 · 查价格 · running · 第 1 步 → 第 2 步
            """.trimIndent(),
            text,
        )
    }

    @Test fun deskHistoryMarksWhereTheWordsCameFrom() {
        assertEquals("(via Claude) 帮我比较三款扫地机器人", DeskTranscript.user(asked))
        assertEquals("再查一下价格", DeskTranscript.user(typed))
        assertEquals("比完了:石头 P10 最合适。\n[task_id t1]", DeskTranscript.mika(report))
    }

    @Test fun nothingNewAfterTheCursor() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val delta = DeskFeed.since(rows, listOf(running(2)), DeskFeed.Cursor.decode(cursor.encode()))
        assertEquals("", delta.text)
        assertFalse(delta.urgent)
    }

    @Test fun changingOnlyTheAvailableAnswersWakesTheCaller() {
        fun asking(options: List<String>) = running(2).copy(
            state = DeskTaskPhase.NeedsYou, need = DeskNeed("要哪个颜色?", options),
        )
        val original = asking(listOf("黑", "白"))
        val cursor = DeskFeed.Cursor.decode(DeskFeed.cursor(emptyList(), listOf(original)).encode())
        for (options in listOf(listOf("黑", "蓝"), listOf("白", "黑"), emptyList())) {
            val current = listOf(asking(options))
            val delta = DeskFeed.since(emptyList(), current, cursor)
            assertTrue(delta.urgent)
            assertEquals(DeskBoard.render(current), delta.text)
            assertEquals("", DeskFeed.since(emptyList(), current, delta.cursor).text)
        }
    }

    @Test fun newStepsAreListedWithoutWakingTheCaller() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val delta = DeskFeed.since(rows, listOf(running(4)), cursor)
        assertEquals("- task_id t2 · 查价格 · new steps: 第 3 步 → 第 4 步", delta.text)
        assertFalse(delta.urgent)
    }

    @Test fun aReportOrAQuestionWakesTheCaller() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val reported = DeskFeed.since(rows + DeskTranscript.Row(report), emptyList(), cursor)
        assertTrue(reported.urgent)
        assertTrue(reported.text.startsWith("Galaxy: 比完了"))
        val asking = running(2).copy(state = DeskTaskPhase.NeedsYou, need = DeskNeed("要哪个颜色?", listOf("黑", "白")))
        val question = DeskFeed.since(rows, listOf(asking), cursor)
        assertTrue(question.urgent)
        assertEquals("- task_id t2 · 查价格 · needs_you · 第 1 步 → 第 2 步 · waiting on the user for: 要哪个颜色? (options: 黑 | 白)", question.text)
    }

    @Test fun lateTurnBeforeAnAlreadyDeliveredReportIsNotSkipped() {
        val seen = DeskTranscript.Row(report)
        val cursor = DeskFeed.cursor(listOf(seen), emptyList())
        val incoming = DeskTranscript.Row(asked)
        val delta = DeskFeed.since(listOf(incoming, seen), emptyList(), DeskFeed.Cursor.decode(cursor.encode()))
        assertEquals(DeskTranscript.row(incoming), delta.text)
        assertTrue(delta.urgent)
        assertEquals("", DeskFeed.since(listOf(incoming, seen), emptyList(), delta.cursor).text)
    }

    @Test fun editingOrReplacingATurnWithoutChangingTheCountDeliversItsNewVersion() {
        val original = DeskTranscript.Row(asked.copy(runId = "one"))
        val cursor = DeskFeed.cursor(listOf(original), emptyList())
        for (turn in listOf(original.turn.copy(outcome = "改过的结果"), original.turn.copy(runId = "two"))) {
            val row = DeskTranscript.Row(turn)
            assertEquals(DeskTranscript.row(row), DeskFeed.since(listOf(row), emptyList(), cursor).text)
        }
    }

    @Test fun identicalRowsWithoutRunIdsAreCountedSeparately() {
        val row = DeskTranscript.Row(asked)
        val cursor = DeskFeed.cursor(listOf(row), emptyList())
        assertEquals(DeskTranscript.row(row), DeskFeed.since(listOf(row, row), emptyList(), cursor).text)
    }

    @Test fun longConversationsBoundTheCursorAndResyncAfterOlderEdits() {
        val rows = (1..500).map { DeskTranscript.Row(asked.copy(runId = "run-$it")) }
        val encoded = DeskFeed.cursor(rows, emptyList()).encode()
        assertTrue(encoded.length < 1024)
        val cursor = DeskFeed.Cursor.decode(encoded)
        assertEquals("", DeskFeed.since(rows, emptyList(), cursor).text)
        val changed = listOf(DeskTranscript.Row(typed)) + rows.drop(1)
        assertTrue(DeskFeed.since(changed, emptyList(), cursor).text.startsWith("User: 再查一下价格"))
    }

    @Test fun aShortenedConversationStartsOver() {
        val rows = listOf(DeskTranscript.Row(asked), DeskTranscript.Row(report))
        val cursor = DeskFeed.cursor(rows, emptyList())
        val delta = DeskFeed.since(rows.take(1), emptyList(), cursor)
        assertEquals(DeskTranscript.row(DeskTranscript.Row(asked)), delta.text)
        assertEquals(1, delta.cursor.turns)
    }

    @Test fun unreadableCursorIsNoCursor() {
        assertNull(DeskFeed.Cursor.decode("not a cursor"))
        assertNull(DeskFeed.Cursor.decode(null))
    }

    // 说了话又没回完的(后面一步的模型出错):存下的一轮 outcome 和 note 并存,说过的话和原因都要给,和界面上标成失败的一致
    @Test fun aReplyThatStoppedHalfwayKeepsTheReason() {
        val halfway = Turn("打开设置", "好的,我来打开。", DeskTurn.STATUS, note = "网络连接失败", deskTasks = listOf("t1"), via = "Claude")
        assertEquals(
            """
            User (via Claude): 打开设置
            Galaxy: 好的,我来打开。
            Galaxy could not finish its reply: 网络连接失败
              started task_id t1
            """.trimIndent(),
            DeskTranscript.row(DeskTranscript.Row(halfway)),
        )
        // 没说一个字就失败的那种还是原来的一行
        assertEquals("User: 再查一下价格\nGalaxy could not reply: 模型没有回应", DeskTranscript.row(DeskTranscript.Row(typed)))
    }

    @Test fun theFeedCarriesTheReasonWhenAReplyStoppedHalfway() {
        val halfway = DeskTranscript.Row(Turn("打开设置", "好的,我来打开。", DeskTurn.STATUS, note = "网络连接失败"))
        val delta = DeskFeed.since(listOf(halfway), emptyList(), null)
        assertTrue(delta.urgent)
        assertEquals("User: 打开设置\nGalaxy: 好的,我来打开。\nGalaxy could not finish its reply: 网络连接失败", delta.text)
    }
}
