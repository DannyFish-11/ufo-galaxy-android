package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.remote.RelayGateway
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/**
 * 配对失败时,只有网关明确拒绝配对码才提示「配对码无效或已过期」,其余一律是通用失败。
 * 开关、解除配对失败不会因为网关返回 401/403 而改说配对码有问题。
 */
class RelayFailureTest {
    private val rejected = RelayGateway.Failure(unauthorized = true)
    private val unreachable = RelayGateway.Failure()
    private val other = IOException("storage unavailable")

    @Test fun rejectedPairingCodeIsItsOwnReason() {
        assertEquals(RelayFailure.PairingRejected, relayFailure(pairing = true, rejected))
    }

    @Test fun gatewayAndNetworkTroubleStayGeneric() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = true, unreachable))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = true, other))
    }

    @Test fun onlyPairingCanBeReportedAsARejectedCode() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, rejected))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, unreachable))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, other))
    }

    /** 网关限流时该做的是等一分钟:单独一种原因,不落到让人去查地址、网络和配对码的通用提示上。 */
    @Test fun rateLimitedPairingIsItsOwnReason() {
        assertEquals(RelayFailure.PairingRateLimited, relayFailure(pairing = true, RelayGateway.Failure(rateLimited = true)))
    }

    @Test fun rateLimitingIsOnlyReportedWhilePairing() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, RelayGateway.Failure(rateLimited = true)))
    }
}
