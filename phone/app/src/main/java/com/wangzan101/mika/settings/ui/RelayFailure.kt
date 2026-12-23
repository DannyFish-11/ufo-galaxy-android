package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.remote.RelayGateway

/** 配对失败的原因:网关拒绝了配对码、网关限流,还是别的(没连上、网关返回别的错)。 */
enum class RelayFailure { PairingRejected, PairingRateLimited, Generic }

/**
 * 「配对」这一步里网关明说的原因各有各的提示:401/403 加 invalid_pairing_code 是配对码被拒,access_denied 是配对太频繁;
 * 连不上、网关返回别的错、返回内容不对都按通用失败。开关、解除配对这些操作失败时一律走通用提示,不受影响。
 */
internal fun relayFailure(pairing: Boolean, e: Throwable): RelayFailure {
    val failure = e as? RelayGateway.Failure ?: return RelayFailure.Generic
    return when {
        !pairing -> RelayFailure.Generic
        failure.unauthorized -> RelayFailure.PairingRejected
        failure.rateLimited -> RelayFailure.PairingRateLimited
        else -> RelayFailure.Generic
    }
}
