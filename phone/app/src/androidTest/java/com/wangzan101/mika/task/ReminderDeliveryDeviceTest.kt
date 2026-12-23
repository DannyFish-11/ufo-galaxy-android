package com.wangzan101.mika.task

import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.channel.ownerTargets
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerWindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/** 在没有已有计划或消息绑定的测试机上,分别开关通知后传 -e reminderNotifications on/off。 */
class ReminderDeliveryDeviceTest {
    @Test fun oneShotOnlyRetiresAfterPosting() {
        val mode = InstrumentationRegistry.getArguments().getString("reminderNotifications")
        assumeTrue(mode == "on" || mode == "off")
        val app = ApplicationProvider.getApplicationContext<MikaApp>()
        assumeTrue(TriggerRuntime.list(app).isEmpty() && app.channels.ownerTargets(emptyMap()).isEmpty())
        val enabled = mode == "on"
        val conversations = ConversationStore.shared(app)
        val id = UUID.randomUUID().toString()
        val due = System.currentTimeMillis() - 1
        val plan = TriggerDefinition(id, id, "test", due, reminderText = "test reminder")
        val notifications = app.getSystemService(NotificationManager::class.java)
        val notificationId = "$id:$due".hashCode()
        try {
            assertEquals(!enabled, TriggerRuntime.schedule(app, plan).reminderNotificationsBlocked)
            TriggerRuntime.fire(app)
            TriggerRuntime.fire(app)
            val snapshot = TriggerRuntime.snapshot(app)
            val turn = conversations.turns(id).single()
            assertEquals(if (enabled) "succeeded" else "failed", turn.status)
            assertTrue(turn.outcome.contains("test reminder"))
            assertEquals(enabled, snapshot.triggers.none { it.id == id })
            if (!enabled) assertEquals(TriggerWindowState.Failed, snapshot.windows.single { it.triggerId == id }.state)
        } finally {
            notifications.cancel(notificationId)
            TriggerRuntime.remove(app, id)
            conversations.delete(id)
        }
    }
}
