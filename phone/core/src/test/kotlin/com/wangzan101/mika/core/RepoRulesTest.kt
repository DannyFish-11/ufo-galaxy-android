package com.wangzan101.mika.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 仓库规则里能机械检查的部分（原先写在 CLAUDE.md、CONTRIBUTING 里的文字）。失败信息说明规则本身和怎么改。
 * 存量例外冻结在各条的 baseline 里：只拦新增，不要求一次改完旧的。
 * 工作目录是 core/，仓库根是上一级。
 */
class RepoRulesTest {
    private val root = File("..").canonicalFile
    private val app = File(root, "app/src/main/java/com/wangzan101/mika")
    private val core = File(root, "core/src/main/kotlin/com/wangzan101/mika/core")

    private fun rel(f: File) = f.relativeTo(root).invariantSeparatorsPath
    private fun kt(dir: File) = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
    private fun resource(name: String) = File(root, "core/src/test/resources/repo-rules/$name").readLines().filter { it.isNotBlank() }.toSet()

    /** 整行注释不算代码。 */
    private fun codeLines(f: File) = f.readLines().withIndex().filterNot { (_, l) ->
        val t = l.trim(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
    }

    @Test fun sourcesAreFound() {
        assertTrue("找不到源码目录（工作目录应为 core/）", app.isDirectory && core.isDirectory)
    }

    // ── 目录 ──

    /** 仓库根：交付给用户的配套程序放 companions/，开发脚本放 tools/，设计稿放 docs/design/。新的顶层目录或文件要先想清楚归哪。 */
    @Test fun repoRootHoldsOnlyKnownEntries() {
        val allowed = setOf(
            ".gitattributes", ".github", ".gitignore", "LICENSE", "NOTICE", "README.en.md", "README.md",
            "app", "build.gradle.kts", "companions", "core", "docs", "eval", "gradle", "gradle.properties",
            "gradlew", "gradlew.bat", "licenses", "openspec", "plugins", "settings.gradle.kts", "tools",
        )
        val tracked = gitFiles() ?: return
        val bad = tracked.map { it.substringBefore('/') }.toSet() - allowed
        assertTrue("仓库根出现了新条目 $bad：配套程序放 companions/，开发脚本放 tools/，设计稿、计划、原型放 docs/design/", bad.isEmpty())
    }

    @Test fun designDocsUseKnownFolders() {
        val allowed = setOf("specs", "plans", "prototypes", "acceptance")
        val tracked = gitFiles() ?: return
        val bad = tracked.filter { it.startsWith("docs/design/") }.map { it.removePrefix("docs/design/") }
            .filter { '/' !in it || it.substringBefore('/') !in allowed }
        assertTrue("docs/design/ 下只用 specs、plans、prototypes、acceptance 四个目录：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** 页面（@Composable 的 XxxScreen）放在所属功能包的 ui/ 子包里，不放功能包根目录，也不平铺在全局 ui/ 根目录。 */
    @Test fun pagesLiveInFeatureUiPackages() {
        val baseline = setOf(
            "capsule/CapsuleCardParts.kt",
            "proactive/ProactiveLearnScreen.kt",
            "proactive/ProactiveScreen.kt",
        )
        val page = Regex("""fun\s+[A-Z]\w*Screen\s*\(""")
        val bad = kt(app).filter { f ->
            val r = f.relativeTo(app).invariantSeparatorsPath
            r !in baseline && "@Composable" in f.readText() && codeLines(f).any { page.containsMatchIn(it.value) } &&
                !(r.contains("/ui/") || r.startsWith("ui/") && r.count { it == '/' } >= 2)
        }.map { it.relativeTo(app).invariantSeparatorsPath }.toList()
        assertTrue("页面要放进所属功能包的 ui/ 子包（如 settings/ui/、chat/ui/）；全局 ui/ 根目录只放共用的东西：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** core 新代码先放进已有的组，不随手新开只有一两个文件的顶层包。 */
    @Test fun coreHasNoTinyTopLevelPackages() {
        val baseline = setOf("capability", "personal")
        val bad = core.listFiles()!!.filter { it.isDirectory && it.name !in baseline }
            .map { it.name to kt(it).count() }.filter { it.second < 3 }
        assertTrue("core 新开的顶层包文件太少 $bad：先放进已有的组（agent、run、tool、cap、screen、safety、learn、model、device……）", bad.isEmpty())
    }

    // ── 模型输出 ──

    /**
     * 模型起的名字(对话标题、任务名)过 ModelName.accept:超长就不收、退回用户原话,不截一段凑数。
     * 起因:轻量模型回答了那句话(「抱歉，我无法……」),被截到 16 字存成标题,任务卡上一直挂着半句回答。
     * 这里拦的是:存标题(setTitle / rename)、读模型给的 title / name 参数的同一行里用 .take( 截短。
     */
    @Test fun modelNamesAreNotCutToFit() {
        val namedHere = Regex("""(setTitle|rename)\(|(arg|scalar|str|string)\("(title|name)"\)""")
        val bad = (kt(app) + kt(core)).flatMap { f ->
            codeLines(f).filter { (_, l) -> namedHere.containsMatchIn(l) && ".take(" in l }.map { (i, _) -> "${rel(f)}:${i + 1}" }
        }.toList()
        assertTrue("模型起的名字被截短 $bad:改用 ModelName.accept(超长不收),不收时退回用户原话或不记;见 docs/dev/architecture.md「模型给的名字」", bad.isEmpty())
    }

    // ── 界面 ──

    /**
     * 弹窗、底部面板、输入框、按钮用 ui/components/ 里的统一组件(MikaDialog、MikaSheet / ActionSheet、MikaTextField、MikaButton),
     * 不在页面里直接用 Material 的原件:原件带着 Material 默认的圆角、底色、描边,页面之间就对不上了。
     * 统一组件自己用原件实现,所以 ui/components/ 不查。
     */
    @Test fun pagesUseMikaComponents() {
        val baseline = setOf(
            // 拨号盘的圆形按键,MikaButton 没有这种形状
            "calls/ui/CallDialPad.kt",
        )
        val raw = Regex("""(?<![\w.])(AlertDialog|ModalBottomSheet|OutlinedTextField|TextField|OutlinedButton|Button|FilledTonalButton|ElevatedButton)\(""")
        val bad = kt(app).filter { f ->
            val r = f.relativeTo(app).invariantSeparatorsPath
            !r.startsWith("ui/components/") && r !in baseline && "import androidx.compose.material3." in f.readText()
        }.flatMap { f ->
            codeLines(f).filter { raw.containsMatchIn(it.value) }.map { "${it.index + 1}".let { n -> "${f.relativeTo(app).invariantSeparatorsPath}:$n" } }
        }.toList()
        assertTrue(
            "页面直接用了 Material 原件,改用 ui/components/ 的统一组件:AlertDialog → MikaDialog,ModalBottomSheet → MikaSheet(选项列表用 ActionSheet)," +
                "OutlinedTextField / TextField → MikaTextField,Button / OutlinedButton → MikaButton:\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    // ── 清单组件 ──

    /** 系统里存着清单组件的全名（无障碍服务、磁贴、通知监听……），改名或挪包会让用户已开的授权失效。 */
    @Test fun manifestComponentsKeepTheirNames() {
        val golden = resource("manifest-components.txt")
        val now = manifestComponents()
        val gone = golden - now
        val added = now - golden
        assertTrue("清单组件不改包名、不改类名（系统里存着全名）。不见了：\n" + gone.joinToString("\n"), gone.isEmpty())
        assertTrue("新登记的清单组件，把这几行加进 core/src/test/resources/repo-rules/manifest-components.txt，以后就受保护：\n" +
            added.joinToString("\n"), added.isEmpty())
    }

    private fun manifestComponents(): Set<String> {
        val ns = Regex("""namespace\s*=\s*"([^"]+)"""").find(File(root, "app/build.gradle.kts").readText())!!.groupValues[1]
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(root, "app/src/main/AndroidManifest.xml"))
        val android = "http://schemas.android.com/apk/res/android"
        return listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { i ->
                val name = (nodes.item(i) as org.w3c.dom.Element).getAttributeNS(android, "name")
                "$tag\t" + if (name.startsWith(".")) ns + name else name
            }
        }.toSet()
    }

    // ── 品牌适配 ──

    /** 按品牌适配统一经过 core/device/DeviceProfile 认厂商族，认不出走通用做法；别处不再各自维护品牌名单。 */
    @Test fun vendorNamesOnlyInDeviceProfile() {
        val brand = Regex(""""(?i)(xiaomi|redmi|poco|oppo|oneplus|realme|vivo|iqoo|honor|huawei|samsung|nubia|redmagic|meizu|zte|motorola|lenovo|asus|tecno|infinix|transsion|hyperos|miui|coloros|oxygenos|magicos|originos|funtouch|harmonyos|emui|one ?ui|flyme)"""")
        val home = File(core, "device/DeviceProfile.kt").canonicalFile
        val bad = (kt(app) + kt(core)).filter { it.canonicalFile != home }.flatMap { f ->
            codeLines(f).filter { brand.containsMatchIn(it.value) }.map { "${rel(f)}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertTrue("品牌名单只写在 core/device/DeviceProfile.kt（VendorFamily / SystemSkin），各处按 DeviceProfile 查，并留通用做法：\n" +
            bad.joinToString("\n"), bad.isEmpty())
    }

    /**
     * 认厂商只经设备档案入口：App 进程里用 `DeviceProfiles.family` / `DeviceProfiles.current`，不再各自读 Build 字段、各传一部分
     * （少传 PRODUCT 时官方模拟器会被认错）。shell 进程没有 App 上下文，`ShellCallAudio` 直接读三个字段交给 core；
     * 诊断信息（设备信息、诊断包、自检、手机数据）只把厂商写进报告，不做判断。
     */
    @Test fun vendorBuildFieldsOnlyReadThroughDeviceProfiles() {
        val read = Regex("""\bBuild\.(MANUFACTURER|BRAND)\b""")
        val allowed = setOf(
            "device/DeviceProfiles.kt", "cap/phone/shell/ShellCallAudio.kt",
            "ui/MainActivity.kt", "about/DiagnosticsCollector.kt", "selfcheck/AndroidSelfCheck.kt", "cap/phonedata/DeviceData.kt",
        ).map { File(app, it).canonicalFile }.toSet()
        val bad = (kt(app) + kt(core)).filter { it.canonicalFile !in allowed }.flatMap { f ->
            codeLines(f).filter { read.containsMatchIn(it.value) }.map { "${rel(f)}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertTrue("Build.MANUFACTURER / Build.BRAND 只在设备档案入口（app/.../device/DeviceProfiles.kt）、shell 进程（ShellCallAudio）和诊断信息里读；" +
            "按厂商分别处理改用 DeviceProfiles.family（只认厂商族）或 DeviceProfiles.current（带系统皮肤），测试时把 VendorFamily / DeviceProfile 当参数传进去：\n" +
            bad.joinToString("\n"), bad.isEmpty())
    }

    // ── 模型服务商 ──

    /** 新增服务商要先审：主流可信、用户真有需求、不是借项目曝光引流；小众服务商和三方中转、聚合平台不收。 */
    @Test fun providerPresetsAreReviewed() {
        val golden = resource("providers.txt")
        val src = File(app, "settings/ProviderPresets.kt").readText()
        val now = Regex("""ProviderPreset\(\s*"([^"]+)"\s*,\s*ProviderConfig\.Kind\.\w+\s*,\s*"([^"]+)"""")
            .findAll(src).map { "${it.groupValues[1]}\t${it.groupValues[2]}" }.toSet()
        assertTrue("找不到服务商预设，ProviderPresets.kt 的写法变了，同步改这条测试", now.size > 5)
        val added = now - golden
        val gone = golden - now
        assertTrue("新增服务商 $added：先按审查要求过一遍（主流可信、用户真有需求、不是引流），通过后把这几行加进 " +
            "core/src/test/resources/repo-rules/providers.txt", added.isEmpty())
        assertTrue("服务商预设去掉了 $gone：确认后从 providers.txt 里删掉对应行", gone.isEmpty())
    }

    // ── 第三方署名 ──

    /** 文件头写明来自外部项目的源文件，必须在 licenses/THIRD_PARTY_NOTICES.md 里登记（写出完整路径或所在目录）。 */
    @Test fun adaptedFilesAreListedInNotices() {
        val notices = File(root, "licenses/THIRD_PARTY_NOTICES.md").readText()
        val listed = Regex("`([^`\\s]+)`").findAll(notices).map { it.groupValues[1] }.filter { '/' in it }.toList()
        val origin = Regex("""(?i)(copyright(?!.*mika authors)|(adapted|ported|derived|copied) from|\bportions\b|仿照|移植自|源自)""")
        val comment = Regex("""^\s*(\*|//|#|/\*)""")
        val exts = setOf("kt", "java", "py", "go", "c", "h", "cpp", "js", "ts", "sh", "rs")
        val bad = listOf("app/src", "core/src/main", "companions", "tools", "plugins").map { File(root, it) }.filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().onEnter { it.name != "build" && it.name != "node_modules" }.filter { it.isFile && it.extension in exts }.toList() }
            .filter { f -> f.useLines { ls -> ls.take(25).any { comment.containsMatchIn(it) && origin.containsMatchIn(it) } } }
            .map { rel(it) }
            .filter { path -> listed.none { l -> path == l || (l.endsWith("/") && path.startsWith(l)) } }
        assertTrue("这些文件的文件头写了外部出处，但 licenses/THIRD_PARTY_NOTICES.md 没登记（写完整路径）：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun noticesPointAtRealFiles() {
        val notices = File(root, "licenses/THIRD_PARTY_NOTICES.md").readText()
        val roots = listOf("app/", "core/", "companions/", "tools/", "plugins/", "licenses/", "docs/")
        val bad = Regex("`([^`\\s]+)`").findAll(notices).map { it.groupValues[1] }
            .filter { p -> roots.any { p.startsWith(it) } }.filterNot { File(root, it).exists() }.toList()
        assertTrue("THIRD_PARTY_NOTICES.md 里的路径不存在（文件挪过？）：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** 受 git 管的文件；没有 git（比如源码包）时跳过目录类检查。 */
    private fun gitFiles(): List<String>? = runCatching {
        val p = ProcessBuilder("git", "ls-files").directory(root).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        if (p.waitFor() == 0) out else null
    }.getOrNull()
}
