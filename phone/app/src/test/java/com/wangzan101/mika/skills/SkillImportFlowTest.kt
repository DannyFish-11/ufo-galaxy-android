package com.wangzan101.mika.skills

import com.wangzan101.mika.core.learn.skills.SkillFetch
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillImportFlowTest {
    @get:Rule val temp = TemporaryFolder()

    private class Upstream {
        var child: String? = "original child"
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.host) {
                "api.github.com" -> "a".repeat(40).toResponseBody()
                "codeload.github.com" -> zip().toResponseBody()
                else -> error("Unexpected request: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build()
        }.build()
        val fetch = SkillFetch(client)

        private fun zip(): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                fun put(path: String, text: String) {
                    zip.putNextEntry(ZipEntry("repo-main/$path"))
                    zip.write(text.encodeToByteArray())
                    zip.closeEntry()
                }
                put("SKILL.md", "---\nname: root\n---\nRoot skill")
                child?.let {
                    put("skills/child/SKILL.md", "---\nname: child\n---\n$it")
                    put("skills/child/references/note.md", it)
                }
            }
            return bytes.toByteArray()
        }
    }

    @Test fun updateKeepsTheOriginallyImportedChildAndItsFiles() {
        val upstream = Upstream()
        val store = PersonalSkillFiles(temp.root)
        val flow = SkillImportFlow(store, emptySet(), emptySet(), null, emptySet(), upstream.fetch)
        val loaded = flow.load("https://github.com/owner/repo/tree/main/skills/child")
        val skill = store.get(flow.add(loaded.candidates, loaded.origin).single())!!
        upstream.child = "updated child"

        val update = flow.checkUpdate(skill)!!
        assertEquals("skills/child", update.candidate.path)
        flow.applyUpdate(skill, update)
        assertTrue(store.get(skill.name)!!.markdown.contains("updated child"))
        assertEquals("updated child", store.readFile(skill.name, "references/note.md")!!.decodeToString())
    }

    @Test fun missingChildDoesNotFallBackToTheOnlyOtherSkill() {
        val upstream = Upstream()
        val store = PersonalSkillFiles(temp.root)
        val flow = SkillImportFlow(store, emptySet(), emptySet(), null, emptySet(), upstream.fetch)
        val loaded = flow.load("https://github.com/owner/repo/tree/main/skills/child")
        val skill = store.get(flow.add(loaded.candidates, loaded.origin).single())!!
        upstream.child = null

        assertThrows(IOException::class.java) { flow.checkUpdate(skill) }
        assertEquals(skill, store.get(skill.name))
    }
}
