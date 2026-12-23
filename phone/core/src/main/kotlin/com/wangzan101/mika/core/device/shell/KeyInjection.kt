package com.wangzan101.mika.core.device.shell

/**
 * 内置助手注入按键(返回、删除、Ctrl+A/V、键盘打字)的结果,经 `IMikaShell.keyInjectState` 报给 Mika(#1107)。
 * 助手以 shell 身份注入按键要 `INJECT_EVENTS`;有的系统在开发者选项里另设安全开关(如「USB 调试(安全设置)」),
 * 关着时 shell 没有这个权限,注入一律被系统以 SecurityException 拒绝。点按、滚动先走无障碍手势,不受影响,
 * 所以只有按键这一类会失败,要单独认出来、告诉用户去哪里打开。
 */
object KeyInjection {
    /** 还没注入过按键,权限也没查出问题。 */
    const val UNKNOWN = 0
    /** 最近一次按键注入投递成功。 */
    const val OK = 1
    /** 最近一次按键注入被系统以缺权限拒绝。 */
    const val DENIED = 2
    /** 还没注入过按键,但查到助手没有 INJECT_EVENTS(注入时多半会被拒绝)。 */
    const val NOT_GRANTED = 3

    /** 「复制诊断信息」里那一行;[state] 为 null 表示助手没连着或问不到。 */
    fun diagnostics(state: Int?): String = when (state) {
        null -> "unknown (helper not connected)"
        OK -> "ok"
        DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}
