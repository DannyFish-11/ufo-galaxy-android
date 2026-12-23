package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UnlockFailureLineTest {
    @get:Rule val texts = ChineseTexts()

    /** 已暂停:原句后补上去哪里重新保存凭据;所有来源都指向「手机操作」同一处。 */
    @Test
    fun pausedAppendsHowToResume() {
        val base = tr(R.string.device_local_unlock_failed)
        assertEquals(base + " " + tr(R.string.device_local_unlock_paused), unlockFailureLine(paused = true))
    }

    /** 没暂停(占位没落或已清掉)时保持原句,不误导用户去重新保存凭据。 */
    @Test
    fun notPausedKeepsTheOriginalLine() {
        assertEquals(tr(R.string.device_local_unlock_failed), unlockFailureLine(paused = false))
    }
}
