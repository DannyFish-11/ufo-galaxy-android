package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.i18n.ResFileTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 设置搜索登记了哪些页面:设置里每个子页要么登记了搜索条目,要么写明为什么不登记。
 * 新加一个 [SettingsPage] 而忘了登记,这里会失败。
 */
class SettingsSearchIndexTest {
    private val entries = SettingsSearchIndex.entries

    @Test
    fun everySettingsPageIsSearchableOrExplicitlyLeftOut() {
        val indexed = entries.mapNotNull { (it.destination as? SettingsDestination.Page)?.takeIf { d -> d.item == null }?.page }.toSet()
        val leftOut = SettingsSearchIndex.unindexedPages.keys
        val missing = SettingsPage.entries.filter { it !in indexed && it !in leftOut }
        assertTrue("设置子页没有搜索条目,也没写明不登记的原因: $missing", missing.isEmpty())
        val both = indexed intersect leftOut
        assertTrue("既登记了又写着不登记: $both", both.isEmpty())
        for ((page, reason) in SettingsSearchIndex.unindexedPages) assertTrue("$page 不登记要写原因", reason.isNotBlank())
    }

    @Test
    fun inPageItemsUseKnownFocusKeys() {
        val keyed = entries.mapNotNull { it.destination as? SettingsDestination.Page }.filter { it.item != null }
        val items = keyed.map { it.item!! }
        assertTrue("未知定位标识: ${items.filterNot { it in SettingsFocusKey.ALL }}", items.all { it in SettingsFocusKey.ALL })
        assertEquals("SettingsFocusKey 有未进搜索索引的项", SettingsFocusKey.ALL, items.toSet())
        val pairs = keyed.map { it.page to it.item }
        assertEquals("同一子页下定位标识重复", pairs.distinct(), pairs)
    }

    @Test
    fun entryIdsAreUniqueAndStable() {
        val ids = entries.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertTrue(ids.all { it.matches(Regex("[a-z_]+")) })
    }

    /** 能力不在时,对应的入口在设置里不显示,搜索里也不出现。 */
    @Test
    fun entriesNeedingAMissingCapabilityAreHidden() {
        val none = SettingsSearchIndex.available(emptySet()).map { it.id }.toSet()
        val all = SettingsSearchIndex.available(SettingsRequirement.entries.toSet()).map { it.id }.toSet()
        assertEquals(entries.map { it.id }.toSet(), all)
        for (e in entries) assertEquals(e.id, e.requires == null, e.id in none)
        for (id in listOf(
            "developer", "run_stats", "root", "sandbox", "sandbox_network", "sandbox_usage", "sandbox_reset",
            "self_check", "mcp_servers", "personas", "memory", "skills",
            "usage", "voice_stt", "voice_tts", "call_mode", "voice_services", "image_model", "video_model",
            "live_task_updates", "shizuku", "helper",
        )) {
            assertFalse("$id 不该无条件出现", id in none)
        }
        // 文件夹在手机操作里,所有版本都有
        assertTrue("device_directories" in none)
        val devOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.Developer)).map { it.id }
        assertTrue("developer" in devOnly && "run_stats" in devOnly && "root" !in devOnly)
        val modelOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.ModelSubPages)).map { it.id }
        assertTrue("usage" in modelOnly && "voice_tts" in modelOnly && "live_task_updates" !in modelOnly)
    }

    /** 13 种界面语言里,每个条目都按该语言的标题和同义词找得到;不靠英文关键词。 */
    @Test
    fun everyEntryIsFoundByItsLocalizedTitleInEveryLanguage() {
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val items = SettingsSearchIndex.resolve(entries) { texts.string(it, emptyArray()) }
            for (item in items) {
                assertTrue("$folder ${item.entry.id} 标题为空", item.title.isNotBlank())
                val hits = SettingsSearch.search(items, item.title)
                assertTrue("$folder: 搜「${item.title}」找不到 ${item.entry.id}", hits.any { it.item.entry.id == item.entry.id })
                for (alias in item.aliases) {
                    assertTrue("$folder ${item.entry.id} 同义词为空", alias.isNotBlank())
                    val aliasHits = SettingsSearch.search(items, alias)
                    assertTrue("$folder: 搜「$alias」找不到 ${item.entry.id}", aliasHits.any { it.item.entry.id == item.entry.id })
                }
            }
        }
    }

    @Test
    fun chineseUiMatchesChineseTitlesAndNotEnglishKeys() {
        val items = SettingsSearchIndex.resolve(entries) { ResFileTexts.chinese.string(it, emptyArray()) }
        assertEquals("plans", SettingsSearch.search(items, "定时").first().item.entry.id)
        assertEquals("proxy", SettingsSearch.search(items, "代理").first().item.entry.id)
        assertEquals("appearance", SettingsSearch.search(items, "深色").first().item.entry.id)
        // 每个任务的 Token 预算、显示任务费用不再是设置项
        assertTrue(entries.none { it.id == "task_token_budget" || it.id == "show_task_cost" })
        assertEquals("helper", SettingsSearch.search(items, "无线调试").first().item.entry.id)
        assertEquals("helper", SettingsSearch.search(items, "内置助手").first().item.entry.id)
        assertEquals("voice_tts", SettingsSearch.search(items, "朗读").first().item.entry.id)
        assertEquals("lock_screen_credential", SettingsSearch.search(items, "锁屏").first().item.entry.id)
        assertTrue(SettingsSearch.search(items, "锁屏").any { it.item.entry.id == "lock_screen_tasks" })
        assertTrue(SettingsSearch.search(items, "Scheduled").isEmpty())
        // 子页带着它在哪:沙盒在「高级 › 运行环境」下面
        val sandbox = items.single { it.entry.id == "sandbox" }
        assertTrue(sandbox.path.startsWith(ResFileTexts.chinese.strings.getValue("settings_advanced")))
    }

    /** 自主模式、操作节奏搜到后打开手机操作并定位;口袋模式不再是设置,搜不到。 */
    @Test
    fun workItemsLiveInPhoneOpsAndModels() {
        for (key in listOf(SettingsFocusKey.AUTONOMOUS, SettingsFocusKey.OPERATING_PACE)) {
            val e = entries.single { it.id == key }
            assertEquals(key, SettingsDestination.Page(SettingsPage.PhoneOps, key), e.destination)
        }
        assertTrue(entries.none { it.id == "pocket_guard" })
    }

    /** 系统权限搜到后都落到权限页那一行,不再落到手机操作、各功能页。 */
    @Test
    fun permissionsLiveInPermissionsPage() {
        for (key in listOf(
            SettingsFocusKey.ACCESSIBILITY, SettingsFocusKey.PERM_NOTIFICATIONS, SettingsFocusKey.SCREEN_OFF_BATTERY,
            SettingsFocusKey.SCREEN_OFF_ALARM, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, SettingsFocusKey.PERM_PHONE, SettingsFocusKey.PERM_CONTACTS,
        )) assertEquals(key, SettingsDestination.Page(SettingsPage.Permissions, key), entries.single { it.id == key }.destination)
    }

    /** 侧栏格子里的功能不在设置里;搜索照样找得到,位置写「侧栏」,不写一个设置里找不到的分组。 */
    @Test
    fun sidebarFeaturesAreFoundUnderTheSidebar() {
        val sidebar = listOf("plans", "miniapps", "files", "recommendations")
        for (id in sidebar) {
            val e = entries.single { it.id == id }
            assertEquals(id, com.wangzan101.mika.R.string.settings_path_sidebar, e.path.first())
        }
        assertTrue(entries.filter { it.id !in sidebar }.none { it.path.firstOrNull() == com.wangzan101.mika.R.string.settings_path_sidebar })
    }

    /** 首页不写组名,搜索路径也不写:路径里只有上级页(模型、高级、手机操作……)或「侧栏」。 */
    @Test
    fun pathsNeverNameHomeGroups() {
        val groupNames = setOf("能力", "远程", "偏好", "系统", "数据与隐私")
        for (e in entries) for (id in e.path) {
            val text = ResFileTexts.chinese.string(id, emptyArray())
            assertFalse("${e.id}: $text", text in groupNames)
        }
    }

    private companion object {
        val LANGUAGES = listOf(
            "values" to Locale.ENGLISH,
            "values-zh" to Locale.SIMPLIFIED_CHINESE,
            "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
            "values-ja" to Locale.JAPANESE,
            "values-ko" to Locale.KOREAN,
            "values-es" to Locale("es"),
            "values-pt" to Locale("pt"),
            "values-ru" to Locale("ru"),
            "values-tr" to Locale("tr"),
            "values-vi" to Locale("vi"),
            "values-in" to Locale("in"),
            "values-ar" to Locale("ar"),
            "values-fa" to Locale("fa"),
        )
    }
}
