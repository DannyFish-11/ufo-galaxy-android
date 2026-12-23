package com.wangzan101.mika.core.action

import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Test

class ApprovalPolicyTest {
    private val ask = ConfirmationRequest(IrrevAction.other, "10086", "拨打电话 10086", null, "calls")

    @Test fun onlyPaymentAndDeclaredAsksAsk() {
        for (level in ActionRisk.entries) {
            assertEquals("$level", Approval.Allow, ApprovalPolicy.decide(Risk(level)))
            assertEquals("$level payment", Approval.Ask, ApprovalPolicy.decide(Risk(level, payment = true)))
            assertEquals("$level ask", Approval.Ask, ApprovalPolicy.decide(Risk(level, ask = ask)))
        }
    }

    @Test fun everyOriginAndAttendance() {
        for (origin in RunOrigin.entries) for (attendance in Attendance.entries) for (group in listOf(false, true)) for (level in ActionRisk.entries) {
            val run = RunProvenance(origin, attendance, group)
            val owner = !group && origin in setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
            // 不花钱、不用问的:机主自己的任务(手机上、私聊、定时)都照做;群聊、电脑、子任务只不做不可逆的
            val noMoney = if (level == ActionRisk.Irreversible && !owner) Approval.Deny else Approval.Allow
            assertEquals("$run $level", noMoney, ApprovalPolicy.decide(Risk(level), run))
            // 花钱的:只有手机上发起、人在场时问;别的不做
            val pay = if (origin == RunOrigin.Ui && attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
            assertEquals("$run $level payment", pay, ApprovalPolicy.decide(Risk(level, payment = true), run))
            // 拨号、重置清空:机主自己的任务都问(渠道里在私聊里问,定时问绑定的渠道);别的不做
            val asks = if (owner && !(origin == RunOrigin.Ui && attendance == Attendance.Unattended)) Approval.Ask else Approval.Deny
            assertEquals("$run $level ask", asks, ApprovalPolicy.decide(Risk(level, ask = ask), run))
        }
    }
}
