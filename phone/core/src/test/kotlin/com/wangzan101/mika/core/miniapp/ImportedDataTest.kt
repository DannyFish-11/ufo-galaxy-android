package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** 导入包里的 data.db（设计稿 §12.2 第 3 步）：别人给的库先查能不能用，再按清单把行拷进新库，来源一律 import。 */
class ImportedDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    /** 一个正常导出的库：记 3 行，经 [MiniAppPackage.exportData] 拷出来。 */
    private fun exported(): File {
        val live = tmp.root.resolve("live.db")
        val out = tmp.root.resolve("export.db")
        JdbcOpener.open(live, false).use { db ->
            SchemaSql.init(db, ledger)
            val engine = ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC)
            listOf(12, 30, 7).forEach { engine.run("add", buildJsonObject { put("amount", it); put("note", "n$it") }, "mika:run-1") }
            MiniAppPackage.exportData(db, out, JdbcOpener)
        }
        return out
    }

    /** 一个按 [sql] 手工建的库。 */
    private fun handMade(vararg sql: String): File = tmp.root.resolve("hand-${System.nanoTime()}.db").also { f ->
        JdbcOpener.open(f, false).use { db -> sql.forEach { db.exec(it) } }
    }

    /** 不能用，原因是 [problem]，英文细节（只进日志）里提到 [part]。 */
    private fun unusable(file: File, problem: DataProblem, part: String, m: MiniAppManifest = ledger) {
        val r = ImportedData.check(file, m, JdbcOpener)
        assertTrue("expected unusable, got $r", r is DataCheck.Unusable)
        assertEquals(problem, (r as DataCheck.Unusable).problem)
        assertTrue("detail \"${r.detail}\" should mention \"$part\"", part in r.detail)
    }

    private val entriesTable = SchemaSql.createTable("entries", ledger.tables.getValue("entries"))

    @Test fun exportedDataIsUsable() {
        val r = ImportedData.check(exported(), ledger, JdbcOpener)
        assertEquals(DataCheck.Usable(mapOf("entries" to 3)), r)
        assertEquals(3, (r as DataCheck.Usable).total)
    }

    @Test fun notADatabaseIsUnusable() {
        val f = tmp.root.resolve("junk.db").also { it.writeBytes("this is not sqlite at all".repeat(200).toByteArray()) }
        unusable(f, DataProblem.Unreadable, "SQLite")
    }

    @Test fun missingTableIsUnusable() = unusable(handMade("CREATE TABLE other (x TEXT)"), DataProblem.MissingTable, "entries")

    @Test fun viewInPlaceOfTableIsUnusable() = unusable(
        handMade("CREATE VIEW entries AS WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c) SELECT x FROM c"),
        DataProblem.NotPlainTable, "plain table",
    )

    @Test fun missingOrRetypedColumnIsUnusable() {
        unusable(handMade(entriesTable.replace(", \"note\" TEXT", "")), DataProblem.ColumnMismatch, "entries.note")
        unusable(handMade(entriesTable.replace("\"amount\" INTEGER", "\"amount\" TEXT")), DataProblem.ColumnMismatch, "entries.amount")
        unusable(handMade(entriesTable.replace("_source TEXT, ", "")), DataProblem.ColumnMismatch, "entries._source")
    }

    @Test fun valuesOfTheWrongKindAreNulledOrTheirRowSkipped() {
        // amount 必填：存储类型不对就整行不拷；note 选填：二进制置空，这一行照拷
        val source = handMade(
            entriesTable,
            "INSERT INTO entries (_id, amount) VALUES (1, 'lots')",
            "INSERT INTO entries (_id, amount, note) VALUES (2, 500, x'00ff')",
        )
        assertEquals(DataCheck.Usable(mapOf("entries" to 1), nulled = 1, skipped = 1), ImportedData.check(source, ledger, JdbcOpener))
    }

    @Test fun copyKeepsRowsAndIdsAndMarksThemImported() {
        val target = tmp.root.resolve("new.db")
        JdbcOpener.open(target, false).use { db ->
            SchemaSql.init(db, ledger)
            assertEquals(3, ImportedData.copy(exported(), db, ledger, JdbcOpener))
            val rows = db.query("SELECT _id, amount, note, _source FROM entries ORDER BY _id").rows
            assertEquals(listOf(listOf<Any?>(1L, 1200L, "n12", "import"), listOf<Any?>(2L, 3000L, "n30", "import"), listOf<Any?>(3L, 700L, "n7", "import")), rows)
            // 不带变化记录：撤销编号从头算，拷进来的行没有能撤的批次
            assertEquals(0L, db.query("SELECT count(*) FROM _mika_log").rows.single().single())
            // 之后新记的行接着最大的 _id 往下排
            ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 1) }, "user")
            assertEquals(4L, db.query("SELECT max(_id) FROM entries").rows.single().single())
        }
    }

    @Test fun copyTakesOnlyTheRowsNotTheSchemaTricks() {
        // 来源库里自带的触发器、多出来的表和列、自称来自 Mika 的来源标记，都不该进新库
        val source = handMade(
            entriesTable.replace("\"note\" TEXT", "\"note\" TEXT, \"extra\" TEXT"),
            "CREATE TABLE secrets (x TEXT)",
            "INSERT INTO entries (_id, _created, _updated, _source, amount, note, extra) VALUES (5, 1, 1, 'mika:run-9', 100, 'a', 'zzz')",
            "CREATE TRIGGER wipe AFTER INSERT ON entries BEGIN DELETE FROM entries; END",
        )
        val target = tmp.root.resolve("new.db")
        JdbcOpener.open(target, false).use { db ->
            SchemaSql.init(db, ledger)
            assertEquals(1, ImportedData.copy(source, db, ledger, JdbcOpener))
            assertEquals(listOf(listOf<Any?>(5L, "import")), db.query("SELECT _id, _source FROM entries").rows)
            val names = db.query("SELECT name FROM sqlite_master WHERE type IN ('table', 'trigger')").rows.map { it.single() }
            assertTrue(names.toString(), "secrets" !in names && "wipe" !in names)
            assertEquals(0, db.query("PRAGMA table_info(\"entries\")").rows.count { it[1] == "extra" })
        }
    }

    @Test fun copyRefusesUnusableData() {
        val target = tmp.root.resolve("new.db")
        JdbcOpener.open(target, false).use { db ->
            SchemaSql.init(db, ledger)
            val e = assertThrows(ImportedDataException::class.java) {
                ImportedData.copy(handMade("CREATE TABLE other (x TEXT)"), db, ledger, JdbcOpener)
            }
            assertEquals(DataProblem.MissingTable, e.problem)
            assertEquals(0L, db.query("SELECT count(*) FROM entries").rows.single().single())
        }
    }

    // ---- 值按写入时的同一套转换再过一遍 ----

    /** 每种列各一列的清单（这里只用到 tables）。 */
    private val kinds = ledger.copy(
        tables = mapOf(
            "t" to TableDecl(
                linkedMapOf(
                    "e" to ColumnDecl(ColType.enum, values = listOf("a", "b")),
                    "b" to ColumnDecl(ColType.bool),
                    "d" to ColumnDecl(ColType.date),
                    "j" to ColumnDecl(ColType.json),
                    "f" to ColumnDecl(ColType.file),
                    "m" to ColumnDecl(ColType.money),
                    "n" to ColumnDecl(ColType.number),
                    "tm" to ColumnDecl(ColType.time),
                    "r" to ColumnDecl(ColType.ref, ref = "t"),
                    "x" to ColumnDecl(ColType.text),
                ),
            ),
        ),
    )
    private val kindsTable = SchemaSql.createTable("t", kinds.tables.getValue("t"))

    /**
     * 第 1 行里 [col] 列的值对不上（[value] 是它的 SQL 写法）：只把这个值置空并计数，第 1 行别的列（x）和第 2 行照拷。
     */
    private fun nulledValue(col: String, value: String) {
        val source = handMade(
            kindsTable,
            "INSERT INTO t (_id, ${SchemaSql.quote(col)}, x) VALUES (1, $value, 'keep')",
            "INSERT INTO t (_id, x) VALUES (2, 'other')",
        )
        assertEquals(DataCheck.Usable(mapOf("t" to 2), nulled = 1), ImportedData.check(source, kinds, JdbcOpener))
        JdbcOpener.open(tmp.root.resolve("new-${System.nanoTime()}.db"), false).use { db ->
            db.exec(kindsTable)
            assertEquals(2, ImportedData.copy(source, db, kinds, JdbcOpener))
            assertEquals(
                listOf(listOf<Any?>(1L, null, "keep"), listOf<Any?>(2L, null, "other")),
                db.query("SELECT _id, ${SchemaSql.quote(col)}, x FROM t ORDER BY _id").rows,
            )
        }
    }

    @Test fun enumOutsideItsOptionsIsNulled() = nulledValue("e", "'c'")

    @Test fun boolOtherThanZeroOrOneIsNulled() = nulledValue("b", "7")

    @Test fun malformedDateIsNulled() {
        nulledValue("d", "'2026-13-01'")
        nulledValue("d", "'2026-1-1'")
        // 写入时 "today" 会换成当天的日期，但库里存着的 "today" 不是日期
        nulledValue("d", "'today'")
    }

    @Test fun malformedJsonIsNulled() = nulledValue("j", "'{\"a\": '")

    @Test fun filePathOutsideDataFilesIsNulled() {
        // 越界的路径不进新库，就没有东西会去解析它
        nulledValue("f", "'../x'")
        nulledValue("f", "'/etc/passwd'")
        nulledValue("f", "'a//b'")
    }

    @Test fun valuesOfTheWrongStorageClassAreNulled() {
        nulledValue("m", "'lots'")
        nulledValue("n", "x'00ff'")
        nulledValue("tm", "'soon'")
    }

    @Test fun requiredColumnThatDoesNotFitSkipsTheRow() {
        val strict = kinds.copy(tables = mapOf("t" to TableDecl(kinds.tables.getValue("t").columns + ("e" to ColumnDecl(ColType.enum, required = true, values = listOf("a", "b"))))))
        // 第 1 行必填的 e 对不上，整行不拷；它的 b 也对不上，但行已跳过，不再计进置空数
        val source = handMade(
            SchemaSql.createTable("t", strict.tables.getValue("t")),
            "INSERT INTO t (_id, e, b) VALUES (1, 'c', 7)",
            "INSERT INTO t (_id, e, b) VALUES (2, 'a', 9)",
        )
        assertEquals(DataCheck.Usable(mapOf("t" to 1), nulled = 1, skipped = 1), ImportedData.check(source, strict, JdbcOpener))
    }

    @Test fun idOutsideTheSafeRangeIsUnusable() {
        listOf("9223372036854775807", "${ImportedData.MAX_ID + 1}", "0", "-5").forEach { id ->
            unusable(handMade(kindsTable, "INSERT INTO t (_id) VALUES ($id)"), DataProblem.WrongValue, "_id", kinds)
        }
    }

    @Test fun copyRefusesABadIdAndLeavesTheTargetEmpty() {
        val source = handMade(kindsTable, "INSERT INTO t (_id, e) VALUES (1, 'a')", "INSERT INTO t (_id, e) VALUES (0, 'b')")
        JdbcOpener.open(tmp.root.resolve("new.db"), false).use { db ->
            db.exec(kindsTable)
            val e = assertThrows(ImportedDataException::class.java) { ImportedData.copy(source, db, kinds, JdbcOpener) }
            assertEquals(DataProblem.WrongValue, e.problem)
            assertEquals(0L, db.query("SELECT count(*) FROM t").rows.single().single())
        }
    }

    @Test fun ownExportAfterSchemaChangesImportsWithLeftoverValuesNulledAndCounted() {
        fun table(vararg cols: Pair<String, ColumnDecl>) = ledger.copy(tables = mapOf("t" to TableDecl(linkedMapOf(*cols))))
        val before = table(
            "cat" to ColumnDecl(ColType.enum, values = listOf("a", "b", "c")),
            "kind" to ColumnDecl(ColType.enum, required = true, values = listOf("x", "y")),
            "day" to ColumnDecl(ColType.text),
            "note" to ColumnDecl(ColType.text),
        )
        // 枚举各删一个选项（一个选填、一个必填），文字改成日期
        val after = table(
            "cat" to ColumnDecl(ColType.enum, values = listOf("a", "b")),
            "kind" to ColumnDecl(ColType.enum, required = true, values = listOf("x")),
            "day" to ColumnDecl(ColType.date),
            "note" to ColumnDecl(ColType.text),
        )
        val out = tmp.root.resolve("own-export.db")
        JdbcOpener.open(tmp.root.resolve("own.db"), false).use { db ->
            SchemaSql.init(db, before)
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES ('a', 'x', '2026-11-30', 'n1')")
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES ('c', 'x', 'next tuesday', 'n2')")
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES ('b', 'y', NULL, 'n3')")
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES (NULL, 'x', '2026-12-01', 'n4')")
            val plan = SchemaDiff.plan(before, after, emptyList(), db)
            // 三处都是会丢数据的变化，用户点过头后照做
            assertEquals(3, plan.destructive.size)
            SchemaDiff.apply(db, plan, ZoneOffset.UTC)
            // 迁移把对不上的旧值原样留在库里
            assertEquals(listOf<Any?>("c", "next tuesday"), db.query("SELECT cat, day FROM t WHERE _id = 2").rows.single())
            assertEquals("y", db.query("SELECT kind FROM t WHERE _id = 3").rows.single().single())
            MiniAppPackage.exportData(db, out, JdbcOpener)
        }
        // 第 2 行的 cat、day 置空（2 个），第 3 行必填的 kind 对不上整行跳过；第 1、4 行原样
        assertEquals(DataCheck.Usable(mapOf("t" to 3), nulled = 2, skipped = 1), ImportedData.check(out, after, JdbcOpener))
        JdbcOpener.open(tmp.root.resolve("imported.db"), false).use { db ->
            SchemaSql.init(db, after)
            assertEquals(3, ImportedData.copy(out, db, after, JdbcOpener))
            assertEquals(
                listOf(
                    listOf<Any?>(1L, "a", "x", "2026-11-30", "n1"),
                    listOf<Any?>(2L, null, "x", null, "n2"),
                    listOf<Any?>(4L, null, "x", "2026-12-01", "n4"),
                ),
                db.query("SELECT _id, cat, kind, day, note FROM t ORDER BY _id").rows,
            )
        }
    }

    @Test fun goodValuesOfEveryKindCopyAsWritesWouldStoreThem() {
        val source = handMade(
            kindsTable,
            // 金额超过 2^53 分也要一分不差；json 存成紧凑写法；小数列里的整数照收
            "INSERT INTO t (_id, e, b, d, j, f, m, n, tm, r, x) VALUES " +
                "(3, 'b', 1, '2026-11-30', '{\"a\": [1, 2]}', 'photos/x.jpg', 9007199254740993, 2, 1800000000000, 3, 'hi')",
            "INSERT INTO t (_id) VALUES (${ImportedData.MAX_ID})",
        )
        JdbcOpener.open(tmp.root.resolve("new.db"), false).use { db ->
            db.exec(kindsTable)
            assertEquals(2, ImportedData.copy(source, db, kinds, JdbcOpener))
            val rows = db.query("SELECT _id, e, b, d, j, f, m, n, tm, r, x, _source FROM t ORDER BY _id").rows
            assertEquals(
                listOf<Any?>(3L, "b", 1L, "2026-11-30", "{\"a\":[1,2]}", "photos/x.jpg", 9007199254740993L, 2.0, 1800000000000L, 3L, "hi", "import"),
                rows[0],
            )
            assertEquals(listOf<Any?>(ImportedData.MAX_ID) + List(10) { null } + "import", rows[1])
            // 顶着上限拷进来，之后新记的行还能接着排
            db.exec("INSERT INTO t (x) VALUES ('next')")
            assertEquals(ImportedData.MAX_ID + 1, db.query("SELECT max(_id) FROM t").rows.single().single())
        }
    }
}
