package com.wangzan101.mika.cap.phone.setup

import com.wangzan101.mika.device.SystemPackages
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Rect
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.cap.phone.a11y.injectClick
import com.wangzan101.mika.cap.phone.a11y.breadthFirst
import com.wangzan101.mika.cap.phone.a11y.selfAndAncestors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Continues a phone setup explicitly started by the user in Mika. */
internal object DeveloperOptionsNavigator {
    private const val TIMEOUT_MS = 60_000L
    private const val WINDOW_DELAY_MS = 350L
    private const val TAP_DELAY_MS = 200L
    private const val SCROLL_DELAY_MS = 600L
    private const val MAX_NODES = 400
    private const val MAX_SCROLLS = 6
    /** 翻到底还找不到要点的那一项,再看这么几次就算没成,交回手动,不干等到超时。 */
    private const val MAX_IDLE_CHECKS = 4

    private val aboutTitles = setOf(
        "About phone", "About device", "About tablet", "About emulated device",
        "关于手机", "关于本机", "关于设备", "关于平板电脑", "關於手機", "關於裝置",
    )
    private val developerTitles = setOf("Developer options", "开发者选项", "开发人员选项", "開發人員選項", "開發者選項")
    private val usbDebuggingTitles = setOf("USB debugging", "USB 调试", "USB 偵錯", "USB 除錯", "USB 調試")
    private val systemPromptPackages = setOf("android", SystemPackages.SYSTEM_UI)
    private val modalIds = setOf("alertTitle", "button1", "button2", "password_entry", "pinEntry", "lockPattern", "lockPatternView", "lock_password")

    /** Package-pin the given intent to the system Settings app. Keep the wizard's manual fallback when resolution fails. */
    fun trustedSettingsIntent(context: Context, intent: Intent): Intent? {
        val pm = context.packageManager
        val settings = settingsPackage(pm) ?: return null
        val pinned = Intent(intent).setPackage(settings)
        return pinned.takeIf { resolveSystemPackage(pm, it) == settings }
    }

    /** Turn on the USB debugging switch and wait for the user to confirm any Android dialog. */
    suspend fun enableUsbDebugging(context: Context, service: ScreenAccessibility, onConfirmation: (Boolean) -> Unit): Boolean {
        val pm = context.packageManager
        val settings = settingsPackage(pm) ?: return false
        val settingsResources = resources(pm, settings)
        val titles = developerTitles + settingsResources.strings(settings, "development_settings_title")
        val switchLabels = usbDebuggingTitles + settingsResources.strings(settings, "enable_adb")
        var tapped = false
        var scrolls = 0
        return awaitSettings(context, settings, service = { service }, onConfirmation = onConfirmation) { page ->
            if (!page.matchesHeading(titles)) return@awaitSettings false
            val enabled = runCatching { DeveloperSettings.usbDebugging(context.contentResolver) }.getOrNull()
                ?: return@awaitSettings false
            if (enabled) return@awaitSettings true
            if (!tapped) {
                val toggle = page.findOffSwitch(switchLabels, exactLabel = true)
                if (toggle != null) {
                    tapped = true
                    activate(toggle, service, settings)
                } else if (scrolls < MAX_SCROLLS && page.scrollForward()) {
                    scrolls++
                    delay(SCROLL_DELAY_MS)
                }
            }
            false
        } != null
    }

    fun hasForegroundSettings(service: ScreenAccessibility): Boolean {
        if (ScreenAccessibility.instance.value !== service) return false
        val settings = settingsPackage(service.packageManager) ?: return false
        val frame = focusedApplication(service) ?: return false
        return frame.settingsPage(settings) != null
    }

    /** 配对成功回调可能先于系统弹窗收起，等设置页恢复焦点再返回 Mika。 */
    suspend fun awaitSettingsAfterPairing(service: ScreenAccessibility): Boolean {
        val settings = settingsPackage(service.packageManager) ?: return false
        return awaitSettings(service, settings, service = { service }, timeoutMs = 2_000L, alreadyInSettings = true) { true } != null
    }

    /** Called after opening the system Settings page specified by [profile]. */
    suspend fun enable(
        context: Context,
        profile: DeveloperOptionsProfile,
        onConfirmation: (Boolean) -> Unit,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        val service = ScreenAccessibility.instance.value ?: return@withContext false
        val pm = context.packageManager
        val settings = settingsPackage(pm) ?: return@withContext false
        val settingsResources = resources(pm, settings)
        val aboutLabels = aboutTitles + settingsResources.strings(settings, "about_settings", "my_device_info", "device_info_settings")
        val developerLabels = developerTitles + settingsResources.strings(settings, "development_settings_title")
        val targetLabels = profile.targetLabels + settingsResources.strings(settings, *profile.targetResourceNames.toTypedArray())
        val targetIds = profile.targetResourceNames.mapTo(mutableSetOf()) { "$settings:id/$it" }
        val resolver = context.contentResolver
        val mayScrollOn = if (profile.start == DeveloperOptionsStart.DeveloperOptions) developerLabels else aboutLabels
        var onIntermediatePage = false
        var openedIntermediate = false
        var targetActions = 0
        var scrolls = 0
        var idleChecks = 0
        var settingsSeen = false

        withTimeoutOrNull(TIMEOUT_MS) {
            delay(WINDOW_DELAY_MS)
            while (ScreenAccessibility.instance.value === service) {
                val enabled = runCatching { DeveloperSettings.developerOptions(resolver) }.getOrNull()
                    ?: return@withTimeoutOrNull false
                val frame = focusedApplication(service)
                if (frame != null && frame.isOtherApplication(settings, context.packageName, settingsSeen)) {
                    return@withTimeoutOrNull false
                }
                settingsSeen = settingsSeen || frame?.packageName == settings
                val page = frame?.settingsPage(settings)
                onConfirmation(frame?.packageName in systemPromptPackages || frame?.packageName == settings && page == null)
                if (page == null) {
                    delay(WINDOW_DELAY_MS)
                    continue
                }
                if (enabled) return@withTimeoutOrNull true
                if (openedIntermediate && !onIntermediatePage && page.matchesHeading(profile.intermediateLabels)) {
                    onIntermediatePage = true
                    scrolls = 0
                }

                val inExpectedPage = page.matchesHeading(if (onIntermediatePage) profile.intermediateLabels else mayScrollOn)
                if (!inExpectedPage || (openedIntermediate && !onIntermediatePage)) {
                    delay(WINDOW_DELAY_MS)
                    continue
                }

                if (profile.intermediateLabels.isNotEmpty() && !onIntermediatePage) {
                    val entry = page.findRow(profile.intermediateLabels, emptySet())
                    if (entry != null) {
                        openedIntermediate = true
                        if (!activate(entry, service, settings)) return@withTimeoutOrNull false
                        delay(WINDOW_DELAY_MS)
                        continue
                    }
                } else {
                    val maxActions = if (profile.action == DeveloperOptionsAction.TapVersion) profile.maxVersionTaps else 1
                    if (targetActions < maxActions) {
                        val target = when (profile.action) {
                            DeveloperOptionsAction.TapVersion -> page.findRow(targetLabels, targetIds)
                            DeveloperOptionsAction.EnableSwitch -> page.findOffSwitch(targetLabels)
                        }
                        if (target != null) {
                            targetActions++
                            if (!activate(target, service, settings)) return@withTimeoutOrNull false
                            delay(TAP_DELAY_MS)
                            continue
                        }
                    }
                }

                // Once tapping has started, a missing node might be a credential or confirmation screen.
                // Wait for the actual setting instead of interacting with that screen.
                if (targetActions == 0 && scrolls < MAX_SCROLLS && page.scrollForward()) {
                    scrolls++
                    delay(SCROLL_DELAY_MS)
                } else {
                    if (targetActions == 0 && ++idleChecks >= MAX_IDLE_CHECKS) return@withTimeoutOrNull false
                    delay(WINDOW_DELAY_MS)
                }
            }
            false
        } ?: false
    }

    private suspend fun awaitSettings(
        context: Context,
        settings: String,
        service: () -> ScreenAccessibility?,
        timeoutMs: Long = TIMEOUT_MS,
        alreadyInSettings: Boolean = false,
        onConfirmation: (Boolean) -> Unit = {},
        ready: suspend (SettingsPage) -> Boolean,
    ): ScreenAccessibility? = withContext(Dispatchers.Main.immediate) {
        var settingsSeen = alreadyInSettings
        withTimeoutOrNull(timeoutMs) {
            delay(WINDOW_DELAY_MS)
            while (true) {
                val connected = service()
                if (connected != null) {
                    if (ScreenAccessibility.instance.value !== connected) return@withTimeoutOrNull null
                    val frame = focusedApplication(connected)
                    if (frame != null && frame.isOtherApplication(settings, context.packageName, settingsSeen)) {
                        return@withTimeoutOrNull null
                    }
                    settingsSeen = settingsSeen || frame?.packageName == settings
                    val page = frame?.settingsPage(settings)
                    onConfirmation(frame?.packageName in systemPromptPackages || frame?.packageName == settings && page == null)
                    if (page != null && ready(page)) return@withTimeoutOrNull connected
                }
                delay(WINDOW_DELAY_MS)
            }
            null
        }
    }

    private fun settingsPackage(pm: PackageManager): String? = resolveSystemPackage(pm, Intent(Settings.ACTION_SETTINGS))

    private fun resolveSystemPackage(pm: PackageManager, intent: Intent): String? = runCatching {
        pm.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }.getOrNull()

    private fun resources(pm: PackageManager, settings: String): Resources? =
        runCatching { pm.getResourcesForApplication(settings) }.getOrNull()

    @SuppressLint("DiscouragedApi")
    private fun Resources?.strings(settings: String, vararg names: String): List<String> = names.mapNotNull { name ->
        val resources = this ?: return@mapNotNull null
        runCatching {
            val id = resources.getIdentifier(name, "string", settings)
            if (id == 0) null else resources.getString(id).trim().takeIf(String::isNotEmpty)
        }.getOrNull()
    }

    private fun focusedApplication(service: ScreenAccessibility): FocusedApplication? = runCatching {
        val window = service.windowsOn(Display.DEFAULT_DISPLAY)
            .filter { it.isActive || it.isFocused }
            .maxByOrNull { it.layer } ?: return@runCatching null
        if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isActive || !window.isFocused) return@runCatching null
        val root = window.root ?: return@runCatching null
        val pkg = root.packageName?.toString() ?: return@runCatching null
        FocusedApplication(pkg, window.title?.toString(), root)
    }.getOrNull()

    /** Some stock Settings layouts expose the label but omit ACTION_CLICK on the row. */
    private suspend fun activate(node: AccessibilityNodeInfo, service: ScreenAccessibility, settings: String): Boolean {
        if (node.isClickable && node.runAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val bounds = runCatching {
            val frame = focusedApplication(service) ?: return false
            if (frame.root.windowId != node.windowId || frame.settingsPage(settings) == null ||
                !node.refresh() || !node.isVisibleToUser || !node.isEnabled
            ) return false
            val rootBounds = Rect().also(frame.root::getBoundsInScreen)
            Rect().also(node::getBoundsInScreen).takeIf { it.intersect(rootBounds) && it.width() >= 2 && it.height() >= 2 }
        }.getOrNull() ?: return false
        return service.taps(Display.DEFAULT_DISPLAY, bounds.exactCenterX(), bounds.exactCenterY(), count = 1, holdMs = 50, gapMs = 0)
    }

    private class FocusedApplication(val packageName: String, val title: String?, val root: AccessibilityNodeInfo) {
        fun isOtherApplication(settings: String, mika: String, settingsSeen: Boolean): Boolean =
            packageName != settings && packageName !in systemPromptPackages && (settingsSeen || packageName != mika)

        fun settingsPage(settings: String): SettingsPage? = runCatching {
            if (packageName != settings) return@runCatching null
            val nodes = root.breadthFirst(MAX_NODES).filter { it.packageName?.toString() == settings && it.isVisibleToUser }.toList()
            if (nodes.isEmpty() || nodes.any { it.isModalControl() }) null else SettingsPage(settings, title, nodes)
        }.getOrNull()
    }

    private class SettingsPage(val pkg: String, val title: String?, val nodes: List<AccessibilityNodeInfo>) {
        fun matchesHeading(labels: Set<String>): Boolean = runCatching {
            title.matches(labels) || nodes.any { node ->
                node.matches(labels) && node.selfAndAncestors(3).none { it.isClickable || it.isCheckable }
            }
        }.getOrDefault(false)

        fun findRow(labels: Set<String>, ids: Set<String>): AccessibilityNodeInfo? = runCatching {
            nodes.asSequence()
                .filter { it.isEnabled && !it.isCheckable && (it.matches(labels) || it.viewIdResourceName in ids) }
                .mapNotNull { node ->
                    node.selfAndAncestors(3).firstOrNull { it.clickableIn(pkg) && !it.isCheckable }
                        ?: node.takeIf { it.className == "android.widget.TextView" && it.matches(labels) }
                }
                .distinct().take(2).toList().singleOrNull()
        }.getOrNull()

        fun findOffSwitch(labels: Set<String>, exactLabel: Boolean = false): AccessibilityNodeInfo? = runCatching {
            val switches = nodes.filter { it.clickableIn(pkg) && it.isCheckable && !it.isChecked && it.className?.endsWith("Switch") == true }
            switches.filter { node ->
                val relatedLabel = node.parent?.breadthFirst(12)?.any { label ->
                    label.packageName?.toString() == pkg && label.isVisibleToUser && !label.isCheckable && label.matches(labels)
                } == true
                node.matches(labels) || relatedLabel || !exactLabel && labels.any { node.contentDescription?.contains(it, ignoreCase = true) == true }
            }.singleOrNull()
        }.getOrNull()

        fun scrollForward(): Boolean = runCatching {
            nodes.firstOrNull { node ->
                node.isEnabled && node.isScrollable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
            }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true
        }.getOrDefault(false)
    }

    private fun AccessibilityNodeInfo.isModalControl(): Boolean =
        isPassword || viewIdResourceName?.substringAfterLast('/') in modalIds

    private fun AccessibilityNodeInfo.clickableIn(pkg: String): Boolean =
        packageName?.toString() == pkg && isVisibleToUser && isEnabled && isClickable

    private fun AccessibilityNodeInfo.matches(labels: Set<String>): Boolean = text.matches(labels) || contentDescription.matches(labels)

    private fun CharSequence?.matches(labels: Set<String>): Boolean = this != null && labels.any { it.equals(trim().toString(), ignoreCase = true) }

    private fun AccessibilityNodeInfo.runAction(action: Int): Boolean = runCatching {
        if (action == AccessibilityNodeInfo.ACTION_CLICK) injectClick(Display.DEFAULT_DISPLAY)
        else performAction(action)
    }.getOrDefault(false)
}
