package com.wangzan101.mika.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 桌面快捷方式的编号:同一个小应用每次都一样(再放一次是更新那一个、删了能按编号停用),不同小应用不撞。 */
class MiniAppShortcutsTest {
    @Test fun shortcutIdIsStable() {
        assertEquals("miniapp:ledger-3f9a", MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertNotEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9b"))
    }

    @Test fun eachMiniAppIsItsOwnRecentsDocument() {
        // 系统按 intent 的 data 找「已有的文档任务」（documentLaunchMode=intoExisting），不看 identifier：
        // data 都为空时开第二个小应用会被并进第一个的任务、还显示第一个。每个小应用的 data 要不同、且每次一样
        assertEquals("mika-miniapp://app/ledger-3f9a", MiniAppActivity.documentData("ledger-3f9a"))
        assertEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("ledger-3f9a"))
        assertNotEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("price-9c12"))
    }

    @Test fun fallbackIconUsesTheFirstLetter() {
        // 没有 icon.png 时画名字的第一个字;空名字用「小」
        assertEquals("记", MiniAppShortcuts.letter("记账本"))
        assertEquals("L", MiniAppShortcuts.letter(" ledger"))
        assertEquals("小", MiniAppShortcuts.letter("  "))
        // 表情等两个 char 的字不拆开
        assertEquals("📒", MiniAppShortcuts.letter("📒 账本"))
    }

    @Test fun iconDecodeRejectsAbsurdSizesAndSamplesDown() {
        // 读不出尺寸、边长离谱(小 PNG 也能声明上万像素)的不解
        assertNull(MiniAppShortcuts.sampleSize(0, 0))
        assertNull(MiniAppShortcuts.sampleSize(-1, 192))
        assertNull(MiniAppShortcuts.sampleSize(MiniAppShortcuts.MAX_ICON_SIDE + 1, 192))
        assertNull(MiniAppShortcuts.sampleSize(192, 50_000))
        // 正常大小、比目标小的原样解
        assertEquals(1, MiniAppShortcuts.sampleSize(192, 192))
        assertEquals(1, MiniAppShortcuts.sampleSize(64, 64))
        assertEquals(1, MiniAppShortcuts.sampleSize(383, 383))
        // 大的缩到两边都不小于 192 的最小一档
        assertEquals(2, MiniAppShortcuts.sampleSize(384, 384))
        assertEquals(2, MiniAppShortcuts.sampleSize(512, 512))
        assertEquals(16, MiniAppShortcuts.sampleSize(4096, 4096))
        // 细长的:按短边不用缩,但像素数要压到上限以内
        val s = MiniAppShortcuts.sampleSize(4096, 300)!!
        assertTrue((4096L / s) * (300 / s) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        // 边界内任何尺寸解出来都不超过上限
        for (w in listOf(1, 191, 192, 1000, 2049, 4096)) for (h in listOf(1, 192, 777, 4096)) {
            val k = MiniAppShortcuts.sampleSize(w, h)!!
            assertTrue("$w x $h / $k", (w / k).toLong() * (h / k) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        }
    }
}
