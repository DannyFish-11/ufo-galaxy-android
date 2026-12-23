package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** 小窗接管按钮的提示:点画面在小窗里不是接管 / 交回的入口(未接管时只拖窗,接管后点画面是操作虚拟屏),别再用分屏那两句「点击接管 / 点击交回」。 */
class AgentPipControlNoticeTest {
    @Test fun noticesNeverPointAtTappingThePicture() {
        assertEquals(R.string.pip_control_hint, pipControlNotice(operate = false, needsYou = false))
        assertEquals(R.string.pip_control_active, pipControlNotice(operate = true, needsYou = false))
        assertEquals(R.string.pip_control_active, pipControlNotice(operate = true, needsYou = true))
        // 需要你处理时按钮本来就是「去处理」,沿用那一句
        assertEquals(R.string.screen_control_start, pipControlNotice(operate = false, needsYou = true))
    }
}
