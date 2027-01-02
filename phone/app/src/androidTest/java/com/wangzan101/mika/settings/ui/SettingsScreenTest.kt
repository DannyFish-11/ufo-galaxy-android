package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.device.shell.HelperRestart
import com.wangzan101.mika.ChineseUi
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import com.wangzan101.mika.core.search.WebSearchProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.capsule.CapsuleMode
import com.wangzan101.mika.core.agent.SpeedFlags
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.ShizukuPlatformState
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.settings.WebSearchConfig
import com.wangzan101.mika.task.ParallelCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import org.junit.runner.RunWith
import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.capsule.ui.CapsuleScreen
import com.wangzan101.mika.ui.awaitOne
import com.wangzan101.mika.ui.clickInDialog

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    private fun home(
        status: SystemStatus = ready,
        mainModel: String? = "DeepSeek",
        onProblem: (Problem) -> Unit = {},
        opened: MutableList<String> = mutableListOf(),
    ) {
        compose.setContent {
            SettingsContent(
                status = status, androidRelease = "14", mainModel = mainModel, onBack = {}, onProblem = onProblem,
                onOpenModels = { opened += "models" }, onOpenPhoneOps = { opened += "phone" },
                onOpenMessagingChannels = { opened += "messaging" }, onOpenProactive = { opened += "proactive" },
                capsuleMode = CapsuleMode.DuringTasks, onOpenCapsule = { opened += "capsule" },
                onOpenLanguage = { opened += "language" },
                computerAccess = false, onOpenComputerAccess = { opened += "computer" },
                mcpServersCount = 0, onOpenMcpServers = { opened += "mcp" },
                memorySummary = com.wangzan101.mika.memory.ui.MemorySummary(memories = 12, skills = 3),
                onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" },
                onOpenAdvanced = { opened += "advanced" },
                versionName = "0.1.0", onOpenAbout = { opened += "about" },
            )
        }
    }

    /** 页面是一整列滚动内容:先把这一行滚进视口再断言或点击。 */
    private fun scrollTo(text: String) {
        compose.awaitOne(text).performScrollTo()
        compose.waitForIdle()
    }

    /** 首页的行:组名和行名可能同字(「模型」),行总在组名下面,取最后一个。 */
    private fun homeRow(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo()

    @Test
    fun homeShowsGroupsStatusAndValues() {
        home()
        // 一切正常时顶上不放状态卡
        compose.onNodeWithTag("settings-status").assertDoesNotExist()
        // 首页不写组名(「模型」只剩那一行本身),也没有自动归档和保存操作截图
        compose.onAllNodesWithText("模型").assertCountEquals(1)
        for (gone in listOf("能力", "远程", "偏好", "系统", "数据与隐私", "自动归档对话", "保存操作截图")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        // 首页只显示模型、手机操作、权限和版本等常用状态;通知开没开在权限页
        for (v in listOf("DeepSeek", "可用", "0.1.0")) {
            scrollTo(v)
            compose.onNodeWithText(v).assertIsDisplayed()
        }
    }

    @Test
    fun homeOmitsStaticEntrySubtitles() {
        compose.setContent {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                onOpenMessagingChannels = {}, onOpenProactive = {},
                capsuleMode = CapsuleMode.Always, onOpenCapsule = {},
                onOpenBackup = {}, onOpenPersonas = {}, onOpenAdvanced = {},
                versionName = "0.1.0", onOpenAbout = {},
            )
        }
        val staticCopy = listOf(
            "模型已配置 · 手机操作可用",
            "模型、服务商与 Token 用量",
            "实时语音 · 运营商电话",
            "在微信里给 Galaxy 安排任务",
            "读取所选 App 的通知",
            "自主模式、操作节奏、步数上限与声音",
            "用别的 App 时，在屏幕上看任务进展",
            "选择 Galaxy 和你说话的方式",
            "什么时候弹出、去系统里改",
            "把个人助手设为 Galaxy 首屏",
            "记忆、技能、操作路线与网站登录",
            "把全部数据导出成一个 ZIP 文件，或从 ZIP 恢复",
            "管理常用任务的名称和内容",
            "按应用设置禁用和屏幕分享许可",
            "默认关闭 · 本机可信配置",
            "扩展、网络、运行环境与维护",
        )
        for (text in staticCopy) compose.onAllNodesWithText(text).assertCountEquals(0)
        for (value in listOf("DeepSeek", "可用", "0.1.0")) {
            scrollTo(value)
            compose.onNodeWithText(value).assertIsDisplayed()
        }
    }

    @Test
    fun homeRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        home(opened = opened)
        // 首页:能力、远程、偏好、系统;定时任务、文件这些打开来做事的在侧栏
        // 技能在「能力」末尾(MCP 服务器后面),记忆在「偏好」里人格下面;连接电脑在「远程」里接在消息渠道后面;通知在权限页,首页没有这一行
        for (t in listOf("模型", "手机操作", "读取通知", "MCP 服务器", "技能", "消息渠道", "连接电脑", "悬浮胶囊", "语言与外观", "记忆", "高级", "关于 Galaxy")) {
            homeRow(t).performClick()
        }
        assertEquals(listOf("models", "phone", "proactive", "mcp", "skills", "messaging", "computer", "capsule", "language", "memory", "advanced", "about"), opened)
        compose.onAllNodesWithTag("settings-notifications").assertCountEquals(0)
        // 技能写有几个,记忆写有几条
        compose.onNodeWithText("3 个").assertExists()
        compose.onNodeWithText("12 条").assertExists()
        // 应用访问在手机操作页里,首页不再单列
        for (t in listOf("定时任务", "文件", "小应用", "记忆与技能", "常用任务", "应用访问", "任务运行")) compose.onAllNodesWithText(t).assertCountEquals(0)
    }

    /** 高级只留两组:扩展(插件、运行环境)和其他(网络代理、开发者选项),各行打开原来的子页;兼容性自检和脚本建定时任务不在这里。 */
    @Test
    fun advancedRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        compose.setContent {
            AdvancedSettingsContent(
                onBack = {}, proxy = "", onOpenProxy = { opened += "proxy" },
                sandbox = SandboxStatus.Ready(network = false), onOpenSandbox = { opened += "sandbox" },
                pluginsCount = 0, onOpenPlugins = { opened += "plugins" },
                showDeveloper = true, onOpenDeveloper = { opened += "dev" },
            )
        }
        for (t in listOf("恢复与修复", "环境变量", "网页搜索", "手机目录", "兼容性自检", "允许脚本创建定时任务")) compose.onAllNodesWithText(t).assertCountEquals(0)
        for (t in listOf("插件", "运行环境", "网络代理", "开发者选项")) {
            scrollTo(t)
            compose.onNodeWithText(t).performClick()
        }
        assertEquals(listOf("plugins", "sandbox", "proxy", "dev"), opened)
    }

    /** 发布版的高级与其他里没有开发者选项。 */
    @Test
    fun developerRowHiddenInRelease() {
        compose.setContent { AdvancedSettingsContent(onBack = {}, showDeveloper = false) }
        compose.onAllNodesWithText("开发者选项").assertCountEquals(0)
    }

    /** 有问题时状态卡变成提示,按钮把问题交给 onProblem。 */
    @Test
    fun statusCardTurnsIntoFixPrompt() {
        val clicked = mutableListOf<Problem>()
        home(
            SystemStatus(34, BuiltinShellStatus.WirelessDebuggingOff, AccessibilityState.On, notificationsAllowed = true),
            onProblem = { clicked += it },
        )
        compose.onNodeWithText("无线调试关着").assertIsDisplayed()
        compose.onAllNodesWithText("一切就绪").assertCountEquals(0)
        compose.onNodeWithText("需要处理").assertIsDisplayed()
        compose.awaitOne("去打开").performClick()
        assertEquals(listOf<Problem>(Problem.PhoneHelper(BuiltinShellStatus.WirelessDebuggingOff)), clicked)
    }

    @Test
    fun noModelAndOldSystem() {
        home(SystemStatus(30, BuiltinShellStatus.Running, AccessibilityState.EnabledNotRunning, notificationsAllowed = false), mainModel = null)
        compose.onNodeWithText("手机操作不可用").assertIsDisplayed()
        compose.onNodeWithText("未设置").assertIsDisplayed()
        compose.onNodeWithText("不支持").assertIsDisplayed()
    }

    /** 「自主模式」在手机操作的「做事时」里;点开关或整行都切换(默认开由 ApprovalStore 管,这里只看行和开关)。 */
    @Test
    fun autonomousSwitchToggles() {
        val toggled = mutableListOf<Boolean>()
        var on by mutableStateOf(true)
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, autonomous = on, onAutonomous = { toggled += it; on = it })
        }
        val title = "自主模式"
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-autonomous").assertIsOn().performClick()
        compose.onNodeWithTag("work-autonomous").assertIsOff()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithTag("work-autonomous").assertIsOn()
        assertEquals(listOf(false, true), toggled)
    }

    /** 手机操作 › 做事时的操作节奏:一行,右边写全局档位,点了打开操作节奏页。 */
    @Test
    fun operatingPaceIsOneRowOpeningItsPage() {
        var opened = 0
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, operatingPace = OperatingPace.HUMAN, onOpenPace = { opened++ })
        }
        compose.onNodeWithText("做事时").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("像人").assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performClick()
        assertEquals(1, opened)
    }

    /** 首页「悬浮胶囊」一行写着当前的选择。 */
    @Test
    fun capsuleRowShowsCurrentChoice() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "m", onBack = {}, onProblem = {}, onOpenModels = {}, capsuleMode = CapsuleMode.Always)
        }
        compose.awaitOne("一直显示").assertIsDisplayed()
    }

    /** 悬浮胶囊子页三选一,选了回调新值;关掉后样式设置收起来。 */
    @Test
    fun capsulePageOffersThreeChoices() {
        var mode by mutableStateOf(CapsuleMode.DuringTasks)
        val picked = mutableListOf<CapsuleMode>()
        compose.setContent { CapsuleScreen(mode, onMode = { picked += it; mode = it }, onBack = {}) }
        compose.awaitOne("有任务时显示").assertIsDisplayed()
        compose.onNodeWithText("关闭").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("贴边自动隐藏").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("全屏时隐藏胶囊").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("允许添加到快捷设置").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("几秒没碰后的显示程度", substring = true).assertDoesNotExist()
        compose.onNodeWithText("前台应用铺满屏幕", substring = true).assertDoesNotExist()
        // 脚注在三个选项下面,矮屏或大字号时要滚一下才看得到
        compose.onNodeWithText("胶囊不见了", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("一直显示").performScrollTo().performClick()
        compose.onNodeWithText("关闭").performScrollTo().performClick()
        assertEquals(listOf(CapsuleMode.Always, CapsuleMode.Off), picked)
        // 关着时样式和行为设置都收起来,只留「不用胶囊也能叫出 Mika」
        compose.onNodeWithText("贴边自动隐藏").assertDoesNotExist()
        compose.onNodeWithTag("capsule-idle-opacity").assertDoesNotExist()
        compose.onNodeWithText("不用胶囊也能叫出 Galaxy").performScrollTo().assertIsDisplayed()
    }

    /** 开发者选项:实验一组只有直接打开页面(有看图模型时加看图定位),已转正的提速和装入样板都不在了。 */
    @Test
    fun developerOptionsKeepsOnlyUnsettledSwitches() {
        val changed = mutableListOf<SpeedFlags>()
        var flags by mutableStateOf(SpeedFlags.OFF)
        compose.setContent {
            DeveloperOptionsScreen(
                flags, onSpeed = { flags = it; changed += it }, onBack = {},
                grounding = GroundingSetting("qwen-vl", verified = false), onMiniAppSelfTest = { emptyList() },
            )
        }
        compose.onNodeWithText("实验").assertIsDisplayed()
        compose.onNodeWithText("看图定位已验证").assertIsDisplayed()
        for (gone in listOf("速度", "先读元素，必要时看图", "操作后带回屏幕变化", "有把握时连做几步", "简单步骤交给轻量模型",
            "照着上次的做法做", "新屏幕元素表格", "装入样板小应用")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        compose.onNodeWithText("直接打开要去的页面").performClick()
        assertEquals(listOf(SpeedFlags(deepLinks = true)), changed)
        scrollTo("小应用库自检")
        compose.onNodeWithText("小应用库自检").assertIsDisplayed()
    }

    /** 「看图定位已验证」挪到开发者选项:有看图模型才出现,点了切换。 */
    @Test
    fun groundingSwitchShowsOnlyWithVisionModel() {
        val toggled = mutableListOf<Boolean>()
        var grounding by mutableStateOf<GroundingSetting?>(null)
        compose.setContent {
            DeveloperOptionsScreen(SpeedFlags.OFF, onSpeed = {}, onBack = {}, grounding = grounding, onGrounding = { toggled += it })
        }
        compose.onNodeWithText(GroundingCopy.TITLE).assertDoesNotExist()
        grounding = GroundingSetting("qwen-vl-max", verified = false)
        scrollTo(GroundingCopy.TITLE)
        compose.onNodeWithText(GroundingCopy.TITLE).performClick()
        assertEquals(listOf(true), toggled)
    }

    private class Calls { var reset = 0; val network = mutableListOf<Boolean>() }

    private fun advanced(status: SandboxStatus, network: Boolean = false, isolationIssue: Boolean = false): Calls {
        val c = Calls()
        compose.setContent {
            Column {
                AdvancedSection(
                    status = status, networkAllowed = network, isolationIssue = isolationIssue,
                    onNetworkChange = { c.network += it }, onReset = { c.reset++ },
                )
            }
        }
        return c
    }

    @Test
    fun unsupportedHidesAdvanced() {
        advanced(SandboxStatus.Unsupported("此设备不支持（需要 arm64）"))
        compose.onAllNodesWithText(SandboxCopy.NETWORK_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("重置运行环境").assertCountEquals(0)
    }

    @Test
    fun advancedHasNoInstallOrSandboxWording() {
        advanced(SandboxStatus.NotInstalled)
        compose.onNodeWithText(SandboxCopy.NETWORK_TITLE).assertIsDisplayed()
        compose.onNodeWithText("重置运行环境").assertIsDisplayed()
        for (t in listOf("沙箱", "安装沙箱", "软件源", "清空工作区")) compose.onAllNodesWithText(t, substring = true).assertCountEquals(0)
    }

    @Test
    fun resetAsksFirst() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithText("重置运行环境").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText(SandboxCopy.RESET_BODY).assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText("重置运行环境").performClick()
        compose.onNodeWithText("重置").performClick()
        assertEquals(1, c.reset)
    }

    @Test
    fun isolationIssueShown() {
        advanced(SandboxStatus.Ready(network = true), network = true, isolationIssue = true)
        compose.onNodeWithText(SandboxCopy.NETWORK_SUBTITLE).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.ISOLATION_UNAVAILABLE).assertIsDisplayed()
    }

    @Test
    fun networkToggleReportsChange() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithTag("sandbox-network").performClick()
        assertTrue(c.network == listOf(true))
    }

    /** 已用空间:每个对话的工作区一行,点了弹出能做的事;有任务在跑的写明不能清、没有清理;清理先确认,确认后才回调。 */
    @Test
    fun usageClearsAWorkspaceOnlyAfterConfirming() {
        val usage = com.wangzan101.mika.cap.sandbox.SandboxUsage(
            runtime = 300L shl 20, skills = 2L shl 20,
            workspaces = listOf(
                com.wangzan101.mika.cap.sandbox.WorkspaceUsage("c-a", "a", "查快递", 5L shl 20, busy = true),
                com.wangzan101.mika.cap.sandbox.WorkspaceUsage("c-b", "b", "整理表格", 1L shl 20, busy = false),
                com.wangzan101.mika.cap.sandbox.WorkspaceUsage("c-gone", null, null, 1024, busy = false),
            ),
        )
        val cleared = mutableListOf<String>()
        var all = 0
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AdvancedSection(
                    status = SandboxStatus.Ready(network = false), networkAllowed = false, isolationIssue = false,
                    onNetworkChange = {}, onReset = {}, usage = usage,
                    onClearWorkspace = { cleared += it.dirName }, onClearAll = { all++ },
                )
            }
        }
        compose.onNodeWithText(SandboxCopy.USAGE_TITLE).assertExists()
        compose.onNodeWithText("已删除的对话").assertExists()
        compose.onNodeWithText("这个对话有任务在跑，暂时不能清理").assertExists()
        compose.onNodeWithText("查快递").performScrollTo().performClick()
        compose.onAllNodesWithText(SandboxCopy.CLEAR).assertCountEquals(0)
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("整理表格").performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.clearBody(usage.workspaces[1])).assertIsDisplayed()
        assertEquals(emptyList<String>(), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(listOf("c-b"), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL).performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(1, all)
    }

    /** 手机操作:术语副标题、修复连接的目录说明删掉;系统版本没问题时不占一行。 */
    @Test
    fun phoneOpsOmitsRedundantSubtitles() {
        compose.setContent { PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}) }
        compose.onAllNodesWithText("读取和操作", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("换了手机设置", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("满足").assertCountEquals(0)
        compose.onAllNodesWithText("安卓 14").assertCountEquals(0)
    }

    /**
     * 手机操作页一页说完:状态卡、连接方式(连着时收成一行,点开就地展开;root 只在有时出现)、应用访问、页底一张卡;
     * 没有二级页,没有断开;无障碍等旧行都不再占行。
     */
    @Test
    fun phoneOpsShowsStatusConnectionSplashAndFolders() {
        var opened = 0
        var status by mutableStateOf(
            ready.copy(shizuku = ShizukuPlatformState(installed = false, running = false, permissionGranted = false), wirelessPaired = true),
        )
        compose.setContent {
            PhoneOpsScreen(
                status, "14", onProblem = { opened += 1000 }, onBack = {},
                onRepair = { opened++ }, usbCommand = "adb shell sh /x",
                onGrantShizuku = { opened += 100 }, onOpenShizukuGuide = { opened += 10 },
                splashSkip = true, onSplashSkip = {}, folders = listOf("Download"), onOpenFolders = { opened += 10000 },
                blockedApps = 2, onOpenAppAccess = { opened += 100000 },
                onOpenSelfCheck = { opened += 1000000 },
            )
        }
        compose.onNodeWithText("可以操作这台手机").assertIsDisplayed()
        for (gone in listOf("无障碍服务", "手机数据", "高级设置", "保持在线", "断开并收回授权", "已就绪")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
        // 连着时收成一行,写经哪条路;点开才有几条路,没 root 的手机不列 root
        compose.onAllNodesWithTag("phone-wireless").assertCountEquals(0)
        compose.onNodeWithTag("phone-connection").performScrollTo().performClick()
        compose.onNodeWithTag("phone-wireless").performScrollTo().performClick()
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        compose.onAllNodesWithTag("helper-start-root").assertCountEquals(0)
        compose.onNodeWithTag("helper-start-usb").performScrollTo().performClick()
        compose.onNodeWithText("adb shell sh /x").assertExists()
        compose.onNodeWithText("自动跳过开屏广告").performScrollTo().assertExists()
        // 文件夹访问在「做事时」一组(和应用访问一起),写选了几个
        compose.onNodeWithText("1 个").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-folders").performScrollTo().performClick()
        // 应用访问在「做事时」一组,写禁用了几个,点了打开应用访问页
        compose.onNodeWithText("已禁用 2 个").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-app-access").performScrollTo().performClick()
        // 页尾兼容性自检,点了打开自检页
        compose.onNodeWithTag("phone-self-check").performScrollTo().performClick()
        assertEquals(1110011, opened)
        // Shizuku 在跑没授权:点了去授权,不再有选启动方式的开关
        status = status.copy(shizuku = ShizukuPlatformState(installed = true, running = true, permissionGranted = false))
        compose.onNodeWithText("运行中 · 待授权", substring = true).assertExists()
        compose.onAllNodesWithTag("helper-start-prefer").assertCountEquals(0)
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        assertEquals(1110111, opened)
        // 无障碍没开:状态卡写问题
        status = ready.copy(accessibility = AccessibilityState.Off)
        compose.onAllNodesWithText("可以操作这台手机").assertCountEquals(0)
        compose.onNodeWithTag("phone-ops-status").performScrollTo().assertIsDisplayed()
    }

    /** 权限页列出干活要用的和功能用到时的权限,每项一行。 */
    @Test
    fun permissionsPageListsBothGroups() {
        compose.setContent { PermissionsScreen(ready, onBack = {}) }
        for (tag in listOf("perm-notifications", "perm-battery", "perm-exactalarm", "perm-notificationaccess", "perm-phone", "perm-contacts")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
    }

    /** 内置助手没连上时连接方式默认展开,有 root 的手机列出 root。 */
    @Test
    fun connectionOpensWhenHelperIsDown() {
        compose.setContent {
            PhoneOpsScreen(ready.copy(builtinShell = BuiltinShellStatus.WirelessDebuggingOff), "14", onProblem = {}, onBack = {}, rootPresent = true)
        }
        compose.onNodeWithTag("phone-wireless").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("helper-start-root").performScrollTo().assertIsDisplayed()
    }

    /**
     * 「做事时」只有应用访问和操作节奏:自主模式去掉(付款一律先问),口袋模式一直开着、只在下面说一句;
     * 亮屏、静音、并行、步数这些照旧不放出来;安卓 12 以下手机操作用不了,「做事时」整组不显示。
     */
    @Test
    fun workRowsLiveInPhoneOps() {
        var status by mutableStateOf(ready)
        compose.setContent {
            PhoneOpsScreen(status, "14", onProblem = {}, onBack = {}, blockedApps = 0, operatingPace = OperatingPace.FAST, pocketAvailable = true)
        }
        for (t in listOf("屏幕保持常亮", "被操作的 App 静音", "同时操作手机", "每个任务的步数上限", "任务做完自动锁屏", "每个任务的 Token 预算", "自主模式", "口袋模式")) {
            compose.onAllNodesWithText(t).assertCountEquals(0)
        }
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("放进口袋自动黑屏防误触", substring = true).performScrollTo().assertIsDisplayed()
        status = ready.copy(sdkInt = 30)
        compose.onAllNodesWithText("做事时").assertCountEquals(0)
        compose.onAllNodesWithTag("work-pace").assertCountEquals(0)
    }

    /** 悬浮胶囊:两条滑杆说明删掉,三模式差异说明保留。 */
    @Test
    fun capsuleOmitsSliderDetails() {
        compose.setContent { CapsuleScreen(CapsuleMode.DuringTasks, onMode = {}, onBack = {}) }
        compose.onAllNodesWithText("几秒没碰后", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("整体缩放", substring = true).assertCountEquals(0)
        compose.onNodeWithText("有任务时显示").assertIsDisplayed()
    }

    /** 网页搜索的入口收进了「模型」页,设置首页不再有这一行。 */
    @Test
    fun webSearchRowIsNotOnHome() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {})
        }
        compose.onNodeWithText("网页搜索").assertDoesNotExist()
    }

    /** 网页搜索子页:关着只有开关;开了列出服务商。缺必填的密钥时写明、不存,填上就存。 */
    @Test
    fun webSearchPageSavesOnlyWhatIsComplete() {
        val saved = mutableListOf<WebSearchConfig>()
        compose.setContent { WebSearchScreen(WebSearchConfig(), onSave = { saved += it }, onBack = {}) }
        compose.onAllNodesWithText("Jina").assertCountEquals(0)
        compose.onNodeWithTag("web-search-enabled").performClick()
        compose.waitForIdle()
        assertEquals(true, saved.last().enabled)
        compose.onNodeWithTag("web-search-provider-jina").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Jina 需要 API 密钥才能使用。").performScrollTo().assertIsDisplayed()
        assertEquals(WebSearchProvider.You, saved.last().provider)
        compose.onNodeWithTag("web-search-key").performScrollTo().performTextInput("k1")
        compose.waitForIdle()
        assertEquals(WebSearchProvider.Jina, saved.last().provider)
        assertEquals("k1", saved.last().current.apiKey)
    }
}

