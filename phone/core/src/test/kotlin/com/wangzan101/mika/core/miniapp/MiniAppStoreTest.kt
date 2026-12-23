package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import kotlin.random.Random

/** 小应用的文件布局（设计稿 §6.1）、版本与快照（§11.3）、回退（§11.4）。 */
class MiniAppStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private val changes = mutableListOf<String>()
    private val store by lazy {
        MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }, Random(7)).also { s -> s.onChange = { changes += it } }
    }

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()
    private val entries = ledger.tables.getValue("entries")
    private val ui = mapOf("ui/index.html" to LEDGER_HTML.toByteArray())

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    /** 账本的 entries 表改成 [f] 改过的列。 */
    private fun ledgerWith(f: (MutableMap<String, ColumnDecl>) -> Unit): MiniAppManifest {
        val cols = LinkedHashMap(entries.columns).also(f)
        return ledger.copy(tables = ledger.tables + ("entries" to TableDecl(cols)))
    }

    private fun create() = store.create(ledger, ui, AppOrigin.Own, "conv-1")

    /** 从当前版本的清单改到 [m]，迁移计划现算。 */
    private fun commit(id: String, m: MiniAppManifest, note: String = "改", files: Map<String, ByteArray> = ui): MiniAppEntry {
        val plan = SchemaDiff.plan(store.manifest(id), m, emptyList(), store.db(id))
        return store.commit(id, m, files, plan, note)
    }

    private fun add(id: String, amount: Int, note: String? = null) {
        val r = store.engine(id, ZoneOffset.UTC).run(
            "add",
            buildJsonObject { put("amount", amount); note?.let { put("note", it) } },
            "user",
        )
        assertTrue(r.toString(), r is ActionResult.Wrote)
    }

    private fun SqlDb.columns(table: String) = query("PRAGMA table_info(\"$table\")").let { r ->
        r.rows.map { it[r.columns.indexOf("name")] as String }
    }
    private fun SqlDb.tables() =
        query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").rows.map { it.single() as String }
    private fun SqlDb.rows(sql: String) = query(sql).rows

    private fun appDir(id: String) = tmp.root.resolve("miniapps/$id")
    private fun current(id: String) = appDir(id).resolve("current").readText().trim()

    @Test fun createWritesVersionOne() {
        val e = create()
        assertTrue(e.id, Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$").matches(e.id))
        assertEquals(1, e.version)
        assertEquals("账本", e.name)
        assertEquals(AppOrigin.Own, e.origin)
        assertEquals(now, e.createdMs)
        assertEquals("1", current(e.id))
        val v1 = appDir(e.id).resolve("versions/1")
        assertTrue(v1.resolve("app.json").isFile)
        assertArrayEquals(LEDGER_HTML.toByteArray(), v1.resolve("ui/index.html").readBytes())
        assertTrue(appDir(e.id).resolve("data/app.db").isFile)

        assertEquals(listOf(e), store.list())
        val index = tmp.root.resolve("miniapps/index.json").readText()
        assertTrue(index, e.id in index)
        // 重新打开也读得到
        assertEquals(listOf(e), MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }).list())

        assertEquals(ledger, store.manifest(e.id))
        assertEquals(mapOf("ui/index.html" to LEDGER_HTML.toByteArray().size.toLong()), store.files(e.id))
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(e.id, "ui/index.html"))
        assertNull(store.read(e.id, "ui/missing.html"))
        assertEquals(v1.canonicalFile, store.uiDir(e.id).canonicalFile)
        assertTrue("entries" in store.db(e.id).tables())
        assertEquals(listOf(VersionInfo(1, now, "")), store.versions(e.id))
        assertEquals(e.id, store.boundTo("conv-1"))
        assertNull(store.boundTo("conv-2"))
    }

    // 两个小应用不同名:导入、从目录装、模型新建、改名,无论哪条路撞上了已有的名字都加上「 (2)」「 (3)」;
    // 清单里的名字跟着改,模型和用户看到的是同一个名字(真机验收 E8:导入的副本和原来的同名,模型分不清、查了原来那个)
    @Test fun namesStayDistinctOnEveryPath() {
        val a = create()
        val b = store.create(ledger, ui, AppOrigin.Imported, null)
        val c = store.create(ledger.copy(name = " 账本 "), ui, AppOrigin.Own, null)
        assertEquals(listOf("账本", "账本 (2)", "账本 (3)"), listOf(a, b, c).map { it.name })
        assertEquals("账本 (2)", store.manifest(b.id).name)
        // 改名撞上别的:同样加号(自己现在的名字不算撞);不撞的照旧
        val d = store.create(ledger.copy(name = "记账"), ui, AppOrigin.Own, null)
        assertEquals("记账 (2)", commit(c.id, ledger.copy(name = "记账")).name.also { assertEquals(it, store.manifest(c.id).name) })
        store.delete(d.id)
        assertEquals("账本 (2)", commit(b.id, ledger.copy(name = "账本 (2)")).name)
        assertEquals("记账", commit(a.id, ledger.copy(name = "记账")).name)
        // 原来的名字空出来了就能用
        assertEquals("账本", commit(c.id, ledger).name)
    }

    /**
     * 前台每次调模型前都要小应用清单（复审 E3）：登记每次读，新建、改名、换版本、删掉马上反映；
     * forMika 同一版只读一次清单（读过之后把盘上的清单弄坏，照样给记住的）；读不出的不记，修好了下次就读到。
     */
    @Test fun deskAppsReadsEachVersionsManifestOnce() {
        val desk = DeskApps(store)
        val a = create()
        assertEquals(listOf(ledger.forMika), desk.list().map { it.forMika })
        val appJson = tmp.root.resolve("miniapps/${a.id}/versions/1/app.json")
        val good = appJson.readText()
        appJson.writeText("{坏了")
        assertEquals(listOf(ledger.forMika), desk.list().map { it.forMika })
        // 新的 DeskApps 没记过：读不出只少 forMika，名字照列；修好了下次读到
        val fresh = DeskApps(store)
        assertEquals(listOf(a.name to ""), fresh.list().map { it.name to it.forMika })
        appJson.writeText(good)
        assertEquals(listOf(ledger.forMika), fresh.list().map { it.forMika })
        // 换了版本、改了名：下一次就是新的
        commit(a.id, ledger.copy(name = "家用账本", forMika = "记家里的开销"))
        assertEquals(listOf("家用账本" to "记家里的开销"), desk.list().map { it.name to it.forMika })
        val b = store.create(ledger.copy(name = "取件码"), ui, AppOrigin.Imported, null)
        assertEquals(setOf(a.id to false, b.id to true), desk.list().map { it.id to it.foreign }.toSet())
        store.delete(a.id)
        assertEquals(listOf(b.id), desk.list().map { it.id })
    }

    /** 一个对话绑了几个小应用时，最近建的或最近绑上的那个算数。 */
    @Test fun boundToPicksNewest() {
        val first = create()
        now += 1_000
        val second = create()
        assertEquals(second.id, store.boundTo("conv-1"))
        // 改别的字段不算重新绑定
        store.update(second.id) { it.copy(usedMs = now) }
        assertEquals(second.id, store.boundTo("conv-1"))
        // 先改绑到别的对话再绑回来：它成了最近绑上的
        store.update(first.id) { it.copy(conversationId = "conv-2") }
        store.update(first.id) { it.copy(conversationId = "conv-1") }
        assertEquals(first.id, store.boundTo("conv-1"))
        store.update(first.id) { it.copy(conversationId = null) }
        assertEquals(second.id, store.boundTo("conv-1"))
    }

    @Test fun commitKeepsDataAndBumpsVersion() {
        val id = create().id
        add(id, 35, "午饭")
        add(id, 12)
        assertEquals(2L, store.dataVersion(id))
        now += 60_000
        val v2 = ledgerWith { it["budget"] = ColumnDecl(ColType.money) }
        val html2 = mapOf("ui/index.html" to "<p>v2</p>".toByteArray(), "ui/app.js" to "1".toByteArray())
        val e = commit(id, v2, "加预算", html2)
        assertEquals(2, e.version)
        assertEquals(now, e.updatedMs)
        assertEquals("2", current(id))
        assertEquals(v2, store.manifest(id))
        assertEquals(ledger, store.manifest(id, 1))
        assertEquals(setOf("ui/index.html", "ui/app.js"), store.files(id).keys)
        assertArrayEquals("<p>v2</p>".toByteArray(), store.read(id, "ui/index.html"))
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(id, "ui/index.html", 1))
        assertEquals(listOf(VersionInfo(1, now - 60_000, ""), VersionInfo(2, now, "加预算")), store.versions(id))
        assertEquals(listOf(listOf<Any?>(3500L, "午饭", null), listOf<Any?>(1200L, null, null)),
            store.db(id).rows("SELECT amount, note, budget FROM entries ORDER BY _id"))
        assertEquals(3L, store.dataVersion(id))
        assertEquals(listOf(id, id, id), changes)
        // 迁移前的快照
        assertTrue(appDir(id).resolve("data/snapshots/1.db").isFile)
        // 新清单的引擎认新列
        val r = store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 1); put("budget", 100) }, "user")
        assertTrue(r.toString(), r is ActionResult.Wrote)
    }

    @Test fun commitFailureRestoresEverything() {
        val id = create().id
        add(id, 35, "午饭")
        val before = store.entry(id)
        val index = tmp.root.resolve("miniapps/index.json").readText()
        val bad = SchemaPlan(listOf(SchemaStep.Rebuild("nosuch", entries, emptyMap(), emptyList())), emptyList())
        assertThrows(Exception::class.java) { store.commit(id, ledger, ui, bad, "坏") }
        assertEquals(before, store.entry(id))
        assertEquals(index, tmp.root.resolve("miniapps/index.json").readText())
        assertEquals("1", current(id))
        assertEquals(listOf("1"), appDir(id).resolve("versions").list()!!.toList())
        assertEquals(listOf("_mika_log", "_mika_meta", "entries"), store.db(id).tables())
        assertEquals(listOf(listOf<Any?>(3500L, "午饭")), store.db(id).rows("SELECT amount, note FROM entries"))
        assertEquals(emptyList<String>(), appDir(id).resolve("data/snapshots").list()?.toList().orEmpty())
    }

    @Test fun failureAfterMigrationRestoresDatabase() {
        val id = create().id
        add(id, 35, "午饭")
        val before = store.entry(id)
        // index.json 的临时文件位置被一个目录占着：迁移做完之后写登记时失败
        val blocker = tmp.root.resolve("miniapps/index.json.tmp").also { it.mkdirs() }
        val v2 = ledgerWith { it.remove("note"); it["budget"] = ColumnDecl(ColType.money) }
        assertThrows(Exception::class.java) { commit(id, v2) }
        assertEquals(before, store.entry(id))
        assertEquals("1", current(id))
        assertEquals(listOf("1"), appDir(id).resolve("versions").list()!!.toList())
        assertEquals(listOf("_id", "_created", "_updated", "_source", "amount", "category", "note", "at"), store.db(id).columns("entries"))
        assertEquals(listOf(listOf<Any?>(3500L, "午饭")), store.db(id).rows("SELECT amount, note FROM entries"))
        assertEquals(emptyList<String>(), appDir(id).resolve("data/snapshots").list()?.toList().orEmpty())
        // 挪开之后照常能存，写入也照常
        blocker.delete()
        assertEquals(2, commit(id, v2).version)
        add(id, 1)
    }

    @Test fun keepsTwentyVersionsAndThreeSnapshots() {
        val id = create().id
        var m = ledger
        for (i in 1..24) {
            now += 1_000
            m = ledgerWith { cols -> (1..i).forEach { cols["c$it"] = ColumnDecl(ColType.text) } }
            commit(id, m, "v${i + 1}")
        }
        assertEquals(25, store.entry(id)!!.version)
        assertEquals((6..25).toList(), store.versions(id).map { it.version })
        assertEquals((6..25).map { "$it" }.toSet(), appDir(id).resolve("versions").list()!!.toSet())
        assertEquals(setOf("22.db", "23.db", "24.db"), appDir(id).resolve("data/snapshots").list()!!.toSet())
        assertEquals(m, store.manifest(id))
    }

    @Test fun rollbackToSubsetSchemaIsDirect() {
        val id = create().id
        add(id, 35, "午饭")
        val v2 = ledgerWith { it["budget"] = ColumnDecl(ColType.money) }
        commit(id, v2, "加预算", mapOf("ui/index.html" to "<p>v2</p>".toByteArray()))
        store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 5); put("budget", 100) }, "user")
        val dv = store.dataVersion(id)

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = false))
        assertEquals(1, store.entry(id)!!.version)
        assertEquals("1", current(id))
        assertEquals(ledger, store.manifest(id))
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(id, "ui/index.html"))
        assertEquals(dv + 1, store.dataVersion(id))
        // 多出的列留着不显示，数据都在
        assertEquals(listOf(listOf<Any?>(3500L, null), listOf<Any?>(500L, 10000L)),
            store.db(id).rows("SELECT amount, budget FROM entries ORDER BY _id"))
        add(id, 7)
        // 版本不删：还能回到第 2 版
        assertEquals((1..2).toList(), store.versions(id).map { it.version })
        // 再存新版本号接着最大的往上
        assertEquals(3, commit(id, v2).version)
        assertEquals(listOf(listOf<Any?>(3500L, null), listOf<Any?>(500L, 10000L), listOf<Any?>(700L, null)),
            store.db(id).rows("SELECT amount, budget FROM entries ORDER BY _id"))
    }

    @Test fun rollbackToIncompatibleNeedsSnapshot() {
        val id = create().id
        add(id, 35, "午饭")
        now += 60_000
        val snapshotAt = now
        val v2 = ledgerWith { it.remove("note") }.copy(name = "家用账本")
        commit(id, v2, "删备注")
        now += 60_000
        add(id, 12)
        add(id, 8)

        assertEquals(RollbackResult.NeedsSnapshot(snapshotAt, 2), store.rollback(id, 1, useSnapshot = false))
        assertEquals(2, store.entry(id)!!.version)
        val dv = store.dataVersion(id)

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = true))
        assertEquals(1, store.entry(id)!!.version)
        assertEquals(ledger.name, store.entry(id)!!.name)
        assertEquals("1", current(id))
        assertEquals(dv + 1, store.dataVersion(id))
        assertEquals(listOf(listOf<Any?>(3500L, "午饭")), store.db(id).rows("SELECT amount, note FROM entries"))
        assertEquals(listOf(listOf<Any?>(3500L, "午饭")), store.readDb(id).rows("SELECT amount, note FROM entries"))
        assertEquals(emptyList<List<Any?>>(), store.db(id).rows("SELECT * FROM _mika_meta WHERE key = 'snapshot_at'"))
        add(id, 9, "回来了")
        assertEquals(2L, store.db(id).rows("SELECT count(*) FROM entries").single().single())
    }

    @Test fun rollbackRestoresRenamedApp() {
        val id = create().id
        commit(id, ledger.copy(name = "家用账本"))

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = false))
        assertEquals(ledger.name, store.entry(id)!!.name)
        assertEquals(ledger.name, store.manifest(id).name)
    }

    @Test fun rollbackDisambiguatesNameWithoutRewritingVersionFiles() {
        val id = create().id
        val original = store.read(id, "app.json", 1)
        commit(id, ledger.copy(name = "家用账本"))
        val other = create()

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = false))
        assertEquals("账本 (2)", store.entry(id)!!.name)
        assertEquals("账本 (2)", store.manifest(id).name)
        assertEquals("账本 (2)", parseManifest(store.read(id, "app.json")!!.decodeToString()).getOrThrow().name)
        assertEquals(ledger.name, store.entry(other.id)!!.name)
        assertArrayEquals(original, store.read(id, "app.json", 1))
    }

    @Test fun undoNumbersAreNotReusedAfterSnapshotRollback() {
        val id = create().id
        fun write(amount: Int) =
            (store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", amount) }, "user") as ActionResult.Wrote).batch
        val before = (1..3).map { write(it) }
        commit(id, ledgerWith { it.remove("note") })
        val after = (4..6).map { write(it) } + (store.engine(id, ZoneOffset.UTC).undo(before.last(), "user") as ActionResult.Wrote).batch
        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = true))
        val issued = before + after
        val next = write(7)
        assertTrue("$next vs $issued", next > issued.max())
        // 旧的撤销编号指的那些批次随快照一起没了，不会撤到新的一批上
        val stale = store.engine(id, ZoneOffset.UTC).undo(after.first(), "user")
        assertEquals("no_batch", (stale as ActionResult.Rejected).code)
    }

    @Test fun rollbackWithoutSnapshotSaysSo() {
        val id = create().id
        commit(id, ledgerWith { it.remove("note") })
        appDir(id).resolve("data/snapshots/1.db").delete()
        assertEquals(RollbackResult.NoSnapshot, store.rollback(id, 1, useSnapshot = false))
        assertEquals(RollbackResult.NoSnapshot, store.rollback(id, 1, useSnapshot = true))
        assertEquals(2, store.entry(id)!!.version)
        assertThrows(IllegalArgumentException::class.java) { store.rollback(id, 9, useSnapshot = false) }
    }

    /**
     * 存储自己也认 id 的样子（纵深防御：调用方都先查过登记，这里不靠它）：不合规的 id 和没有这个小应用一样处理，
     * 读的给 null、删什么也不做、要库要清单的抛 NoSuchElementException；绝不拼进路径、不在盘上建出东西。
     */
    @Test fun malformedIdsAreTreatedAsMissing() {
        val id = create().id
        add(id, 5)
        val outside = tmp.root.resolve("outside").apply { mkdirs(); resolve("keep.txt").writeText("x") }
        listOf("../outside", "..", "", "Ledger-3F9A", "ledger", "ledger-3f9a/../x", "a/b-1234", "ledger-3f9az").forEach { bad ->
            assertNull(bad, store.entry(bad))
            assertNull(bad, store.read(bad, "ui/index.html"))
            assertEquals(bad, 0L, store.dataVersion(bad))
            store.delete(bad)
            listOf<() -> Any?>(
                { store.db(bad) }, { store.readDb(bad) }, { store.manifest(bad) }, { store.files(bad) },
                { store.uiDir(bad) }, { store.versions(bad) }, { store.engine(bad, ZoneOffset.UTC) }, { store.filesDir(bad) },
                { store.rollback(bad, 1, useSnapshot = false) }, { store.update(bad) { it } },
                { store.commit(bad, ledger, ui, SchemaPlan(emptyList(), emptyList()), "x") },
                { store.importData(bad, tmp.root.resolve("none.db")) },
            ).forEachIndexed { i, call -> assertThrows("$bad #$i", NoSuchElementException::class.java) { call() } }
        }
        // 别的东西都还在
        assertTrue(outside.resolve("keep.txt").isFile)
        assertEquals(listOf(id), store.list().map { it.id })
        assertEquals(setOf("miniapps", "outside"), tmp.root.list()!!.toSet())
        assertEquals(setOf(id, "index.json"), tmp.root.resolve("miniapps").list()!!.toSet())
        assertEquals(1L, store.db(id).query("SELECT count(*) FROM entries").rows.single().single())
    }

    @Test fun idsAreUniqueAndValid() {
        val idRule = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        val zh = store.newId("账本")
        assertTrue(zh, Regex("^app-[0-9a-f]{4}$").matches(zh))
        val pw = store.newId("Price Watch")
        assertTrue(pw, Regex("^price-watch-[0-9a-f]{4}$").matches(pw))
        val mixed = store.newId("  记账 Pro  2.0!! ")
        assertTrue(mixed, Regex("^pro-2-0-[0-9a-f]{4}$").matches(mixed))
        // 名字一样的两个小应用 id 不同
        val a = store.create(ledger, ui, AppOrigin.Own, null).id
        val b = store.create(ledger, ui, AppOrigin.Imported, null).id
        assertTrue(a != b)
        listOf(zh, pw, mixed, a, b).forEach { assertTrue(it, idRule.matches(it)) }
        // 固定种子的随机数一直撞已有的 id 也能换到新的
        val clash = MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }, Random(7))
        val ids = (1..5).map { clash.create(ledger, ui, AppOrigin.Own, null).id }
        assertEquals(ids.size, (ids + a + b).toSet().size - 2)
        ids.forEach(clash::delete)
    }

    @Test fun unsafePathsAreRejected() {
        val bad = listOf("/etc/passwd", "../x", "ui/../../x", "ui/a b.html", "app.json", "ui\\x", "ui//x", "ui/", "", "ui/é.html")
        bad.forEach { p ->
            assertThrows(p, IllegalArgumentException::class.java) {
                store.create(ledger, ui + (p to "x".toByteArray()), AppOrigin.Own, null)
            }
        }
        assertEquals(emptyList<MiniAppEntry>(), store.list())
        assertEquals(emptyList<String>(), tmp.root.resolve("miniapps").list()?.filter { it != "index.json" }.orEmpty())
        val id = create().id
        bad.forEach { p ->
            assertThrows(p, IllegalArgumentException::class.java) { store.commit(id, ledger, ui + (p to "x".toByteArray()), SchemaPlan(emptyList(), emptyList()), "") }
            if (p != "app.json") assertNull(p, store.read(id, p))
        }
        assertEquals(1, store.entry(id)!!.version)
        assertEquals(listOf("1"), appDir(id).resolve("versions").list()!!.toList())
    }

    /** 加 drafted 之前写的 index.json 照样读得出；记下的 drafted 存得住。 */
    @Test fun oldIndexWithoutDraftedLoads() {
        val id = create().id
        val index = tmp.root.resolve("miniapps/index.json")
        assertFalse(index.readText(), "drafted" in index.readText())
        index.writeText(
            """{"apps":[{"id":"$id","name":"记账","version":1,"createdMs":1,"updatedMs":2,"usedMs":3,"origin":"Own",""" +
                """"suggestions":[{"id":"s1","text":"加报销","goal":"加一个报销字段","signal":"raw_sql","atMs":5}]}]}""",
        )
        val e = store.entry(id)!!
        assertEquals(emptyMap<String, Long>(), e.drafted)
        assertEquals("加报销", e.suggestions.single().text)
        store.update(id) { it.copy(drafted = mapOf("raw_sql" to 5L)) }
        assertEquals(mapOf("raw_sql" to 5L), MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }).entry(id)!!.drafted)
    }

    @Test fun updateAndDelete() {
        val id = create().id
        store.update(id) { it.copy(usedMs = 42, shortcut = true, suggestions = listOf(Suggestion("s1", "加报销", "加一个报销字段", "raw_sql", 5))) }
        assertEquals(42, store.entry(id)!!.usedMs)
        assertTrue(store.entry(id)!!.shortcut)
        assertEquals("加报销", store.entry(id)!!.suggestions.single().text)
        assertThrows(IllegalArgumentException::class.java) { store.update(id) { it.copy(id = "other-0000") } }
        store.delete(id)
        assertNull(store.entry(id))
        assertFalse(appDir(id).exists())
        assertNull(store.boundTo("conv-1"))
    }

    @Test fun engineWritesBumpDataVersion() {
        val id = create().id
        assertEquals(0L, store.dataVersion(id))
        add(id, 1)
        val e = store.engine(id, ZoneOffset.UTC)
        val w = e.run("add", buildJsonObject { put("amount", JsonPrimitive(2)) }, "user") as ActionResult.Wrote
        e.undo(w.batch, "user")
        assertEquals(3L, store.dataVersion(id))
        // 查询不算
        e.run("summary", buildJsonObject { }, "user")
        assertEquals(3L, store.dataVersion(id))
        assertEquals(listOf(id, id, id), changes)
    }

    @Test fun importDataFillsTheNewAppAndRefreshes() {
        val from = create()
        add(from.id, 5, "a")
        add(from.id, 6, "b")
        val exported = tmp.root.resolve("export.db")
        MiniAppPackage.exportData(store.db(from.id), exported, JdbcOpener)
        val to = store.create(ledger, ui, AppOrigin.Imported, null)
        changes.clear()

        assertEquals(2, store.importData(to.id, exported))
        assertEquals(mapOf("entries" to 2), store.engine(to.id, ZoneOffset.UTC).counts())
        assertEquals(listOf("import"), store.db(to.id).query("SELECT DISTINCT _source FROM entries").rows.map { it.single() })
        // 打开着的界面靠它刷新
        assertEquals(listOf(to.id), changes)
    }

    /** 备份恢复换掉库文件：关掉缓存的连接后按盘上的新文件重新打开；换完通知各小应用重读。 */
    @Test fun closeAllReopensFromDisk() {
        val id = create().id
        add(id, 1)
        val db = store.db(id)
        db.checkpoint()
        val dbFile = store.root.resolve(id).resolve("data/app.db")
        val saved = tmp.root.resolve("saved.db")
        dbFile.copyTo(saved)
        add(id, 2)

        store.closeAll()
        listOf("-wal", "-shm").forEach { java.io.File(dbFile.path + it).delete() }
        dbFile.delete()
        saved.copyTo(dbFile)
        changes.clear()

        // 重新打开的是换上来的文件：只有换之前那一行
        assertEquals(mapOf("entries" to 1), store.engine(id, ZoneOffset.UTC).counts())
        assertEquals(emptyList<String>(), changes)
        val other = create().id
        store.closeAll(reopened = true)
        assertEquals(setOf(id, other), changes.toSet())
        assertEquals(mapOf("entries" to 1), store.engine(id, ZoneOffset.UTC).counts())
    }

    /** 恢复期间(放开连接到换完文件)别人要开库得等着:换完才开,开到的是换上来的文件,不会抓着旧文件把恢复的 WAL 删掉。 */
    @Test fun opensWaitWhileRestoring() {
        val id = create().id
        add(id, 1)
        store.db(id).checkpoint()
        val dbFile = store.root.resolve(id).resolve("data/app.db")
        val saved = tmp.root.resolve("saved-gate.db")
        dbFile.copyTo(saved)
        add(id, 2)

        store.beginRestore()
        val opened = java.util.concurrent.CountDownLatch(1)
        var counts: Map<String, Int>? = null
        var failure: Throwable? = null
        val writer = kotlin.concurrent.thread {
            try {
                counts = store.engine(id, ZoneOffset.UTC).counts()
            } catch (t: Throwable) {
                failure = t
            }
            opened.countDown()
        }
        assertFalse(opened.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))

        listOf("-wal", "-shm").forEach { java.io.File(dbFile.path + it).delete() }
        dbFile.delete()
        saved.copyTo(dbFile)
        changes.clear()
        store.endRestore()
        // 打开着的界面要重读
        assertEquals(listOf(id), changes)

        assertTrue(opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
        writer.join()
        assertNull(failure)
        assertEquals(mapOf("entries" to 1), counts)
    }
}
