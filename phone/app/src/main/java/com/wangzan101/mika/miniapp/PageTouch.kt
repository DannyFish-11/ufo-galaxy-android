package com.wangzan101.mika.miniapp

import android.os.SystemClock
import com.wangzan101.mika.core.miniapp.PageCaller
import java.util.concurrent.atomic.AtomicLong

/**
 * 一个小应用页面上「用户刚点过」的记录（设计稿 §6：ask_mika 是用户在场时的派活）。
 * 只由原生在收到真的触摸、确认键、无障碍点击时调 [touched]（见 MiniAppActivity 的 PageView），页面脚本碰不到，也造不出来。
 * [takeTouch] 在 [WINDOW_MS] 内有点按就拿走这一下并返回 true：一下点按只放行一次派活；过期的也一并清掉。
 * 时间用开机以来的毫秒（[now]），改系统时间不影响。
 */
class PageTouch(private val now: () -> Long = SystemClock::uptimeMillis) : PageCaller {
    private val last = AtomicLong(NONE)

    fun touched() {
        last.set(now())
    }

    override fun takeTouch(): Boolean {
        val at = last.getAndSet(NONE)
        return at != NONE && now() - at in 0..WINDOW_MS
    }

    companion object {
        /** 点按之后多久内页面发起的派活还算用户点的：按钮的点击处理通常几十毫秒内就调桥，给足慢手机的余量。 */
        const val WINDOW_MS = 2_000L
        private const val NONE = Long.MIN_VALUE
    }
}
