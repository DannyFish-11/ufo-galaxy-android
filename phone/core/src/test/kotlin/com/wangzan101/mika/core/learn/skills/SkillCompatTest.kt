package com.wangzan101.mika.core.learn.skills

import com.wangzan101.mika.core.agent.GuideRecommender
import com.wangzan101.mika.core.learn.knowledge.GuideInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 市面上几种常见的技能仓库和写法都能找到、原样读出来;开局索引守预算。 */
class SkillCompatTest {
    private fun tree(vararg files: Pair<String, String>) = files.associate { (k, v) -> k to v.toByteArray() }

    private val pdf = "---\nname: pdf\ndescription: Extract text and tables from PDF files.\nlicense: Proprietary\n---\n\n# PDF\n\nRun `python scripts/extract.py`.\n"

    @Test fun anthropicStyleRepoFindsEverySkillWithAttachments() {
        val found = SkillDiscovery.discover(tree(
            "README.md" to "# skills",
            "skills/pdf/SKILL.md" to pdf,
            "skills/pdf/scripts/extract.py" to "import pypdf\nimport os\n",
            "skills/pdf/reference.md" to "# ref",
            "skills/docx/SKILL.md" to "---\nname: docx\ndescription: Word documents.\n---\nbody",
            ".claude-plugin/marketplace.json" to """{"plugins":[{"name":"document-skills","source":"./","skills":["./skills/pdf","./skills/docx"]}]}""",
        ))
        assertEquals(listOf("docx", "pdf"), found.map { it.name }.sorted())
        val p = found.single { it.name == "pdf" }
        assertEquals(pdf, p.markdown)
        assertEquals(setOf("scripts/extract.py", "reference.md"), p.files.keys)
        assertEquals("Proprietary", p.meta.license)
        assertTrue(p.standard)
        assertNull(p.blocked)
    }

    @Test fun marketplaceRootSourceTakesOnlyDeclaredSkills() {
        for (source in listOf("./", ".")) {
            val found = SkillDiscovery.discover(tree(
                "skills/pdf/SKILL.md" to pdf,
                "skills/wip/SKILL.md" to "---\nname: wip\ndescription: Not listed.\n---\nbody",
                ".claude-plugin/marketplace.json" to """{"plugins":[{"name":"document-skills","source":"$source","skills":["./skills/pdf"]}]}""",
            ))
            assertEquals("source=$source", listOf("pdf"), found.map { it.name })
        }
        val sub = SkillDiscovery.discover(tree(
            "plugins/x/skills/a/SKILL.md" to "---\nname: a\ndescription: A\n---\nx",
            "plugins/x/skills/b/SKILL.md" to "---\nname: b\ndescription: B\n---\ny",
            ".claude-plugin/marketplace.json" to """{"plugins":[{"name":"x","source":"./plugins/x/","skills":["./skills/a/"]}]}""",
        ))
        assertEquals(listOf("a"), sub.map { it.name })
    }

    @Test fun codexSkillReadsOpenAiYaml() {
        val c = SkillDiscovery.discover(tree(
            ".codex/skills/release-notes/SKILL.md" to "---\nname: release-notes\ndescription: Write release notes.\n---\nSteps",
            ".codex/skills/release-notes/agents/openai.yaml" to "interface:\n  display_name: Release Notes\npolicy:\n  allow_implicit_invocation: false\n",
        )).single()
        assertEquals("Release Notes", c.display)
        assertTrue(c.manualOnly)
        assertTrue("codex_metadata" in c.fixes)
    }

    @Test fun pluginRepoAndNestedSkillsShadow() {
        val found = SkillDiscovery.discover(tree(
            ".claude-plugin/plugin.json" to """{"name":"superpowers"}""",
            "skills/brainstorming/SKILL.md" to "---\nname: brainstorming\ndescription: \"Use before creative work\"\n---\nx",
            "skills/writing-skills/SKILL.md" to "---\nname: writing-skills\ndescription: Write skills\n---\ny",
            "skills/writing-skills/examples/SKILL.md" to "---\nname: example\ndescription: nested example\n---\nz",
        ))
        assertEquals(listOf("brainstorming", "writing-skills"), found.map { it.name }.sorted())
        assertTrue("examples/SKILL.md" in found.single { it.name == "writing-skills" }.files)
    }

    @Test fun focusPicksOneFolder() {
        val t = tree("skills/a/SKILL.md" to "---\nname: a\ndescription: A\n---\nx", "skills/b/SKILL.md" to "---\nname: b\ndescription: B\n---\ny")
        assertEquals(listOf("b"), SkillDiscovery.discover(t, "skills/b").map { it.name })
        assertEquals(listOf("a"), SkillDiscovery.discover(t, "skills/a/SKILL.md").map { it.name })
    }

    @Test fun focusedFolderWithoutNameUsesFolderName() {
        // 链接指到技能目录、头部没写 name:名字取这个目录的名字
        val c = SkillDiscovery.discover(tree("skills/pdf/SKILL.md" to "---\ndescription: d\n---\nbody"), "skills/pdf").single()
        assertEquals(Triple("pdf", "skills/pdf", true), Triple(c.name, c.path, "name_from_path" in c.fixes))
    }

    @Test fun nonStandardWritingsAreAdaptedNotRejected() {
        // 描述里带冒号、名字带大写和空格:宽松读,名字规范化
        val loose = SkillDiscovery.discover(tree("SKILL.md" to "---\nname: My Cool Skill\ndescription: Use when: the user asks for X\n---\nDo it.")).single()
        assertEquals("my-cool-skill", loose.name)
        assertTrue(loose.meta.description.startsWith("Use when"))
        assertTrue("name_normalized" in loose.fixes)

        // 没有头部:名字取文件名,描述从正文来
        val bare = SkillDiscovery.discover(tree("notes/deploy-checklist.md" to "# Deploy\n\nCheck the build first.")).single()
        assertEquals("deploy-checklist", bare.name)
        assertTrue("no_header" in bare.fixes)
        assertTrue(bare.meta.description.isNotBlank())

        // Cursor 规则
        val rule = SkillDiscovery.discover(tree(".cursor/rules/style.mdc" to "---\ndescription: Code style\nglobs: \"*.kt\"\n---\nUse 4 spaces.")).single()
        assertTrue("cursor_rule" in rule.fixes)
        assertEquals("Code style", rule.meta.description)

        // CRLF、BOM
        val crlf = SkillDiscovery.discover(tree("x/SKILL.md" to "﻿---\r\nname: x\r\ndescription: d\r\n---\r\nbody\r\n")).single()
        assertEquals("x", crlf.name)
        assertTrue("line_endings" in crlf.fixes)
    }

    @Test fun sensitiveContentOnlyWarns() {
        val c = SkillDiscovery.discover(tree("s/SKILL.md" to "---\nname: s\ndescription: d\n---\n密码:123456")).single()
        assertNull(c.blocked)
    }

    @Test fun githubSources() {
        assertEquals(SkillFetch.GitHubRef("anthropics", "skills", null, ""), SkillFetch.github("anthropics/skills"))
        assertEquals(SkillFetch.GitHubRef("o", "r", "v1.2", ""), SkillFetch.github("o/r@v1.2"))
        assertEquals(SkillFetch.GitHubRef("o", "r", "feature/x", ""), SkillFetch.github("o/r@feature/x"))
        assertEquals(SkillFetch.GitHubRef("o", "r", "main", "skills/pdf"), SkillFetch.github("https://github.com/o/r/tree/main/skills/pdf"))
        assertEquals(SkillFetch.GitHubRef("o", "r", "main", "skills/pdf/SKILL.md"), SkillFetch.github("https://github.com/o/r/blob/main/skills/pdf/SKILL.md"))
        assertEquals(SkillFetch.GitHubRef("o", "r", "main", "a/SKILL.md"), SkillFetch.github("https://raw.githubusercontent.com/o/r/main/a/SKILL.md"))
        assertEquals(SkillFetch.GitHubRef("o", "r", null, ""), SkillFetch.github("https://github.com/o/r.git"))
        assertEquals(SkillFetch.GitHubRef("o", "r", null, ""), SkillFetch.github("https://github.com/o/r/?tab=readme-ov-file"))
        // 发布附件按普通链接下载;打包下载按仓库认,带上标签或分支;其他页面、不带 https:// 的照旧按仓库认
        val downloads = listOf("releases/download/v1/pdf.skill", "releases/latest/download/pdf.skill", "archive/refs/tags/v1.zip", "archive/refs/heads/main.tar.gz", "archive/v2.zip")
        assertEquals(listOf(null, null) + listOf("v1", "main", "v2").map { SkillFetch.GitHubRef("o", "r", it, "") },
            downloads.map { SkillFetch.github("https://github.com/o/r/$it") })
        val pages = listOf("https://github.com/o/r/issues/5", "https://github.com/o/r/releases/tag/v1", "https://github.com/o/r/raw/main/a/SKILL.md", "github.com/o/r/releases/download/v1/pdf.skill")
        assertEquals(List(4) { SkillFetch.GitHubRef("o", "r", null, "") }, pages.map { SkillFetch.github(it) })
        assertNull(SkillFetch.github("https://example.com/skill.zip"))
    }

    @Test fun zipFromGitHubLosesItsRootFolder() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((k, v) in listOf("r-abc/skills/a/SKILL.md" to "---\nname: a\ndescription: A\n---\nx", "r-abc/node_modules/x.js" to "")) {
                z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry()
            }
        }
        val t = SkillFetch.stripRoot(SkillFetch.unpack(out.toByteArray())!!)
        assertEquals(setOf("skills/a/SKILL.md"), t.keys)
    }

    @Test fun scriptsGetInterpreterAndDependencies() {
        val m = SkillDeps.manifest(pdf, mapOf(
            "scripts/extract.py" to "import pypdf\nfrom PIL import Image\nimport helpers\nimport json\n".toByteArray(),
            "scripts/helpers.py" to "".toByteArray(),
            "scripts/run.sh" to "#!/usr/bin/env bash\necho hi\n".toByteArray(),
            "scripts/build.js" to "const docx = require('docx');\nconst fs = require('fs');\n".toByteArray(),
            "reference.md" to "# ref".toByteArray(),
        ))
        assertEquals(listOf("scripts/build.js", "scripts/extract.py", "scripts/helpers.py", "scripts/run.sh"), m.map { it.file })
        assertEquals("/bin/bash", m.single { it.file == "scripts/run.sh" }.interpreter)
        val needs = m.first().needs
        assertTrue("apk:bash" in needs)
        assertTrue(needs.any { it.startsWith("py:pypdf") })
        assertTrue(needs.any { it.startsWith("py:pillow") || it.startsWith("py:Pillow") })
        assertTrue("npm:docx" in needs)
        assertFalse(needs.any { "json" in it || "helpers" in it || it == "npm:fs" })
    }

    @Test fun dependencyGuessSkipsCodeAndStdlib() {
        // 行内代码各占一行:「`npm install`」后面紧跟的「`require('docx')`」不能被当成包名;posixpath 是标准库
        val md = "---\nname: docx\ndescription: d\n---\nDo not run `npm install` first; write the script and `require('docx')` directly. Only if that fails: `npm install docx`.\n"
        val needs = SkillDeps.needs(md, mapOf("scripts/h.py" to "import posixpath\nimport lxml\n".toByteArray()), setOf("/usr/bin/python3"))
        assertTrue("npm:docx" in needs)
        assertFalse(needs.any { "require" in it || "posixpath" in it })
        assertTrue(needs.any { it.startsWith("py:lxml") })
        // 同一个库从 import 和 pip install 两处来只留一条
        val twice = SkillDeps.needs("Run `pip install pdf2image`.", mapOf("a.py" to "import pdf2image\n".toByteArray()), emptySet())
        assertEquals(1, twice.count { it.startsWith("py:pdf2image") })
    }

    @Test fun installCommandSkipsOptionArgumentsAndComments() {
        // -r、-c 的参数和 # 后的注释不算包名;-U 不带参数,后面的包照收
        val md = "```\npip install -r requirements.txt\npip install pypdf  # for PDFs\npip install -U -c constraints.txt lxml\nnpm install docx # for Word\n```\n"
        assertEquals(listOf("py:pypdf", "py:lxml", "npm:docx"), SkillDeps.needs(md, emptyMap(), emptySet()))
        val opts = "```\npip install --upgrade-strategy eager --root-user-action ignore -C key=value pypdf\nnpm install --omit dev -w app --tag latest docx\n```\n"
        assertEquals(listOf("py:pypdf", "npm:docx"), SkillDeps.needs(opts, emptyMap(), emptySet()))
    }

    @Test fun importKeepsOriginalAndPlacesAroundBuiltins() {
        val c = SkillDiscovery.discover(tree("pdf/SKILL.md" to pdf, "pdf/scripts/extract.py" to "print(1)")).single()
        val store = InMemoryPersonalSkills()
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1)
        val place = SkillImporter.place(c, origin, store, builtinNames = setOf("pdf"))
        assertEquals("pdf-imported", place.name)
        val (skill, files) = SkillImporter.build(c, origin, place.name, SkillStatus.trial, 1, mikaFormat = false)
        assertEquals(pdf, skill.markdown)
        assertEquals(setOf("scripts/extract.py"), files.keys)
        assertTrue(skill.standardImport)
        assertEquals("pdf/".removeSuffix("/"), skill.origin!!.path)
    }

    @Test fun skillDirPlaceholdersBecomeSandboxPath() {
        val dir = ImportedSkillNote.sandboxDir("pdf")
        val body = "python {{baseDir}}/scripts/a.py; python {baseDir}/b.py; \${CLAUDE_SKILL_DIR}/c.sh \$CLAUDE_PLUGIN_ROOT/d.sh"
        assertEquals("python $dir/scripts/a.py; python $dir/b.py; $dir/c.sh $dir/d.sh", ImportedSkillNote.resolvePaths(body, "pdf", null))
    }

    @Test fun indexKeepsToBudget() {
        fun info(kind: String, name: String, imported: Boolean = false) =
            GuideInfo(kind, name, name, "d".repeat(400), emptyList(), emptyList(), emptyList(), imported = imported)
        val skills = (1..200).map { info("personal", "s$it", imported = true) }
        val text = GuideRecommender.skillLines(skills, 4000)
        assertTrue(text.length <= 4000 + 200)
        assertTrue(text.lines().last().contains("skill_search"))
        // 预算够时一份不落,描述截到上限
        val few = GuideRecommender.skillLines(skills.take(3), 8000)
        assertEquals(3, few.lines().size)
        assertTrue(few.lines().all { it.length < 300 })
    }
}
