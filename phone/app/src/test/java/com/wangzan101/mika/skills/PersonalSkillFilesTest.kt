package com.wangzan101.mika.skills

import com.wangzan101.mika.core.learn.skills.PersonalSkill
import com.wangzan101.mika.core.learn.skills.PersonalSkills
import com.wangzan101.mika.core.learn.skills.SkillOutcomes
import com.wangzan101.mika.core.learn.skills.SkillResult
import com.wangzan101.mika.core.learn.skills.SkillStatus
import com.wangzan101.mika.core.learn.skills.SkillOrigin
import com.wangzan101.mika.core.learn.teach.TeachSkill
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PersonalSkillFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun files() = PersonalSkillFiles(tmp.root)
    private fun skill(name: String, body: String = "正文", status: SkillStatus = SkillStatus.active, replaces: String? = null) =
        PersonalSkill(name, "---\nname: $name\n---\n$body", status, "run-7", replaces, 123L, listOf("pass", "fail"))

    /** 示范教学留下的草稿:来源是 demonstrated,等用户在教学的总结页收下或丢弃。 */
    private fun demonstrated(name: String) =
        PersonalSkill(name, "---\nname: $name\nsource: demonstrated\n---\n正文", SkillStatus.pending, TeachSkill.PREFIX + "0".repeat(32), null, 123L,
            emptyList(), source = TeachSkill.SOURCE)

    @Test fun roundTripActiveAndPending() {
        val a = skill("lao-ma-msg")
        val s = skill("my-trip", status = SkillStatus.suspended)
        // 自学草稿重新打开就收下(见 draftsLeftByAnOlderVersionGoToTrialWhenTheStoreReopens);跨重新打开读回的是示范教学的草稿
        val taught = demonstrated("draft-one")
        files().apply { put(a); put(s); putPending("d1", taught) }
        val f = files()
        assertEquals(listOf(a, s), f.list())
        assertEquals(a, f.get("lao-ma-msg"))
        assertNull(f.get("nope"))
        assertEquals(listOf(taught), f.pending())
        assertTrue(File(tmp.root, "skills/personal/lao-ma-msg/SKILL.md").exists())
        assertTrue(File(tmp.root, "skills/pending/d1/meta.json").exists())
        f.remove("my-trip")
        assertEquals(listOf(a), files().list())
        assertTrue(runCatching { f.put(skill("../evil")) }.isFailure)
    }

    @Test fun approveMovesDraftAndAppliesEdit() {
        val f = files()
        f.putPending("d1", skill("draft-one"))
        val got = f.approve("d1", editedMarkdown = "---\nname: draft-one\n---\n改过的正文")!!
        assertEquals(SkillStatus.trial, got.status)
        assertEquals(listOf(got), files().list())
        assertEquals("---\nname: draft-one\n---\n改过的正文", files().get("draft-one")!!.markdown)
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertNull(f.approve("d1"))
        // 更新草稿覆盖已有技能,不新增一份
        f.putPending("d2", skill("draft-two", body = "新版本", replaces = "draft-one"))
        f.approve("d2")
        assertEquals(listOf("draft-one"), files().list().map { it.name })
        assertTrue(files().get("draft-one")!!.markdown.endsWith("新版本"))
        assertNull(files().get("draft-one")!!.replacesDraftOf)
    }

    @Test fun approveRewritesNameLine() {
        val f = files()
        f.put(skill("draft-one"))
        f.putPending("d2", skill("other-name", replaces = "draft-one"))
        f.approve("d2", editedMarkdown = "---\nname: typed-by-user\n---\n改过")
        assertEquals("---\nname: draft-one\n---\n改过", files().get("draft-one")!!.markdown)
    }

    @Test fun staleUpdateDraftDoesNotOverwriteChangedOriginal() {
        val f = files()
        val original = skill("draft-one", body = "原文")
        f.put(original)
        f.putPending("d2", skill("other-name", replaces = "draft-one")
            .copy(baseHash = PersonalSkills.fingerprint(original.markdown)))
        f.put(skill("draft-one", body = "别人改过"))
        assertNull(f.approve("d2"))
        assertTrue(f.get("draft-one")!!.markdown.endsWith("别人改过"))
        assertEquals(1, f.pending().size)
    }

    @Test fun rejectDeletesDraft() {
        val f = files()
        f.putPending("d1", skill("draft-one"))
        f.reject("d1")
        assertTrue(f.pending().isEmpty())
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertTrue(f.list().isEmpty())
    }

    /** 以前的版本把自学草稿留着等用户在技能页收下,那一页现在没有了:重新打开存储时照新规矩收下,各收各的。 */
    @Test fun draftsLeftByAnOlderVersionGoToTrialWhenTheStoreReopens() {
        files().apply {
            put(skill("lao-ma-msg"))
            putPending("d1", skill("draft-one", status = SkillStatus.pending))
            putPending("d2", skill("draft-two", status = SkillStatus.pending))
        }
        val reopened = files()
        assertEquals(listOf("draft-one", "draft-two", "lao-ma-msg"), reopened.list().map { it.name })
        assertEquals(listOf(SkillStatus.trial, SkillStatus.trial, SkillStatus.active), reopened.list().map { it.status })
        assertTrue(reopened.pending().isEmpty())
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertFalse(File(tmp.root, "skills/pending/d2").exists())
    }

    /** 示范教学的草稿有自己的审阅界面:重新打开后仍在等那边的收下,不进技能目录。 */
    @Test fun demonstratedDraftsKeepWaitingForTheTeachingSession() {
        files().putPending("t1", demonstrated("demo-abcd1234"))
        val reopened = files()
        assertEquals(listOf(demonstrated("demo-abcd1234")), reopened.pending())
        assertTrue(reopened.list().isEmpty())
    }

    /** 留下的是对一份已有技能的更新:原技能没改过就盖上去进试用(旧的在归档里);改过了不硬盖,按「不要」收走,不再占着名字。 */
    @Test fun leftoverUpdateDraftCoversTheUnchangedSkillAndIsDroppedIfItChanged() {
        files().apply {
            put(skill("my-trip", body = "原文"))
            put(skill("other", body = "旧"))
            putPending("u1", skill("my-trip", status = SkillStatus.pending, body = "新版本", replaces = "my-trip")
                .copy(baseHash = PersonalSkills.fingerprint(skill("my-trip", body = "原文").markdown)))
            putPending("u2", skill("other", status = SkillStatus.pending, body = "新版本", replaces = "other")
                .copy(baseHash = PersonalSkills.fingerprint(skill("other", body = "旧").markdown)))
            put(skill("other", body = "用户改过"))
        }
        val reopened = files()
        assertTrue(reopened.pending().isEmpty())
        val updated = reopened.get("my-trip")!!
        assertEquals(SkillStatus.trial, updated.status)
        assertTrue(updated.markdown.endsWith("新版本"))
        assertNull(updated.replacesDraftOf)
        assertTrue("被盖掉的旧版本还能恢复", reopened.revisions("my-trip").isNotEmpty())
        assertTrue(reopened.get("other")!!.markdown.endsWith("用户改过"))
    }

    @Test fun overwrittenSkillCanBeRestoredFromAppendOnlyJournal() {
        val f = files()
        f.put(skill("my-trip", body = "旧版本"))
        f.put(skill("my-trip", body = "新版本"))
        val lines = File(tmp.root, "skills/changes.jsonl").readLines()
        val revision = (Json.parseToJsonElement(lines.last()) as JsonObject)["revision"] as JsonPrimitive
        assertTrue(f.restore(revision.content))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("旧版本"))
        assertTrue(File(tmp.root, "skills/changes.jsonl").readLines().size > lines.size)
        f.remove("my-trip")
        assertTrue(File(tmp.root, "skills/archive").listFiles().orEmpty().isNotEmpty())
    }

    @Test fun singleRestoreBringsBackOverwrittenText() {
        val f = files()
        f.put(skill("my-trip", body = "旧版本"))
        assertTrue(f.revisions("my-trip").isEmpty()) // 第一次写入没有旧版
        f.put(skill("my-trip", body = "新版本"))
        val revision = f.revisions("my-trip").first()
        assertEquals("put", revision.operation)
        assertTrue("restore put revision", f.restore(revision.id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("旧版本"))
    }

    @Test fun restoreCanBeUndoneByRestoringAgain() {
        val f = files()
        f.put(skill("my-trip", body = "旧版本"))
        f.put(skill("my-trip", body = "新版本"))
        assertTrue("first restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(f.get("my-trip")!!.markdown.endsWith("旧版本"))
        // 再恢复一次:回到第一次恢复换掉的那份
        assertTrue("second restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(f.get("my-trip")!!.markdown.endsWith("新版本"))
        assertTrue("third restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("旧版本"))
    }

    @Test fun missingSkillFileStillListed() {
        files().put(skill("lao-ma-msg"))
        File(tmp.root, "skills/personal/lao-ma-msg/SKILL.md").delete()
        assertEquals("", files().get("lao-ma-msg")!!.markdown) // 技能目录据此报「坏了」
    }

    @Test fun recordingOutcomesDoesNotArchiveOrJournal() {
        val f = files()
        f.put(skill("my-trip", status = SkillStatus.trial))
        val archives = File(tmp.root, "skills/archive")
        val journal = File(tmp.root, "skills/changes.jsonl")
        val archiveCount = archives.listFiles().orEmpty().size
        val journalLines = journal.readLines().size
        // 跑完任务记结果:只改 outcomes/status,不复制整份技能目录、不写改动日志
        val got = f.update("my-trip") { SkillOutcomes.record(it, SkillResult.verified, followed = true) }!!
        assertEquals(SkillStatus.active, got.status)
        assertEquals(archiveCount, archives.listFiles().orEmpty().size)
        assertEquals(journalLines, journal.readLines().size)
        // 结果照样落盘
        val saved = files().get("my-trip")!!
        assertEquals(listOf("pass", "fail", "verified"), saved.outcomes)
        assertEquals(SkillStatus.active, saved.status)
    }

    @Test fun editingMarkdownStillArchivesAndJournals() {
        val f = files()
        f.put(skill("my-trip", body = "旧版本"))
        f.put(skill("my-trip", body = "新版本")) // 先造一份已有归档
        val archives = File(tmp.root, "skills/archive")
        val journal = File(tmp.root, "skills/changes.jsonl")
        val archiveCount = archives.listFiles().orEmpty().size
        val journalLines = journal.readLines().size
        // 改了技能内容:照旧归档旧版、写一行改动日志
        f.update("my-trip") { it.copy(markdown = it.markdown + "\n补充") }
        assertEquals(archiveCount + 1, archives.listFiles().orEmpty().size)
        assertEquals(journalLines + 1, journal.readLines().size)
        assertTrue(files().get("my-trip")!!.markdown.endsWith("补充"))
    }

    @Test fun importedSkillKeepsOriginalFilesAndReachesSandbox() {
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        val s = PersonalSkill("pdf", md, SkillStatus.trial, null, null, 1L, emptyList(), origin = origin)
        files().putImported(s, mapOf("scripts/extract.py" to "import pypdf\n".toByteArray(), "reference.md" to "# r".toByteArray()))
        val f = files()
        val got = f.get("pdf")!!
        assertEquals(md, got.markdown)
        assertEquals("https://github.com/o/r", got.origin!!.url)
        assertEquals(listOf("reference.md", "scripts/extract.py"), f.files("pdf"))
        assertEquals("# r", f.readFile("pdf", "reference.md")!!.decodeToString())
        val synced = f.importedFiles()
        assertEquals(md, synced.getValue("imported/pdf/SKILL.md").decodeToString())
        assertTrue("imported/pdf/scripts/extract.py" in synced)
        assertTrue(synced.getValue("imported/pdf/scripts/manifest.json").decodeToString().contains("py:pypdf"))
        // 跑完记结果(试用转正)不能把来源丢掉,否则附件和脚本都看不见了
        f.update("pdf") { com.wangzan101.mika.core.learn.skills.SkillOutcomes.record(it, com.wangzan101.mika.core.learn.skills.SkillResult.verified, followed = true) }
        val after = files().get("pdf")!!
        assertEquals(SkillStatus.active, after.status)
        assertEquals("https://github.com/o/r", after.origin?.url)
        assertTrue("imported/pdf/scripts/extract.py" in files().importedFiles())
        // 对话里导入的进待确认,不同步到沙箱
        f.putImported(s.copy(name = "other", status = SkillStatus.pending), emptyMap(), pendingId = "p1")
        assertEquals(1, f.pending().size)
        assertFalse(f.importedFiles().keys.any { it.startsWith("imported/other/") })
    }

    // 「全部清除」(MemoryRuntime.wipeAll)之后:整个技能目录都没了;放进缓存的导入文件一并作废,
    // 否则沙箱的技能目录按旧缓存核对,导入技能的脚本和参考资料一直留到应用重启
    @Test fun clearAllDropsSkillsAndCachedImportedFiles() {
        val f = files()
        f.put(skill("my-trip"))
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        f.putImported(PersonalSkill("pdf", md, SkillStatus.trial, null, null, 1L, emptyList(), origin = origin),
            mapOf("scripts/extract.py" to "import pypdf\n".toByteArray()))
        assertTrue("imported/pdf/scripts/extract.py" in f.importedFiles())
        f.clearAll()
        assertTrue(f.list().isEmpty())
        assertTrue(f.pending().isEmpty())
        assertFalse(File(tmp.root, "skills").exists())
        assertTrue(f.importedFiles().isEmpty())
    }

    @Test fun repeatedEditsKeepOnlyTheMostRecentRevisions() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        for (i in 1..9) f.put(skill("my-trip", body = "v$i"))
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("归档应被裁到上限内,实际 ${archives.size} 份", archives.size <= 6)
        // 留下的是最近几版:按写入顺序是 v0..v9,最新的那批旧版是 v4..v8
        val kept = f.revisions("my-trip").map { File(File(tmp.root, "skills/archive"), it.id).resolve("SKILL.md").readText() }
        assertEquals(5, kept.size)
        assertTrue("revisions() 倒序,第一条最新", kept[0].endsWith("v8"))
        assertTrue(kept.last().endsWith("v4"))
        // 保留下来的旧版照样恢复得回来,而且是最新的那份
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v8"))
    }

    @Test fun failedRestoreKeepsCurrentFilesAndHistory() {
        val f = files()
        val path = "scripts/old.py"
        val current = "current".toByteArray()
        f.putImported(skill("sample", body = "older"), mapOf(path to "older".toByteArray()))
        f.putImported(skill("sample", body = "current"), mapOf("scripts/current.py" to current))
        val revisions = f.revisions("sample")
        val badFile = File(tmp.root, "skills/archive/${revisions.first().id}/$path").toPath()
        Files.delete(badFile)
        try {
            Files.createSymbolicLink(badFile, badFile.resolveSibling("missing.py"))
        } catch (e: IOException) {
            assumeNoException(e)
        } catch (e: UnsupportedOperationException) {
            assumeNoException(e)
        }

        assertFalse(f.restore(revisions.first().id))
        assertTrue(files().get("sample")!!.markdown.endsWith("current"))
        assertArrayEquals(current, f.readFile("sample", "scripts/current.py"))
        assertNull(f.readFile("sample", path))
        assertEquals(revisions, f.revisions("sample"))
    }

    @Test fun reopensWithPreviousSkillAfterInterruptedSwap() {
        val current = skill("sample", body = "current")
        files().put(current)
        val stage = File(tmp.root, "skills/restore-staging/sample").apply { mkdirs() }
        File(stage, "next").mkdirs()
        Files.move(File(tmp.root, "skills/personal/sample").toPath(), File(stage, "previous").toPath())

        assertEquals(current, files().get("sample"))
        assertFalse(stage.exists())
    }

    @Test fun prunedRevisionsDisappearFromHistoryAndJournal() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        // 这一行指向 v0 的归档:再改几次就会被裁掉
        val oldest = Json.parseToJsonElement(File(tmp.root, "skills/changes.jsonl").readLines().last()) as JsonObject
        val pruned = (oldest["revision"] as JsonPrimitive).content
        for (i in 2..9) f.put(skill("my-trip", body = "v$i"))
        assertFalse(File(tmp.root, "skills/archive/$pruned").exists())
        assertNull(f.revisions("my-trip").firstOrNull { it.id == pruned })
        assertFalse("已裁掉的旧版不能恢复", f.restore(pruned))
        // 日志也跟着收:不留指向已删归档的行
        val journal = File(tmp.root, "skills/changes.jsonl").readLines()
        assertTrue("日志应收敛,实际 ${journal.size} 行", journal.size <= 6)
        assertTrue(journal.none { it.contains(pruned) })
    }

    @Test fun retentionIsPerSkillSoOtherSkillsKeepTheirOwnHistory() {
        val f = files()
        f.put(skill("alpha", body = "a0"))
        f.put(skill("beta", body = "b0"))
        f.put(skill("beta", body = "b1"))
        for (i in 1..9) f.put(skill("alpha", body = "a$i"))
        // beta 只改过一次,它的旧版不该被 alpha 的改动挤掉
        assertEquals(1, f.revisions("beta").size)
        assertTrue(f.restore(f.revisions("beta").first().id))
        assertTrue(files().get("beta")!!.markdown.endsWith("b0"))
        assertEquals(5, f.revisions("alpha").size)
    }

    @Test fun rejectedDraftsAreAlsoBounded() {
        val f = files()
        for (i in 1..8) {
            f.putPending("d$i", skill("draft-$i"))
            f.reject("d$i")
        }
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("拒收的草稿应被裁到上限内,实际 ${archives.size} 份", archives.size <= 3)
        assertTrue(f.pending().isEmpty())
        assertTrue(f.list().isEmpty())
    }

    @Test fun orphanArchiveDirectoriesAreCleanedUp() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        // 复制到一半留下的目录:日志里没有它,任何恢复路径都读不到
        val orphan = File(tmp.root, "skills/archive/orphan-half-written").apply { mkdirs() }
        File(orphan, "SKILL.md").writeText("半份")
        f.put(skill("my-trip", body = "v2"))
        assertFalse(orphan.exists())
        assertEquals(2, f.revisions("my-trip").size)
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v1"))
    }

    @Test fun pruningSurvivesACorruptJournalLine() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        val journal = File(tmp.root, "skills/changes.jsonl")
        journal.appendText("不是 json\n")
        f.put(skill("my-trip", body = "v2")) // 坏行不该让裁剪把还在的归档全删了
        assertEquals(2, f.revisions("my-trip").size)
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v1"))
    }

    @Test fun importedSkillSnapshotsAreBoundedToo() {
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        val big = "x".repeat(200_000).toByteArray()
        fun imported(body: String) = PersonalSkill("pdf", md.replace("PDF tools", body), SkillStatus.trial, null, null, 1L, emptyList(), origin = origin)
        val f = files()
        for (i in 1..8) f.putImported(imported("v$i"), mapOf("scripts/extract.py" to big, "reference.md" to big))
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("整份导入的技能也只留上限内的快照,实际 ${archives.size} 份", archives.size <= 6)
        // 保留下来的快照带附件,恢复后附件跟着回来
        assertTrue(f.restore(f.revisions("pdf").first().id))
        val restored = files()
        assertEquals(big.size, restored.readFile("pdf", "scripts/extract.py")!!.size)
        assertEquals("v7", restored.get("pdf")!!.markdown.substringAfter("description: ").substringBefore("\n"))
    }

    private val importOrigin =
        SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
    private fun importedSkill(body: String) =
        PersonalSkill("pdf", "---\nname: pdf\ndescription: $body\n---\nRead PDFs.\n", SkillStatus.trial, null, null, 1L, emptyList(), origin = importOrigin)

    /**
     * 恢复上一版导入技能:整个目录换回旧版,新版多出来的附件不留——留着的话两版的脚本会一起同步进沙箱。
     * 撤销恢复同理:回到新版,旧版独有的附件也不留。
     */
    @Test fun restoringAnOlderImportLeavesNoFilesFromTheNewerOne() {
        val old = "old script".toByteArray()
        val f = files()
        f.putImported(importedSkill("PDF tools v1"), mapOf("scripts/extract.py" to old, "reference.md" to "# r".toByteArray()))
        f.putImported(importedSkill("PDF tools v2"), mapOf("scripts/extract2.py" to "new script".toByteArray()))

        assertTrue(f.restore(f.revisions("pdf").first().id))
        val restored = files()
        assertTrue(restored.get("pdf")!!.markdown.contains("description: PDF tools v1\n"))
        assertEquals(listOf("reference.md", "scripts/extract.py"), restored.files("pdf"))
        assertArrayEquals(old, restored.readFile("pdf", "scripts/extract.py"))
        assertNull(restored.readFile("pdf", "scripts/extract2.py"))
        assertFalse("imported/pdf/scripts/extract2.py" in restored.importedFiles())

        assertTrue(restored.restore(restored.revisions("pdf").first().id))
        val undone = files()
        assertTrue(undone.get("pdf")!!.markdown.contains("description: PDF tools v2\n"))
        assertEquals(listOf("scripts/extract2.py"), undone.files("pdf"))
    }

    /** 被删除的导入技能从旧版恢复:目录已经不在了,恢复后旧版和它的附件原样回来。 */
    @Test fun restoringARemovedImportBringsBackItsFiles() {
        val f = files()
        f.putImported(importedSkill("PDF tools"), mapOf("reference.md" to "# r".toByteArray()))
        f.remove("pdf")
        assertFalse(File(tmp.root, "skills/personal/pdf").exists())

        assertTrue(f.restore(f.revisions("pdf").first().id))
        assertEquals(listOf("reference.md"), files().files("pdf"))
        assertEquals("# r", files().readFile("pdf", "reference.md")!!.decodeToString())
    }
}
