package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import kotlin.random.Random

/** 保存流程（设计稿 §11.1、§11.3）：检查 → 算迁移 → 会丢数据先问 → 试跑 → 建或存新版本。用真的存储，只假试跑。 */
class MiniAppSaverTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }, Random(7)) }

    /** 假试跑：记下每次收到的清单和文件，返回 [errors]。 */
    private var errors = emptyList<String>()
    private val probed = mutableListOf<Pair<MiniAppManifest, Map<String, ByteArray>>>()
    /** 不为 null 时试跑停在这里，等测试放行（模拟试跑的那几秒）。 */
    private var gate: CompletableDeferred<Unit>? = null

    /** 换了当前版本的小应用 id，按先后；[changeFails] 时回调记下后抛出。 */
    private val changed = mutableListOf<String>()
    private var changeFails = false
    private val saver by lazy {
        MiniAppSaver(
            store,
            { m, files -> probed += m to files; gate?.await(); errors },
            ZoneOffset.UTC,
            onVersionChanged = { id -> changed += "$id@${store.entry(id)!!.version}"; if (changeFails) error("feeds down") },
        )
    }

    private val ledger = Json.parseToJsonElement(LEDGER_JSON).jsonObject
    private val ui = FileChange("ui/index.html", content = LEDGER_HTML)

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private fun ops(text: String) = Json.parseToJsonElement(text) as JsonArray

    private fun createReq(
        manifest: JsonObject? = ledger,
        patch: JsonArray? = null,
        files: List<FileChange> = listOf(ui),
        conversationId: String? = "conv-1",
    ) = SaveRequest(null, null, manifest, patch, files, "first", confirmDestructive = false, conversationId = conversationId)

    private fun editReq(
        id: String,
        base: Int?,
        patch: JsonArray? = null,
        manifest: JsonObject? = null,
        files: List<FileChange> = emptyList(),
        confirm: Boolean = false,
    ) = SaveRequest(id, base, manifest, patch, files, "edit", confirm, conversationId = "conv-2")

    private suspend fun create(): MiniAppEntry = (saver.save(createReq()) as SaveOutcome.Saved).entry.also { probed.clear() }

    private fun addRow(id: String, note: String) {
        val r = store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 12); put("note", note) }, "user")
        assertTrue(r.toString(), r is ActionResult.Wrote)
    }

    private fun columns(id: String) = store.db(id).query("PRAGMA table_info(\"entries\")").let { r ->
        r.rows.map { it[r.columns.indexOf("name")] as String }
    }

    @Test fun createsWithFullPackage() = runTest {
        val out = saver.save(createReq()) as SaveOutcome.Saved
        assertTrue(out.created)
        assertEquals(emptyList<String>(), out.steps)
        assertEquals(1, out.entry.version)
        assertEquals("账本", out.entry.name)
        assertEquals(AppOrigin.Own, out.entry.origin)
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(out.entry.id, "ui/index.html"))
        assertEquals(parseManifest(LEDGER_JSON).getOrThrow(), store.manifest(out.entry.id))
        assertEquals("first", store.versions(out.entry.id).single().note)
        // 试跑在建之前、拿到的是整套新文件
        val (m, files) = probed.single()
        assertEquals("账本", m.name)
        assertEquals(setOf("ui/index.html"), files.keys)
    }

    @Test fun uiOnlySaveKeepsTheNameAssignedAtRollback() = runTest {
        val app = create()
        val rename = ops("""[{"op":"replace","path":"/name","value":"家用账本"}]""")
        assertTrue(saver.save(editReq(app.id, 1, patch = rename)) is SaveOutcome.Saved)
        val other = create()
        assertEquals(RollbackResult.Done, store.rollback(app.id, 1, useSnapshot = false))
        store.delete(other.id)

        val out = saver.save(editReq(app.id, 1, files = listOf(ui.copy(content = "<p>v3</p>")))) as SaveOutcome.Saved
        assertEquals("账本 (2)", out.entry.name)
        assertEquals("账本 (2)", store.manifest(app.id).name)
    }

    @Test fun uiOnlySaveKeepsNoticeFeedsWithPossibleFillOverride() = runTest {
        val manifest = parseManifest(LEDGER_JSON).getOrThrow()
        val bank = manifest.feeds.single()
        val notification = requireNotNull(bank.on.notification)
        val categoryGroup = "(?: (?<category>吃饭))"
        for (optional in listOf(false, true)) {
            val suffix = if (optional) "$categoryGroup?" else categoryGroup
            val feed = bank.copy(
                on = FeedOn(notification = notification.copy(match = notification.match + suffix)),
                fill = mapOf("category" to JsonPrimitive("餐饮")),
            )
            // 直接建存储条目表示旧版已装好的来源，再走真正的「只改界面」保存入口
            val e = store.create(manifest.copy(feeds = listOf(feed)), mapOf(manifest.ui to LEDGER_HTML.toByteArray()), AppOrigin.Own, null)
            val saved = saver.save(editReq(e.id, 1, files = listOf(ui.copy(content = "<p>新版账本</p>"))))
            assertTrue("optional=$optional: $saved", saved is SaveOutcome.Saved)

            val current = store.manifest(e.id)
            val text = if (optional) "消费35.50元" else "消费35.50元 吃饭"
            val hit = Feeds.matchNotice(listOf(current.feeds.single() to FeedState(enabled = true)), "bank", text, current).single()
            assertTrue(hit.complete)
            val result = store.engine(e.id, ZoneOffset.UTC).run(hit.feed.then, hit.params, "feed:${hit.feed.id}")
            if (optional) {
                assertEquals(ActionResult.Rejected("bad_params", "category: expected one of 吃饭, 交通, 购物, 其他"), result)
            } else {
                assertTrue(result.toString(), result is ActionResult.Wrote)
                assertEquals("吃饭", store.db(e.id).query("SELECT category FROM entries").rows.single().single())
            }
        }
    }

    @Test fun createRequiresFullManifest() = runTest {
        val out = saver.save(createReq(manifest = null, patch = ops("""[{ "op": "replace", "path": "/name", "value": "x" }]""")))
        assertTrue(out.toString(), out is SaveOutcome.Invalid)
        assertTrue(store.list().isEmpty())
        assertTrue(probed.isEmpty())
    }

    @Test fun createAcceptsOnlyWholeFiles() = runTest {
        val edit = FileChange("ui/index.html", edits = listOf(FileEdit("a", "b")))
        val out = saver.save(createReq(files = listOf(edit))) as SaveOutcome.Invalid
        assertEquals(listOf("files.ui/index.html: only content is allowed when creating a mini app"), out.issues)
        val delete = saver.save(createReq(files = listOf(ui, FileChange("x.js", delete = true))))
        assertTrue(delete.toString(), delete is SaveOutcome.Invalid)
        assertTrue(store.list().isEmpty())
    }

    @Test fun createBindsConversation() = runTest {
        val out = saver.save(createReq(conversationId = "conv-9")) as SaveOutcome.Saved
        assertEquals("conv-9", out.entry.conversationId)
        assertEquals(out.entry.id, store.boundTo("conv-9"))
    }

    @Test fun editDoesNotRebindConversation() = runTest {
        val e = create()
        saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "1")))) as SaveOutcome.Saved
        assertEquals("conv-1", store.entry(e.id)!!.conversationId)
    }

    @Test fun staleBaseIsConflict() = runTest {
        val e = create()
        val v2 = saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "1")))) as SaveOutcome.Saved
        assertEquals(2, v2.entry.version)
        assertEquals(SaveOutcome.Conflict(2), saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "2")))))
        // 没给 baseVersion 也当对不上：让模型先 open 看当前版本
        assertEquals(SaveOutcome.Conflict(2), saver.save(editReq(e.id, null, files = listOf(FileChange("ui/extra.js", content = "2")))))
        assertEquals(2, store.entry(e.id)!!.version)
        assertTrue(probed.size == 1)
    }

    @Test fun destructiveNeedsConfirm() = runTest {
        val e = create()
        addRow(e.id, "午饭")
        val drop = ops("""[{ "op": "remove", "path": "/tables/entries/columns/note" }]""")
        val ask = saver.save(editReq(e.id, 1, patch = drop))
        assertEquals(SaveOutcome.NeedsConfirm(listOf(Destructive("entries.note", 1))), ask)
        // 没问过用户之前不试跑、不动库
        assertTrue(probed.isEmpty())
        assertEquals(1, store.entry(e.id)!!.version)
        assertTrue("note" in columns(e.id))

        val saved = saver.save(editReq(e.id, 1, patch = drop, confirm = true)) as SaveOutcome.Saved
        assertFalse(saved.created)
        assertEquals(2, saved.entry.version)
        assertEquals(listOf("rebuild table entries (drop note)"), saved.steps)
        assertFalse("note" in columns(e.id))
        assertEquals("edit", store.versions(e.id).last().note)
    }

    @Test fun renameByPatchKeepsData() = runTest {
        val e = create()
        addRow(e.id, "午饭")
        val move = ops("""[{ "op": "move", "from": "/tables/entries/columns/note", "path": "/tables/entries/columns/memo" }]""")
        val saved = saver.save(editReq(e.id, 1, patch = move)) as SaveOutcome.Saved
        assertEquals(listOf("rebuild table entries (rename note→memo)"), saved.steps)
        assertEquals(listOf(listOf("午饭")), store.db(e.id).query("SELECT memo FROM entries").rows)
    }

    @Test fun addingTablesAndColumnsMigratesWithoutConfirm() = runTest {
        val e = create()
        val add = ops("""[
            { "op": "add", "path": "/tables/entries/columns/budget", "value": { "type": "money" } },
            { "op": "add", "path": "/tables/shops", "value": { "columns": { "name": { "type": "text" } } } }
        ]""")
        val saved = saver.save(editReq(e.id, 1, patch = add)) as SaveOutcome.Saved
        assertEquals(listOf("add column entries.budget", "add table shops"), saved.steps)
        assertTrue("budget" in columns(e.id))
    }

    @Test fun uiOnlyEditKeepsManifest() = runTest {
        val e = create()
        val edit = FileChange("ui/index.html", edits = listOf(FileEdit("<mika-list", "<mika-stat></mika-stat>\n  <mika-list")))
        val saved = saver.save(editReq(e.id, 1, files = listOf(edit))) as SaveOutcome.Saved
        assertEquals(emptyList<String>(), saved.steps)
        assertEquals(store.manifest(e.id, 1), store.manifest(e.id, 2))
        assertTrue(store.read(e.id, "ui/index.html")!!.decodeToString().contains("<mika-stat>"))
        // 试跑拿到的是改完的整套文件
        assertTrue(probed.single().second.getValue("ui/index.html").decodeToString().contains("<mika-stat>"))
    }

    @Test fun fullManifestReplacesOnEdit() = runTest {
        val e = create()
        val renamed = JsonObject(ledger + ("name" to Json.parseToJsonElement("\"小账本\"")))
        val saved = saver.save(editReq(e.id, 1, manifest = renamed)) as SaveOutcome.Saved
        assertEquals("小账本", saved.entry.name)
        assertEquals("小账本", store.manifest(e.id).name)
    }

    @Test fun probeErrorsBlockSave() = runTest {
        val e = create()
        errors = listOf("ReferenceError: x")
        val out = saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "x()"))))
        assertEquals(SaveOutcome.ProbeFailed(listOf("ReferenceError: x")), out)
        assertEquals(1, store.entry(e.id)!!.version)
        assertEquals(listOf(1), store.versions(e.id).map { it.version })
        assertEquals(null, store.read(e.id, "ui/extra.js"))
        // 新建时同样不生成
        assertTrue(saver.save(createReq()) is SaveOutcome.ProbeFailed)
        assertEquals(listOf(e.id), store.list().map { it.id })
    }

    @Test fun checkIssuesComeBackVerbatim() = runTest {
        val e = create()
        val badTable = ops("""[{ "op": "replace", "path": "/actions/add/table", "value": "entry" }]""")
        assertEquals(SaveOutcome.Invalid(listOf("actions.add.table: no table \"entry\"")), saver.save(editReq(e.id, 1, patch = badTable)))
        // 删掉界面入口：ManifestCheck 的原话
        val noUi = saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/index.html", delete = true))))
        assertEquals(SaveOutcome.Invalid(listOf("ui: missing ui/index.html")), noUi)
        // 补丁失败：PackagePatch 的原话
        val miss = FileChange("ui/index.html", edits = listOf(FileEdit("<nope>", "x")))
        assertEquals(SaveOutcome.Invalid(listOf("ui/index.html edits[0]: found 0, expected 1")), saver.save(editReq(e.id, 1, files = listOf(miss))))
        val badOp = ops("""[{ "op": "remove", "path": "/tables/nope" }]""")
        assertEquals(SaveOutcome.Invalid(listOf("ops[0]: path /tables/nope not found")), saver.save(editReq(e.id, 1, patch = badOp)))
        assertTrue(probed.isEmpty())
        assertEquals(1, store.entry(e.id)!!.version)
    }

    @Test fun malformedManifestIsInvalid() = runTest {
        val out = saver.save(createReq(manifest = buildJsonObject { put("name", "x"); put("nonsense", 1) })) as SaveOutcome.Invalid
        assertTrue(out.issues.toString(), out.issues.single().startsWith("manifest: "))
    }

    @Test fun appJsonOnlyThroughManifest() = runTest {
        val e = create()
        val out = saver.save(editReq(e.id, 1, files = listOf(FileChange("app.json", content = LEDGER_JSON))))
        assertEquals(SaveOutcome.Invalid(listOf("files: app.json must be changed through manifest or manifestPatch")), out)
        assertEquals(
            SaveOutcome.Invalid(listOf("files: app.json must be changed through manifest or manifestPatch")),
            saver.save(createReq(files = listOf(ui, FileChange("app.json", content = LEDGER_JSON)))),
        )
    }

    @Test fun manifestAndPatchTogetherIsInvalid() = runTest {
        val e = create()
        val out = saver.save(editReq(e.id, 1, manifest = ledger, patch = ops("[]")))
        assertEquals(SaveOutcome.Invalid(listOf("give either manifest or manifestPatch, not both")), out)
    }

    @Test fun unknownIdIsInvalid() = runTest {
        val out = saver.save(editReq("nope-0000", 1, files = listOf(ui))) as SaveOutcome.Invalid
        assertEquals(listOf("id: no mini app \"nope-0000\""), out.issues)
    }

    @Test fun badPathIsInvalidBeforeProbe() = runTest {
        val out = saver.save(createReq(files = listOf(ui, FileChange("../evil.js", content = "x")))) as SaveOutcome.Invalid
        assertEquals(listOf("files: bad path \"../evil.js\": must not contain .."), out.issues)
        assertTrue(probed.isEmpty())
        assertTrue(store.list().isEmpty())
    }

    @Test fun newVersionsAndRollbacksAreReportedOnce() = runTest {
        val e = create()
        // 新建不算换版本：还没有开着的数据来源
        assertEquals(emptyList<String>(), changed)
        saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "1")))) as SaveOutcome.Saved
        assertEquals(listOf("${e.id}@2"), changed)
        // 没存成（对不上、试跑失败）不报
        saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "2"))))
        errors = listOf("boom")
        saver.save(editReq(e.id, 2, files = listOf(FileChange("ui/extra.js", content = "2"))))
        assertEquals(listOf("${e.id}@2"), changed)
        assertEquals(RollbackResult.Done, saver.rollback(e.id, 1, useSnapshot = false))
        assertEquals(listOf("${e.id}@2", "${e.id}@1"), changed)
    }

    @Test fun failingVersionHookDoesNotUndoTheSave() = runTest {
        val e = create()
        changeFails = true
        val out = saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "1"))))
        assertTrue(out.toString(), out is SaveOutcome.Saved)
        assertEquals(2, store.entry(e.id)!!.version)
        assertEquals(RollbackResult.Done, saver.rollback(e.id, 1, useSnapshot = false))
        assertEquals(1, store.entry(e.id)!!.version)
        assertEquals(listOf("${e.id}@2", "${e.id}@1"), changed)
    }

    @Test fun rollbackWaitsForTheSaveInFlight() = runTest {
        val e = create()
        saver.save(editReq(e.id, 1, files = listOf(FileChange("ui/extra.js", content = "1")))) as SaveOutcome.Saved
        gate = CompletableDeferred()
        val save = async { saver.save(editReq(e.id, 2, files = listOf(FileChange("ui/extra.js", content = "2")))) }
        runCurrent()
        // 保存停在试跑里：回退要排在它后面，不能插进试跑和提交之间
        val back = async { saver.rollback(e.id, 1, useSnapshot = false) }
        runCurrent()
        assertFalse(back.isCompleted)
        assertEquals(2, store.entry(e.id)!!.version)
        gate!!.complete(Unit)
        assertEquals(3, (save.await() as SaveOutcome.Saved).entry.version)
        assertEquals(RollbackResult.Done, back.await())
        assertEquals(1, store.entry(e.id)!!.version)
        assertEquals(listOf("${e.id}@2", "${e.id}@3", "${e.id}@1"), changed)
    }

    // ---- 导入（设计稿 §12.2）----

    private val ledgerManifest = parseManifest(LEDGER_JSON).getOrThrow()

    @Test fun installKeepsBinaryFilesAndOrigin() = runTest {
        val icon = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, -1, 0x1a)
        val files = mapOf("ui/index.html" to LEDGER_HTML.toByteArray(), "icon.png" to icon, "ui/logo.png" to icon)
        val out = saver.install(ledgerManifest, files, AppOrigin.Imported, "from a friend") as SaveOutcome.Saved
        assertTrue(out.created)
        assertEquals(AppOrigin.Imported, out.entry.origin)
        assertEquals(null, out.entry.conversationId)
        // 二进制文件按字节原样存下（FileChange 只收文字，走它会把图标弄坏）
        assertArrayEquals(icon, store.read(out.entry.id, "icon.png"))
        assertArrayEquals(icon, store.read(out.entry.id, "ui/logo.png"))
        assertEquals("from a friend", store.versions(out.entry.id).single().note)
        // 和新建一样先试跑
        assertEquals(files.keys, probed.single().second.keys)
    }

    @Test fun installRunsTheSameChecksAsSave() = runTest {
        // 清单检查：缺界面入口
        assertEquals(
            SaveOutcome.Invalid(listOf("ui: missing ui/index.html")),
            saver.install(ledgerManifest, mapOf("ui/other.html" to "x".toByteArray()), AppOrigin.Imported, ""),
        )
        // 路径检查
        val bad = saver.install(ledgerManifest, mapOf("ui/index.html" to "x".toByteArray(), "../evil.js" to "x".toByteArray()), AppOrigin.Imported, "")
        assertEquals(SaveOutcome.Invalid(listOf("files: bad path \"../evil.js\": must not contain ..")), bad)
        // 试跑出错不建
        errors = listOf("boom")
        assertEquals(SaveOutcome.ProbeFailed(listOf("boom")), saver.install(ledgerManifest, mapOf("ui/index.html" to "x".toByteArray()), AppOrigin.Directory, ""))
        assertTrue(store.list().isEmpty())
    }
}
