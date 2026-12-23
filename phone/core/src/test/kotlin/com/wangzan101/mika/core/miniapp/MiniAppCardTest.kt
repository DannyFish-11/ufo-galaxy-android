package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import com.wangzan101.mika.core.prompt.Feedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** 小应用的名片（设计稿 §10.1 miniapp_open 带 id）与界面文件大纲（§11.2）。 */
class MiniAppCardTest {
    private val at = 1_800_000_000_000L // 2027-01-15 08:00 UTC
    private fun entry(id: String, name: String, origin: AppOrigin = AppOrigin.Own, feeds: Map<String, FeedState> = emptyMap()) =
        MiniAppEntry(id, name, 3, at, at, at, origin, feeds = feeds)

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    private fun ledgerCard(origin: AppOrigin = AppOrigin.Own) = MiniAppCard.render(
        entry("ledger-3f9a", "账本", origin, feeds = mapOf("bank" to FeedState(enabled = true))),
        ledger,
        counts = mapOf("entries" to 3),
        files = mapOf("ui/index.html" to 512L),
        outline = mapOf("ui/index.html" to listOf("mika-form", "mika-list")),
        zone = ZoneOffset.UTC,
    )

    @Test fun cardListsActionsAndCounts() {
        val card = ledgerCard()
        assertTrue(card, card.lines().first().startsWith("ledger-3f9a · 账本 · version 3"))
        assertTrue(card, "2027-01-15 08:00" in card)
        assertTrue(card, "forMika: ${ledger.forMika}" in card)
        assertTrue(card, "entries 3 rows: amount money required, category enum(吃饭|交通|购物|其他) default 其他, note text, at time default now" in card)
        assertTrue(card, "add(amount*, category, note, at) insert entries · 记一笔" in card)
        assertTrue(card, "remove(_id*) delete entries · 删除" in card)
        // 过滤参数带着比的列和比较符：只给日期时 < 和 <= 差一整天
        assertTrue(card, "summary(from: at >=, to: at <=) aggregate entries · 汇总" in card)
        assertTrue(card, "bank notification → add · on · 银行扣款通知自动记账" in card)
        assertTrue(card, "ui/index.html 512 B: mika-form, mika-list" in card)
        assertTrue(card, "uses: ai" in card)
        assertFalse(card, "origin" in card)
    }

    // 还关着的数据来源：名片写明只有用户能开、去哪开；通知类还要通知使用权。都开着就不写
    @Test fun feedsStillOffSayOnlyTheUserCanSwitchThemOnAndWhere() {
        val offNote = Feedback.format("miniapp.feeds_off_notification", "feeds" to "bank (银行扣款通知自动记账)")
        val off = MiniAppCard.render(entry("ledger-3f9a", "账本"), ledger, mapOf("entries" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(off, offNote in off)
        assertFalse(ledgerCard(), "Data sources still off" in ledgerCard())

        val price = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val timed = MiniAppCard.render(entry("price-8c21", "价格盯梢"), price, emptyMap(), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(timed, Feedback.format("miniapp.feeds_off", "feeds" to "daily (每天看两次现价)") in timed)
        assertEquals(null, MiniAppCard.feedsOffNote(ledger.copy(feeds = emptyList()), emptyMap()))
    }

    @Test fun deferredActionsShowTheirParams() {
        val m = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val withAi = m.copy(
            uses = m.uses + setOf("ai", "script"),
            actions = m.actions + mapOf(
                "guess" to ActionDecl("猜价", ActionKind.ai, prompt = "猜 {{name}} 的价格", params = listOf("name", "hint"), then = "record_price"),
                "tidy" to ActionDecl("整理", ActionKind.script, file = "scripts/tidy.py", writes = listOf("remove_product")),
                "check_one" to ActionDecl("看这件", ActionKind.ask_mika, goal = "打开 {{url}} 看「{{name}}」的价格", params = listOf("product", "name", "url")),
            ),
        )
        val card = MiniAppCard.render(entry("price-8c21", "价格盯梢"), withAi, mapOf("products" to 2, "prices" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        // 模板里引用的参数必填，没引用的选填
        assertTrue(card, "check_now() ask_mika · 现在去看" in card)
        assertTrue(card, "check_one(product, name*, url*) ask_mika · 看这件" in card)
        assertTrue(card, "guess(name*, hint) ai → record_price · 猜价" in card)
        assertTrue(card, "tidy() script scripts/tidy.py writes remove_product · 整理" in card)
        assertTrue(card, "prices 0 rows: product ref→products required, price money required, at time default now" in card)
        assertTrue(card, "daily schedule → record_price · off · 每天看两次现价" in card)
    }

    @Test fun foreignAppsSayWhoWroteTheText() {
        val card = ledgerCard(AppOrigin.Imported)
        assertTrue(card, "origin: imported" in card)
    }

    @Test fun outlineFindsComponentsAndFunctions() {
        val html = """
            <mika-form action="add"></mika-form>
            <mika-list action="summary"></mika-list>
            <mika-form action="remove"></mika-form>
            <script>
              function refresh() { load() }
              const total = (rows) => rows.length
              const asyncSum = async (rows) => 0
              const label = "const fake = 1"
              async function load() {}
            </script>
        """.trimIndent()
        assertEquals(listOf("mika-form", "mika-list", "refresh", "total", "asyncSum", "load"), MiniAppCard.outline(html))
    }
}
