package com.wangzan101.mika.core.assembly

import com.wangzan101.mika.core.frontdesk.DeskTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskToolIndexTest {
    private val tools = allTools()
    private val index = DeskToolIndex.text

    private fun line(name: String): String? =
        index.lines().firstOrNull { it == "- $name" || it.startsWith("- $name — ") }

    /** 任务那边每一个工具都在索引里,一个不多一个不少:工具增删、改名不用手抄。 */
    @Test fun listsEveryTaskToolExactlyOnce() {
        for (tool in tools) {
            val lines = index.lines().filter { it == "- ${tool.name}" || it.startsWith("- ${tool.name} — ") }
            assertEquals("${tool.name} should be listed once", 1, lines.size)
        }
        val listed = index.lines().filter { it.startsWith("- ") }.map { it.removePrefix("- ").substringBefore(" — ") }
        assertEquals(tools.map { it.name }.toSet(), listed.toSet())
        assertEquals("no tool listed twice", listed.size, listed.distinct().size)
    }

    /** 分组和发给模型的顺序一致:核心通用工具在前,再按能力第一次出现的先后。 */
    @Test fun groupsFollowTheOrderTheToolsAreRegisteredIn() {
        val firstSeen = LinkedHashMap<String?, Int>()
        tools.forEachIndexed { i, tool -> firstSeen.getOrPut(tool.capability) { i } }
        val headings = index.lines().filter { it.isNotBlank() && !it.startsWith("- ") && it != INDEX_HEADING }
            .map { it.removeSuffix(":") }
        assertEquals(firstSeen.keys.map { DeskToolIndex.label(it) }, headings)
    }

    /** 每个能力都有看得懂的说法;新能力没补说法时这里会指出来(不会悄悄只写一个 id)。 */
    @Test fun everyCapabilityHasALabel() {
        val capabilities = tools.map { it.capability }.toSet()
        assertEquals(capabilities, DeskToolIndex.knownCapabilities())
        for (capability in capabilities) assertFalse(capability ?: "general", DeskToolIndex.label(capability) == capability)
    }

    /** 入口工具(一调就把整组带出来)带一句短说明,和任务那边收着这组时看到的入口说明是同一份。 */
    @Test fun entryToolsCarryTheirShortDescription() {
        assertTrue(line("phone_launch_app")!!.contains("Open an installed app on the phone's virtual display"))
        assertTrue(line("run_command")!!.contains("Run a shell command in the Linux sandbox"))
        assertTrue(line("web_read_page")!!.contains("Read a web page in the built-in browser"))
        assertTrue(line("audio_generate")!!.contains("Turn a script into a speech file"))
        assertTrue(line("phone_data_read")!!.contains("Read the phone's SMS"))
    }

    /** 其余工具只列名字:说明全带上要三四千 token,前台每次请求都带着不值当。 */
    @Test fun otherToolsAreListedByNamesOnly() {
        for (name in listOf("phone_tap", "phone_observe", "web_tap", "read_file", "memory_save", "image_save", "phone_call_dial")) {
            assertEquals("$name should have no description", "- $name", line(name))
        }
    }

    /** 索引只讲任务那边;前台自己的工具不在里面(它只有谈话和派活这几件)。 */
    @Test fun theDeskOwnToolsAreNotInTheIndex() {
        for (name in listOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL, DeskTools.READ_RESULT, DeskTools.ASK_OWNER)) {
            assertFalse("$name is a desk tool, not a task tool", index.contains(name))
        }
    }

    /** 同一份工具表每次生成同样的字(缓存前缀稳),而且一眼看得出是知识、不是能调的工具。 */
    @Test fun theIndexIsStableAndReadOnlyKnowledge() {
        assertEquals(index, DeskToolIndex.render(tools))
        assertEquals(index, DeskToolIndex.text)
        assertTrue(index, index.startsWith("Work tools"))
        assertTrue(index.contains("you cannot call them yourself"))
    }

    /** 一段索引最多两三千 token:现在是五千多字,涨到一万二千字(约三千 token)以上就该重新想办法了。 */
    @Test fun theIndexStaysCompact() {
        assertTrue("index grew to ${index.length} chars", index.length <= 12_000)
        for (line in index.lines()) assertTrue("line too long: $line", line.length <= 320)
    }

    private companion object {
        const val INDEX_HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"
    }
}
