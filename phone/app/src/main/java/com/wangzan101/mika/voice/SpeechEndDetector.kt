package com.wangzan101.mika.voice

/**
 * 不用手指按着的说话(点一下开始,如胶囊扇形的「说话」、读屏的「说话」、助手面板点麦克风)按音量判断说完了没有。
 * 手机自带识别自己会断句,说完就给结果;本机语音包、服务商整段转写、流式识别都不会自己停,没有这一层就会一直录到封顶。
 *
 * 喂 [SpeechEvent.Level] 的音量(0..1,和波形同一个刻度)。听到过说话(音量到 [speechLevel])之后,
 * 连续 [silenceMs] 都低于 [quietLevel] 就算说完;一直没听到说话,[noSpeechMs] 后也停(交出去的是空的,界面说没听清)。
 * 只在主线程用。
 */
class SpeechEndDetector(
    private val speechLevel: Float = SPEECH_LEVEL,
    private val quietLevel: Float = QUIET_LEVEL,
    private val silenceMs: Long = SILENCE_MS,
    private val noSpeechMs: Long = NO_SPEECH_MS,
) {
    private var startedAt = -1L
    private var heard = false
    private var quietSince = -1L

    /** 收到一个音量;返回 true 表示这段话说完了,该收尾。 */
    fun onLevel(level: Float, now: Long): Boolean {
        if (startedAt < 0) startedAt = now
        if (level >= speechLevel) {
            heard = true
            quietSince = -1L
            return false
        }
        if (!heard) return now - startedAt >= noSpeechMs
        if (level >= quietLevel) {
            quietSince = -1L
            return false
        }
        if (quietSince < 0) quietSince = now
        return now - quietSince >= silenceMs
    }

    companion object {
        const val SPEECH_LEVEL = 0.08f
        const val QUIET_LEVEL = 0.05f
        const val SILENCE_MS = 1_500L
        const val NO_SPEECH_MS = 8_000L
    }
}
