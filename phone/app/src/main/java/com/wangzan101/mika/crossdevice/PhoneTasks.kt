package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Action
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Effect
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Params
import com.wangzan101.mika.core.remote.RemoteStatus
import com.wangzan101.mika.core.remote.RemoteTask
import com.wangzan101.mika.frontdesk.DeskRun
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 手机上正在做的事,交给电脑上的智能体接管:打开跨设备时随对话一起交过去([running]),之后它能随时看进度、
 * 补一句话、叫停。做事的还是手机自己的智能体。
 */
class PhoneTasks(private val now: () -> List<Pair<String, DeskRun>>) {
    val actions = listOf(
        Action(LIST, "List what the phone's own agent is working on right now: goal, step, progress, open question.", Effect.READ, Params.obj()),
        Action(TELL, "Pass the user's words to a task running on the phone: an extra requirement, a correction, or the answer it is waiting for.",
            Effect.ACT, Params.obj("task_id" to Params.string("Id from $LIST"), "text" to Params.string("What to tell it", 4_000), required = listOf("task_id", "text"))),
        Action(STOP, "Stop a task running on the phone.", Effect.ACT, Params.obj("task_id" to Params.string("Id from $LIST"), required = listOf("task_id"))),
    )

    /** 每件还没做完的事:编号、目标、状态、第几步、在做什么、在问什么。 */
    fun running(): JsonArray = JsonArray(now().mapNotNull { (goal, run) ->
        val told = RemoteStatus.describe(RemoteTask(run.key, run.conversationId, goal, createdAtMs = 0, state = run.state.value))
        JsonObject(told - NOT_TOLD).takeUnless { RemoteStatus.finished(RemoteStatus.of(run.state.value)) }
    })

    /** 不归这里管的动作返回 null。 */
    fun command(name: String, params: JsonObject): JsonObject? {
        if (name == LIST) return buildJsonObject { put("tasks", running()) }
        if (name != TELL && name != STOP) return null
        val run = now().map { it.second }.firstOrNull { it.key == params.text("task_id") }
        val status = RemoteStatus.of(run?.state?.value)
        require(run != null && !RemoteStatus.finished(status)) { "No such task is running; check $LIST" }
        if (name == STOP) {
            run.cancel()
            return buildJsonObject { put("stopping", true) }
        }
        val words = params.text("text")
        require(words.isNotBlank()) { "text is required" }
        when (status) {
            RemoteStatus.WAITING_FOR_ANSWER -> run.answer(words)
            RemoteStatus.WAITING_ON_PHONE -> throw IllegalStateException("This step needs the user on the phone")
            else -> check(run.steer(words)) { "The task no longer accepts instructions" }
        }
        return buildJsonObject { put("told", true) }
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private companion object {
        const val LIST = "running_tasks"
        const val TELL = "tell_task"
        const val STOP = "stop_task"
        /** 手机里的会话编号、开始时间对电脑没有用;能不能回答看 status 就知道。 */
        val NOT_TOLD = setOf("conversation", "started_at_ms", "run_id", "answerable")
    }
}
