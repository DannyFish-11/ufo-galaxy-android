package com.wangzan101.mika.device

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.CredentialProbe
import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.device.DeviceAccessPort
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.core.device.DeviceState
import com.wangzan101.mika.core.device.shell.KeyInjection
import com.wangzan101.mika.settings.DeviceAccessSettings
import com.wangzan101.mika.settings.KeystoreKeyCipher
import com.wangzan101.mika.shell.IMikaShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** App 级唯一实例:设置页与经过认证的 MCP 共用,不经过模型、屏幕工具或运行记录。 */
class AndroidDeviceAccess(context: Context, helper: () -> IMikaShell?) {
    val settings = DeviceAccessSettings(File(context.filesDir, "settings"), KeystoreKeyCipher("mika-device-access"))
    val access = DeviceAccess(AndroidDeviceAccessPort(context, helper), settings)
}

/**
 * 锁屏上输凭据(读凭据页、往 SystemUI 定向注入)要安卓 13 起才有的可信虚拟屏和逐屏无障碍窗口。
 * 更早的系统设了 PIN、密码锁屏时锁屏不能自动运行;滑动解锁或没设锁屏的照常 dismiss。设置页按这里如实显示。
 */
object CredentialUnlock {
    fun supported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU
}

internal class AndroidDeviceAccessPort(context: Context, private val helper: () -> IMikaShell?) : DeviceAccessPort {
    /** 锁屏和凭据页都在主屏上:「亮着」看主屏,不看任意显示组。 */
    private val mainScreen = MainScreen(context)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val user = context.getSystemService(UserManager::class.java)

    override suspend fun state() = withContext(Dispatchers.IO) {
        DeviceState(mainScreen.on, keyguard.isKeyguardLocked, keyguard.isDeviceLocked,
            keyguard.isDeviceSecure, helper() != null, user.isUserUnlocked)
    }

    override suspend fun wake(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.wakeDevice() == true }.getOrDefault(false) }
    override suspend fun dismiss(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.dismissDeviceKeyguard() == true }.getOrDefault(false) }

    /**
     * 锁屏面板可通过无障碍动作直接显示凭据页:AOSP 锁屏面板(`notification_panel`)的上滚/前滚动作就是
     * showPrimaryBouncer,直接拉出密码页,不经屏下指纹的「只等指纹」页,也不经触摸注入(动态壁纸也接收触摸的
     * 系统会拒绝定向触摸)。在所有可读的 SystemUI 锁屏窗口里找,不只看焦点窗口:只等指纹的页盖在上面拿走焦点时
     * 面板还在下面。凭据按键仍由助手只投给 SystemUI。
     */
    override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!CredentialUnlock.supported()) return@withContext false
            val service = ScreenAccessibility.instance.value ?: return@withContext false
            val deadline = SystemClock.elapsedRealtime() + if (afterWake) PANEL_WAIT_MS else 0
            fun active() = mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked && keyguard.isDeviceSecure
            var last = false
            while (!last) {
                if (!authorized() || !active()) return@withContext false
                // 刚亮屏时先等焦点窗口里的面板(锁屏准备好了);等到点或屏本来就亮着时,不在焦点窗口里的面板也认
                last = SystemClock.elapsedRealtime() >= deadline
                val panel = runCatching { lockscreenPanel(service, focusedOnly = !last) }.getOrNull()
                if (panel != null) {
                    val (node, action) = panel
                    return@withContext authorized() && active() &&
                        runCatching { node.performAction(action) }.getOrDefault(false)
                }
                if (!last) delay(minOf(PANEL_POLL_MS, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
            }
            false
        }

    /** SystemUI 锁屏窗口里唯一可见、可用、带上滚或前滚动作的锁屏面板,以及要发的动作。 */
    private fun lockscreenPanel(service: ScreenAccessibility, focusedOnly: Boolean): Pair<AccessibilityNodeInfo, Int>? {
        val panels = keyguardRoots(service).roots.filter { !focusedOnly || it.focused }.flatMap { keyguardRoot ->
            keyguardRoot.root.findAccessibilityNodeInfosByViewId(NOTIFICATION_PANEL).orEmpty().filter { node ->
                node.packageName?.toString() == SystemPackages.SYSTEM_UI && node.viewIdResourceName == NOTIFICATION_PANEL &&
                    (keyguardRoot.window == null || node.windowId == keyguardRoot.window.id) &&
                    node.isVisibleToUser && node.isEnabled
            }
        }
        val node = panels.singleOrNull() ?: return null
        val action = PANEL_ACTIONS.firstOrNull { id -> node.actionList.any { it.id == id } } ?: return null
        return node to action
    }

    /** 已经显示着能认出的凭据输入区(密码框或完整数字键盘),不管类型。只读,不聚焦。 */
    override suspend fun credentialShowing(): Boolean = withContext(Dispatchers.IO) {
        scanCredentialFields()?.targets?.isNotEmpty() == true
    }

    override suspend fun revealCredential(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.revealDeviceCredential() == true }.getOrDefault(false)
    }

    /**
     * 上滑后仍是生物识别优先页、没有凭据框时,点 SystemUI 里最大的可点非数字目标一次(「用密码解锁」这类大按钮)。
     * 只认大面积目标,「取消」「紧急呼叫」等小文字链接被排除;没有符合条件的就不点。
     * 先定向点击;被系统拒绝时(没有事件落下)改用无障碍点击同一节点,不会点两次。
     */
    override suspend fun revealCredentialFallback(): Boolean = withContext(Dispatchers.IO) {
        if (!CredentialUnlock.supported()) return@withContext false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return@withContext false
        val service = ScreenAccessibility.instance.value ?: return@withContext false
        for (keyguardRoot in keyguardRoots(service).roots) {
            val root = keyguardRoot.root
            val windowBounds = keyguardRoot.bounds
            val candidates = mutableListOf<KeyguardReveal.Candidate>()
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            fun visit(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40) return
                val sim = "sim" in n.viewIdResourceName.orEmpty().lowercase()
                if (n.isVisibleToUser && !sim && n.isEnabled && n.isClickable) {
                    val digit = KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString()) != null
                    val b = Rect().also(n::getBoundsInScreen)
                    candidates += KeyguardReveal.Candidate(
                        KeyguardReveal.Bounds(b.left, b.top, b.right, b.bottom), clickable = true, digit = digit)
                    nodes += n
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
            val index = KeyguardReveal.fallbackIndex(candidates,
                KeyguardReveal.Bounds(windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom),
                MIN_FALLBACK_AREA_FRACTION)
            if (index != null) {
                val (cx, cy) = KeyguardReveal.center(candidates[index].bounds)
                if (runCatching { helper()?.revealDeviceCredentialTap(cx, cy) == true }.getOrDefault(false)) return@withContext true
                // 定向点击被拒(锁屏把触摸同步给动态壁纸等,一个事件都没投出去):改用无障碍点击同一个目标
                return@withContext mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked &&
                    runCatching { nodes[index].performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            }
        }
        false
    }

    /**
     * 只认主屏 SystemUI 中唯一、类型匹配的密码框。SIM PIN/无法识别的页面不尝试。
     * 没有密码节点时,完整且布局一致的数字键盘可作为 PIN 输入目标;普通密码和图案页不降级。
     * 凭据按键要只投给 SystemUI 的窗口,靠安卓 13 起的定向注入;更早的系统在占位之前就报不支持,不留下暂停。
     * 输入框没拿到焦点时先请它聚焦,不行再点它一下;纯数字键盘不点击容器,只接受已聚焦的 SystemUI 窗口。
     * 同一次扫描保留诊断,不含屏上文字。
     */
    override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? = withContext(Dispatchers.IO) {
        val scan = scanCredentialFields() ?: return@withContext null
        val matching = scan.targets.filter { it.kind == kind }
        val ready = matching.singleOrNull()?.let { (field, window) ->
            if (field == null) window.focused else field.isFocused ||
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || window.focused
        } ?: false
        val detected = scan.targets.singleOrNull()?.kind
        CredentialProbe(ready, detected, scan.diagnostics + KeyguardDiagnostics.probe(matching.size, detected, ready))
    }

    private data class CredentialTarget(val node: AccessibilityNodeInfo?, val window: KeyguardRoot, val kind: CredentialKind)

    /** 一份可读的 SystemUI 锁屏内容。退到活动窗口根节点时可能拿不到窗口对象,范围和焦点就按根节点算。 */
    private class KeyguardRoot(val window: AccessibilityWindowInfo?, val root: AccessibilityNodeInfo) {
        val bounds: Rect = Rect().also { if (window != null) window.getBoundsInScreen(it) else root.getBoundsInScreen(it) }
        val focused: Boolean get() = window?.isFocused ?: false
    }

    private class KeyguardRootScan(val roots: List<KeyguardRoot>, val displayWindows: List<AccessibilityWindowInfo>,
        val diagnostic: String)

    /** 见 [KeyguardRoots]:主屏窗口列表里没有 SystemUI 时,依次试旧版窗口列表和活动窗口的根节点。 */
    private fun keyguardRoots(service: ScreenAccessibility): KeyguardRootScan {
        val displayWindows = service.windowsOn(Display.DEFAULT_DISPLAY)
        val displayIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { service.windowsOnAllDisplays.let { all -> (0 until all.size()).map(all::keyAt) } }.getOrDefault(emptyList())
        } else listOf(Display.DEFAULT_DISPLAY)
        var legacyCount = 0
        var activePackage: CharSequence? = null
        fun rootsOf(windows: List<AccessibilityWindowInfo>) = windows.mapNotNull { w -> w.root?.let { KeyguardRoot(w, it) } }
        val pick = KeyguardRoots.pick(
            display = rootsOf(displayWindows),
            legacy = {
                @Suppress("DEPRECATION")
                val legacy = runCatching { service.windows.orEmpty() }.getOrDefault(emptyList())
                legacyCount = legacy.size
                rootsOf(legacy)
            },
            activeRoot = {
                runCatching { service.rootInActiveWindow }.getOrNull()?.let { root ->
                    activePackage = root.packageName
                    KeyguardRoot(runCatching { root.window }.getOrNull(), root)
                }
            },
            systemUi = { it.root.packageName?.toString() == SystemPackages.SYSTEM_UI },
        )
        val diagnostic = KeyguardDiagnostics.source(pick.source.tag, displayIds, legacyCount, activePackage)
        if (pick.source != KeyguardRoots.Source.Display) Log.i(TAG, "keyguard: $diagnostic")
        return KeyguardRootScan(pick.roots, displayWindows, diagnostic)
    }
    private data class CredentialScan(val targets: List<CredentialTarget>, val diagnostics: List<String>)

    private fun scanCredentialFields(): CredentialScan? {
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return null
        if (!CredentialUnlock.supported()) {
            return CredentialScan(emptyList(), listOf("api_below_33"))
        }
        val service = ScreenAccessibility.instance.value
            ?: return CredentialScan(emptyList(), listOf("accessibility_unavailable")).also {
                Log.i(TAG, "keyguard: accessibility off")
            }
        val fields = mutableListOf<CredentialTarget>()
        val pinPads = mutableListOf<CredentialTarget>()
        val diagnostics = mutableListOf<String>()
        var passwordNodes = 0
        val scan = keyguardRoots(service)
        val windows = scan.displayWindows
        diagnostics += "display_windows=${windows.size}"
        windows.take(MAX_WINDOW_DIAGNOSTICS).forEachIndexed { index, window ->
            diagnostics += KeyguardDiagnostics.windowInfo(index, window.type, window.root?.packageName,
                window.isFocused, window.isActive)
        }
        val systemUi = scan.roots
        diagnostics += "systemui_windows=${systemUi.size}"
        diagnostics += scan.diagnostic
        for ((windowIndex, window) in systemUi.withIndex()) {
            val root = window.root
            val digits = mutableSetOf<Char>()
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            val padKeys = mutableListOf<KeyguardPinPad.DigitKey>()
            fun visit(n: AccessibilityNodeInfo, depth: Int, sim: Boolean = false) {
                if (depth > 40) return
                val id = n.viewIdResourceName.orEmpty()
                val simChallenge = sim || "sim" in id.lowercase()
                if (n.isVisibleToUser && !simChallenge) {
                    if (n.isPassword) candidates += n
                    else KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString())?.let { digit ->
                        digits += digit
                        if (n.isEnabled && (n.isClickable || n.isFocusable)) {
                            val bounds = Rect().also(n::getBoundsInScreen)
                            padKeys += KeyguardPinPad.DigitKey(digit,
                                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
                        }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1, simChallenge) }
            }
            visit(root, 0)
            passwordNodes += candidates.size
            val pad = KeyguardFields.isDigitPad(digits)
            val bounds = window.bounds
            val pinLayout = KeyguardPinPad.matches(padKeys,
                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            diagnostics += KeyguardDiagnostics.window(windowIndex, window.focused, candidates.size,
                digits.size, padKeys.size, pinLayout)
            for (n in candidates) {
                val cls = n.inputType and InputType.TYPE_MASK_CLASS
                val numeric = cls == InputType.TYPE_CLASS_NUMBER
                val untyped = n.inputType == InputType.TYPE_NULL
                val kind = CredentialKind.entries.singleOrNull { kind ->
                    KeyguardFields.matches(kind, n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), n.isPassword,
                        n.isEditable, numeric = numeric, untyped = untyped, digitPad = pad)
                }
                if (diagnostics.count { it.startsWith("field[") } < MAX_FIELD_DIAGNOSTICS) {
                    diagnostics += KeyguardDiagnostics.field(n.viewIdResourceName, n.className, n.isEditable,
                        numeric, untyped, pad, n.isFocused, kind)
                }
                if (kind != null) fields += CredentialTarget(n, window, kind)
            }
            if (pinLayout) pinPads += CredentialTarget(null, window, CredentialKind.Pin)
        }
        // 有密码节点时沿用原路径,即使它无法识别也不猜测;没有时才考虑纯数字 PIN 页。
        val targets = if (passwordNodes == 0) pinPads else fields
        return CredentialScan(targets, diagnostics.take(MAX_DIAGNOSTICS))
    }

    override suspend fun enter(credential: DeviceCredential): Boolean {
        if (probeCredential(credential.kind)?.ready != true) return false
        return withContext(Dispatchers.IO) {
            val clear = residualClear(credential.kind)
            val bytes = ByteArray(credential.value.size) { credential.value[it].code.toByte() }
            try { runCatching { helper()?.enterDeviceCredential(credential.kind.ordinal, bytes, clear) == true }.getOrDefault(false) }
            finally { bytes.fill(0) }
        }
    }

    /** 刚才输入时按键被系统拒绝(助手缺 INJECT_EVENTS,见 [KeyInjection]);问不到助手时当作没被拒。 */
    override suspend fun keysRefused(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.keyInjectState() }.getOrNull() == KeyInjection.DENIED
    }

    /** 凭据框已有输入时按已有长度回删;空框(最常见,也是生物识别优先页)不删,避免空框 DEL 关掉密码页。 */
    private fun residualClear(kind: CredentialKind): Int {
        val target = scanCredentialFields()?.targets?.singleOrNull { it.kind == kind } ?: return 0
        val node = target.node ?: return 0
        val length = runCatching { node.text?.length ?: 0 }.getOrDefault(0)
        return length.coerceIn(0, MAX_CLEAR)
    }

    private companion object {
        const val TAG = "MikaDeviceAccess"
        const val NOTIFICATION_PANEL = "${SystemPackages.SYSTEM_UI}:id/notification_panel"
        /** AOSP 锁屏面板对这两个动作都调 showPrimaryBouncer;优先上滚。 */
        val PANEL_ACTIONS = listOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id)
        const val PANEL_WAIT_MS = 750L
        const val PANEL_POLL_MS = 100L
        const val MAX_WINDOW_DIAGNOSTICS = 6
        const val MAX_FIELD_DIAGNOSTICS = 8
        const val MAX_DIAGNOSTICS = 20
        const val MAX_CLEAR = 16
        const val MIN_FALLBACK_AREA_FRACTION = 0.08f
    }
}
