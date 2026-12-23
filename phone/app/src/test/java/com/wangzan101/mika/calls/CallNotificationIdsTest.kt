package com.wangzan101.mika.calls

import org.junit.Assert.assertEquals
import org.junit.Test

class CallNotificationIdsTest {
    /** 同一编号的通知后发的顶掉先发的:通话里同时在的几条通知各用各的编号。 */
    @Test fun standbyAndOwnerAskUseTheirOwnIds() {
        val ids = mapOf(
            "CallStandbyService" to CallStandbyService.NOTIFICATION_ID,
            "OwnerAskNotifier" to OwnerAskNotifier.NOTIFICATION_ID,
        )
        assertEquals(ids.toString(), ids.size, ids.values.toSet().size)
    }
}
