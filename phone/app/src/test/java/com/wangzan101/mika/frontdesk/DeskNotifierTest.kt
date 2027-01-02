package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.agent.GeneratedVideo
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.frontdesk.ActionKind
import com.wangzan101.mika.core.frontdesk.DeskEvent
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.i18n.ChineseTexts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeskNotifierTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    @Test fun sinkAppendsTurnAndNotifies() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("帮我订票", "好的", "desk", deskTasks = listOf("c1")))
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "订好了明早 8 点的票"), "订票"))

        val last = store.turns("p").last()
        assertEquals(DeskNotifier.STATUS, last.status)
        assertEquals("", last.userText)
        assertEquals(listOf("c1"), last.deskTasks)
        // 办好了写后台给的结果原文,不加任务名、不截断
        assertEquals("订好了明早 8 点的票", last.outcome)
        val notice = notices.single()
        assertEquals("p", notice.conversationId)
        assertEquals("订票", notice.title)
        assertFalse(notice.needsYou)
    }

    // 要用户回答、确认、接管的:任务自己发带按钮的「需要你处理」通知;前台兜底不写行(聊天页对话末尾有问题卡),也不发第二条。
    @Test fun needsYouWritesNoRowAndNoSecondNotification() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "要几点的车?", null), "订票"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Confirm), "订票"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Takeover), "订票"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    // 前置条件不满足:任务不另发提醒,前台这一条就是「需要你处理」。
    @Test fun prerequisiteStillNotifiesAsNeedsYou() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Prerequisite), "订票"))
        assertTrue(notices.single().needsYou)
    }

    // 每种事件都有一句非空的话(包括排队位置)。
    @Test fun everyEventHasCopy() {
        val events = listOf(
            DeskEvent.Started("c"), DeskEvent.Queued("c", 2), DeskEvent.Progress("c", "打开日历"),
            DeskEvent.NeedsAnswer("c", "哪天?", listOf("今天", "明天")),
            DeskEvent.NeedsAction("c", ActionKind.Confirm),
            DeskEvent.NeedsAction("c", ActionKind.Takeover),
            DeskEvent.NeedsAction("c", ActionKind.Prerequisite),
            DeskEvent.Succeeded("c", "好了"), DeskEvent.Failed("c", "没网"), DeskEvent.Cancelled("c"),
        )
        val lines = events.map(DeskNotifier::line)
        lines.forEach { assertTrue(it.isNotBlank()) }
        assertTrue(lines[1].contains("2"))
        assertEquals(events.size, lines.toSet().size)
    }

    // 页面不在时:排队、开始、进度都不写行也不发通知(聊天页的进度条看任务的实时状态)。
    @Test fun queueStartAndProgressWriteNothing() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Queued("c1", 1), "查天气"))
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "查天气"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "打开天气"), "查天气"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    // 一件事从开始到收尾,会话里只留收尾那一行:办好了是原文,没办成是「这件:…」一句。
    @Test fun onlyTheEndingIsWritten() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notifier = DeskNotifier(store) { }
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "订票"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "要几点的车?", null), "订票"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "填乘车人"), "订票"))
        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "订好了"), "订票"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "没网"), "查汇率"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals(2, rows.size)
        assertEquals("订好了", rows[0])
        assertTrue(rows[1], rows[1].contains("查汇率") && rows[1].contains("没网"))
    }

    // 页面不在时,停下的那件也把交代带回会话(原文、不发通知);没办成的那一句后面接上已做完的进度
    @Test fun closingNotesAreWrittenBack() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Cancelled("c1", "搜到了 3 家,还没比价"), "比价"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "没网", "已经登录"), "订票"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals("搜到了 3 家,还没比价", rows[0])
        assertTrue(rows[1], rows[1].contains("没网") && rows[1].endsWith("\n已经登录"))
        assertEquals(listOf("订票"), notices.map { it.title })
    }

    // 通知正文是纯文字:任务回答里的 Markdown 记号不原样出现在通知里;写回会话的那行照旧保留(聊天页会渲染)。
    @Test fun notificationTextHasNoMarkdown() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }
            .record("p", DeskReport(DeskEvent.Succeeded("c1", "安卓版本号是 **14**,见 `关于手机`"), "查看安卓版本号"))
        val text = notices.single().text
        assertTrue(text, text.contains("安卓版本号是 14,见 关于手机"))
        assertFalse(text, text.contains("*") || text.contains("`"))
        assertTrue(store.turns("p").last().outcome.contains("**14**"))
    }

    // 页面不在时写回的汇报行也带上这件任务最近一轮导出的文件(文件卡片);办好了、没办成都带,只取这件任务自己的。
    @Test fun reportRowCarriesTheTasksLatestFiles() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("导出账单和发票", "好的", "desk", deskTasks = listOf("c1", "c2")),
            listOf(SharedFile("p.txt", 3, "Download/Galaxy/p.txt", "content://p")))
        store.append("c1", Turn("导出账单", "导出好了", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/Galaxy/a.xlsx", "content://x")))
        store.append("c2", Turn("导出发票", "没网", "failed"), listOf(SharedFile("b.pdf", 2, "Download/Galaxy/b.pdf", "content://y")))
        val notifier = DeskNotifier(store) { }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "导出好了"), "导出账单"))
        assertEquals(listOf("a.xlsx"), store.records("p").last().second.map { it.name })
        assertEquals(store.records("c1").last().second, store.records("p").last().second)

        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "没网"), "导出发票"))
        assertEquals(store.records("c2").last().second, store.records("p").last().second)
    }

    // 任务最近一轮没有导出文件时汇报行不带文件:更早一轮导出的不算。
    @Test fun reportRowHasNoFilesWhenTheLatestTurnExportedNone() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("c1", Turn("导出账单", "导出好了", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/Galaxy/a.xlsx", "content://x")))
        store.append("c1", Turn("账单一共几笔?", "12 笔", "succeeded"))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "12 笔"), "数账单"))
        val (turn, files) = store.records("p").last()
        assertEquals("12 笔", turn.outcome)
        assertTrue(files.toString(), files.isEmpty())
    }

    // 页面不在时写回的汇报行也带上这件任务最近一轮存的小应用、写进小应用的几批(小应用卡片和「已记进…」那一行)
    @Test fun reportRowCarriesTheTasksMiniApps() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val marks = listOf(MiniAppMark("ledger-3f9a", "账本"), MiniAppMark("ledger-3f9a", "账本", 3L))
        store.append("c1", Turn("帮我做个记账的小应用", "做好了", "succeeded", miniapps = marks))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "做记账小应用"))
        assertEquals(marks, store.turns("p").last().miniapps)
    }

    @Test fun reportKeepsWorkspaceAudioForExternalRead() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val audio = GeneratedAudio("/workspace/out/audio/line.wav", 1200, "你好", 42)
        store.append("c1", Turn("生成语音", "做好了", "succeeded", audios = listOf(audio)))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "生成语音"))
        val records = store.records("p")
        assertEquals(listOf(audio), records.single().first.audios)
        val file = ExternalDeskEntry.Located.items("p", records).single()
        assertEquals("audio", file.item.kind)
        assertEquals("line.wav", file.item.name)
        assertTrue(file.item.id.isNotBlank())
        assertEquals(audio.path, file.path)
        assertEquals(listOf("c1"), file.workspaces)
    }

    // 汇报行带上这件任务这一轮生成的图和视频(照片格子、视频卡片),记在汇报那一轮里:任务之后被续聊、生成了新图,旧汇报也不变
    @Test fun reportRowCarriesTheTasksPhotosAndVideos() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photos = listOf(GeneratedPhoto("/workspace/out/image/poster.png", 1024, 1536))
        val videos = listOf(GeneratedVideo("/workspace/out/video/clip.mp4", 5000))
        store.append("c1", Turn("画张海报再做段视频", "做好了", "succeeded", photos = photos, videos = videos))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "做海报"))
        store.append("c1", Turn("再画一张", "又画了一张", "succeeded", photos = listOf(GeneratedPhoto("/workspace/out/image/new.png"))))
        val report = store.turns("p").last()
        assertEquals(photos, report.photos)
        assertEquals(videos, report.videos)
    }

    // 电脑上的 AI 读汇报行里的图和视频:和音频一样只查任务子会话的工作区(主会话里可能有同名的旧图,聊天页也只按任务工作区读);
    // 只是派了单的普通一轮不是汇报行,图是本对话生成的,仍是本对话加任务两处
    @Test fun reportKeepsWorkspacePhotosAndVideosForExternalRead() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photo = GeneratedPhoto("/workspace/out/image/sunset.png", 1024, 1024)
        val video = GeneratedVideo("/workspace/out/video/sunset.mp4", 5000)
        store.append("c1", Turn("画一张日落", "做好了", "succeeded", photos = listOf(photo), videos = listOf(video)))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "画日落"))
        val report = ExternalDeskEntry.Located.items("p", store.records("p"))
        assertEquals(listOf("image", "video"), report.map { it.item.kind })
        assertEquals(listOf(photo.path, video.path), report.map { it.path })
        assertEquals(listOf(listOf("c1"), listOf("c1")), report.map { it.workspaces })

        val plain = ExternalDeskEntry.Located.items(
            "p", listOf(Turn("画一张日落", "画好了", DeskTurn.STATUS, deskTasks = listOf("c1"), photos = listOf(photo)) to emptyList<SharedFile>()),
        )
        assertEquals(listOf("p", "c1"), plain.single().workspaces)
    }
}
