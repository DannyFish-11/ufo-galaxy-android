package com.wangzan101.mika.cap.phone.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 宿主的临时隐藏和窗口主人自己的显隐分开叠加:恢复只撤掉临时隐藏,不把藏着期间主人做的改动盖回去。 */
class OverlayConcealTest {
    private fun window(): Pair<OverlayShow, MutableList<Boolean>> {
        val frames = mutableListOf<Boolean>()
        return OverlayShow { frames += it } to frames
    }

    @Test fun concealHidesEveryWindowAndRestoreShowsThemAgain() {
        val (a, _) = window()
        val (b, _) = window()
        val conceal = OverlayConceal(listOf(a, b))
        assertFalse(a.visible)
        assertFalse(b.visible)
        conceal.restore()
        assertTrue(a.visible)
        assertTrue(b.visible)
    }

    @Test fun ownerChangesWhileConcealedSurviveTheRestore() {
        val (progress, _) = window()
        val (panel, _) = window()
        panel.want(false)
        val conceal = OverlayConceal(listOf(progress, panel))
        // 藏着期间:任务结束,主人藏起进度条;另一个窗口的主人要它显示
        progress.want(false)
        panel.want(true)
        assertFalse(progress.visible)
        assertFalse(panel.visible)
        conceal.restore()
        assertFalse(progress.visible)
        assertTrue(panel.visible)
    }

    @Test fun ownerHiddenWindowStaysHiddenAndRestoreOnlyCountsOnce() {
        val (w, frames) = window()
        w.want(false)
        val conceal = OverlayConceal(listOf(w))
        conceal.restore()
        assertFalse(w.visible)
        val c2 = OverlayConceal(listOf(w))
        w.want(true)
        conceal.restore()
        assertFalse(w.visible)
        c2.restore()
        assertTrue(w.visible)
        assertEquals(true, frames.last())
    }
}
