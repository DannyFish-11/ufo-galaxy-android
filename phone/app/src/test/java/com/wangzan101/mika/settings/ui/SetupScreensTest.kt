package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.device.shell.BuiltinShellFailure
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.PhoneSetupFlow
import com.wangzan101.mika.core.device.shell.SetupInputs
import org.junit.Assert.assertEquals
import org.junit.Test

/** 引导页画哪一屏:用户只开无障碍,其余自动;结果是成功、转手动、转电脑三种之一。 */
class SetupScreensTest {
    private val a11yOff = SetupInputs(false, false, BuiltinShellStatus.NotPaired, accessibility = false, accessibilityFirst = true, accessibilityConfirmationPending = true)
    private val a11yOn = a11yOff.copy(accessibility = true)
    private fun pick(i: SetupInputs, auto: Boolean = true, assisting: Boolean = false) =
        SetupScreens.pick(PhoneSetupFlow.view(i), i.wirelessMissing, auto, assisting)

    @Test fun startsWithTurningOnAccessibility() = assertEquals(SetupScreen.Start, pick(a11yOff))

    @Test fun waitsForTheUserToStartAfterAccessibilityIsOn() {
        assertEquals(SetupScreen.Ready, pick(a11yOn))
        // 自动设置中途回到 Mika:同一屏接着点
        assertEquals(SetupScreen.Ready, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true)))
    }

    @Test fun showsProgressWhileMikaTapsOrConnects() {
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false), assisting = true))
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Connecting)))
    }

    @Test fun failuresAndManualChoiceUseTheChecklist() {
        assertEquals(SetupScreen.Checklist, pick(a11yOn, auto = false))
        val failed = a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
        assertEquals(SetupScreen.Checklist, pick(failed))
    }

    @Test fun phonesWithoutWirelessDebuggingGoToTheComputerOnceUsbDebuggingIsOn() {
        val missing = a11yOn.copy(accessibilityConfirmationPending = false, wirelessMissing = true, wirelessDebugging = null)
        // 前两步还没好:先自动开开发者选项和 USB 调试
        assertEquals(SetupScreen.Ready, pick(missing))
        assertEquals(SetupScreen.Running, pick(missing, assisting = true))
        // 开好了:不管自动还是手动,都换成电脑命令
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true)))
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true), auto = false))
    }

    @Test fun huaweiWithTheHiddenWirelessSwitchAlsoGoesToTheComputer() {
        val hidden = a11yOn.copy(
            accessibilityConfirmationPending = false, developerOptions = true, usbDebugging = true,
            wirelessDebugging = false, wirelessMissing = true,
        )
        assertEquals(SetupScreen.Computer, pick(hidden))
    }
}
