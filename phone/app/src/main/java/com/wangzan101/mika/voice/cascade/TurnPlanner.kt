package com.wangzan101.mika.voice.cascade

/**
 * 标准通话里对方说完一句,先问计划器要不要照事先准备好的说(外拨人设电话的选句,见 calls/persona/CallPlanner)。
 * 计划器只管说什么,声音由 [CascadeVoiceSession] 出;准备好的句子通过 [bind] 交给会话先合成。
 */
interface TurnPlanner {
    /** 会话接上时调一次:[prepare] 先合成一句;已经准备好的和之后准备好的句子都交给它。 */
    fun bind(prepare: (String) -> Unit)

    /** 对方说完一句,决定怎么回。出错由会话当作 [PlannedTurn.Live] 处理。 */
    suspend fun turn(heard: String): PlannedTurn

    /** 我们说出口的一段话(开场白、选播的句子、垫话加现想的回复),记进计划器的通话记录。 */
    fun said(text: String)

    /** 通话结束时由建它的一方调;之后的 [turn] 一律交给模型现想。 */
    fun close()
}

sealed interface PlannedTurn {
    /** 不出声:对方只是应了一声,或说的话跟这通电话无关。 */
    data object Quiet : PlannedTurn

    /** 直接说准备好的这句。 */
    data class Say(val text: String) : PlannedTurn

    /** 交给模型现想;[filler] 不空时先垫这一句。 */
    data class Live(val filler: String) : PlannedTurn
}
