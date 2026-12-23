package com.wangzan101.mika.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ChannelPairingTest {
    @Test fun codesUseTheSharedAlphabetAndEachChannelsLength() {
        val random = Random(7)
        repeat(50) {
            val short = ChannelPairing.generate(random = random)
            val long = ChannelPairing.generate(ChannelPairing.TELEGRAM_CODE_LENGTH, random)
            assertEquals(6, short.length)
            assertEquals(9, long.length)
            assertTrue((short + long).all { it in ChannelPairing.ALPHABET })
        }
        // 易混的字符不出现
        assertTrue("IO01".none { it in ChannelPairing.ALPHABET })
    }

    /** 设置页显示的指令,收的时候一定认得出;前缀和大小写的各种写法都认。 */
    @Test fun theCommandShownInSettingsIsWhatPairingAccepts() {
        val code = "AB23CD"
        assertEquals("!pair AB23CD", ChannelPairing.command(code))
        assertTrue(ChannelPairing.matches(ChannelPairing.command(code), code))
        assertTrue(ChannelPairing.isPairingCommand(ChannelPairing.command(code)))
        for (text in listOf("!pair ab23cd", "/pair AB23CD", "pair AB23CD", "  AB23CD ", "!PAIR  ab23cd")) {
            assertTrue(text, ChannelPairing.matches(text, code))
        }
        assertFalse(ChannelPairing.matches("!pair WRONG1", code))
        assertFalse(ChannelPairing.matches("", code))
        assertFalse(ChannelPairing.matches("AB23CD", " "))
        assertNull(ChannelPairing.parse("   "))
    }

    /** 配对后再收到的配对指令不当任务;不带符号的 `pair` 和普通消息照常当任务。 */
    @Test fun onlyPrefixedCommandsAreSkippedAfterPairing() {
        assertTrue(ChannelPairing.isPairingCommand("!pair AB23CD"))
        assertTrue(ChannelPairing.isPairingCommand(" /PAIR AB23CD"))
        assertFalse(ChannelPairing.isPairingCommand("pair AB23CD"))
        assertFalse(ChannelPairing.isPairingCommand("帮我订个闹钟"))
    }

    @Test fun telegramStartPayloadAndEcho() {
        assertEquals("PAIR123", ChannelPairing.startPayload("/start PAIR123"))
        assertEquals("PAIR123", ChannelPairing.startPayload("/start@mika_test_bot PAIR123"))
        assertNull(ChannelPairing.startPayload("/start"))
        assertNull(ChannelPairing.startPayload("/started PAIR123"))
        assertNull(ChannelPairing.startPayload("hello world"))
        assertTrue(ChannelPairing.isStartCommand("/start"))
        assertTrue(ChannelPairing.isStartCommand("/start PAIR123"))
        assertFalse(ChannelPairing.isStartCommand("start"))
    }
}
