package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.IndexApp
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.SaveRequest
import com.wangzan101.mika.miniapp.ui.MiniAppChatItem
import com.wangzan101.mika.miniapp.ui.miniAppChatItems
import com.wangzan101.mika.miniapp.ui.undoneBy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 对话里的小应用卡片:任务里存好、写进去的事记下来([MiniAppTaskPort]),对话页拼成卡片和「已记进…」那一行。 */
class MiniAppChatMarksTest {
    private val entry = MiniAppEntry("ledger-3f9a", "记账", 1, 0L, 0L, 0L, AppOrigin.Own)

    private class FakePort(val runResult: ActionResult, val saveResult: SaveOutcome) : MiniAppPort {
        override fun list(): List<IndexApp> = emptyList()
        override fun card(id: String): String? = null
        override fun file(id: String, path: String): String? = null
        override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = runResult
        override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = runResult
        override fun undo(id: String, batch: Long, source: String): ActionResult = runResult
        override fun batchOf(id: String, table: String, row: Long): Long? = null
        override suspend fun save(req: SaveRequest): SaveOutcome = saveResult
        override fun boundTo(conversationId: String): String? = null
        override fun signals(id: String, signals: Set<String>) {}
    }

    private val req = SaveRequest(null, null, JsonObject(emptyMap()), null, emptyList(), "", confirmDestructive = false, conversationId = null)

    @Test fun taskPortNotesSavesAndWrites() = runBlocking {
        val marks = mutableListOf<MiniAppMark>()
        val port = MiniAppTaskPort(FakePort(ActionResult.Wrote(7L, "insert", listOf(1L)), SaveOutcome.Saved(entry, true, emptyList())),
            nameOf = { if (it == "ledger-3f9a") "记账" else null }, onMark = { marks += it })
        port.save(req)
        port.run("ledger-3f9a", "add", JsonObject(emptyMap()), "mika", allowAsk = false)
        // 查不到名字时用编号
        port.run("gone-1", "add", JsonObject(emptyMap()), "mika", allowAsk = false)
        assertEquals(listOf(MiniAppMark("ledger-3f9a", "记账"), MiniAppMark("ledger-3f9a", "记账", 7L), MiniAppMark("gone-1", "gone-1", 7L)), marks)
    }

    @Test fun taskPortIgnoresRejectionsAndReads() = runBlocking {
        val marks = mutableListOf<MiniAppMark>()
        val port = MiniAppTaskPort(FakePort(ActionResult.Rejected("no_app", "no"), SaveOutcome.Invalid(listOf("bad"))), { "记账" }, { marks += it })
        port.save(req)
        port.run("ledger-3f9a", "add", JsonObject(emptyMap()), "mika", allowAsk = false)
        port.query("ledger-3f9a", "list", null, JsonObject(emptyMap()), forModel = true)
        assertEquals(emptyList<MiniAppMark>(), marks)
    }

    @Test fun chatItemsDedupeSavesAndKeepEachBatch() {
        val marks = listOf(
            MiniAppMark("a", "账本"),
            MiniAppMark("a", "a", 3L),
            MiniAppMark("a", "记账本"),
            MiniAppMark("a", "a", 3L),
            MiniAppMark("a", "a", 4L),
        )
        assertEquals(
            listOf(MiniAppChatItem.Card("a", "记账本"), MiniAppChatItem.Wrote("a", "a", 3L), MiniAppChatItem.Wrote("a", "a", 4L)),
            miniAppChatItems(marks),
        )
    }

    @Test fun undoCountsAlreadyUndoneAsUndone() {
        assertTrue(undoneBy(ActionResult.Wrote(9L, "undo", listOf(1L))))
        assertTrue(undoneBy(ActionResult.Rejected("already_undone", "x")))
        assertFalse(undoneBy(ActionResult.Rejected("nothing_to_undo", "x")))
        assertFalse(undoneBy(null))
    }
}
