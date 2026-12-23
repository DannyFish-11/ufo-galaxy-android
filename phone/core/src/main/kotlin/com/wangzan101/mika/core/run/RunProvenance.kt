package com.wangzan101.mika.core.run

/** 谁启动这次运行；与单个动作的发起者 [com.wangzan101.mika.core.action.Origin] 完全分开。 */
enum class RunOrigin { Ui, Channel, Trigger, Mcp, Child }

/** 用户能否在本次运行中及时处理提问或确认。 */
enum class Attendance { Present, Reachable, Unattended }

data class RunProvenance(
    val origin: RunOrigin = RunOrigin.Ui,
    val attendance: Attendance = Attendance.Present,
    /** 群聊里起的任务(或群聊里建的定时计划到点起的):群里别人也在,能力照旧收着。私聊、手机上为 false。 */
    val groupChat: Boolean = false,
    /** 子任务:派它的主任务是机主自己的任务。子任务跟着主任务的身份走。 */
    val ownerParent: Boolean = false,
) {
    /**
     * 机主自己的任务:手机上、机主私聊渠道里、定时计划起的(群聊里的除外)。这些任务能力和手机上一样,
     * 不可逆的一步照做,要问的(拨号、重置清空)问机主。机主任务派出的子任务也算;电脑交来的(MCP)不算。
     */
    val ownerTask: Boolean get() = !groupChat && (origin in OWNER_ORIGINS || origin == RunOrigin.Child && ownerParent)

    private companion object {
        val OWNER_ORIGINS = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
    }
}
