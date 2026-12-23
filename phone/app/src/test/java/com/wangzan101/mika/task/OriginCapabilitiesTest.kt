package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginCapabilitiesTest {

    private val personal = listOf<(OriginCapabilities) -> Boolean>(
        { it.deviceImports }, { it.notices }, { it.channelOwner }, { it.media }, { it.childAgents },
    )

    @Test fun ownerTasksGetThePhoneCapabilitiesGroupChatsDoNot() {
        val owner = listOf(RunProvenance(RunOrigin.Ui), RunProvenance(RunOrigin.Channel, Attendance.Reachable),
            RunProvenance(RunOrigin.Trigger, Attendance.Unattended))
        val others = listOf(RunProvenance(RunOrigin.Channel, Attendance.Reachable, groupChat = true),
            RunProvenance(RunOrigin.Trigger, Attendance.Unattended, groupChat = true), RunProvenance(RunOrigin.Child, Attendance.Unattended))
        owner.forEach { run -> personal.forEach { assertTrue("$run", it(OriginCapabilities.of(run))) } }
        others.forEach { run -> listOf<(OriginCapabilities) -> Boolean>({ it.deviceImports }, { it.notices }, { it.channelOwner }, { it.media })
            .forEach { assertFalse("$run", it(OriginCapabilities.of(run))) } }
        // 看/操作 Mika 自己的界面只给手机上的任务
        RunOrigin.entries.forEach { assertEquals("$it", it == RunOrigin.Ui, OriginCapabilities.of(RunProvenance(it)).selfPort) }
    }

    @Test fun channelsScheduleAndMcpChildAgents() {
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Channel)).schedule)
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Channel, groupChat = true)).scheduleAdmin)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Trigger)).schedule)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Child)).schedule)
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Mcp)).childAgents)
    }
}
