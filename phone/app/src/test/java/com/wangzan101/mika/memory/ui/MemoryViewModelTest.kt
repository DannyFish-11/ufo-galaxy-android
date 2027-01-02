package com.wangzan101.mika.memory.ui

import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemorySource
import com.wangzan101.mika.task.memoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.settings.ui.models.edit

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModelTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()
    // 来历一行按本机时区显示日期:取本机时区那天的中午,在哪个时区跑都是 10 月 23 日
    private val said = MemorySource("user_said", "以后点外卖都不要香菜", "c1", LocalDateTime.of(2025, 10, 23, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val store = memoryStore().apply {
        add(MemoryKind.fact, "用户住在张江", listOf("家"), MemorySource("manual", atMs = 1)).getOrThrow()
        add(MemoryKind.preference, "用户点外卖不要香菜", listOf("外卖"), said).getOrThrow()
        add(MemoryKind.preference, "用户喝咖啡不加糖", listOf("咖啡"), said).getOrThrow()
        add(MemoryKind.procedure, "点外卖先比价", listOf("外卖"), said).getOrThrow()
    }
    private val broken = MutableStateFlow<String?>(null)

    private fun TestScope.vm(): MemoryViewModel {
        return MemoryViewModel(store, null, backgroundScope, broken).also { runCurrent() }
    }

    // Mika 自己归纳出来的那条:来历写明是它归纳的,引的是用户提要求的那句,不写成「你说的」
    @Test fun inferredMemoryShowsItWasMikasConclusion() = runTest {
        store.add(MemoryKind.fact, "用户常在张江路一带活动", emptyList(), said.copy(type = com.wangzan101.mika.core.learn.memory.MemoryContext.INFERRED, quote = "你自己总结几条写进记忆")).getOrThrow()
        val vm = vm()
        assertEquals("Galaxy 在 10 月 23 日按你的要求归纳：『你自己总结几条写进记忆』", vm.ui.value.rows.first { it.content == "用户常在张江路一带活动" }.source)
    }

    @Test fun memoriesListAllKindsWithKind() = runTest {
        val vm = vm()
        assertEquals(
            setOf("用户住在张江", "用户点外卖不要香菜", "用户喝咖啡不加糖", "点外卖先比价"),
            vm.ui.value.rows.map { it.content }.toSet(),
        )
        assertEquals(MemoryKind.fact, vm.ui.value.rows.first { it.content == "用户住在张江" }.kind)
        assertEquals("你手写的", vm.ui.value.rows.first { it.content == "用户住在张江" }.source)
        assertEquals("你在 10 月 23 日说：『以后点外卖都不要香菜』", vm.ui.value.rows.first { it.kind == MemoryKind.preference }.source)
    }

    /** 做法是用户亲口要求的,和偏好一样直接记下、列在记忆里,不等批准。 */
    @Test fun proceduresAreListedWithoutApproval() = runTest {
        val vm = vm()
        runCurrent()
        assertEquals(MemoryKind.procedure, vm.ui.value.rows.single { it.content == "点外卖先比价" }.kind)
    }

    @Test fun searchUsesIndex() = runTest {
        val vm = vm()
        vm.search("咖啡"); runCurrent()
        assertEquals(listOf("用户喝咖啡不加糖"), vm.ui.value.rows.map { it.content })
        vm.search(""); runCurrent()
        // 空查询按更新时间倒序(做法也在里面)
        assertEquals(4, vm.ui.value.rows.size)
    }

    // 设置页的搜索是用户主动查找:同一个词在好几条记忆里都有,也要都列出来,不能显示「没有找到」
    @Test fun searchListsEveryMemoryContainingTheWord() = runTest {
        store.add(MemoryKind.fact, "用户住在上海", listOf("家"), MemorySource("manual", atMs = 1)).getOrThrow()
        store.add(MemoryKind.preference, "用户喜欢上海菜", listOf("口味"), MemorySource("manual", atMs = 1)).getOrThrow()
        val vm = vm()
        vm.search("上海"); runCurrent()
        assertEquals(setOf("用户住在上海", "用户喜欢上海菜"), vm.ui.value.rows.map { it.content }.toSet())
    }

    @Test fun editPersists() = runTest {
        val vm = vm()
        val id = vm.ui.value.rows.first { it.kind == MemoryKind.fact }.id
        assertEquals(null, vm.save(id, MemoryKind.fact, "用户住在张江高科", listOf("家", "住址"))); runCurrent()
        val row = vm.ui.value.rows.first { it.id == id }
        assertEquals("用户住在张江高科", row.content)
        assertEquals(listOf("家", "住址"), row.keywords)
        assertEquals("用户住在张江", row.replaces)
        vm.setPinned(id, true); runCurrent()
        assertTrue(vm.ui.value.rows.first { it.id == id }.pinned)
        vm.delete(id); runCurrent()
        assertTrue(vm.ui.value.rows.none { it.id == id })
    }

    // 新增/改的输入框:存不进去就把原因拿回去显示在框里,页面上不另弹提示,框里打的字由调用方原样留着
    @Test fun saveReturnsReasonInsteadOfPoppingMessage() = runTest {
        val vm = vm()
        assertEquals("一条记忆要写 1 到 200 个字", vm.save(null, MemoryKind.fact, "字".repeat(201), emptyList()))
        assertEquals("一条记忆要写 1 到 200 个字", vm.save(null, MemoryKind.fact, "   ", emptyList()))
        assertEquals(null, vm.ui.value.message)
        assertEquals(4, vm.ui.value.rows.size)
        // 改一条:同样把原因返回去,原内容不动
        val id = vm.ui.value.rows.first { it.kind == MemoryKind.fact }.id
        assertEquals("一条记忆要写 1 到 200 个字", vm.save(id, MemoryKind.fact, "   ", emptyList()))
        assertEquals("用户住在张江", store.items.value.first { it.id == id }.content)
        assertEquals(null, vm.ui.value.message)
        // 自己手写的密码也照存:是用户亲手让记的
        assertEquals(null, vm.save(null, MemoryKind.fact, "我家 Wi-Fi 密码是 P@ssw0rd!", emptyList()))
        // 存得进去返回 null,内容落库
        assertEquals(null, vm.save(null, MemoryKind.fact, "用户的妈妈叫老妈", listOf("妈妈")))
        assertEquals(null, vm.save(id, MemoryKind.fact, "用户住在张江高科", listOf("家")))
        runCurrent()
        assertEquals(6, vm.ui.value.rows.size)
        assertEquals("你手写的", vm.ui.value.rows.first { it.content == "用户的妈妈叫老妈" }.source)
        assertEquals("用户住在张江高科", vm.ui.value.rows.first { it.id == id }.content)
        assertEquals(null, vm.ui.value.message)
    }

    @Test fun brokenNoticeShown() = runTest {
        val vm = vm()
        broken.value = "memory.bin.broken-20261023120000"; runCurrent()
        assertEquals("memory.bin.broken-20261023120000", vm.ui.value.brokenNotice)
    }

    private fun skillMd(name: String, body: String) = "---\nname: $name\ndisplay: 会议纪要整理\ndescription: 把会议记录整理成决定和待办\n---\n$body"
    private fun fullMd(name: String, steps: String) = skillMd(name, "## 入口\n打开一份会议记录\n## 步骤\n$steps\n## 容易出错的地方\n遗漏决定事项\n## 怎样算办成(核实证据)\n纪要包含决定和待办\n## 什么时候停下交给用户\n要登录时")

    private fun TestScope.skillsVm(skills: com.wangzan101.mika.task.MapSkills, builtin: Set<String> = emptySet()): MemoryViewModel =
        MemoryViewModel(store, skills, backgroundScope, builtinSkillNames = builtin)
            .also { runCurrent() }

    @Test fun restoreSuspended() = runTest {
        val s = com.wangzan101.mika.core.learn.skills.PersonalSkill("meeting-notes", skillMd("meeting-notes", "## 步骤\n1. 点搜索"), com.wangzan101.mika.core.learn.skills.SkillStatus.suspended, "r0", null, 0, listOf("failed", "verified", "unverified"))
        val skills = com.wangzan101.mika.task.MapSkills(s)
        val vm = skillsVm(skills)
        val row = vm.ui.value.skills.installed.single()
        assertTrue(row.suspended)
        assertEquals(listOf("没办成", "核查通过", "没能核实"), row.recent)
        vm.restoreSkill("meeting-notes"); runCurrent()
        assertEquals(com.wangzan101.mika.core.learn.skills.SkillStatus.active, skills.get("meeting-notes")!!.status)
        assertTrue(skills.get("meeting-notes")!!.outcomes.isEmpty())
        assertTrue(!vm.ui.value.skills.installed.single().suspended)
        vm.suspendSkill("meeting-notes"); runCurrent()
        assertTrue(vm.ui.value.skills.installed.single().suspended)
        vm.deleteSkill("meeting-notes"); runCurrent()
        assertTrue(vm.ui.value.skills.installed.isEmpty())
    }

    @Test fun editInstalledSkillKeepsSourceStatusAndOutcomes() = runTest {
        val s = com.wangzan101.mika.core.learn.skills.PersonalSkill("meeting-notes", fullMd("meeting-notes", "1. 用 `phone_tap` 点搜索"),
            com.wangzan101.mika.core.learn.skills.SkillStatus.active, null, null, 7, listOf("verified"), source = com.wangzan101.mika.core.learn.skills.PersonalSkill.SOURCE_USER)
        val skills = com.wangzan101.mika.task.MapSkills(s)
        val vm = skillsVm(skills)
        // 不过校验:原因交给编辑框,原技能不动
        assertTrue(vm.editSkill("meeting-notes", skillMd("meeting-notes", "## 步骤\n1. 点搜索框"))!!.contains("五个小节"))
        assertEquals(s, skills.get("meeting-notes"))
        assertEquals(null, vm.editSkill("meeting-notes", fullMd("renamed", "1. 用 `phone_tap` 点搜索框\n2. 先确认日期"))); runCurrent()
        val got = skills.get("meeting-notes")!!
        assertTrue(got.markdown.startsWith("---\nname: meeting-notes\n"))
        assertTrue(got.markdown.contains("先确认日期"))
        assertEquals(listOf(s.status, s.source, s.outcomes, s.createdAt), listOf(got.status, got.source, got.outcomes, got.createdAt))
    }
}
