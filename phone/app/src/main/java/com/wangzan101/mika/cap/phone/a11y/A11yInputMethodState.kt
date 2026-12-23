package com.wangzan101.mika.cap.phone.a11y

import android.text.InputType
import com.wangzan101.mika.core.screen.uistate.UiElement

/** node 用 AccessibilityNodeInfo 的节点身份比较。同一窗口的两个虚拟节点可能同类、同位置、都没有资源 ID。 */
internal data class A11yInputEditorKey(
    val displayId: Int,
    val windowId: Int,
    val packageName: String,
    val node: Any,
    val uniqueId: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    val secret: Boolean = false,
)

/** 各屏当前拿到焦点的窗口快照,用于多屏独立焦点下的无歧义归属解析。 */
internal data class FocusedWindowSnapshot(
    val displayId: Int,
    val windowDisplayId: Int,
    val windowId: Int,
    val isApplication: Boolean,
    val rootPackageName: String?,
    val editor: A11yInputEditorKey?,
)

/**
 * Android 14+ 虚拟屏带 OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED 时,主屏与虚拟屏会同时存在焦点窗口。
 * 这里按屏独立解析 [targetPackage] 的唯一焦点应用窗口:
 * - 任一屏元数据不一致(屏号不符),或存在不可读焦点应用窗口(包名未知,可能属于同一应用),一律 fail-closed;
 * - 同一包在多个屏上同时存在焦点窗口(哪怕其中一屏读不到焦点节点),或同屏存在多个相关焦点窗口,一律 fail-closed;
 * - 仅当全设备恰好有一个屏上的唯一焦点应用窗口属于 [targetPackage] 且其焦点编辑器身份一致时返回该键。
 */
internal fun resolveUniqueFocusedEditor(
    targetPackage: String,
    focusedWindows: List<FocusedWindowSnapshot>,
): A11yInputEditorKey? {
    if (targetPackage.isBlank()) return null
    if (focusedWindows.any { it.displayId < 0 || it.windowDisplayId != it.displayId }) return null
    var matched: FocusedWindowSnapshot? = null
    for ((_, onDisplay) in focusedWindows.groupBy { it.displayId }) {
        if (onDisplay.size > 1) {
            if (onDisplay.any { it.rootPackageName == targetPackage || (it.isApplication && it.rootPackageName.isNullOrBlank()) }) {
                return null
            }
            continue
        }
        val window = onDisplay.single()
        if (!window.isApplication) {
            if (window.rootPackageName == targetPackage) return null
            continue
        }
        val pkg = window.rootPackageName
        if (pkg.isNullOrBlank()) return null
        if (pkg != targetPackage) continue
        if (matched != null) return null
        matched = window
    }
    val window = matched ?: return null
    val owner = window.editor ?: return null
    if (owner.displayId != window.displayId || owner.windowId != window.windowId || owner.packageName != targetPackage) {
        return null
    }
    return owner
}

/** 窗口内从 FOCUS_INPUT 容器扫描唯一聚焦可编辑后代的节点上限。 */
internal const val MAX_FOCUS_SCAN_NODES = 4_096

/**
 * 从窗口的 FOCUS_INPUT 起点解析唯一的焦点编辑节点:
 * - 若起点自身已聚焦且可编辑,直接校核可见/可用/窗口归属后返回(不扫描子树);
 * - 否则(如 WebView / Chromium 外层容器 FrameLayout / WebView 或自绘编辑器容器)广度优先扫描子树,
 *   寻找聚焦且可编辑的后代节点:
 *   - 出现多个匹配或遍历超过 [maxNodes] 无法证明唯一性时,一律 fail-closed 返回 null;
 *   - 恰有唯一匹配时,仅当其可见、可用且属于目标窗口时返回该后代(不回落容器);
 *   - 无匹配后代时,仅当起点自身聚焦、可见、可用且属于目标窗口(自绘自定义编辑器)才返回起点。
 */
internal fun <T : Any> resolveFocusedEditorNode(
    root: T,
    isFocused: (T) -> Boolean,
    isEditable: (T) -> Boolean,
    isVisible: (T) -> Boolean,
    isEnabled: (T) -> Boolean,
    isInWindow: (T) -> Boolean,
    childrenOf: (T) -> List<T>,
    maxNodes: Int = MAX_FOCUS_SCAN_NODES,
): T? {
    if (isFocused(root) && isEditable(root)) {
        return root.takeIf { isVisible(it) && isEnabled(it) && isInWindow(it) }
    }
    val visited = HashSet<T>().apply { add(root) }
    val queue = ArrayDeque<T>().apply { addAll(childrenOf(root)) }
    var candidate: T? = null
    while (queue.isNotEmpty()) {
        val node = queue.removeFirst()
        if (!visited.add(node)) continue
        if (visited.size > maxNodes) return null
        if (isFocused(node) && isEditable(node)) {
            if (candidate != null) return null
            candidate = node
        }
        for (child in childrenOf(node)) {
            if (child !in visited) queue.add(child)
        }
    }
    if (candidate != null) {
        return candidate.takeIf { isVisible(it) && isEnabled(it) && isInWindow(it) }
    }
    return root.takeIf { isFocused(it) && isVisible(it) && isEnabled(it) && isInWindow(it) }
}

/** onStartInput 入口尽早拦截空包、禁用名单应用与自身敏感页,避免主线程跨包查询。 */
internal fun shouldBlockInputPackage(
    pkg: String?,
    ownPackage: String?,
    sensitiveUi: Boolean,
    denied: Boolean,
): Boolean {
    if (pkg.isNullOrBlank()) return true
    if (sensitiveUi && pkg == ownPackage) return true
    return denied
}

/**
 * 将提交后读回的实时文字合并进快照元素:
 * - 非空正文覆盖可能冻结的旧文字并清除 hint 标记;
 * - 清空后(空串)若节点已显示提示语则保留提示语语义,若节点冻结在旧文字但带 placeholder 则恢复提示语语义。
 */
internal fun applyCommitReadback(field: UiElement, actual: String): UiElement {
    if (actual.isNotEmpty()) return field.copy(name = actual, hint = false)
    if (field.hint) return field
    val placeholder = field.placeholder?.takeIf { it.isNotEmpty() }
    return if (placeholder != null) field.copy(name = placeholder, hint = true) else field.copy(name = "", hint = false)
}

/** 明文显示的 VISIBLE_PASSWORD 不算:很多普通输入框只是借它关掉联想,字本来就显示在屏上。 */
internal fun passwordInput(type: Int): Boolean {
    val variation = type and InputType.TYPE_MASK_VARIATION
    return when (type and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
}

/** 上限比 phone_type_text 的最长正文多一个字符。截断、非零正偏移、选区越界都不能拿来整框替换或核对。 */
internal const val SURROUNDING_LIMIT = 10_001

/** BaseInputConnection 未覆写 getSurroundingText 时框架默认回退返回的未知偏移值。 */
internal const val UNKNOWN_OFFSET = -1

internal class EditorText(val text: String, val offset: Int, val start: Int, val end: Int) {
    val unknownOffset get() = offset == UNKNOWN_OFFSET

    fun complete() = (offset == 0 || unknownOffset) &&
        text.length < SURROUNDING_LIMIT && start in 0..text.length && end in 0..text.length

    fun allSelected() = minOf(start, end) == 0 && maxOf(start, end) == text.length
}

internal interface EditorConnection {
    fun surrounding(): EditorText?
    fun select(length: Int)
    fun selectAll()
    fun commit(text: String)
}

/** 每次 start(包括同框重启)都创建新会话。慢查询不持有状态锁,允许 finish / 断连立即作废旧会话。 */
internal class A11yInputMethodState {
    internal class Session(
        val packageName: String,
        val fieldId: Int,
        val connection: EditorConnection,
        initialOwner: A11yInputEditorKey?,
        initialSecret: Boolean,
    ) {
        @Volatile var owner: A11yInputEditorKey? = initialOwner
            internal set
        @Volatile var secret: Boolean = initialSecret
            internal set
        @Volatile var pendingReadback = false
    }

    @Volatile private var current: Session? = null

    @Synchronized
    fun start(
        pkg: String?,
        inputType: Int,
        observed: A11yInputEditorKey?,
        connection: EditorConnection?,
        fieldId: Int = 0,
    ) {
        current = if (observed == null || observed.displayId < 0 || observed.windowId < 0 ||
            pkg.isNullOrBlank() || observed.packageName != pkg || inputType == InputType.TYPE_NULL || connection == null
        ) null else Session(pkg, fieldId, connection, observed, observed.secret || passwordInput(inputType))
    }

    /**
     * IMMS onStartInput 可能早于 AMS 刷新 windowsOnAllDisplays(尤其跨屏首次点选)。
     * 先保留有效连接与属性,真正使用前再实时核实唯一焦点归属与 fieldId 后单次绑定;
     * 密码框属性从 onStartInput 刻起即生效,未完成延迟绑定期间同样受 protects() 保护。
     */
    @Synchronized
    fun startPending(
        pkg: String?,
        inputType: Int,
        connection: EditorConnection?,
        fieldId: Int = 0,
    ) {
        current = if (pkg.isNullOrBlank() || inputType == InputType.TYPE_NULL || connection == null) {
            null
        } else {
            Session(pkg, fieldId, connection, initialOwner = null, initialSecret = passwordInput(inputType))
        }
    }

    @Synchronized
    fun finish() {
        current = null
    }

    fun protects(node: Any, packageName: String? = null): Boolean {
        val session = current ?: return false
        if (!session.secret) return false
        val owner = session.owner
        if (owner != null) return owner.node == node
        return packageName.isNullOrBlank() || packageName == session.packageName
    }

    internal fun activeOwner(): A11yInputEditorKey? = current?.owner

    internal fun hasPendingFor(pkg: String): Boolean {
        val session = current ?: return false
        return session.owner == null && session.packageName == pkg
    }

    internal val hasPendingReadback: Boolean get() = current?.pendingReadback == true

    @Synchronized
    fun focusChanged(
        displayId: Int,
        windowId: Int,
        node: Any?,
        packageName: String? = null,
        containerKeepingOwner: Boolean = false,
    ) {
        val session = current ?: return
        if (displayId < 0) {
            current = null
            return
        }
        val owner = session.owner
        if (owner == null) {
            // 延迟绑定期间不因等待 AMS 刷新的焦点事件或他屏无关包事件丢弃有效连接;未知包按 fail-closed 失效。
            if (packageName.isNullOrBlank()) current = null
            return
        }
        if (displayId != owner.displayId) {
            // 另一块屏上同包或未知包获焦会引入跨屏歧义,立即失效;无关包的焦点事件不影响本屏独立焦点会话。
            if (packageName.isNullOrBlank() || packageName == owner.packageName) current = null
            return
        }
        if (windowId != owner.windowId) {
            current = null
            return
        }
        if (node != owner.node && !containerKeepingOwner) current = null
    }

    val active get() = current != null

    fun editor(
        target: A11yInputEditorKey,
        verifyFieldId: (fieldId: Int, owner: A11yInputEditorKey) -> Boolean = { _, _ -> true },
        observe: () -> A11yInputEditorKey?,
    ): Editor? {
        val session = current ?: return null
        val boundOwner = session.owner
        if (boundOwner != null) {
            if (boundOwner != target) return null
            return Editor(session, boundOwner, observe)
        }
        if (target.displayId < 0 || target.windowId < 0 || target.packageName != session.packageName) return null
        val focused = runCatching { observe() }.getOrNull() ?: return null
        if (focused != target) return null
        if (!runCatching { verifyFieldId(session.fieldId, focused) }.getOrDefault(false)) return null
        val owner = synchronized(this) {
            if (current !== session) return@synchronized null
            val existing = session.owner
            if (existing != null) {
                existing.takeIf { it == target }
            } else {
                session.secret = session.secret || focused.secret
                session.owner = focused
                focused
            }
        } ?: return null
        return Editor(session, owner, observe)
    }

    enum class Delivery {
        /** 已调用 commit 且正常返回。 */
        Sent,
        /** 已进入 commit 调用(或重复调用同一已尝试过的 Editor),结果不确定,不可重试或回落。 */
        Uncertain,
        /** 未调用 commit,因焦点漂移、跨屏或会话失效中止;上层必须直接报错未发送。 */
        NotSent,
        /** 未调用 commit,焦点与会话仍有效,因原文不可用或全选未成功而放弃新通道;可安全回落旧通道。 */
        Fallback,
    }

    private sealed interface Surrounding {
        class Ok(val text: EditorText) : Surrounding
        data object Invalid : Surrounding
        data object Unavailable : Surrounding
    }

    /** 一次动作拿到的连接固定在 start 时,即使同包同框重新 start 也绝不改用新连接。 */
    inner class Editor(
        private val session: Session,
        private val owner: A11yInputEditorKey,
        private val observe: () -> A11yInputEditorKey?,
    ) {
        val secret get() = session.secret
        private var attempted = false

        private fun valid(): Boolean {
            if (current !== session || session.owner != owner) return false
            val focused = runCatching { observe() }.getOrNull()
            return synchronized(this@A11yInputMethodState) {
                if (current !== session || session.owner != owner) return@synchronized false
                if (focused != owner) current = null
                current === session
            }
        }

        private fun readSurrounding(): Surrounding {
            if (secret) return Surrounding.Unavailable
            if (!valid()) return Surrounding.Invalid
            val result = runCatching { session.connection.surrounding() }.getOrNull()
            if (!valid()) return Surrounding.Invalid
            return if (result != null && result.complete()) Surrounding.Ok(result) else Surrounding.Unavailable
        }

        fun read(): String? = synchronized(session) { (readSurrounding() as? Surrounding.Ok)?.text?.text }

        /** 只给提交后那次读屏补一次,不在此后的每次读屏里查询用户正在输入的内容。 */
        fun readAfterCommit(): String? = synchronized(session) {
            if (!session.pendingReadback) return null
            session.pendingReadback = false
            (readSurrounding() as? Surrounding.Ok)?.text?.text
        }

        /**
         * 严格区分「未发送即中止」与「已尝试提交但结果未知」:
         * 只有真正进入 commit 调用后才可能返回 Sent / Uncertain;此前任何焦点漂移、会话失效或全选失败都绝不返回 Uncertain。
         */
        fun replace(text: String): Delivery = synchronized(session) {
            if (attempted) return Delivery.Uncertain
            val connection = session.connection
            if (secret) {
                if (!valid()) return Delivery.NotSent
                // 不查询密码长度或内容。全选和提交都发给这次 start 捕获的连接。
                if (runCatching { connection.selectAll() }.isFailure) {
                    return if (valid()) Delivery.Fallback else Delivery.NotSent
                }
            } else {
                val before = when (val s = readSurrounding()) {
                    is Surrounding.Ok -> s.text
                    Surrounding.Invalid -> return Delivery.NotSent
                    Surrounding.Unavailable -> return Delivery.Fallback
                }
                // offset == -1 时无法假设绝对起点为 0,哪怕看似已全选或为空框也要走 selectAll 后再复核正文与全选。
                if (before.unknownOffset || !before.allSelected()) {
                    val selectResult = if (before.unknownOffset) {
                        runCatching { connection.selectAll() }
                    } else {
                        runCatching { connection.select(before.text.length) }
                    }
                    if (selectResult.isFailure) {
                        return if (valid()) Delivery.Fallback else Delivery.NotSent
                    }
                    val selected = when (val s = readSurrounding()) {
                        is Surrounding.Ok -> s.text
                        Surrounding.Invalid -> return Delivery.NotSent
                        Surrounding.Unavailable -> return Delivery.Fallback
                    }
                    if (!selected.allSelected() || before.text != selected.text) {
                        return if (valid()) Delivery.Fallback else Delivery.NotSent
                    }
                }
            }
            if (!valid()) return Delivery.NotSent
            synchronized(this@A11yInputMethodState) {
                if (current !== session || session.owner != owner) return Delivery.NotSent
                attempted = true
                try {
                    connection.commit(text)
                    session.pendingReadback = !secret
                    Delivery.Sent
                } catch (_: Exception) {
                    Delivery.Uncertain
                }
            }
        }
    }
}
