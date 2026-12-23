package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.agent.GeneratedVideo
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.frontdesk.DeskNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 前台写进会话的轮次重读出来:前台的一问一答带着它派出的任务,汇报是一句正常的回话,不是失败。 */
class ChatReduceDeskReportTest {
    @Test fun deskReportRowRendersAsAReply() {
        val exchange = ChatReduce.fromTurn(Turn(userText = "", outcome = "订票：办好了：明早 8 点", status = DeskNotifier.STATUS))
        val status = exchange.status
        assertTrue("desk_report 不能显示成失败: $status", status is ExchangeStatus.Done)
        assertEquals("订票：办好了：明早 8 点", (status as ExchangeStatus.Done).answer)
        assertEquals("", exchange.goal)
        // 画成一句前台回话
        assertEquals("订票：办好了：明早 8 点", exchange.deskReply)
    }

    /** 汇报那一行重读出来也带着后台任务的小应用标记，画出小应用卡片那一行（自动滚到末尾、跳转按同一份行 key 数）。 */
    @Test fun deskReportRowKeepsItsMiniApps() {
        val marks = listOf(MiniAppMark("ledger-3f9a", "账本"), MiniAppMark("ledger-3f9a", "账本", batch = 3))
        val ex = ChatReduce.fromTurn(Turn(userText = "", outcome = "记好了", status = DeskNotifier.STATUS, miniapps = marks))
        assertEquals(marks, ex.miniapps)
        assertEquals(listOf("r0", "ma0"), chatItemKeys(listOf(ex), kept = null, phoneSetupRow = null, hasBlocked = false))
        // 任务那一轮也一样：小应用那行排在文件卡片前面
        val task = ChatReduce.fromTurn(Turn("午饭 35", "记好了", "succeeded", runId = "r1", miniapps = marks))
        assertEquals(listOf("u0", "s0", "r0", "ma0"), chatItemKeys(listOf(task), kept = null, phoneSetupRow = null, hasBlocked = false))
    }

    /** 汇报那一行重读出来带着任务生成的图和视频,和普通一轮一样各占一行;回话正文里已引用的不再画一遍(行 key 跟着算)。 */
    @Test fun deskReportRowKeepsItsPhotosAndVideos() {
        val photos = listOf(GeneratedPhoto("/workspace/out/image/a.png"), GeneratedPhoto("/workspace/out/image/b.png"))
        val videos = listOf(GeneratedVideo("/workspace/out/video/c.mp4"))
        val ex = ChatReduce.fromTurn(Turn("", "海报好了", DeskNotifier.STATUS, deskTasks = listOf("c1"), photos = photos, videos = videos))
        assertEquals(photos, ex.deskPhotos)
        assertEquals(videos, ex.deskVideos)
        assertEquals(listOf("r0", "p0", "vi0"), chatItemKeys(listOf(ex), kept = null, phoneSetupRow = null, hasBlocked = false))
        val cited = ChatReduce.fromTurn(Turn("", "![海报](/workspace/out/image/a.png) [视频](/workspace/out/video/c.mp4)", DeskNotifier.STATUS,
            deskTasks = listOf("c1"), photos = photos, videos = videos))
        assertEquals(listOf(photos[1]), cited.deskPhotos)
        assertEquals(listOf("r0", "p0"), chatItemKeys(listOf(cited), kept = null, phoneSetupRow = null, hasBlocked = false))
        // 普通一轮的音频、照片、视频行也在行 key 里
        val task = ChatReduce.fromTurn(Turn("画海报", "好了", "succeeded", runId = "r1", photos = photos, videos = videos))
        assertEquals(listOf("u0", "s0", "r0", "p0", "vi0"), chatItemKeys(listOf(task), kept = null, phoneSetupRow = null, hasBlocked = false))
    }

    @Test fun deskTurnRestoresBubbleReplyAndCards() {
        val ex = ChatReduce.fromTurn(Turn("帮我订日料,再查汇率", "好,两件都交给后面了。", DeskTurn.STATUS, runId = "desk:1",
            deskTasks = listOf("c1", "c2")))
        assertEquals("帮我订日料,再查汇率", ex.goal)
        assertEquals("好,两件都交给后面了。", ex.deskReply)
        assertEquals(listOf("c1", "c2"), ex.deskTasks)
        assertTrue(ex.status is ExchangeStatus.Done)
        assertEquals("desk:1", ex.runId)
        assertEquals(null, ex.recordedRun)
    }

    @Test fun restoredDeskRowsKeepOrderAndNoEmptyDoneBubble() {
        val turns = listOf(
            Turn("帮我订日料", "好,我让后面去订。", DeskTurn.STATUS, runId = "desk:1", deskTasks = listOf("c1")),
            // 只派了单、前台一句话没说(通话里常见):只有用户气泡,不画空的「完成」
            Turn("顺便查汇率", "", DeskTurn.STATUS, deskTasks = listOf("c2")),
            Turn("", "订日料:办好了", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
            Turn("谢谢", "不客气。", DeskTurn.STATUS, runId = "desk:3"),
        )
        val exchanges = turns.map(ChatReduce::fromTurn)
        assertEquals(listOf("好,我让后面去订。", "", "订日料:办好了", "不客气。"), exchanges.map { it.deskReply })
        assertTrue(exchanges.all { it.status is ExchangeStatus.Done })
        assertTrue(deskReplyShown(exchanges[0]))
        assertTrue(!deskReplyShown(exchanges[1]))
        // 汇报那一行指的是派过的那件,不算新派(「这个对话里的事」不重复列);对话里不夹任务卡片
        assertEquals(emptyList<String>(), exchanges[2].deskCards)
        assertEquals("c1", exchanges[2].deskRef)
        assertEquals(
            listOf("u0", "r0", "u1", "r1", "r2", "u3", "r3"),
            chatItemKeys(exchanges, kept = null, phoneSetupRow = null, hasBlocked = false),
        )
    }
}
