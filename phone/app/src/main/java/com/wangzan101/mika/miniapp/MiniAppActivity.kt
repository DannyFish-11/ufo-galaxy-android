package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.capsule.CapsuleLauncher
import com.wangzan101.mika.capsule.LaunchEntry
import com.wangzan101.mika.capsule.LaunchSlot
import com.wangzan101.mika.capsule.launchIcon
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.Suggestion
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.miniapp.ui.MiniAppFeedsSheet
import com.wangzan101.mika.miniapp.ui.MiniAppLogSheet
import com.wangzan101.mika.miniapp.ui.MiniAppMenuItem
import com.wangzan101.mika.miniapp.ui.MiniAppScaffold
import com.wangzan101.mika.miniapp.ui.MiniAppVersionsSheet
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.MainActivity
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaRadius
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.animationsOff
import com.wangzan101.mika.ui.theme.appearanceDark
import com.wangzan101.mika.ui.theme.systemBarsFor
import com.wangzan101.mika.ui.viewer.FileViewer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 一个小应用的界面（设计稿 §8）：外框是 [MiniAppScaffold]，里面一个 WebView 跑当前版本的页面，页面经 [MiniAppBridge] 用数据。
 * 每个小应用在最近任务里各占一格（intent 按 id 区分）；小应用不在了就提示一句关掉。
 * 存了新版本、深浅色或强调色变了、渲染进程没了都换一个新的 WebView；数据变了只通知页面重查。
 */
class MiniAppActivity : ComponentActivity() {
    private val mini by lazy { MiniApps.get(this) }
    private lateinit var appId: String

    /** onResume 时加一：回到前台重读登记（建议可能在后台起草好了）。 */
    private var resumes by mutableIntStateOf(0)

    private var picking: CompletableDeferred<Uri?>? = null
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        picking?.complete(uri)
        picking = null
    }

    // 安卓 12 及以前套上 App 里选的语言;13 起系统自己套
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val entry = intent.getStringExtra(EXTRA_APP)?.let(mini.store::entry)
        if (entry == null) {
            gone()
            return
        }
        appId = entry.id
        setTaskDescription(ActivityManager.TaskDescription(entry.name))
        // 「最近使用」：打开就算用过（页面里每次取数由端口按分钟节流地刷新）
        lifecycleScope.launch(Dispatchers.IO) { runCatching { mini.store.update(appId) { it.copy(usedMs = mini.store.clock()) } } }
        setContent {
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            MikaTheme(dark = dark, reduceMotion = animationsOff(this)) {
                Screen(entry, dark)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }

    override fun onDestroy() {
        picking?.complete(null)
        super.onDestroy()
    }

    /** 打不开了(桌面快捷方式、胶囊那格还在,小应用已经删了):说这个小应用已经不在了。 */
    private fun gone() {
        Toast.makeText(this, R.string.miniapp_unavailable, Toast.LENGTH_SHORT).show()
        finishAndRemoveTask()
    }

    @Composable
    private fun Screen(first: MiniAppEntry, dark: Boolean) {
        var entry by remember { mutableStateOf(first) }
        val version = mini.changes.collectAsState().value[appId]
        LaunchedEffect(version, resumes) {
            val now = withContext(Dispatchers.IO) { mini.store.entry(appId) }
            if (now == null) gone() else entry = now
        }
        LaunchedEffect(entry.name) { setTaskDescription(ActivityManager.TaskDescription(entry.name)) }
        val look = look()
        MiniAppScaffold(
            title = entry.name,
            suggestion = entry.suggestions.firstOrNull(),
            menu = menuItems(entry),
            onBack = ::finish,
            onAsk = { askMika(entry.name) },
            onEdit = ::openIteration,
            onAccept = ::acceptSuggestion,
            onDismiss = { s -> dropSuggestion(s) { entry = it } },
        ) {
            Page(entry.version, dark, look)
        }
        capsulePick?.let { pick ->
            ActionSheet(getString(R.string.miniapp_capsule_pick), pick.actions, onDismiss = { capsulePick = null })
        }
        when (manage) {
            Manage.Feeds -> MiniAppFeedsSheet(appId) { manage = null }
            Manage.Versions -> MiniAppVersionsSheet(appId) { manage = null }
            Manage.Log -> MiniAppLogSheet(appId) { manage = null }
            Manage.Delete -> DeleteDialog(entry.name)
            Manage.Export -> ActionSheet(
                getString(R.string.miniapp_menu_export),
                listOf(
                    // 不带数据在前，是默认
                    SheetAction(getString(R.string.miniapp_export_plain), MikaIcons.Share) { export(withData = false) },
                    SheetAction(getString(R.string.miniapp_export_with_data), MikaIcons.Archive) { askExportData() },
                ),
                onDismiss = { if (manage == Manage.Export) manage = null },
            )
            null -> Unit
        }
        exportRows?.let { ExportDataDialog(it) }
    }

    /** 菜单里打开的管理页（Task 23）；同一时间一个。 */
    private enum class Manage { Feeds, Versions, Log, Delete, Export }

    private var manage by mutableStateOf<Manage?>(null)

    /**
     * 顶栏菜单：数据来源、版本、变化记录（Task 23），导出（Task 25），放到桌面、钉到胶囊（Task 21），删除（Task 23）放最后。
     */
    private fun menuItems(entry: MiniAppEntry): List<MiniAppMenuItem> = listOf(
        MiniAppMenuItem(getString(R.string.miniapp_menu_feeds), MikaIcons.Refresh, "miniapp-menu-feeds") { manage = Manage.Feeds },
        MiniAppMenuItem(getString(R.string.miniapp_menu_versions), MikaIcons.Archive, "miniapp-menu-versions") { manage = Manage.Versions },
        MiniAppMenuItem(getString(R.string.miniapp_menu_log), MikaIcons.Lines, "miniapp-menu-log") { manage = Manage.Log },
        MiniAppMenuItem(getString(R.string.miniapp_menu_export), MikaIcons.Share, "miniapp-menu-export") { manage = Manage.Export },
        MiniAppMenuItem(getString(R.string.miniapp_add_to_home), MikaIcons.Desktop, "miniapp-menu-home") { addToHome(entry) },
        MiniAppMenuItem(getString(R.string.miniapp_pin_capsule), MikaIcons.Pin, "miniapp-menu-capsule") { pinToCapsule(entry) },
        MiniAppMenuItem(getString(R.string.miniapp_menu_delete), MikaIcons.Trash, "miniapp-menu-delete", destructive = true) { manage = Manage.Delete },
    )

    // ---- 删除 ----

    /** 删除前问一句（不能恢复）；删的时候按钮点不了。 */
    @Composable
    private fun DeleteDialog(name: String) {
        var deleting by remember { mutableStateOf(false) }
        MikaDialog(
            onDismissRequest = { if (!deleting) manage = null },
            modifier = Modifier.testTag("miniapp-delete"),
            title = { Text(getString(R.string.miniapp_delete_title, name)) },
            text = { Text(getString(R.string.miniapp_delete_body)) },
            confirmButton = {
                TextButton(
                    { if (!deleting) { deleting = true; delete(name) } },
                    Modifier.testTag("miniapp-delete-yes"), enabled = !deleting,
                ) { Text(getString(R.string.miniapp_menu_delete), color = MikaTheme.colors.bad) }
            },
            dismissButton = { TextButton({ manage = null }, enabled = !deleting) { Text(getString(R.string.cancel)) } },
        )
    }

    /** 用户确认后在后台删（[MiniApps.delete]：计划、桌面快捷方式、胶囊那格、存储），删完关掉这一页和它的最近任务格子。 */
    private fun delete(name: String) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { mini.delete(appId) }.onFailure { MikaLog.w(TAG, "delete $appId", it) }.isSuccess
            }
            manage = null
            if (!ok) {
                Toast.makeText(this@MiniAppActivity, R.string.miniapp_delete_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            Toast.makeText(this@MiniAppActivity, getString(R.string.miniapp_deleted, name), Toast.LENGTH_SHORT).show()
            finishAndRemoveTask()
        }
    }

    // ---- 导出 ----

    /** 带数据导出的确认框里说的总行数；null 时不显示。 */
    private var exportRows by mutableStateOf<Int?>(null)

    private var exporting = false

    /** 带数据导出前先在后台数一数有多少条，再问一句（数据和里面的链接都会给出去）。 */
    private fun askExportData() {
        manage = null
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                runCatching { MiniAppTransfer.dataRows(this@MiniAppActivity, appId) }.onFailure { MikaLog.w(TAG, "count rows of $appId", it) }.getOrNull()
            }
            if (rows == null) Toast.makeText(this@MiniAppActivity, R.string.miniapp_export_failed, Toast.LENGTH_SHORT).show()
            else exportRows = rows
        }
    }

    @Composable
    private fun ExportDataDialog(rows: Int) {
        MikaDialog(
            onDismissRequest = { exportRows = null },
            modifier = Modifier.testTag("miniapp-export-data"),
            title = { Text(getString(R.string.miniapp_export_data_title)) },
            text = { Text(getString(R.string.miniapp_export_data_body, rows)) },
            confirmButton = {
                TextButton({ exportRows = null; export(withData = true) }, Modifier.testTag("miniapp-export-data-yes")) {
                    Text(getString(R.string.miniapp_export_data_confirm))
                }
            },
            dismissButton = { TextButton({ exportRows = null }) { Text(getString(R.string.cancel)) } },
        )
    }

    /** 在后台打包（[MiniAppTransfer.export]），成了交给系统的分享面板；超出上限说清楚。 */
    private fun export(withData: Boolean) {
        manage = null
        if (exporting) return
        exporting = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { MiniAppTransfer.export(this@MiniAppActivity, appId, withData) } }
            exporting = false
            result.onSuccess { uri ->
                // 分享面板里不列 Mika 自己的「添加小应用」：导出的文件在 Mika 自己的内容提供方里，那边按设计不收（防借刀）
                val self = listOf(ComponentName(this@MiniAppActivity, MiniAppImportActivity::class.java))
                FileViewer.share(this@MiniAppActivity, uri, uri.lastPathSegment.orEmpty(), exclude = self)
            }.onFailure { e ->
                MikaLog.w(TAG, "export $appId", e)
                val text = if (e is MiniAppTransfer.TooLarge) R.string.miniapp_export_too_large else R.string.miniapp_export_failed
                Toast.makeText(this@MiniAppActivity, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---- 放到桌面、钉到胶囊 ----

    /** 「放到桌面」:后台读图标,请桌面加快捷方式;桌面接了请求就记下放过(删小应用时按它停用)。桌面不支持时提示一句。 */
    private fun addToHome(entry: MiniAppEntry) {
        lifecycleScope.launch {
            val icon = withContext(Dispatchers.IO) { MiniAppShortcuts.icon(mini.store, entry.id) }
            if (!MiniAppShortcuts.pin(this@MiniAppActivity, entry, icon)) {
                Toast.makeText(this@MiniAppActivity, R.string.miniapp_shortcut_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            withContext(Dispatchers.IO) { runCatching { mini.store.update(entry.id) { it.copy(shortcut = true) } } }
        }
    }

    /** 「钉到胶囊」选哪一格换掉:四格各一项(名字、图标和设置 › 点开胶囊后的入口里一样)。 */
    private class CapsulePick(val actions: List<SheetAction>)

    private var capsulePick by mutableStateOf<CapsulePick?>(null)

    /**
     * 「钉到胶囊」:已经在四格里就说一句;否则列出四格让用户挑一格换成这个小应用,和设置里换一格同一条路
     * ([CapsuleLauncher.replace] 后存进 [FeatureFlags.setCapsuleSlots]),胶囊那边跟着变。格子的名字在后台读。
     */
    private fun pinToCapsule(entry: MiniAppEntry) {
        val flags = FeatureFlags.get(this)
        val mine = LaunchSlot(LaunchEntry.MiniApp, entry.id)
        val slots = flags.capsuleSlots()
        if (mine in slots) {
            Toast.makeText(this, R.string.miniapp_capsule_already, Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val labels = withContext(Dispatchers.IO) { slotLabels(slots) }
            capsulePick = CapsulePick(slots.mapIndexed { index, slot ->
                SheetAction(labels[index], launchIcon(slot.entry)) {
                    val now = flags.capsuleSlots()
                    // 挑的时候四格可能在设置里改过:按此刻的四格换;已经钉上了就不重复
                    if (mine !in now) flags.setCapsuleSlots(CapsuleLauncher.replace(now, index, mine))
                    Toast.makeText(this@MiniAppActivity, R.string.miniapp_capsule_pinned, Toast.LENGTH_SHORT).show()
                }
            })
        }
    }

    /** 四格各自的名字:常用任务用标题、小应用用名字(都读盘,后台调);找不到时用入口的通用名字。 */
    private fun slotLabels(slots: List<LaunchSlot>): List<String> {
        val app = applicationContext as? MikaApp
        val saved = if (slots.none { it.entry == LaunchEntry.Saved }) emptyList()
        else app?.recommendedTasks?.run {
            ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(applicationContext) })
            tasks.value
        }.orEmpty()
        val names = if (slots.none { it.entry == LaunchEntry.MiniApp }) emptyMap()
        else runCatching { mini.store.list().associate { it.id to it.name } }.getOrDefault(emptyMap())
        return slots.map { slot ->
            when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.title
                LaunchEntry.MiniApp -> names[slot.taskId]
                else -> null
            } ?: CapsuleLauncher.label(slot.entry)
        }
    }

    /** 当前主题给页面的颜色、圆角、字体（`--mika-*`）与组件里的固定文字（`window.mikaStrings`）。 */
    @Composable
    private fun look(): MiniAppWebSetup.Look {
        val c = MikaTheme.colors
        return remember(c.bg, c.ink, c.accent) {
            MiniAppWebSetup.Look(
                vars = mapOf(
                    "--mika-bg" to css(c.bg),
                    "--mika-fg" to css(c.ink),
                    "--mika-accent" to css(c.accent),
                    "--mika-radius" to "${MikaRadius.Chip.value.toInt()}px",
                    "--mika-font" to "system-ui, sans-serif",
                ),
                strings = STRINGS.mapValues { getString(it.value) },
            )
        }
    }

    @Composable
    private fun Page(version: Int, dark: Boolean, look: MiniAppWebSetup.Look) {
        var generation by remember { mutableIntStateOf(0) }
        val manifest = remember(version) { runCatching { mini.store.manifest(appId) }.onFailure { MikaLog.w(TAG, "manifest of $appId", it) }.getOrNull() }
        if (manifest == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(getString(R.string.miniapp_ui_load_failed), style = MikaType.Body, color = MikaTheme.colors.ink2)
            }
            return
        }
        val bg = MikaTheme.colors.bg
        key(version, look, generation) {
            AndroidView(
                factory = { newPage(manifest, dark, look, bg) { generation++ } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.release() },
            )
        }
    }

    /**
     * 新建一个页面的 WebView。用深色或浅色主题的 context 建：页面里 prefers-color-scheme 跟着 App 的外观设置，
     * 而不是系统的（组件库的线、图表色按它分深浅）。
     */
    private fun newPage(manifest: MiniAppManifest, dark: Boolean, look: MiniAppWebSetup.Look, bg: Color, onGone: () -> Unit): PageView {
        val theme = if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar
        val web = PageView(ContextThemeWrapper(this, theme))
        web.setBackgroundColor(bg.toArgb())
        val bridge = MiniAppBridge(
            appId, mini.port, web.scope, post = web::post, ui = screen,
            scriptsAvailable = mini.host::scriptsAvailable, page = web.touch,
        )
        bridge.watch(mini.changes)
        MiniAppWebSetup.install(web, appId, mini.store.uiDir(appId), manifest, bridge, probeMode = false, look = look, onRenderGone = onGone)
        if (BuildConfig.DEBUG) web.webChromeClient = ConsoleToLog(appId)
        web.loadUrl(MiniAppWebSetup.entryUrl(manifest))
        return web
    }

    /**
     * 小应用页面的 WebView：桥的协程跟着它走，拆掉时一起取消。
     * 用户真的点这个页面时记进 [touch]（页面发起 ask_mika 要它，见 [PageTouch]）：手指按下、抬起，
     * 确认键（外接键盘、方向键），无障碍服务（TalkBack 双击）点页面里的元素。页面脚本造不出这几样。
     */
    private class PageView(context: Context) : WebView(context) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val touch = PageTouch()
        private var released = false
        private var a11y: ClickNoting? = null

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // 按下、抬起都算：页面的点击处理在抬起后跑，也有页面在 touchstart、pointerdown 里就调桥
            if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) touch.touched()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode in CONFIRM_KEYS) touch.touched()
            return super.dispatchKeyEvent(event)
        }

        /** 页面里的元素是 WebView 的虚拟节点，无障碍点击不经触摸事件，走这个 provider 的 performAction。 */
        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
            val inner = super.getAccessibilityNodeProvider() ?: return null
            a11y?.takeIf { it.inner === inner }?.let { return it }
            return ClickNoting(inner, touch).also { a11y = it }
        }

        /** 把脚本交回主线程执行；已拆掉就不执行。 */
        fun post(script: String) {
            post { if (!released) evaluateJavascript(script, null) }
        }

        fun release() {
            if (released) return
            released = true
            scope.cancel()
            stopLoading()
            destroy()
        }
    }

    /** 原样转给 WebView 自己的 provider，只在无障碍点击时先记一下点按。 */
    private class ClickNoting(val inner: AccessibilityNodeProvider, private val touch: PageTouch) : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? = inner.createAccessibilityNodeInfo(virtualViewId)

        override fun addExtraDataToAccessibilityNodeInfo(virtualViewId: Int, info: AccessibilityNodeInfo, extraDataKey: String, arguments: Bundle?) =
            inner.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

        override fun findAccessibilityNodeInfosByText(text: String, virtualViewId: Int): MutableList<AccessibilityNodeInfo>? =
            inner.findAccessibilityNodeInfosByText(text, virtualViewId)

        override fun findFocus(focus: Int): AccessibilityNodeInfo? = inner.findFocus(focus)

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (action == AccessibilityNodeInfo.ACTION_CLICK) touch.touched()
            return inner.performAction(virtualViewId, action, arguments)
        }
    }

    /** 调试包里把页面的控制台输出记进日志（真机核对用）；正式包不记，页面里可能有用户的数据。 */
    private class ConsoleToLog(private val appId: String) : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            Log.i(TAG, "$appId console ${m.messageLevel()}: ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
            return true
        }
    }

    // ---- 顶栏与建议条 ----

    /** 「问 Mika」：主界面开一个新对话，输入框预填「关于<名字>：」。 */
    private fun askMika(name: String) {
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_DRAFT_TEXT, getString(R.string.miniapp_ask_about, name)),
        )
    }

    /** 「改一改」：打开绑定的对话（没有就新开一个并绑上，§11.2）。 */
    private fun openIteration() {
        lifecycleScope.launch {
            val conversation = withContext(Dispatchers.IO) { mini.conversationFor(appId) } ?: return@launch gone()
            openConversation(conversation)
        }
    }

    /** 建议的「好的」：在绑定的对话里把建议的目标当用户的话发出去，再打开那个对话；这条建议处理掉了。 */
    private fun acceptSuggestion(s: Suggestion) {
        lifecycleScope.launch {
            val conversation = withContext(Dispatchers.IO) {
                mini.conversationFor(appId)?.also { removeSuggestion(s) }
            } ?: return@launch gone()
            TaskService.start(this@MiniAppActivity, s.goal, conversation)
            openConversation(conversation)
        }
    }

    /** 建议的「不用」：删掉这一条；起草时间（drafted）不动，同样的信号 7 天内不再起草。 */
    private fun dropSuggestion(s: Suggestion, shown: (MiniAppEntry) -> Unit) {
        lifecycleScope.launch {
            val now = withContext(Dispatchers.IO) {
                removeSuggestion(s)
                mini.store.entry(appId)
            } ?: return@launch gone()
            shown(now)
        }
    }

    private fun removeSuggestion(s: Suggestion) {
        runCatching { mini.store.update(appId) { e -> e.copy(suggestions = e.suggestions.filterNot { it.id == s.id }) } }
    }

    private fun openConversation(id: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, id))
    }

    // ---- 页面要界面办的事 ----

    private val screen = object : MiniAppBridge.Ui {
        override suspend fun toast(text: String) = withContext(Dispatchers.Main) {
            Toast.makeText(this@MiniAppActivity, text.take(MAX_TOAST), Toast.LENGTH_SHORT).show()
        }

        override suspend fun shareText(text: String) = withContext(Dispatchers.Main) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            try {
                startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@MiniAppActivity, R.string.viewer_no_share_app, Toast.LENGTH_SHORT).show()
            }
        }

        override suspend fun shareFile(path: String) {
            val file = dataFile(path)
            val uri = withContext(Dispatchers.IO) { MiniAppFilesProvider.copy(this@MiniAppActivity, file) }
            withContext(Dispatchers.Main) { FileViewer.share(this@MiniAppActivity, uri, file.name) }
        }

        override suspend fun openFile(path: String, asText: Boolean) {
            val file = dataFile(path)
            // 网页、SVG 这类会跑东西的内容改叫 .txt，查看器只当文字显示，不交给网页视图或别的 App
            val name = if (asText) "${file.name}.txt" else file.name
            val uri = withContext(Dispatchers.IO) { MiniAppFilesProvider.copy(this@MiniAppActivity, file, name) }
            withContext(Dispatchers.Main) { FileViewer.open(this@MiniAppActivity, uri, name) }
        }

        override suspend fun head(path: String): ByteArray = withContext(Dispatchers.IO) {
            val file = dataFile(path)
            if (!file.isFile) return@withContext ByteArray(0)
            file.inputStream().use { input ->
                val buf = ByteArray(MiniAppBridge.ACTIVE_SNIFF)
                var n = 0
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        }

        override suspend fun pickFile(accept: String?): String? {
            val wait = withContext(Dispatchers.Main) {
                picking?.complete(null)
                CompletableDeferred<Uri?>().also {
                    picking = it
                    picker.launch(accept?.takeIf { a -> '/' in a } ?: "*/*")
                }
            }
            val uri = wait.await() ?: return null
            return withContext(Dispatchers.IO) { keepPicked(uri) }
        }
    }

    private fun dataFile(path: String): File = mini.store.filesDir(appId).resolve(path)

    /** 用户选的文件复制进 data/files/，名字是时间加原名（只留安全字符）；返回相对路径。太大的不收。 */
    private fun keepPicked(uri: Uri): String {
        val display = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }.orEmpty()
        val safe = display.replace(UNSAFE, "_").trim('.', '_').takeLast(MAX_NAME).ifEmpty { "file" }
        val rel = "${System.currentTimeMillis()}-$safe"
        MiniAppStore.pathIssue(rel)?.let { error("bad file name: $it") }
        val out = mini.store.filesDir(appId).apply { mkdirs() }.resolve(rel)
        val input = contentResolver.openInputStream(uri) ?: error("cannot read the chosen file")
        try {
            input.use { src ->
                out.outputStream().use { dst ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_PICK_BYTES) error("the file is larger than ${MAX_PICK_BYTES / (1024 * 1024)} MB")
                        dst.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            out.delete()
            throw e
        }
        return rel
    }

    companion object {
        private const val TAG = "MiniAppActivity"
        const val EXTRA_APP = "app"
        private const val MAX_TOAST = 200
        private const val MAX_NAME = 80
        private const val MAX_PICK_BYTES = 50L * 1024 * 1024
        private val UNSAFE = Regex("[^A-Za-z0-9_.-]")

        /** 在页面上算「点了一下」的按键：回车、空格、方向键中间键。 */
        private val CONFIRM_KEYS = setOf(
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_CENTER,
        )

        /** 组件库 FALLBACK 的键 → 字符串资源；页面里是 `window.mikaStrings`。 */
        internal val STRINGS = mapOf(
            "submit" to R.string.miniapp_ui_submit,
            "saved" to R.string.miniapp_ui_saved,
            "delete" to R.string.miniapp_ui_delete,
            "confirmDelete" to R.string.miniapp_ui_confirm_delete,
            "deleted" to R.string.miniapp_ui_deleted,
            "undo" to R.string.miniapp_ui_undo,
            "undone" to R.string.miniapp_ui_undone,
            "empty" to R.string.miniapp_ui_empty,
            "byMika" to R.string.miniapp_ui_by_mika,
            "auto" to R.string.miniapp_ui_auto,
            "imported" to R.string.miniapp_ui_imported,
            "asked" to R.string.miniapp_ui_asked,
            "loadFailed" to R.string.miniapp_ui_load_failed,
            "failed" to R.string.miniapp_ui_failed,
            "chooseFile" to R.string.miniapp_ui_choose_file,
            "other" to R.string.miniapp_ui_other,
            "prevMonth" to R.string.miniapp_ui_prev_month,
            "nextMonth" to R.string.miniapp_ui_next_month,
            "done" to R.string.miniapp_ui_done,
            "cannotRun" to R.string.miniapp_ui_cannot_run,
            "needsTap" to R.string.miniapp_ui_needs_tap,
            "busy" to R.string.miniapp_ui_busy,
            "aiTimeout" to R.string.miniapp_ui_ai_timeout,
        )

        /**
         * 打开 [appId] 这个小应用；每个小应用一个最近任务格子。系统找已有的文档任务（intoExisting）比的是 data，
         * 不看 identifier，所以 data 按小应用区分，见 [documentData]。
         */
        fun intent(context: Context, appId: String): Intent =
            Intent(context, MiniAppActivity::class.java).setData(Uri.parse(documentData(appId)))
                .putExtra(EXTRA_APP, appId).setIdentifier("miniapp:$appId")

        /** 小应用界面 intent 的 data：每个小应用一个、每次一样，系统据此把它放回自己的最近任务格子。 */
        internal fun documentData(appId: String): String = "mika-miniapp://app/$appId"

        /**
         * 从入口（列表页、对话卡片、胶囊）打开 [appId]：不是从界面里打开（胶囊在服务里）时另起任务。
         * 小应用不在了由界面自己提示并关掉。
         */
        fun open(context: Context, appId: String) {
            val intent = intent(context, appId)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure { MikaLog.w(TAG, "open $appId", it) }
        }

        /** 颜色写成 CSS 能认的 `#rrggbb` 或 `rgba(…)`。 */
        internal fun css(c: Color): String {
            val argb = c.toArgb()
            val r = (argb shr 16) and 0xff
            val g = (argb shr 8) and 0xff
            val b = argb and 0xff
            val a = (argb ushr 24) and 0xff
            return if (a == 0xff) "#%02x%02x%02x".format(r, g, b) else "rgba($r, $g, $b, ${"%.3f".format(java.util.Locale.ROOT, a / 255f)})"
        }
    }
}
