package com.wangzan101.mika.cap.phone.a11y

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.cap.phone.display.AgentDisplay
import com.wangzan101.mika.cap.phone.display.LazyAgentDisplay
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.cap.phone.shell.ShellBinding
import com.wangzan101.mika.cap.phone.PhoneServices
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.mika.a11y.MikaAccessibilityService

/** 真机测试共用:shell 连接、无障碍服务、虚拟屏上的 AndroidScreen。需要内置助手在运行(已配对、无线调试开着)且 Mika 无障碍服务已开启。 */
object DeviceSupport {
    const val SETTINGS = "com.android.settings"
    /**
     * 测试 APK 自己的包名,按实际装上的算:`-PdevInstall` 并排装的那份是 com.wangzan101.mika.dev.test。
     * 测试里凡是指向测试包的(组件名、链接、包名)都从这里来,别再写死,不然两份测试包同时装着时会对错包。
     */
    val TEST_PACKAGE: String get() = InstrumentationRegistry.getInstrumentation().context.packageName
    private var connection: ShellBinding? = null
    private val phone get() = PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext)

    /**
     * 与 App 共用进程内的那条 shell 连接并一直占着:各自绑定再各自解绑会让先解绑的一方结束 shell 服务,
     * 另一方手里的 binder 随之失效。
     */
    @Synchronized
    fun shell(): IMikaShell {
        val c = connection ?: phone.sharedShell.acquire().also {
            connection = it
            rebindAccessibility()
        }
        return awaitShell(c)
    }

    /** 等连接拿到活着的助手;等不到就带着当前状态失败,提示先配对。助手被杀后看门狗重起要一会儿,断开回调到达前也可能还拿着已死的 binder。 */
    fun awaitShell(c: ShellBinding, timeoutMs: Long = 30_000): IMikaShell = runBlocking {
        withTimeoutOrNull(timeoutMs) { c.shell.filterNotNull().first { it.asBinder().pingBinder() } }
    } ?: error(
        "Galaxy's phone helper is not running (status=${phone.shellControl.status.value}): " +
            "pair it once in Galaxy (设置手机操作) with Wireless debugging on, keep Wireless debugging on, then rerun",
    )

    /** 服务掉线(前面的测试结束了本进程的绑定等)时先促使系统重绑,再等它连上。 */
    fun service(): ScreenAccessibility {
        if (ScreenAccessibility.instance.value == null) rebindAccessibility()
        return runBlocking {
            withTimeoutOrNull(10_000) { ScreenAccessibility.instance.filterNotNull().first() }
        } ?: error("Galaxy accessibility service is not enabled")
    }

    class Agent(val display: AgentDisplay, val screen: AndroidScreen) {
        fun release() = display.release()
    }

    fun newAgent(): Agent {
        val shell = shell()
        val d = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        return Agent(d, AndroidScreen(service(), shell, ready(d)))
    }

    /** 已经建好的屏:测试自己先建屏(还可能先往上放 App),读屏不必等 phone_launch_app。 */
    fun ready(d: AgentDisplay): LazyAgentDisplay = LazyAgentDisplay(d.width, d.height) { d }.also { runBlocking { it.get() } }

    /**
     * 启动测试时系统会强停本 App,无障碍服务随之被记为已崩溃、不再自动重绑。
     * 已开启时把它从开启列表里摘下再放回,促使系统重新绑定;没开启就不动。
     */
    private fun rebindAccessibility() {
        if (ScreenAccessibility.instance.value != null) return
        val key = "enabled_accessibility_services"
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val full = "$pkg/${MikaAccessibilityService::class.java.name}"
        // 组件名有「包名/.类名」与完整类名两种写法;App 自己的恢复(PermissionCommands.accessibilityService)写的是短形式,两种都要认,不然重绑被跳过
        val short = "$pkg/" + MikaAccessibilityService::class.java.name.removePrefix("$pkg.")
        val enabled = sh("settings get secure $key").trim().split(':')
        if (enabled.none { it == full || it == short }) return
        try {
            sh("settings put secure $key ${enabled.filter { it != full && it != short }.joinToString(":").ifEmpty { "\"\"" }}")
            Thread.sleep(500)
        } finally {
            sh("settings put secure $key ${enabled.joinToString(":")}")
        }
    }

    fun sh(cmd: String): String {
        // 不压制其他无障碍服务,否则 Mika 的服务会在测试期间被暂停
        val ua = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val pfd = ua.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /** 在虚拟屏上打开测试包里的页面(按类给,类名和清单里登记的一致)。 */
    fun startTestActivity(displayId: Int, activity: Class<out android.app.Activity>) {
        sh("am start --display $displayId -n $TEST_PACKAGE/${activity.name}")
    }

    /**
     * 主屏状态:系统的最上层焦点屏、0 号屏的焦点窗口与焦点 Activity、主屏最上面的任务。
     * Agent 在虚拟屏上做任何事,这些都不应该变。
     */
    fun mainScreenState(shell: IMikaShell): String {
        val topDisplay = sh("dumpsys window").lines().map { it.trim() }
            .firstOrNull { it.startsWith("mTopFocusedDisplayId=") }
        checkNotNull(topDisplay) { "mTopFocusedDisplayId not found in dumpsys window" }
        val section = sh("dumpsys window displays").substringAfter("Display: mDisplayId=0", "")
            .substringBefore("Display: mDisplayId=").lines().map { it.trim() }
        val focus = section.firstOrNull { it.startsWith("mCurrentFocus=") }
        checkNotNull(focus) { "mCurrentFocus not found for display 0" }
        val focusedApp = section.firstOrNull { it.startsWith("mFocusedApp=") }
            ?.let { Regex("u0 (\\S+)").find(it)?.groupValues?.get(1) }
        return "$topDisplay $focus focusedApp=$focusedApp topTask=${shell.topTaskId(android.view.Display.DEFAULT_DISPLAY)}"
    }

    /**
     * 每个要用到主屏或「设置」的真机测试开始前调一次:回桌面,关掉测试会开的 App。
     * 前一个测试留下的状态(App 停在子页面上、仍在用户屏上)会让后面的测试打开时落在别处,或被当成「用户正在用」拒掉。
     */
    fun resetScreens(vararg packages: String = arrayOf(SETTINGS)) {
        sh("input keyevent KEYCODE_HOME")
        for (p in packages) sh("am force-stop $p")
        Thread.sleep(500)
    }

    /**
     * 在 [displayId] 上替用户按坐标点 [x],[y]。落点被 Mika 自己的窗口(悬浮胶囊、提示条)盖住时不点、返回 false:
     * 按坐标点下去会点到 Mika 的按钮上(胶囊上的「停止」会把任务取消),而真人看得见胶囊,不会这样点。
     */
    fun tapAsUser(displayId: Int, x: Int, y: Int): Boolean {
        if (coveredByMika(displayId, x, y)) return false
        sh("input -d $displayId tap $x $y")
        return true
    }

    /** [x],[y] 是否落在 Mika 自己的窗口里。 */
    fun coveredByMika(displayId: Int, x: Int, y: Int): Boolean {
        val mika = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return service().windowsOn(displayId).any { w ->
            w.root?.packageName?.toString() == mika && android.graphics.Rect().also(w::getBoundsInScreen).contains(x, y)
        }
    }

    /**
     * [displayId] 上 [packageName] 的窗口里,用户会去点的第一行:可点、不是开关或输入框、看得见字(字常在子节点上,
     * 可点的是外面那一行),且没被 Mika 的窗口盖住。返回它在屏上的范围;没有返回 null。
     * 只认自己带字的节点会漏掉大多数列表行,只剩搜索框这类输入框;包着输入框的那一行(设置首页的搜索栏)也不算,
     * 点下去是进搜索、弹键盘,返回只收起键盘,页面停在搜索里。
     */
    fun userTappable(displayId: Int, packageName: String): android.graphics.Rect? {
        val root = service().windowsOn(displayId).mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName } ?: return null
        fun label(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int = 0): String? =
            n.text?.toString()?.takeIf { it.isNotBlank() }
                ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: if (depth < 4) (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { label(it, depth + 1) } } else null
        fun hasField(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int = 0): Boolean =
            n.isEditable || depth < 4 && (0 until n.childCount).any { i -> n.getChild(i)?.let { hasField(it, depth + 1) } == true }
        fun find(n: android.view.accessibility.AccessibilityNodeInfo): android.graphics.Rect? {
            if (n.isClickable && !n.isCheckable && n.isVisibleToUser && !hasField(n) && label(n) != null) {
                val r = android.graphics.Rect().also(n::getBoundsInScreen)
                if (!r.isEmpty && !coveredByMika(displayId, r.centerX(), r.centerY())) return r
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        return find(root)
    }

    /** [userTappable] 找不到时的说明:[packageName] 窗口里每个可点节点的字、标志和是否被 Mika 盖住。 */
    fun describeClickables(displayId: Int, packageName: String): String {
        val root = service().windowsOn(displayId).mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName }
            ?: return "no $packageName window"
        val out = mutableListOf<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo) {
            if (n.isClickable) {
                val r = android.graphics.Rect().also(n::getBoundsInScreen)
                out += "${n.className?.toString()?.substringAfterLast('.')}'${n.text ?: n.contentDescription ?: ""}'${r.toShortString()}" +
                    (if (n.isCheckable) " checkable" else "") + (if (n.isEditable) " editable" else "") +
                    (if (!n.isVisibleToUser) " hidden" else "") + (if (coveredByMika(displayId, r.centerX(), r.centerY())) " underMika" else "")
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        walk(root)
        return out.joinToString("; ").ifEmpty { "none" }
    }

    /**
     * 让屏幕熄掉(测试锁屏时的行为)。手机设了锁屏密码时,熄屏就上锁,只有人能解开:无人值守时跳过这个测试,
     * 不然后面所有测试都卡在「等解锁」。有人在旁边准备解锁时加 `-e allowLock true` 运行。
     */
    fun sleepScreen() {
        val secure = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        org.junit.Assume.assumeTrue(
            "locking a phone with a screen lock needs a person to unlock it; rerun with -e allowLock true",
            !secure || InstrumentationRegistry.getArguments().getString("allowLock") == "true",
        )
        sh("input keyevent KEYCODE_SLEEP")
    }

    fun <T : Any> pollUntil(timeoutMs: Long, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(100)
        }
        return block()
    }
}
