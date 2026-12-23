package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.IndexApp
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.SaveRequest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 小应用绑定的对话（设计稿 §11.2）在前台对话里：小应用绑在建它的那个子对话上，「改一改」打开的是它所属的前台对话，
 * 用户在那里说的话由前台再开一个新的子对话去办。那个新的子对话也要按绑定的对话开局（预先展开、带名片）。
 */
class MiniAppBoundConversationTest {
    private fun entry(id: String, conversation: String?) = MiniAppEntry(id, id, 1, 0L, 0L, 0L, AppOrigin.Own, conversation)

    // 子对话 → 前台对话
    private val parents = mapOf("child-1" to "desk", "child-2" to "desk", "other-child" to "other")

    @Test fun aNewDeskChildFindsTheAppBoundToItsSibling() {
        val entries = listOf(entry("ledger-3f9a", "child-1"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        // 前台对话自己（「派 Mika 去办」、建议的「好的」直接在绑定的对话里开任务时）也认
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun aNewDeskChildFindsTheAppBoundToItsDesk() {
        // 「改一改」时还没绑过：新开一个对话绑上，用户在里面说的话也经前台交给子对话
        val entries = listOf(entry("ledger-3f9a", "desk"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-1", parents::get))
    }

    @Test fun otherConversationsStayUnbound() {
        val entries = listOf(entry("ledger-3f9a", "child-1"), entry("price-8c21", null))
        assertNull(MiniApps.boundInDesk(entries, "other-child", parents::get))
        assertNull(MiniApps.boundInDesk(entries, "plain", parents::get))
    }

    @Test fun ownBindingWinsThenTheLatestInTheDesk() {
        val entries = listOf(entry("ledger-3f9a", "child-2"), entry("price-8c21", "child-1"))
        // 绑在自己身上的优先
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        // 都是同一个前台对话里的：取登记里最后的（最近建立或绑定的）
        assertEquals("price-8c21", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun theTaskPortAnswersBoundToThroughTheDesk() {
        val base = object : MiniAppPort {
            override fun list(): List<IndexApp> = emptyList()
            override fun card(id: String): String? = null
            override fun file(id: String, path: String): String? = null
            override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = error("unused")
            override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = error("unused")
            override fun undo(id: String, batch: Long, source: String): ActionResult = error("unused")
            override fun batchOf(id: String, table: String, row: Long): Long? = null
            override suspend fun save(req: SaveRequest): SaveOutcome = error("unused")
            override fun boundTo(conversationId: String): String? = null
            override fun signals(id: String, signals: Set<String>) {}
        }
        val port = MiniAppTaskPort(base, { null }, { }, bound = { if (it == "child-2") "ledger-3f9a" else null })
        assertEquals("ledger-3f9a", port.boundTo("child-2"))
        assertNull(port.boundTo("plain"))
    }
}
