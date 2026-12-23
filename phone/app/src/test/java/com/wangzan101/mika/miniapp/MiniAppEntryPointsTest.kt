package com.wangzan101.mika.miniapp

import com.wangzan101.mika.capsule.ui.MiniAppSlotName
import com.wangzan101.mika.capsule.ui.miniAppSlotName
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.miniapp.ui.recent
import org.junit.Assert.assertEquals
import org.junit.Test

/** 入口上的小应用：侧栏、列表页的先后顺序；胶囊入口设置页里钉着的那格叫什么。 */
class MiniAppEntryPointsTest {
    private fun entry(id: String, createdMs: Long, usedMs: Long) =
        MiniAppEntry(id, id, 1, createdMs, createdMs, usedMs, AppOrigin.Own)

    @Test fun recentlyUsedFirstThenNewest() {
        val apps = listOf(
            entry("old-unused", createdMs = 100, usedMs = 0),
            entry("used-early", createdMs = 50, usedMs = 300),
            entry("new-unused", createdMs = 200, usedMs = 0),
            entry("used-late", createdMs = 10, usedMs = 900),
        )
        // 用过的按最近用的在前；没用过的排在后面，按建立时间新的在前
        assertEquals(listOf("used-late", "used-early", "new-unused", "old-unused"), recent(apps).map { it.id })
        // 和传进来的顺序无关
        assertEquals(recent(apps).map { it.id }, recent(apps.reversed()).map { it.id })
        assertEquals(emptyList<MiniAppEntry>(), recent(emptyList()))
    }

    @Test fun pinnedSlotNameSaysWhenTheAppIsGone() {
        val names = mapOf("ledger-3f9a" to "账本")
        // 还没读到登记：用「小应用」兜底，不当成删了
        assertEquals(MiniAppSlotName.Loading, miniAppSlotName("ledger-3f9a", null))
        assertEquals(MiniAppSlotName.Named("账本"), miniAppSlotName("ledger-3f9a", names))
        // 读到了却没有它：写明已删除
        assertEquals(MiniAppSlotName.Deleted, miniAppSlotName("parcel-0b1c", names))
        assertEquals(MiniAppSlotName.Deleted, miniAppSlotName(null, names))
        assertEquals(MiniAppSlotName.Deleted, miniAppSlotName("ledger-3f9a", emptyMap()))
    }
}
