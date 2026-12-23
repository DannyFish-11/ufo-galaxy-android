package com.wangzan101.mika.core.frontdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskLinesTest {
    // 进展是任务写的原话:引号里的 App 名、标题都是要紧的内容,留着
    @Test
    fun quotedDetailsAreKept() {
        assertEquals("打开「汽水音乐」,找「领会员」入口", stripDetails("打开「汽水音乐」,找「领会员」入口"))
        assertEquals("Opened the event 'Dinner with Sam'", stripDetails("Opened the event 'Dinner with Sam'"))
    }

    // 坐标是给机器看的,去掉;空白收成一行
    @Test
    fun coordinatesAreStrippedAndWhitespaceCollapsed() {
        assertEquals("打开了「周五晚饭」 点了", stripDetails("打开了「周五晚饭」\n 点了 [120, 340]"))
    }

    // 不截字数
    @Test
    fun longLinesAreNotCut() {
        val long = "查北京南到上海虹桥 12 月 19 日的车次,".repeat(10)
        assertEquals(long.trim(), deskLine(long))
        assertNull(deskLine("  [1, 2] "))
    }
}
