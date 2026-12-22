package com.ufo.galaxy.dialogue

import com.ufo.galaxy.local.LocalLoopExecutor
import com.ufo.galaxy.local.LocalLoopOptions
import com.ufo.galaxy.local.LocalLoopResult
import com.ufo.galaxy.loop.LoopController
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 人在手机上说的一句话、由手机自己来接(跨设备关着,或连不上中心)。
 *
 * 听(连同上下文)→ 聊天就直接回;要动手就交给本地循环去做,做完说结果。一问一答都记进 [PhoneDialogue]。
 * 中心交来的整段目标不走这里 —— 那不是人对手机说的话,直接进本地循环。
 */
class TalkingLocalExecutor(
    private val dialogue: PhoneDialogue,
    private val model: LocalDialogueModel,
    private val loop: LocalLoopExecutor,
) : LocalLoopExecutor {

    override suspend fun execute(options: LocalLoopOptions): LocalLoopResult = withContext(Dispatchers.IO) {
        val before = dialogue.recent()
        dialogue.add(PhoneDialogue.ROLE_USER, options.instruction, shared = false)
        val decision = model.decide(before, options.instruction)
        val result = when (decision) {
            is LocalDialogueModel.Decision.Reply -> LocalLoopResult(
                sessionId = UUID.randomUUID().toString(),
                instruction = options.instruction,
                status = LocalLoopResult.STATUS_SUCCESS,
                stepCount = 0,
                stopReason = STOP_REPLIED,
                error = null,
                source_runtime_posture = options.sourceRuntimePosture,
                answer = decision.text
            )
            is LocalDialogueModel.Decision.Act -> loop.execute(options.copy(instruction = decision.goal))
            null -> withoutModel(loop.execute(options))
        }
        dialogue.add(PhoneDialogue.ROLE_ASSISTANT, result.spoken(), shared = false)
        result
    }

    /** 没有模型时只剩关键字规则能动手;没做成就说清楚为什么,不只报「没找到要点的东西」。 */
    private fun withoutModel(r: LocalLoopResult): LocalLoopResult =
        if (r.status != LocalLoopResult.STATUS_FAILED) r
        else r.copy(error = listOfNotNull(NO_MODEL, r.error).joinToString("\n"))

    companion object {
        /** 只是说了句话,没动手机。 */
        const val STOP_REPLIED = "replied"
        const val NO_MODEL = "手机上的本地模型还没就绪(没下载完、没装上,或机器带不动),现在只会返回、回桌面、滑动、点屏幕上有名字的东西。"
    }
}

/** 这个结果对人怎么说。界面、对话记录、交给中心的摘要用同一句。 */
fun LocalLoopResult.spoken(): String = when {
    answer != null -> answer
    isConfirmed -> "做完了($stepCount 步)。"
    isSuccess -> "步骤都走完了($stepCount 步),但没有核对过结果,请看一眼屏幕。"
    status == LocalLoopResult.STATUS_CANCELLED -> "停下了${error?.let { ":$it" } ?: ""}"
    status == LocalLoopResult.STATUS_DISABLED -> "这会儿不能在手机上动手。"
    stopReason == LoopController.STOP_GAVE_UP -> error ?: "这件事在手机上做不了。"
    else -> "没做成:${error ?: stopReason ?: "原因不明"}"
}
