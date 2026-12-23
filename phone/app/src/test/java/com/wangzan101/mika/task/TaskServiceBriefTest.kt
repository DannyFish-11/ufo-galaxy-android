package com.wangzan101.mika.task

import com.wangzan101.mika.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 前台派活时附的补充说明随开始任务的请求交给服务;不附就不带这一项。 */
class TaskServiceBriefTest {
    @Test fun startCarriesBrief() {
        val extras = TaskService.startExtras("订明早的票", conversationId = "c1", messageId = null, brief = "x").toMap()
        assertEquals("x", extras[TaskService.EXTRA_BRIEF])
        assertEquals("订明早的票", extras[TaskService.EXTRA_GOAL])
        assertEquals("c1", extras[TaskService.EXTRA_CONVERSATION])
        assertFalse(TaskService.EXTRA_MESSAGE_ID in extras)
        val plain = TaskService.startExtras("订票", conversationId = null, messageId = null, brief = null).toMap()
        assertFalse(TaskService.EXTRA_BRIEF in plain)
        assertFalse(TaskService.EXTRA_CONVERSATION in plain)
    }

    /** 只有小应用页面派的活带着页面值的标记进任务;别处进来的字(粘贴、分享、前台转来的)碰巧带着也去掉,不会被当成页面值。 */
    @Test fun onlyPageAsksCarryPageValueMarks() {
        val asked = "查 " + PageValues.mark("牛奶")
        assertEquals("查 牛奶", TaskService.startExtras(asked, "c1", null, brief = asked).toMap()[TaskService.EXTRA_GOAL])
        assertEquals("查 牛奶", TaskService.startExtras(asked, "c1", null, brief = asked).toMap()[TaskService.EXTRA_BRIEF])
        assertEquals(asked, TaskService.startExtras(asked, "c1", null, null, fromPage = true).toMap()[TaskService.EXTRA_GOAL])
    }
}
