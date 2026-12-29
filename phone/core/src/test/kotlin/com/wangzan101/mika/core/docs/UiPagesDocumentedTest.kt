package com.wangzan101.mika.core.docs

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 用户能打开的页面,docs/dev 下总要有一处写到它:界面里的页面是 `Route` 的枚举项(`app/ui/Navigation.kt`),
 * 自成一个窗口的页面是清单里登记的 activity(`AndroidManifest.xml`,activity-alias 只是同一页的别名,不算)。
 *
 * [DocsConsistencyTest] 查的是「文档提到的东西在不在」,这条反过来:代码里有的页面,文档写没写。
 * 加了一页却没写进文档时这里失败,写一句到 docs/dev/ui.md(或这一页该归的那份文档)即可。
 * 文档里用别的说法指它(`Route.Plans` 写成「定时任务」)时登记进 [NAMED];不给人看的入口(只转个手就结束、不画界面)登记进 [NOT_A_PAGE]。
 * 两张表里的页面在代码里没了也会失败,免得表越攒越旧。
 */
class UiPagesDocumentedTest {
    private val root = File("..").canonicalFile

    /** docs/dev 下所有文档连起来的正文;页面写在哪一份由各自的归属决定(界面在 ui.md,网页接管这类在 capabilities.md)。 */
    private val docs by lazy {
        File(root, "docs/dev").listFiles()?.filter { it.extension == "md" }.orEmpty().joinToString("\n") { it.readText() }
    }

    /** 界面里的页面:`enum class Route { Chat, Settings, … }`。 */
    private val routes by lazy {
        val text = File(root, "app/src/main/java/com/wangzan101/mika/ui/Navigation.kt").readText()
        ENUM.find(text)?.groupValues?.get(1).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** 自成一个窗口的页面:清单里的 `<activity android:name=".ui.terminal.TerminalActivity">`,取最后一段类名。 */
    private val activities by lazy {
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        ACTIVITY.findAll(manifest).map { it.groupValues[1].substringAfterLast('.') }.toList()
    }

    private val pages by lazy { routes + activities }

    @Test fun pagesAreFound() {
        assertTrue("没读到 Route 枚举(`app/ui/Navigation.kt` 改了写法?)", routes.size >= 20)
        assertTrue("没读到清单里的 activity", activities.size >= 5)
        assertTrue("没读到 docs/dev 下的文档", docs.length > 10_000)
    }

    @Test fun everyPageIsWrittenDownInTheDevDocs() {
        val missing = pages.filter { it !in NOT_A_PAGE }.filterNot { page ->
            page in docs || NAMED[page]?.let { it in docs } == true
        }
        assertTrue(
            "这些页面 docs/dev 里一个字都没写(写一句到 ui.md 或它该归的那份文档;文档里用别的说法指它就登记进 NAMED):\n" +
                missing.joinToString("\n") { "  $it" },
            missing.isEmpty(),
        )
    }

    @Test fun theTablesDoNotOutliveTheirPages() {
        val gone = (NAMED.keys + NOT_A_PAGE) - pages.toSet()
        assertTrue("NAMED / NOT_A_PAGE 里这些页面代码里已经没有了,删掉这几行:\n" + gone.joinToString("\n") { "  $it" }, gone.isEmpty())
    }

    @Test fun everyRegisteredWordingIsActuallyInTheDocs() {
        // 登记了说法却没人写,等于这一页还是没文档
        val unwritten = NAMED.filterValues { it !in docs }
        assertTrue("NAMED 里这些说法 docs/dev 里找不到:\n" + unwritten.entries.joinToString("\n") { "  ${it.key} → ${it.value}" }, unwritten.isEmpty())
    }

    private companion object {
        private val ENUM = Regex("""enum class Route \{([^}]*)}""")

        /** activity-alias 写的是同一个页面的另一个名字(`<activity-alias` 不匹配这里的 `<activity` 加空白)。 */
        private val ACTIVITY = Regex("""<activity\s[^>]*?android:name="\.([\w.]+)"""", RegexOption.DOT_MATCHES_ALL)

        /** 文档里不写类名、用这个说法指它的页面。 */
        private val NAMED = mapOf(
            "ComputerSetup" to "CrossDeviceSetupScreen",
            "RealtimeVoice" to "实时语音",
            "MiniAppImportActivity" to "小应用",
            "MikaAssistActivity" to "默认数字助理",
        )

        /** 不画界面的入口:转个手就结束,没有可写的页面。 */
        private val NOT_A_PAGE = setOf(
            // 通知的 PendingIntent 落点,收下就结束
            "SelfNotificationActivity",
        )
    }
}
