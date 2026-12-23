package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.SchemaStep.AddColumn
import com.wangzan101.mika.core.miniapp.SchemaStep.AddTable
import com.wangzan101.mika.core.miniapp.SchemaStep.DropTable
import com.wangzan101.mika.core.miniapp.SchemaStep.Rebuild
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

/** 表结构差异：哪些变化自动迁移、哪些要先问用户（带行数），迁移在一个事务里、失败不留半截。 */
class SchemaDiffTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()
    private val entries = ledger.tables.getValue("entries")

    private fun open(): SqlDb = JdbcOpener.open(tmp.root.resolve("app.db"), false).also { SchemaSql.init(it, ledger) }

    /** 账本的 entries 表改成 [f] 改过的列。 */
    private fun ledgerWith(f: (MutableMap<String, ColumnDecl>) -> Unit): MiniAppManifest {
        val cols = LinkedHashMap(entries.columns).also(f)
        return ledger.copy(tables = ledger.tables + ("entries" to TableDecl(cols)))
    }

    private fun SqlDb.add(amount: Long, category: String?, note: String?, at: Long = 1_000L) =
        exec("INSERT INTO entries (amount, category, note, at, _created, _updated, _source) VALUES (?, ?, ?, ?, ?, ?, 'user')",
            listOf(amount, category, note, at, at + 1, at + 2))

    private fun SqlDb.tableInfo(table: String) = query("PRAGMA table_info(\"$table\")").rows
    private fun SqlDb.columns(table: String) = query("PRAGMA table_info(\"$table\")").let { r ->
        r.rows.map { it[r.columns.indexOf("name")] as String }
    }
    private fun SqlDb.tables() =
        query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").rows.map { it.single() as String }
    private fun SqlDb.count(table: String) = query("SELECT count(*) FROM \"$table\"").rows.single().single()
    private fun SqlDb.schemaVersion() = query("SELECT value FROM _mika_meta WHERE key = 'schema_version'").rows.single().single()

    @Test fun addingColumnIsAdditive() = open().use { db ->
        db.add(3500, "吃饭", "午饭")
        db.add(1200, "交通", null)
        val budget = ColumnDecl(ColType.money)
        val plan = SchemaDiff.plan(ledger, ledgerWith { it["budget"] = budget }, emptyList(), db)
        assertEquals(listOf<SchemaStep>(AddColumn("entries", "budget", budget)), plan.steps)
        assertEquals(emptyList<Destructive>(), plan.destructive)

        SchemaDiff.apply(db, plan)
        assertEquals(listOf("_id", "_created", "_updated", "_source", "amount", "category", "note", "at", "budget"), db.columns("entries"))
        assertEquals(
            listOf(listOf<Any?>(1L, 3500L, "吃饭", "午饭", null), listOf<Any?>(2L, 1200L, "交通", null, null)),
            db.query("SELECT _id, amount, category, note, budget FROM entries ORDER BY _id").rows,
        )
        assertEquals("2", db.schemaVersion())
    }

    /** 新加的列给旧行补上声明的常量缺省值；"now"、"today" 这种随时间变的不补（不编造旧行的时间）。 */
    @Test fun addedColumnsBackfillConstantDefaults() = open().use { db ->
        db.add(3500, "吃饭", null)
        val next = ledgerWith {
            it["paid"] = ColumnDecl(ColType.bool, default = JsonPrimitive(false))
            it["seen"] = ColumnDecl(ColType.time, default = JsonPrimitive("now"))
            it["day"] = ColumnDecl(ColType.date, default = JsonPrimitive("today"))
        }
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, next, emptyList(), db), ZoneOffset.UTC)
        assertEquals(listOf(listOf<Any?>(0L, null, null)), db.query("SELECT paid, seen, day FROM entries").rows)
    }

    /** 时间列也认 "today"（今天 0 点）：旧行同样不补，不能按 0 毫秒算成 1970 年那天。加列和重建两条路一样。 */
    @Test fun timeTodayDefaultIsNotBackfilled() = open().use { db ->
        db.add(3500, "吃饭", "午饭")
        val start = ColumnDecl(ColType.time, default = JsonPrimitive("today"))
        val added = ledgerWith { it["start"] = start }
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, added, emptyList(), db), ZoneOffset.UTC)
        assertEquals(listOf(listOf<Any?>(null)), db.query("SELECT start FROM entries").rows)

        val rebuilt = ledgerWith { it.remove("note"); it["start"] = start; it["until"] = start }
        val plan = SchemaDiff.plan(added, rebuilt, emptyList(), db)
        assertEquals(listOf(Rebuild::class), plan.steps.map { it::class })
        SchemaDiff.apply(db, plan, ZoneOffset.UTC)
        assertEquals(listOf(listOf<Any?>(null, null)), db.query("SELECT start, until FROM entries").rows)
    }

    @Test fun droppingColumnCountsRows() = open().use { db ->
        db.tx { repeat(312) { i -> db.add(100L + i, "其他", if (i < 300) "n$i" else null) } }
        val next = ledgerWith { it.remove("note") }
        val plan = SchemaDiff.plan(ledger, next, emptyList(), db)
        assertEquals(listOf(Destructive("entries.note", 300)), plan.destructive)
        assertEquals(listOf<SchemaStep>(Rebuild("entries", next.tables.getValue("entries"), emptyMap(), listOf("note"))), plan.steps)

        SchemaDiff.apply(db, plan)
        assertEquals(listOf("_id", "_created", "_updated", "_source", "amount", "category", "at"), db.columns("entries"))
        assertEquals(312L, db.count("entries"))
        assertEquals(listOf("_mika_log", "_mika_meta", "entries"), db.tables())
    }

    @Test fun renameKeepsData() = open().use { db ->
        db.add(3500, "吃饭", "午饭", at = 5_000L)
        db.add(1200, "交通", null, at = 6_000L)
        val next = ledgerWith { it.remove("note"); it["memo"] = ColumnDecl(ColType.text) }
        val plan = SchemaDiff.plan(ledger, next, listOf(Rename("entries", "note", "memo")), db)
        assertEquals(emptyList<Destructive>(), plan.destructive)
        assertEquals(listOf<SchemaStep>(Rebuild("entries", next.tables.getValue("entries"), mapOf("note" to "memo"), emptyList())), plan.steps)

        SchemaDiff.apply(db, plan)
        // 内部列原样保留：变化记录靠 _id 撤销
        assertEquals(
            listOf(
                listOf<Any?>(1L, 5_000L, 5_001L, 5_002L, "user", 3500L, "午饭"),
                listOf<Any?>(2L, 6_000L, 6_001L, 6_002L, "user", 1200L, null),
            ),
            db.query("SELECT _id, at, _created, _updated, _source, amount, memo FROM entries ORDER BY _id").rows,
        )
    }

    /** 两列互换名字也按 renames 拷，不会因为旧名在新表里还在就当成同一列。 */
    @Test fun swappedNamesFollowRenames() = open().use { db ->
        db.add(3500, "吃饭", "午饭")
        val next = ledgerWith { it["category"] = ColumnDecl(ColType.text); it["note"] = entries.columns.getValue("category") }
        val plan = SchemaDiff.plan(ledger, next, listOf(Rename("entries", "note", "category"), Rename("entries", "category", "note")), db)
        assertEquals(emptyList<Destructive>(), plan.destructive)
        SchemaDiff.apply(db, plan)
        assertEquals(listOf(listOf<Any?>("午饭", "吃饭")), db.query("SELECT category, note FROM entries").rows)
    }

    @Test fun badRenameIsRejected() {
        open().use { db ->
            val next = ledgerWith { it.remove("note"); it["memo"] = ColumnDecl(ColType.text) }
            assertThrows(IllegalArgumentException::class.java) { SchemaDiff.plan(ledger, next, listOf(Rename("entries", "nope", "memo")), db) }
            assertThrows(IllegalArgumentException::class.java) { SchemaDiff.plan(ledger, next, listOf(Rename("entries", "note", "nope")), db) }
            assertThrows(IllegalArgumentException::class.java) { SchemaDiff.plan(ledger, next, listOf(Rename("other", "note", "memo")), db) }
        }
    }

    @Test fun removingEnumValueIsDestructive() = open().use { db ->
        db.add(100, "购物", null)
        db.add(200, "购物", null)
        db.add(300, "吃饭", null)
        db.add(400, null, null)
        val category = entries.columns.getValue("category")
        val next = ledgerWith { it["category"] = category.copy(values = listOf("吃饭", "交通", "其他")) }
        val plan = SchemaDiff.plan(ledger, next, emptyList(), db)
        assertEquals(emptyList<SchemaStep>(), plan.steps)
        assertEquals(listOf(Destructive("entries.category values -购物", 2)), plan.destructive)
    }

    /** 放宽约束、加枚举值、改缺省值：库里什么都不用动。 */
    @Test fun looseningNeedsNoSteps() = open().use { db ->
        val strict = ledgerWith { it["note"] = ColumnDecl(ColType.text, required = true) }
        val next = ledgerWith {
            it["category"] = it.getValue("category").copy(values = listOf("吃饭", "交通", "购物", "其他", "零食"), default = JsonPrimitive("吃饭"))
            it["amount"] = it.getValue("amount").copy(required = false)
        }
        assertEquals(SchemaPlan(emptyList(), emptyList()), SchemaDiff.plan(strict, next, emptyList(), db))
    }

    @Test fun changingTypeCastsAndIsDestructive() = open().use { db ->
        db.add(3500, "吃饭", null)
        db.add(1200, "交通", null)
        val next = ledgerWith { it["amount"] = ColumnDecl(ColType.text) }
        val plan = SchemaDiff.plan(ledger, next, emptyList(), db)
        assertEquals(listOf(Destructive("entries.amount type money→text", 2)), plan.destructive)
        assertEquals(listOf<SchemaStep>(Rebuild("entries", next.tables.getValue("entries"), emptyMap(), emptyList())), plan.steps)

        SchemaDiff.apply(db, plan)
        assertEquals(listOf(listOf<Any?>("3500"), listOf<Any?>("1200")), db.query("SELECT amount FROM entries ORDER BY _id").rows)
    }

    @Test fun addingAndDroppingTables() = open().use { db ->
        db.add(3500, "吃饭", null)
        val budgets = TableDecl(mapOf("month" to ColumnDecl(ColType.text), "limit" to ColumnDecl(ColType.money)))
        val next = ledger.copy(tables = mapOf("budgets" to budgets))
        val plan = SchemaDiff.plan(ledger, next, emptyList(), db)
        assertEquals(listOf(AddTable("budgets", budgets), DropTable("entries")), plan.steps)
        assertEquals(listOf(Destructive("entries", 1)), plan.destructive)

        SchemaDiff.apply(db, plan)
        assertEquals(listOf("_mika_log", "_mika_meta", "budgets"), db.tables())
    }

    /** 重建后新行的 _id 接着旧的序号走，不会用回删掉的行的 id（撤销删除时要按原 id 插回去）。 */
    @Test fun rebuildKeepsIdSequence() = open().use { db ->
        repeat(3) { db.add(100, "其他", null) }
        db.exec("DELETE FROM entries WHERE _id = 3")
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, ledgerWith { it.remove("note") }, emptyList(), db))
        db.exec("INSERT INTO entries (amount) VALUES (1)")
        assertEquals(listOf(1L, 2L, 4L), db.query("SELECT _id FROM entries ORDER BY _id").rows.map { it.single() })
    }

    /** 回退到子集结构后多出的列还留在库里；再加回同名列时改为重建，旧数据回来，不会因列已存在而失败。 */
    @Test fun readdingLeftoverColumnKeepsItsData() = open().use { db ->
        db.add(3500, "吃饭", "午饭")
        val withoutNote = ledgerWith { it.remove("note") }
        val plan = SchemaDiff.plan(withoutNote, ledger, emptyList(), db)
        assertEquals(listOf<SchemaStep>(Rebuild("entries", entries, emptyMap(), emptyList())), plan.steps)
        SchemaDiff.apply(db, plan)
        assertEquals(listOf(listOf<Any?>("午饭")), db.query("SELECT note FROM entries").rows)
    }

    /** 回退后留在库里的隐藏列，之后因为别的原因重建这张表时也照样留着（设计稿 §11.4：多出的列保留不显示）。 */
    @Test fun rebuildKeepsLeftoverColumns() = open().use { db ->
        db.add(3500, "吃饭", "午饭")
        val withoutNote = ledgerWith { it.remove("note") }
        val next = ledgerWith { it.remove("note"); it.remove("category") }
        val plan = SchemaDiff.plan(withoutNote, next, emptyList(), db)
        assertEquals(listOf(Destructive("entries.category", 1)), plan.destructive)
        assertEquals(listOf<SchemaStep>(Rebuild("entries", next.tables.getValue("entries"), emptyMap(), listOf("category"))), plan.steps)

        SchemaDiff.apply(db, plan)
        assertEquals(listOf("_id", "_created", "_updated", "_source", "amount", "at", "note"), db.columns("entries"))
        assertEquals("TEXT", db.query("PRAGMA table_info(\"entries\")").let { r -> r.rows.last()[r.columns.indexOf("type")] })
        assertEquals(listOf(listOf<Any?>(3500L, "午饭")), db.query("SELECT amount, note FROM entries").rows)
    }

    /** 改名改到一个原本就有的列上，那一列原来的值会被盖掉：记成删列，要先问用户。 */
    @Test fun renameOntoExistingColumnIsDestructive() = open().use { db ->
        val withMemo = ledgerWith { it["memo"] = ColumnDecl(ColType.text) }
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, withMemo, emptyList(), db))
        db.exec("INSERT INTO entries (amount, note, memo) VALUES (100, '笔记', '备忘')")
        db.exec("INSERT INTO entries (amount, note, memo) VALUES (200, NULL, '备忘2')")
        val next = ledgerWith { it.remove("note"); it["memo"] = ColumnDecl(ColType.text) }
        val plan = SchemaDiff.plan(withMemo, next, listOf(Rename("entries", "note", "memo")), db)
        assertEquals(listOf(Destructive("entries.memo", 2)), plan.destructive)
        assertEquals(listOf<SchemaStep>(Rebuild("entries", next.tables.getValue("entries"), mapOf("note" to "memo"), listOf("memo"))), plan.steps)

        SchemaDiff.apply(db, plan)
        assertEquals(listOf(listOf<Any?>("笔记"), listOf<Any?>(null)), db.query("SELECT memo FROM entries ORDER BY _id").rows)
    }

    /** 隐藏列被改名占了名字也会丢，同样要记下来。 */
    @Test fun renameOntoLeftoverColumnIsDestructive() = open().use { db ->
        val withMemo = ledgerWith { it["memo"] = ColumnDecl(ColType.text) }
        SchemaDiff.apply(db, SchemaDiff.plan(ledger, withMemo, emptyList(), db))
        db.exec("INSERT INTO entries (amount, note, memo) VALUES (100, '笔记', '备忘')")
        // 回退到没有 memo 的账本：库里 memo 列还在
        val next = ledgerWith { it.remove("note"); it["memo"] = ColumnDecl(ColType.text) }
        val plan = SchemaDiff.plan(ledger, next, listOf(Rename("entries", "note", "memo")), db)
        assertEquals(listOf(Destructive("entries.memo", 1)), plan.destructive)
        SchemaDiff.apply(db, plan)
        assertEquals(listOf(listOf<Any?>("笔记")), db.query("SELECT memo FROM entries").rows)
    }

    @Test fun failedMigrationLeavesTableUntouched() = open().use { real ->
        real.tx { repeat(5) { real.add(100L + it, "其他", "n$it") } }
        val before = real.tableInfo("entries")
        val failing = object : SqlDb by real {
            override fun exec(sql: String, args: List<Any?>): Int {
                if (sql.startsWith("INSERT INTO \"entries__new\"")) error("copy failed")
                return real.exec(sql, args)
            }
        }
        val next = ledgerWith { it.remove("note"); it["budget"] = ColumnDecl(ColType.money) }
        val plan = SchemaDiff.plan(ledger, next, emptyList(), real)
        assertThrows(IllegalStateException::class.java) { SchemaDiff.apply(failing, plan) }

        assertEquals(before, real.tableInfo("entries"))
        assertEquals(5L, real.count("entries"))
        assertEquals(listOf("_mika_log", "_mika_meta", "entries"), real.tables())
        assertEquals("1", real.schemaVersion())
    }

    /** 一次迁移里前面的步骤已经做了、后面的缺省值不合法：整次回滚，前面加的列和表也不留。 */
    @Test fun invalidDefaultRollsBackWholePlan() = open().use { db ->
        db.add(3500, "吃饭", "午饭")
        val before = db.tableInfo("entries")
        val next = ledgerWith { it["budget"] = ColumnDecl(ColType.money, default = JsonPrimitive("很多")) }
            .let { it.copy(tables = mapOf("budgets" to TableDecl(mapOf("month" to ColumnDecl(ColType.text)))) + it.tables) }
        val plan = SchemaDiff.plan(ledger, next, emptyList(), db)
        assertEquals(listOf(AddTable::class, AddColumn::class), plan.steps.map { it::class })
        assertThrows(IllegalArgumentException::class.java) { SchemaDiff.apply(db, plan) }

        assertEquals(before, db.tableInfo("entries"))
        assertEquals(listOf("_mika_log", "_mika_meta", "entries"), db.tables())
        assertEquals("1", db.schemaVersion())
        assertEquals(1L, db.count("entries"))
    }
}
