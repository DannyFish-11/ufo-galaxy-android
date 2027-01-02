package com.wangzan101.mika.crossdevice

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.frontdesk.DeskRun
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PhoneTasksTest {
    private class Run(override val key: String, now: TaskState) : DeskRun {
        override val conversationId = "c-$key"
        override val state = MutableStateFlow(now)
        val did = mutableListOf<String>()
        override fun steer(words: String): Boolean { did += "steer $words"; return true }
        override fun answer(words: String) { did += "answer $words" }
        override fun cancel() { did += "cancel" }
    }

    private val taxi = Run("r1", TaskState.Running(3, "tap", narration = "choosing the pickup point"))
    private val asking = Run("r2", TaskState.WaitingInput("Which day?"))
    private val finished = Run("r3", TaskState.Succeeded("done"))
    private val tasks = PhoneTasks { listOf("call a taxi" to taxi, "book a table" to asking, "old" to finished) }

    private fun args(id: String, text: String? = null) = buildJsonObject { put("task_id", id); text?.let { put("text", it) } }

    @Test fun `only unfinished tasks are told, with step, progress and open question`() {
        assertEquals("""[{"task_id":"r1","status":"running","goal":"call a taxi","step":3,"progress":"choosing the pickup point"},""" +
            """{"task_id":"r2","status":"waiting_for_answer","goal":"book a table","question":"Which day?",""" +
            """"note":"Galaxy is asking a question. Answer this question remotely or on the phone."}]""", tasks.running().toString())
        assertEquals("""{"tasks":${tasks.running()}}""", tasks.command("running_tasks", buildJsonObject { }).toString())
    }

    @Test fun `words go to the task as an addition or as the answer it waits for, and it can be stopped`() {
        tasks.command("tell_task", args("r1", "two people"))
        tasks.command("tell_task", args("r2", "Friday"))
        tasks.command("stop_task", args("r1"))
        assertEquals(listOf("steer two people", "cancel"), taxi.did)
        assertEquals(listOf("answer Friday"), asking.did)
    }

    @Test fun `finished or unknown tasks are refused and other actions are left alone`() {
        assertThrows(IllegalArgumentException::class.java) { tasks.command("stop_task", args("r3")) }
        assertThrows(IllegalArgumentException::class.java) { tasks.command("tell_task", args("nope", "x")) }
        assertNull(tasks.command("mika_device_state", buildJsonObject { }))
    }
}
