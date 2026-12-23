package com.wangzan101.mika.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 播放请求的代次令牌:每次新播放请求(begin)使之前所有代次作废,主动停下(invalidate)同理。
 * 旧请求的写文件完成回调和 MediaPlayer 回调(prepared/completion/error/focus)先用 [owns] 比对,
 * 对不上就直接丢弃——跨页面、快速切换时旧请求不会串到新请求上。
 * 只在主线程读写。
 */
internal class PlaybackTickets {
    private var generation = 0L
    private val _reading = MutableStateFlow(false)
    /** 聊天页和通知共用，合成、分段间隙和播放都可以停。普通音频不显示朗读控制。 */
    val reading = _reading.asStateFlow()

    /** 新播放请求:作废之前所有代次,返回本次的代次。 */
    fun begin(readAloud: Boolean = false): Long {
        val ticket = ++generation
        _reading.value = readAloud
        return ticket
    }

    /** 主动停下:已经发出、还在路上的回调(如 prepare 完成)一律作废。 */
    fun invalidate() {
        generation++
        _reading.value = false
    }

    /** [ticket] 是不是当前代次:是才允许它改播放器状态。 */
    fun owns(ticket: Long): Boolean = ticket == generation
}
