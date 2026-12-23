package com.wangzan101.mika.core.screen.uistate

import com.wangzan101.mika.core.prompt.Feedback

/**
 * 动作里有按键被系统以缺注入权限拒绝时(见 [com.wangzan101.mika.core.device.shell.KeyInjection])改写给模型的结果:
 * 失败的换成错误码 [REASON],说清是系统拒绝、重试没用;成功的(换别的路做成了)附一句提醒。
 * [fix] 是给用户的改法(按厂商点名那个开关,本地化文字),原样附上,模型转告用户。
 */
object KeyInjectDenied {
    const val REASON = "key_inject_denied"

    fun annotate(r: ActionResult, fix: String?): ActionResult = when (r) {
        is ActionResult.Failed ->
            if (r.reason == "ref_expired") r
            else ActionResult.Failed(REASON, listOfNotNull(fix, r.hint).joinToString(" ").ifEmpty { null })
        is ActionResult.Ok -> r.copy(hint = listOfNotNull(r.hint, Feedback["key_inject_denied"], fix).joinToString(" "))
    }
}
