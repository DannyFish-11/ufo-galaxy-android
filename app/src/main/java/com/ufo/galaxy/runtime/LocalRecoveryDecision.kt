package com.ufo.galaxy.runtime

/**
 * 断线或进程重启之后,手机这一侧对「刚才那件事」能说什么。
 *
 * 只有两种:没有可说的(重新开始),或者有旧会话的线索、等中心决定要不要重发。
 * 手机自己不在这里继续执行;被系统杀掉后接着做由 [com.ufo.galaxy.loop.CarryOn] 负责。
 */
sealed class LocalRecoveryDecision {

    /**
     * 等中心决定:重发、继续,还是重新开始。期间手机不执行、不上报进度。
     *
     * @property continuityToken  旧会话的续接令牌,中心靠它对上原来那次。
     * @property durableSessionId 旧会话的编号。
     * @property reason           为什么在等。
     */
    data class WaitForV2ReplayDecision(
        val continuityToken: String?,
        val durableSessionId: String?,
        val reason: String
    ) : LocalRecoveryDecision()

    /** 没有旧会话的线索,按新的开始。 */
    object NoRecoveryContext : LocalRecoveryDecision()
}
