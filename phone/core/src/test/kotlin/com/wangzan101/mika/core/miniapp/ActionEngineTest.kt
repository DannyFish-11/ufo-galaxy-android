package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult.Deferred
import com.wangzan101.mika.core.miniapp.ActionResult.Rejected
import com.wangzan101.mika.core.miniapp.ActionResult.Rows
import com.wangzan101.mika.core.miniapp.ActionResult.Wrote
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

/** 动作执行：参数校验、内部列由引擎填、查询与汇总、每次写一批记进 _mika_log、按批撤销。 */
class ActionEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private var writes = 0

    /** 账本再加一个 update 动作和一个按时间过滤的 query 动作。 */
    private val ledger = parseManifest(LEDGER_JSON).getOrThrow().let { m ->
        m.copy(
            actions = m.actions + mapOf(
                "edit" to ActionDecl(title = "改", kind = ActionKind.update, table = "entries"),
                "list" to ActionDecl(
                    title = "明细", kind = ActionKind.query, table = "entries",
                    filters = mapOf("from" to "at >=", "to" to "at <"), orderBy = "at",
                ),
            ),
        )
    }

    private fun open(m: MiniAppManifest = ledger): SqlDb = JdbcOpener.open(tmp.root.resolve("app.db"), false).also { SchemaSql.init(it, m) }
    private fun SqlDb.engine(m: MiniAppManifest = ledger) = ActionEngine(this, m, { now }, ZoneOffset.UTC, onWrite = { writes++ })
    private fun p(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun SqlDb.row(id: Long, cols: String = "amount, category, note") =
        query("SELECT $cols FROM entries WHERE _id = ?", listOf(id)).rows.singleOrNull()
    private fun SqlDb.count(table: String) = query("SELECT count(*) FROM \"$table\"").rows.single().single()
    private fun SqlDb.logBatches() = query("SELECT DISTINCT batch FROM _mika_log ORDER BY batch").rows.map { it.single() }

    @Test fun insertFillsDefaultsAndSource() = open().use { db ->
        val r = db.engine().run("add", p("""{"amount": 35}"""), "mika:r1")
        assertEquals(Wrote(1, "insert", listOf(1L)), r)
        assertEquals(
            listOf<Any?>(3500L, "其他", null, now, now, now, "mika:r1"),
            db.row(1, "amount, category, note, at, _created, _updated, _source"),
        )
        val log = db.query("SELECT batch, seq, at, action, source, tbl, row, op, old FROM _mika_log").rows.single()
        assertEquals(listOf<Any?>(1L, 1L, now, "add", "mika:r1", "entries", 1L, "insert", null), log)
    }

    @Test fun missingRequiredIsRejected() = open().use { db ->
        assertEquals(Rejected("bad_params", "amount is required"), db.engine().run("add", p("""{"note": "午饭"}"""), "user"))
        assertEquals(Rejected("bad_params", "amount is required"), db.engine().run("add", p("""{"amount": null}"""), "user"))
        assertEquals(0L, db.count("entries"))
        assertEquals(0L, db.count("_mika_log"))
    }

    @Test fun unknownParamIsRejected() = open().use { db ->
        assertEquals(Rejected("bad_params", "unknown parameter \"x\""), db.engine().run("add", p("""{"amount": 1, "x": 2}"""), "user"))
        assertEquals(Rejected("bad_params", "unknown parameter \"x\""), db.engine().run("list", p("""{"x": 2}"""), "user"))
        assertEquals(Rejected("no_action", "no action \"nope\""), db.engine().run("nope", p("{}"), "user"))
        assertEquals(0L, db.count("entries"))
    }

    @Test fun badValueIsRejected() = open().use { db ->
        val r = db.engine().run("add", p("""{"amount": 1, "category": "旅游"}"""), "user")
        assertEquals(Rejected("bad_params", "category: expected one of 吃饭, 交通, 购物, 其他"), r)
    }

    @Test fun internalColumnsAreNotParams() = open().use { db ->
        val e = db.engine()
        for (col in listOf("_source", "_created", "_updated", "_id")) {
            val r = e.run("add", buildJsonObject { put("amount", 1); put(col, 1) }, "user")
            assertEquals("insert $col", "bad_params", (r as Rejected).code)
        }
        e.run("add", p("""{"amount": 1}"""), "user")
        for (col in listOf("_source", "_created", "_updated")) {
            val r = e.run("edit", buildJsonObject { put("_id", 1); put(col, "x") }, "user")
            assertEquals("update $col", "bad_params", (r as Rejected).code)
        }
        assertEquals(listOf<Any?>(now, now, "user"), db.row(1, "_created, _updated, _source"))
    }

    @Test fun updateChangesOnlyGivenFields() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35, "category": "吃饭", "note": "午饭"}"""), "user")
        now += 1_000
        assertEquals(Wrote(2, "update", listOf(1L)), e.run("edit", p("""{"_id": 1, "note": "晚饭"}"""), "mika:r2"))
        assertEquals(listOf<Any?>(3500L, "吃饭", "晚饭", now - 1_000, now, "user"), db.row(1, "amount, category, note, _created, _updated, _source"))
        val log = db.query("SELECT op, old, new FROM _mika_log WHERE batch = 2").rows.single()
        assertEquals(listOf<Any?>("update", """{"note":"午饭"}""", """{"note":"晚饭"}"""), log)
    }

    @Test fun updateAndDeleteNeedAnExistingRow() = open().use { db ->
        val e = db.engine()
        assertEquals(Rejected("bad_params", "_id is required"), e.run("edit", p("""{"note": "x"}"""), "user"))
        assertEquals("no_row", (e.run("edit", p("""{"_id": 9, "note": "x"}"""), "user") as Rejected).code)
        assertEquals("no_row", (e.run("remove", p("""{"_id": 9}"""), "user") as Rejected).code)
        assertEquals(0L, db.count("_mika_log"))
    }

    @Test fun aggregateSumsInYuan() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35}"""), "user")
        e.run("add", p("""{"amount": "12.5"}"""), "user")
        val r = e.run("summary", p("{}"), "user")
        assertEquals(Rows(listOf("category", "sum_amount"), listOf(listOf(JsonPrimitive("其他"), JsonPrimitive(47.5))), 1), r)
    }

    @Test fun aggregateNamesEveryOutput() = open().use { db ->
        val m = ledger.copy(
            actions = ledger.actions + ("stats" to ActionDecl(
                title = "统计", kind = ActionKind.aggregate, table = "entries",
                count = true, sum = listOf("amount"), avg = listOf("amount"), min = listOf("amount"), max = listOf("at"),
            )),
        )
        val e = db.engine(m)
        e.run("add", p("""{"amount": 35, "at": 1000}"""), "user")
        e.run("add", p("""{"amount": 12.5, "at": 2000}"""), "user")
        val r = e.run("stats", p("{}"), "user") as Rows
        assertEquals(listOf("count", "sum_amount", "avg_amount", "min_amount", "max_at"), r.columns)
        assertEquals(listOf(JsonPrimitive(2L), JsonPrimitive(47.5), JsonPrimitive(23.75), JsonPrimitive(12.5), JsonPrimitive(2000L)), r.rows.single())
    }

    /**
     * 只给日期的时间界（真机验收 E9）：比较符的意思不变，按那一整天比——< 是那天之前，<= 到那天结束，
     * > 是那天之后，>= 从那天 0 点起。于是 from(>=) 12-01 到 to(<=) 12-31 就是整个十二月，而「< 12-01」不含 12-01。
     */
    @Test fun aDateAloneAsATimeBoundComparesWholeDaysKeepingTheOperator() = open().use { db ->
        val day = 86_400_000L
        val dec1 = java.time.LocalDate.of(2026, 12, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun q(filters: Map<String, String>) = ActionDecl(title = "查", kind = ActionKind.query, table = "entries", filters = filters, orderBy = "at")
        val m = ledger.copy(actions = ledger.actions + mapOf(
            "range" to q(mapOf("from" to "at >=", "to" to "at <=")),
            "before" to q(mapOf("to" to "at <")),
            "upto" to q(mapOf("to" to "at <=")),
            "after" to q(mapOf("from" to "at >")),
            "since" to q(mapOf("from" to "at >=")),
        ))
        val e = db.engine(m)
        // 11-30 23:00、12-01 00:00、12-31 23:59、01-01 00:00
        listOf(dec1 - 3_600_000, dec1, dec1 + 31 * day - 60_000, dec1 + 31 * day).forEach { e.run("add", p("""{"amount": 1, "at": $it}"""), "user") }
        fun ids(action: String, params: String) = (e.run(action, p(params), "user") as Rows).let { r ->
            r.rows.map { (it[r.columns.indexOf("_id")] as JsonPrimitive).content.toLong() }
        }
        assertEquals(listOf(2L, 3L), ids("range", """{"from": "2026-12-01", "to": "2026-12-31"}"""))
        assertEquals(listOf(1L), ids("before", """{"to": "2026-12-01"}"""))
        assertEquals(listOf(1L, 2L), ids("upto", """{"to": "2026-12-01"}"""))
        assertEquals(listOf(3L, 4L), ids("after", """{"from": "2026-12-01"}"""))
        assertEquals(listOf(2L, 3L, 4L), ids("since", """{"from": "2026-12-01"}"""))
        // 上界写 < 的：给下一天才含到 12-31
        assertEquals(listOf(2L), ids("list", """{"from": "2026-12-01", "to": "2026-12-31"}"""))
        assertEquals(listOf(2L, 3L), ids("list", """{"from": "2026-12-01", "to": "2027-01-01"}"""))
        // "today" 同样按今天一整天比（测试时钟 now 在 2027-01-15）
        e.run("add", p("""{"amount": 1}"""), "user")
        assertEquals(listOf(5L), ids("range", """{"from": "today", "to": "today"}"""))
        assertEquals(emptyList<Long>(), ids("after", """{"from": "today"}"""))
        // 带时刻的照字面比
        assertEquals(listOf(2L), ids("list", """{"from": "2026-12-01T00:00", "to": "2026-12-01T00:01"}"""))
    }

    @Test fun queryFiltersByParams() = open().use { db ->
        val e = db.engine()
        listOf(1000, 2000, 3000).forEach { e.run("add", p("""{"amount": 1, "at": $it}"""), "user") }
        fun ids(params: String) = (e.run("list", p(params), "user") as Rows).let { r ->
            r.rows.map { (it[r.columns.indexOf("_id")] as JsonPrimitive).content.toLong() }
        }
        assertEquals(listOf(2L, 3L), ids("""{"from": 2000}"""))
        assertEquals(listOf(1L, 2L), ids("""{"from": 1000, "to": 3000}"""))
        assertEquals(listOf(1L, 2L, 3L), ids("{}"))
        val r = e.run("list", p("""{"from": 2000}"""), "user") as Rows
        assertEquals(listOf("_id", "amount", "category", "note", "at", "_source"), r.columns)
        assertEquals(listOf(JsonPrimitive(2L), JsonPrimitive(1.0), JsonPrimitive("其他"), JsonNull, JsonPrimitive(2000L), JsonPrimitive("user")), r.rows.first())
        assertEquals(2, r.total)
    }

    @Test fun queryHonoursLimitAndReportsTotal() = open().use { db ->
        val m = ledger.copy(actions = ledger.actions + ("latest" to ActionDecl(title = "最近", kind = ActionKind.query, table = "entries", orderBy = "at desc", limit = 2)))
        val e = db.engine(m)
        listOf(1000, 3000, 2000).forEach { e.run("add", p("""{"amount": 1, "at": $it}"""), "user") }
        val r = e.run("latest", p("{}"), "user") as Rows
        assertEquals(listOf(JsonPrimitive(3000L), JsonPrimitive(2000L)), r.rows.map { it[r.columns.indexOf("at")] })
        assertEquals(3, r.total)
    }

    @Test fun undoInsertRemovesRow() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35}"""), "mika:r1")
        assertEquals(Wrote(2, "undo", listOf(1L)), e.undo(1, "user"))
        assertEquals(0L, db.count("entries"))
        val log = db.query("SELECT action, source, op, new FROM _mika_log WHERE batch = 2").rows.single()
        assertEquals(listOf<Any?>("undo:1", "user", "delete", null), log)
    }

    @Test fun undoDeleteRestoresRow() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35, "note": "午饭"}"""), "mika:r1")
        val created = now
        now += 1_000
        assertEquals(Wrote(2, "delete", listOf(1L)), e.run("remove", p("""{"_id": 1}"""), "user"))
        assertEquals(0L, db.count("entries"))
        now += 1_000
        assertEquals(Wrote(3, "undo", listOf(1L)), e.undo(2, "user"))
        assertEquals(listOf<Any?>(3500L, "其他", "午饭", created, created, "mika:r1"), db.row(1, "amount, category, note, _created, _updated, _source"))
        assertEquals("insert", db.query("SELECT op FROM _mika_log WHERE batch = 3").rows.single().single())
    }

    @Test fun undoKeepsLaterEditsToOtherFields() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35, "note": "午饭"}"""), "user")
        // 批 2：Mika 改了 note 和 amount
        e.run("edit", p("""{"_id": 1, "note": "晚饭", "amount": 40}"""), "mika:r1")
        // 之后用户手动又改了 amount
        e.run("edit", p("""{"_id": 1, "amount": 45}"""), "user")

        val r = e.undo(2, "user") as Wrote
        assertEquals(listOf(1L), r.rows)
        assertEquals("skipped later edits: amount", r.note)
        assertEquals(listOf<Any?>(4500L, "其他", "午饭"), db.row(1))
        val log = db.query("SELECT op, old, new FROM _mika_log WHERE batch = ?", listOf(r.batch)).rows.single()
        assertEquals(listOf<Any?>("update", """{"note":"晚饭"}""", """{"note":"午饭"}"""), log)
    }

    /** 设计稿 §7.3：插入的行后来又被改过，撤销插入照样删掉这一行，但要在结果里说明改过的字段跟着没了。 */
    @Test fun undoInsertOfLaterEditedRowStillDeletesAndSaysSo() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35, "note": "午饭"}"""), "mika:r1")
        now += 1_000
        e.run("edit", p("""{"_id": 1, "note": "晚饭"}"""), "user")

        val r = e.undo(1, "user") as Wrote
        assertEquals(listOf(1L), r.rows)
        assertEquals(0L, db.count("entries"))
        assertEquals("removed later edits: note", r.note)
        // 没被改过的插入照旧不带说明
        e.run("add", p("""{"amount": 1}"""), "user")
        assertEquals(null, (e.undo(4, "user") as Wrote).note)
    }

    @Test fun undoTwiceIsRejected() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35}"""), "user")
        e.undo(1, "user")
        assertEquals("already_undone", (e.undo(1, "user") as Rejected).code)
        assertEquals("no_batch", (e.undo(99, "user") as Rejected).code)
        // 撤销本身是一批，可以再撤销（行回来）
        assertTrue(e.undo(2, "user") is Wrote)
        assertEquals(listOf<Any?>(3500L, "其他", null), db.row(1))
    }

    @Test fun insertBatchFindsTheLatestBatchThatInsertedTheRow() = open().use { db ->
        val e = db.engine()
        e.runBatch(listOf("add" to p("""{"amount": 1}"""), "add" to p("""{"amount": 2}""")), "script:import")
        e.run("add", p("""{"amount": 3}"""), "user")
        e.run("edit", p("""{"_id": 2, "amount": 20}"""), "user")
        assertEquals(1L, e.insertBatch("entries", 2))
        assertEquals(2L, e.insertBatch("entries", 3))
        // 改、删不算；删掉后撤销放回的那一批算最新的插入
        e.run("remove", p("""{"_id": 1}"""), "user")
        assertEquals(1L, e.insertBatch("entries", 1))
        val back = e.undo(4, "user") as Wrote
        assertEquals(back.batch, e.insertBatch("entries", 1))
        assertEquals(null, e.insertBatch("entries", 99))
        assertEquals(null, e.insertBatch("nope", 1))
    }

    @Test fun runBatchIsOneBatch() = open().use { db ->
        val e = db.engine()
        val r = e.runBatch(listOf("add" to p("""{"amount": 1}"""), "add" to p("""{"amount": 2}""")), "script:import")
        assertEquals(Wrote(1, "insert", listOf(1L, 2L)), r)
        assertEquals(listOf<Any?>(1L), db.logBatches())
        assertEquals(listOf<Any?>(1L, 2L), db.query("SELECT seq FROM _mika_log ORDER BY seq").rows.map { it.single() })
        e.undo(1, "user")
        assertEquals(0L, db.count("entries"))
    }

    @Test fun runBatchRejectsAllOnOneBadWrite() = open().use { db ->
        val e = db.engine()
        val r = e.runBatch(listOf("add" to p("""{"amount": 1}"""), "add" to p("""{"note": "x"}""")), "user")
        assertEquals(Rejected("bad_params", "#2 add: amount is required"), r)
        assertEquals(0L, db.count("entries"))
        assertEquals(0L, db.count("_mika_log"))
        assertEquals("not_write", (e.runBatch(listOf("summary" to p("{}")), "user") as Rejected).code)
        assertEquals(0, writes)
    }

    @Test fun askMikaIsDeferred() {
        val m = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        open(m).use { db ->
            val params = p("""{"url": "https://example.com", "name": "耳机", "product": 1}""")
            val r = db.engine(m).run("check_now", params, "user")
            assertEquals(Deferred("check_now", m.actions.getValue("check_now"), params), r)
            assertEquals(0L, db.count("_mika_log"))
            assertEquals(0, writes)
        }
    }

    @Test fun logIsPruned() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 1}"""), "user")
        e.undo(1, "user")
        now += 31L * 24 * 3600 * 1000
        e.run("add", p("""{"amount": 2}"""), "user")
        assertEquals(listOf<Any?>(3L), db.logBatches())
        // 被清掉的批次的撤销标记一起清掉
        assertEquals(0L, db.query("SELECT count(*) FROM _mika_meta WHERE key LIKE 'undone:%'").rows.single().single())
    }

    @Test fun batchNumbersFollowTheHighWaterMark() = open().use { db ->
        val e = db.engine()
        val first = e.run("add", p("""{"amount": 1}"""), "user") as Wrote
        assertEquals(1L, first.batch)
        assertEquals("1", db.query("SELECT value FROM _mika_meta WHERE key = 'batch_high'").rows.single().single())
        // 库被换回旧的（快照回退）后日志里的批次号变小了，但最高水位记得发出过的号
        db.exec("INSERT OR REPLACE INTO _mika_meta (key, value) VALUES ('batch_high', '10')")
        val next = e.run("add", p("""{"amount": 2}"""), "user") as Wrote
        assertEquals(11L, next.batch)
        val undo = e.undo(next.batch, "user") as Wrote
        assertEquals(12L, undo.batch)
        // 日志全被清掉之后照样往上走
        now += 31L * 24 * 3600 * 1000
        assertEquals(13L, (e.run("add", p("""{"amount": 3}"""), "user") as Wrote).batch)
        assertEquals("13", db.query("SELECT value FROM _mika_meta WHERE key = 'batch_high'").rows.single().single())
        // 被拒的写入不占号
        e.run("add", p("""{"note": "没金额"}"""), "user")
        assertEquals(14L, (e.run("add", p("""{"amount": 4}"""), "user") as Wrote).batch)
    }

    @Test fun logKeepsAtMost5000EntriesInWholeBatches() = open().use { db ->
        val e = db.engine()
        val many = List(2_600) { "add" to p("""{"amount": 1}""") }
        e.runBatch(many, "user")
        e.runBatch(many, "user")
        assertEquals(listOf<Any?>(2L), db.logBatches())
        assertEquals(2_600L, db.count("_mika_log"))
        // 批次号接着往上走，不会重用
        e.run("add", p("""{"amount": 1}"""), "user")
        assertEquals(listOf<Any?>(2L, 3L), db.logBatches())
    }

    @Test fun undoSkipsRemovedColumns() = open().use { db ->
        db.engine().run("add", p("""{"amount": 35, "note": "午饭"}"""), "user")
        db.engine().run("edit", p("""{"_id": 1, "note": "晚饭", "amount": 40}"""), "mika:r1")
        // 之后的版本删掉了 note 列
        val next = ledger.copy(tables = mapOf("entries" to TableDecl(ledger.tables.getValue("entries").columns - "note")))
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, next, emptyList(), db), ZoneOffset.UTC)

        val r = db.engine(next).undo(2, "user") as Wrote
        assertEquals("skipped removed columns: note", r.note)
        assertEquals(listOf<Any?>(3500L), db.row(1, "amount"))
    }

    @Test fun undoSkipsRemovedTables() {
        val withBudget = ledger.copy(
            tables = ledger.tables + ("budgets" to TableDecl(mapOf("limit_" to ColumnDecl(ColType.money)))),
            actions = ledger.actions + ("set_budget" to ActionDecl(title = "预算", kind = ActionKind.insert, table = "budgets")),
        )
        open(withBudget).use { db ->
            db.engine(withBudget).runBatch(listOf("add" to p("""{"amount": 1}"""), "set_budget" to p("""{"limit_": 100}""")), "user")
            SchemaDiff.apply(db, SchemaDiff.plan(withBudget, ledger, emptyList(), db), ZoneOffset.UTC)

            val r = db.engine().undo(1, "user") as Wrote
            assertEquals(listOf(1L), r.rows)
            assertEquals("skipped removed tables: budgets", r.note)
            assertEquals(0L, db.count("entries"))
        }
    }

    @Test fun undoWithNothingLeftIsRejected() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 35}"""), "user")
        e.run("remove", p("""{"_id": 1}"""), "user")
        val r = e.undo(1, "user") as Rejected
        assertEquals("nothing_to_undo", r.code)
        assertTrue(r.message, "skipped rows no longer there: entries#1" in r.message)
        // 什么都没改，不算撤销过，也不占批次号
        assertEquals(listOf<Any?>(1L, 2L), db.logBatches())
    }

    @Test fun undoSkipsOldBatchesWhenTableIsRecreated() = open().use { db ->
        val engine = db.engine()
        val insert = engine.run("add", p("""{"amount": 35}"""), "mika:r1") as Wrote
        val delete = engine.run("remove", p("""{"_id": 1}"""), "mika:r1") as Wrote
        val empty = ledger.copy(tables = emptyMap(), actions = emptyMap(), feeds = emptyList())
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, empty, emptyList(), db))
        SchemaDiff.apply(db, SchemaDiff.plan(empty, ledger, emptyList(), db))

        assertEquals("nothing_to_undo", (engine.undo(delete.batch, "user") as Rejected).code)
        val fresh = engine.run("add", p("""{"amount": 20}"""), "user") as Wrote
        assertEquals(insert.rows, fresh.rows)
        assertEquals("nothing_to_undo", (engine.undo(insert.batch, "user") as Rejected).code)
        assertEquals(listOf(2000L), db.row(1, "amount"))
        assertEquals(listOf(insert.batch, delete.batch, fresh.batch), db.logBatches())
    }

    @Test fun undoSkipsReusedRowIdInAnOlderDatabase() = open().use { db ->
        val engine = db.engine()
        val insert = engine.run("add", p("""{"amount": 35}"""), "mika:r1") as Wrote
        // 旧版本的迁移只删表，没有在元数据里标记。
        db.exec("DROP TABLE entries")
        db.exec(SchemaSql.createTable("entries", ledger.tables.getValue("entries")))
        val fresh = engine.run("add", p("""{"amount": 20}"""), "mika:r1") as Wrote

        assertEquals(insert.rows, fresh.rows)
        assertEquals("nothing_to_undo", (engine.undo(insert.batch, "user") as Rejected).code)
        assertEquals(listOf(2000L), db.row(1, "amount"))
    }

    @Test fun onWriteFiresOnlyForCommittedChanges() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 1}"""), "user")
        assertEquals(1, writes)
        e.run("add", p("{}"), "user")
        e.run("list", p("{}"), "user")
        e.run("summary", p("{}"), "user")
        assertEquals(1, writes)
        e.undo(1, "user")
        assertEquals(2, writes)
        e.undo(1, "user")
        assertEquals(2, writes)
    }

    @Test fun countsRowsPerTable() = open().use { db ->
        val e = db.engine()
        repeat(3) { e.run("add", p("""{"amount": 1}"""), "user") }
        assertEquals(mapOf("entries" to 3), e.counts())
    }

    @Test fun logValuesAreStoredUnits() = open().use { db ->
        db.engine().run("add", p("""{"amount": 35, "at": 1000}"""), "user")
        val new = Json.parseToJsonElement(db.query("SELECT new FROM _mika_log").rows.single().single() as String).jsonObject
        assertEquals(JsonPrimitive(3500L), new["amount"])
        assertEquals(JsonPrimitive(1000L), new["at"])
        assertEquals(JsonPrimitive(1L), new["_id"])
    }

    @Test fun recentLogSummaries() = open().use { db ->
        val e = db.engine()
        listOf("user", "mika:r1", "feed:bank").forEachIndexed { i, source ->
            now += 1_000
            e.run("add", p("""{"amount": ${i + 1}}"""), source)
        }
        val lines = e.recent(10)
        assertEquals(
            listOf(
                LogLine(3, now, "feed:bank", "add", "insert", "entries", "entries +1"),
                LogLine(2, now - 1_000, "mika:r1", "add", "insert", "entries", "entries +1"),
                LogLine(1, now - 2_000, "user", "add", "insert", "entries", "entries +1"),
            ),
            lines,
        )
        assertEquals(lines.take(2), e.recent(2))
    }

    /** 改、删、撤销各自一行：改记 ~、删记 -，撤销的动作名是 undo:<批次>，已撤销的批次列在 [ActionEngine.undone] 里。 */
    @Test fun recentLogShowsEditsDeletesAndUndos() = open().use { db ->
        val e = db.engine()
        e.run("add", p("""{"amount": 1}"""), "user")
        e.run("add", p("""{"amount": 2}"""), "user")
        e.run("edit", p("""{"_id": 1, "amount": 3}"""), "mika:r1")
        e.run("remove", p("""{"_id": 2}"""), "mika:r1")
        e.undo(4, "user")
        assertEquals(
            listOf("undo:4 insert entries +1", "remove delete entries -1", "edit update entries ~1", "add insert entries +1"),
            e.recent(4).map { "${it.action} ${it.op} ${it.summary}" },
        )
        assertEquals(setOf(4L), e.undone())
    }
}
