package com.wangzan101.mika.task

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleAttentionTest {
    // 任务等用户时发的「需要你」通知带着按钮(回复、同意、我来处理等):任务没了就是要撤的那种
    @Test fun attentionNotificationWithButtonsIsStale() {
        assertTrue(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = true))
    }

    // 同一频道上的回锁提醒没有按钮,要留到用户处理;别的频道的通知(带按钮的进度通知、结果通知)不碰
    @Test fun guardAndOtherChannelsStay() {
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = false))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_PROGRESS, hasActions = true))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_RESULT, hasActions = true))
        assertFalse(TaskService.staleAttention(null, hasActions = true))
    }
}
