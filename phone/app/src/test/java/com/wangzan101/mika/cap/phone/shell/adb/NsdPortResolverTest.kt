package com.wangzan101.mika.cap.phone.shell.adb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NsdPortResolverTest {
    @Test
    fun missingCallbackDoesNotUseUpTheNextResolutionTimeout() = runTest {
        val resolver = NsdPortResolver()
        assertNull(resolver.resolve { it.await() })

        val port = resolver.resolve { result ->
            delay(1_400)
            result.complete(38000)
            result.await()
        }
        assertEquals(38000, port)
    }

    @Test
    fun lateCallbackCannotCompleteANewerRequest() = runTest {
        val resolver = NsdPortResolver()
        lateinit var stale: CompletableDeferred<Int?>
        assertNull(resolver.resolve { result ->
            stale = result
            result.await()
        })

        val port = resolver.resolve { result ->
            stale.complete(37000)
            result.complete(38000)
            result.await()
        }
        assertEquals(38000, port)
    }
}
