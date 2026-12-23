package com.wangzan101.mika.ui

import org.junit.Rule
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.mika.settings.ui.DeveloperSwitches

class DeveloperSwitchesTest {
    @get:Rule val texts = ChineseTexts()

    /** 已转正的提速不再有开关,实验组只剩还没定下来的直接打开页面。 */
    @Test
    fun onlyUnsettledSwitchesRemain() {
        assertEquals(listOf("deep-links"), DeveloperSwitches.experimental(SpeedFlags.OFF).map { it.id })
    }

    /** 拨动开关只改它自己那一项,转正的几项保持原值。 */
    @Test
    fun toggleChangesOnlyItsOwnFlag() {
        val base = SpeedFlags(inlineScreen = true, batchSteps = true, replay = true, lightSteps = true, adaptiveVision = true, tablesAtBirth = true)
        val sw = DeveloperSwitches.experimental(base).single()
        assertFalse(sw.checked)
        assertEquals(base.copy(deepLinks = true), sw.change(true))
        assertTrue(DeveloperSwitches.experimental(base.copy(deepLinks = true)).single().checked)
    }
}
