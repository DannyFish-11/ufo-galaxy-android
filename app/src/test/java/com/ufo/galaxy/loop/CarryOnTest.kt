package com.ufo.galaxy.loop

import com.ufo.galaxy.local.LocalLoopOptions
import com.ufo.galaxy.local.LocalLoopResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 做到一半进程被杀,回来接着做。「被杀」= 不调 end,用同一份存盘再开一个。 */
class CarryOnTest {

    private var disk: String? = null
    private var time = 1_000_000L
    private val store = object : CarryOn.Store {
        override fun load() = disk
        override fun save(text: String) { disk = text }
    }
    private val said = mutableListOf<String>()
    private val center = mutableListOf<Triple<String, LocalLoopResult?, String>>()
    private val ran = mutableListOf<LocalLoopOptions>()

    private fun process() = CarryOn(store) { time }

    private fun start(goal: String = "订外卖", taskId: String = "") = process().apply {
        val item = begin(LocalLoopOptions(goal, constraints = listOf("不要付款"), taskId = taskId))
        step(item.id, "打开 美团")
        step(item.id, "点「搜索」")
    }

    private fun back(c: CarryOn = process(), closed: Boolean = false, whyNot: String? = null, ok: Boolean = true, dies: Boolean = false) = runBlocking {
        c.pickUp(closed, { whyNot }, { o ->
            ran += o
            c.begin(o)
            if (dies) throw IllegalStateException("进程没了")
            LocalLoopResult("s", o.instruction, if (ok) LocalLoopResult.STATUS_SUCCESS else LocalLoopResult.STATUS_FAILED, 1, null, if (ok) null else "没找到")
        }, { said += it }, { t, r, w -> center += Triple(t, r, w) })
    }

    @Test
    fun `it goes on and knows what was already done`() {
        start()
        back()
        val o = ran.single()
        assertEquals("订外卖" to listOf("不要付款"), o.instruction to o.constraints)
        val note = CarryOn.note(o).single()
        assertTrue(note, note.contains("打开 美团") && note.contains("最后一步「点「搜索」」不知道做没做完"))
        assertEquals(2, said.size)
        assertTrue(process().left.isEmpty())
    }

    @Test
    fun `what finished is not done again`() {
        val c = process()
        c.end(c.begin(LocalLoopOptions("x")).id)
        back()
        assertTrue(ran.isEmpty() && said.isEmpty())
    }

    @Test
    fun `dying again while going on is only told`() {
        start()
        runCatching { back(dies = true) }
        back()
        assertEquals(1, ran.size)
        assertTrue(said.last().contains("又断了一次"))
        assertTrue(process().left.isEmpty())
    }

    @Test
    fun `too long ago, closed by you, or not able to - only told`() {
        start(); time += CarryOn.STILL_FRESH_MS + 1; back()
        start(); back(closed = true)
        start(); back(whyNot = "无障碍服务没开")
        assertTrue(ran.isEmpty())
        assertEquals(3, said.size)
        assertTrue(said.last().contains("无障碍服务没开"))
    }

    @Test
    fun `what the center gave goes back to the center`() {
        start(taskId = "t1"); back()
        start(taskId = "t2"); back(closed = true)
        assertTrue("中心的事不在手机上刷屏", said.isEmpty())
        assertTrue(center[0].first == "t1" && center[0].second!!.isSuccess)
        assertTrue(center[1].first == "t2" && center[1].second == null && center[1].third.isNotEmpty())
    }

    @Test
    fun `a broken file on disk is not a crash`() {
        disk = "{坏的"
        assertTrue(process().left.isEmpty())
        assertNull(CarryOn.note(LocalLoopOptions("x")).firstOrNull())
    }
}
