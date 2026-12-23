package com.wangzan101.mika.task.ui

import com.wangzan101.mika.settings.DeviceAccessConfig

/** 系统给 Mika 的电池策略。受限时闹钟和前台服务都可能被拦,计划到点不一定能跑。 */
internal enum class PlanBatteryPolicy { Restricted, Managed, Unrestricted, Unknown }

/**
 * 锁屏时定时任务里的手机步骤能不能自己解锁(#852 的机制:定时任务本机或远程开关任一开着即可解锁,
 * 本机开关优先;都没开时手机步骤等用户解锁)。
 */
internal enum class PlanUnlockReadiness {
    /** 开关开着;设了锁屏密码的也已存好凭据。 */
    Ready,
    /** 开关开着,但设了锁屏密码却没存凭据:到点会解锁失败,转为等用户解锁。 */
    NeedsCredential,
    /** 上次解锁失败后停用,要用户重新核对凭据。 */
    Blocked,
    /** 系统不支持在锁屏上输凭据(安卓 13 以下)而手机设了锁屏密码:锁屏时不能自动运行,手机步骤等用户解锁。 */
    Unsupported,
    /** 两个开关都没开:手机步骤等用户解锁,提醒、网页、沙箱步骤不受影响。 */
    Off,
}

/** 熄屏时计划能不能按时跑的三项条件。只读系统与设置,不改任何东西。 */
internal data class ScreenOffReadiness(
    val exactAlarm: Boolean,
    val battery: PlanBatteryPolicy,
    val unlock: PlanUnlockReadiness,
    val virtualDisplayWhileLocked: Boolean,
) {
    /** 要用户去处理的几项:精确闹钟没开、电池受限、解锁要补凭据或被停用。用户自己没开解锁、系统不支持的不算。 */
    val pending: Int get() = listOf(
        !exactAlarm,
        battery == PlanBatteryPolicy.Restricted,
        // 与 TaskGate 一致:在虚拟屏上办时不尝试解锁实体屏。
        !virtualDisplayWhileLocked && (unlock == PlanUnlockReadiness.NeedsCredential || unlock == PlanUnlockReadiness.Blocked),
    ).count { it }
}

/**
 * 定时任务走本机那个占位(见 RunPhoneStage.assembleGate),所以看本机的停用标记。
 * [credentialUnlock] 是系统支不支持在锁屏上输凭据(见 CredentialUnlock);不支持且设了锁屏密码时开关怎么开都解不了。
 */
internal fun unlockReadiness(config: DeviceAccessConfig, deviceSecure: Boolean, credentialUnlock: Boolean = true): PlanUnlockReadiness {
    if (deviceSecure && !credentialUnlock) return PlanUnlockReadiness.Unsupported
    if (!config.enabled) return PlanUnlockReadiness.Off
    return when {
        config.localBlocked -> PlanUnlockReadiness.Blocked
        deviceSecure && config.kind == null -> PlanUnlockReadiness.NeedsCredential
        else -> PlanUnlockReadiness.Ready
    }
}
