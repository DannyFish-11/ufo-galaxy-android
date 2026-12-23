package com.wangzan101.mika.ui

import com.wangzan101.mika.core.assembly.knownTools
import com.wangzan101.mika.core.tool.ToolIndex
import com.wangzan101.mika.core.tool.ToolInfo
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.ResFileTexts
import com.wangzan101.mika.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolLabelsTest {
    @get:Rule val texts = ChineseTexts()

    /** 每个声明了 label 的工具都按码(动作/工具名)取到界面文字,中文和声明一字不差;英文另有一份。 */
    @Test
    fun everyDeclaredLabelIsLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(tools)
        val declared = tools.names.mapNotNull { n -> tools[n]?.label?.let { n to it } }
        assertTrue(declared.size > 40)
        for ((name, label) in declared) {
            val info = tools[name]!!
            assertTrue("$name: $label", name in ToolLabels.BY_NAME || info.verb in ToolLabels.BY_VERB)
            assertEquals(name, label, labels.label(name))
        }
        UiText.source = ResFileTexts.english
        assertEquals("Tap", labels.label("tap"))
        assertEquals("Open web page", labels.label("browser_navigate"))
        assertEquals("Browse device files", labels.label("list_device_files"))
        assertEquals("Copy device file", labels.label("copy_device_file"))
    }

    /** 不靠中文原文查:声明的 label 换了字,界面照样按码出译文;认不得的工具才显示声明的 label 或工具名。 */
    @Test
    fun toolWithoutDeclaredLabelIsLocalizedByName() {
        val labels = ToolLabels(knownTools())
        assertEquals("发送到我的渠道", labels.label("channel_send_owner"))
        assertEquals("unknown_tool_name", labels.label("unknown_tool_name"))
        val renamed = object : ToolInfo {
            override val name = "phone_tap"
            override val verb = Verb.Tap
            override val capability: String? = null
            override val batchable = true
            override val routable = true
            override val label = "改过字的点击"
        }
        val plugin = object : ToolInfo {
            override val name = "plugin_x"
            override val verb = Verb.PluginScript
            override val capability = "plugin"
            override val batchable = false
            override val routable = false
            override val label = "插件自己的说法"
        }
        val custom = ToolLabels(ToolIndex(listOf(renamed, plugin)))
        assertEquals("插件自己的说法", custom.label("plugin_x"))
        UiText.source = ResFileTexts.english
        assertEquals("Send to my chat", labels.label("channel_send_owner"))
        assertEquals("Tap", custom.label("phone_tap"))
        assertEquals("Wait for page change", labels.label("web_wait_for"))
    }

    /** 没声明 label 的内置工具也按码出界面文字,步骤列表和运行过程里不露出工具名;插件工具带自己的 label,不在此列。 */
    @Test
    fun builtInToolsWithoutDeclaredLabelAreLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(tools)
        val names = listOf(
            "phone_open_link", "spawn_agent", "schedule_task", "profile_edit", "do_each", "history_read", "notices_read",
            "view_user_screen", "view_past_screens", "phone_describe", "web_describe", "phone_find_visually", "web_find_visually",
            "web_script", "web_interact", "task_memory_search", "task_memory_timeline", "task_memory_step",
            "update_device_directory_description",
        )
        for (name in names) {
            assertTrue(name, name in tools.names)
            assertNotEquals(name, name, labels.label(name))
        }
        for (name in tools.names) {
            assertTrue(name, name in ToolLabels.BY_NAME || tools[name]!!.verb in ToolLabels.BY_VERB)
        }
    }

    /** 建 ToolLabels 不建工具声明(启动、打开对话时只是拿着备用);第一次叫出工具名时才建,且只建一次。 */
    @Test
    fun toolDeclarationsAreBuiltOnFirstLabelOnly() {
        var built = 0
        val labels = ToolLabels({ built++; knownTools() })
        assertEquals(0, built)
        labels.label("phone_tap")
        labels.label("web_wait_for")
        assertEquals(1, built)
    }
}
