package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.testing.answerReply
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerCarryTest {
    private val table = "| 版本 | 状态 | 停止支持 |\n|---|---|---|\n| 3.13 | 仅安全更新 | 2029-10 |\n| 3.12 | 仅安全更新 | 2028-10 |"

    @Test fun shortNoteIsNotABody() {
        assertTrue(!AnswerCarry.isBody("我先打开下载页看看"))
        assertTrue(AnswerCarry.isBody(table))
        assertTrue(AnswerCarry.isBody("找到这几款:\n- 甲,299 元\n- 乙,349 元"))
        assertTrue(AnswerCarry.isBody("1. 甲\n2. 乙"))
    }

    // 多行、很长的进度说明不是正文:不能接到回答前面
    @Test fun multiLineProgressNoteIsNotABody() {
        val note = "已打开设置。\n现在核对 WLAN 页面上列出的已连接网络名称和信号强度,确认和用户说的是同一个网络,再决定下一步要不要切换到另一个网络或者忘记当前网络重新连接。"
        assertTrue(!AnswerCarry.isBody(note))
        assertEquals("已连上家里的网络。", AnswerCarry.merge(note, "已连上家里的网络。"))
    }

    @Test fun bodyMissingFromTheAnswerIsPutInFront() {
        assertEquals("$table\n\n上面表格列出了两个版本。", AnswerCarry.merge(table, "上面表格列出了两个版本。"))
    }

    @Test fun answerThatAlreadyHasTheBodyIsKept() {
        val full = "Python 版本:\n$table\n都还在支持期内。"
        assertEquals(full, AnswerCarry.merge(table, full))
        assertEquals("好了", AnswerCarry.merge("我先打开下载页看看", "好了"))
        assertEquals("好了", AnswerCarry.merge(null, "好了"))
    }

    // 整段循环:表格写在最后一次调用旁边、收尾只说「如上」,交出的回答带着表格(核对退回后再交也一样);中间隔了一次没写正文的调用就不接
    @Test fun loopCarriesTheBodyWrittenWithTheLastCall() = runTest {
        fun withText(id: String, text: String) = ModelReply(listOf(Part.Text(text), Part.ToolCall(id, "phone_list_apps", "{}")), StopReason.ToolUse, null)
        val bare = ModelReply(listOf(Part.ToolCall("c2", "phone_list_apps", "{}")), StopReason.ToolUse, null)
        val carried = AgentLoop(FakeModel(withText("c1", table), answerReply("已按要求列出,见上面表格。"), repeatLast = true), toolDispatcher(FakeScreen()), "BASE")
            .run("列出 Python 版本的支持状态").let { it as? TaskState.Succeeded ?: error("ended as $it") }
        assertEquals("$table\n\n已按要求列出,见上面表格。", carried.answer)

        val stale = AgentLoop(FakeModel(withText("c1", table), bare, answerReply("好了"), repeatLast = true), toolDispatcher(FakeScreen()), "BASE")
            .run("列出 Python 版本的支持状态").let { it as? TaskState.Succeeded ?: error("stale ended as $it") }
        assertEquals("好了", stale.answer)
    }
}
