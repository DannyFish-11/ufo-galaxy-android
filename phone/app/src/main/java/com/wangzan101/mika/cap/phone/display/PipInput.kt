package com.wangzan101.mika.cap.phone.display

import com.wangzan101.mika.core.run.ManualControl
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/**
 * 对话里虚拟屏小窗的输入口:用户在预览画面上点 / 滑 / 流式触摸,换算成虚拟屏逻辑坐标注入。
 * [fx] / [fy] 是相对预览画面的 0..1 坐标(左上角 0,0、右下角 1,1),由实现按虚拟屏当前逻辑宽高换算。
 * 通过 [ManualControl] 与任务自动操作互斥,只在接管进入 [ManualControl.State.Manual] 后注入。
 */
interface PipInput {
    /** 当前运行的人工控制状态;进入 [ManualControl.State.Manual] 后才放行画面输入。 */
    val controlState: StateFlow<ManualControl.State>
    /** 手势开始时记录，交还或修改尺寸后拒绝仍在排队的旧触点。 */
    val controlVersion: Long

    /** 申请接管虚拟屏控制权(排空当前原子屏幕动作后进入 [ManualControl.State.Manual])。 */
    suspend fun beginControl(session: ManualControl.Session): Boolean

    /** 用户点击「继续 Mika」，交回控制权并继续任务。 */
    fun endControl(): Deferred<Unit>

    /** 取消小窗的接管申请或交还这次取得的控制权，保留任务的待确认步骤。 */
    fun releaseControl(session: ManualControl.Session)

    /** 在预览画面的 (fx, fy) 点一下。 */
    suspend fun tap(version: Long, fx: Float, fy: Float)

    /** 一根手指沿 [points](0..1 坐标)滑一笔,从按下到抬起约 [durationMs] 毫秒;至少两个点。 */
    suspend fun swipe(version: Long, points: List<Pair<Float, Float>>, durationMs: Long)

    /** 在虚拟屏上按一次返回键。 */
    suspend fun back(version: Long)

    /**
     * 实时流式注入一次单指或多指触摸事件([action] 为 [android.view.MotionEvent] 动作掩码与指针索引组合,
     * [normXs]/[normYs] 为相对画面的 0..1 归一化坐标)。
     * 返回 false 表示底层不支持实时流式注入(例如旧版助手进程)或当前无控制权,调用方自动回退或忽略。
     */
    suspend fun injectTouch(
        version: Long,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray,
        normXs: FloatArray,
        normYs: FloatArray,
    ): Boolean

    /** 手势中断时只清理同一次按下留下的触点。 */
    suspend fun cancelTouch(version: Long, downTime: Long)

    /** 界面进入或退出实时触控状态,供底层动态切换高帧率高清预览(720p@30fps ↔ 后台省电档)。 */
    fun onInteractiveChanged(interactive: Boolean)
}
