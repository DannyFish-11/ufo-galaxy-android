package com.wangzan101.mika.cap.phone.a11y

import android.text.InputType
import com.wangzan101.mika.cap.phone.a11y.A11yInputMethodState.Delivery
import com.wangzan101.mika.core.screen.uistate.UiElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class A11yInputMethodStateTest {
    private val owner = A11yInputEditorKey(7, 42, "com.example", Any())
    private val state = A11yInputMethodState()
    private val connection = FakeConnection()

    private class FakeConnection : EditorConnection {
        var value: EditorText? = EditorText("旧😀", 0, 3, 3)
        var reads = 0
        var selects = 0
        var selectRanges = 0
        var selectAlls = 0
        val commits = mutableListOf<String>()
        var duringRead = {}
        var afterSelect = {}
        var onSelectAll = {}
        var onCommit = {}

        override fun surrounding(): EditorText? {
            reads++
            duringRead()
            return value
        }

        override fun select(length: Int) {
            selects++
            selectRanges++
            value = EditorText(requireNotNull(value).text, 0, 0, length)
            afterSelect()
        }

        override fun selectAll() {
            selects++
            selectAlls++
            onSelectAll()
            afterSelect()
        }

        override fun commit(text: String) {
            commits += text
            value = EditorText(text, 0, text.length, text.length)
            onCommit()
        }
    }

    private fun start(target: A11yInputEditorKey = owner, type: Int = InputType.TYPE_CLASS_TEXT) {
        state.start(target.packageName, type, target, connection)
    }

    private fun uiField(name: String, hint: Boolean = false, placeholder: String? = null) = UiElement(
        ref = "@e1", role = "EditText", name = name, centerX = 100, centerY = 100,
        bounds = listOf(10, 10, 200, 100), resourceId = "input", clickable = true,
        editable = true, scrollable = false, hint = hint, focused = true, placeholder = placeholder,
    )

    @Test fun missingOrInconsistentStartNeverBindsToTheRequestedTarget() {
        assertNull(state.editor(owner) { owner })
        val text = InputType.TYPE_CLASS_TEXT
        state.start(owner.packageName, text, null, connection)
        assertFalse(state.active)
        state.start("other", text, owner, connection)
        assertFalse(state.active)
        state.start(owner.packageName, text, owner, null)
        assertFalse(state.active)
        start(owner.copy(displayId = -1))
        assertFalse(state.active)
        start(owner.copy(windowId = -1))
        assertFalse(state.active)
        start(type = InputType.TYPE_NULL)
        assertFalse(state.active)
    }

    @Test fun samePackageAndResourceDoNotIdentifyADisplayWindowOrVirtualChild() {
        start()
        for (other in listOf(owner.copy(displayId = 0), owner.copy(windowId = 43), owner.copy(node = Any()),
            owner.copy(uniqueId = "second"), owner.copy(packageName = "other"))) {
            assertNull(state.editor(other) { other })
            assertNull(state.editor(owner) { other }!!.read())
            assertFalse(state.active)
            start()
        }
        assertEquals(0, connection.reads)
        assertTrue(connection.commits.isEmpty())
    }

    @Test fun mainAndVirtualDisplaysReplaceOnceAndReadTheLiveText() {
        for (display in listOf(0, 7)) {
            val target = owner.copy(displayId = display)
            start(target)
            val editor = state.editor(target) { target.copy() }!!
            assertFalse(state.hasPendingReadback)
            assertEquals(Delivery.Sent, editor.replace("你好👋"))
            assertTrue(state.hasPendingReadback)
            assertEquals("你好👋", editor.read())
            assertTrue(state.hasPendingReadback)
            assertEquals("你好👋", state.editor(target) { target }!!.readAfterCommit())
            assertFalse(state.hasPendingReadback)
            assertNull(editor.readAfterCommit())
            assertEquals(Delivery.Uncertain, editor.replace("你好👋"))
        }
        assertEquals(2, connection.selects)
        assertEquals(listOf("你好👋", "你好👋"), connection.commits)
    }

    @Test fun fieldsThatOnlyUseVisiblePasswordToTurnOffSuggestionsStayReadable() {
        start(type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        assertFalse(state.protects(owner.node))
        assertFalse(state.editor(owner) { owner }!!.secret)
    }

    @Test fun passwordFromEitherSourceIsWriteOnlyEvenIfTheConnectionWouldReturnPlaintext() {
        for (type in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            start(type = InputType.TYPE_CLASS_TEXT or type or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            assertTrue(state.protects(owner.node))
            assertNull(state.editor(owner) { owner }!!.read())
        }
        start(type = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        assertTrue(state.editor(owner) { owner }!!.secret)
        val secret = owner.copy(secret = true)
        start(secret)
        val editor = state.editor(secret) { secret }!!
        assertNull(editor.read())
        assertEquals(Delivery.Sent, editor.replace("密码🔑"))
        assertFalse(state.hasPendingReadback)
        assertNull(editor.read())
        assertEquals(0, connection.reads)
        assertEquals(1, connection.selects)
        assertEquals(listOf("密码🔑"), connection.commits)
    }

    @Test fun invalidSurroundingOrUnconfirmedSelectionAllowsFallbackBeforeCommit() {
        start()
        val editor = state.editor(owner) { owner }!!
        for (value in listOf(null, EditorText("x", -2, 0, 0), EditorText("x", 1, 0, 1),
            EditorText("x", 0, 2, 0), EditorText("x", UNKNOWN_OFFSET, -1, 0),
            EditorText("x", UNKNOWN_OFFSET, 0, 2), EditorText("x".repeat(SURROUNDING_LIMIT), 0, 0, 0),
            EditorText("x".repeat(SURROUNDING_LIMIT), UNKNOWN_OFFSET, 0, 0))) {
            connection.value = value
            assertNull(editor.read())
            assertEquals(Delivery.Fallback, editor.replace("new"))
        }
        connection.value = EditorText("old", 0, 1, 1)
        connection.afterSelect = { connection.value = EditorText("old", 0, 1, 1) }
        assertEquals(Delivery.Fallback, editor.replace("new"))
        assertEquals(1, connection.selectRanges)
        assertEquals(0, connection.selectAlls)
        assertTrue(connection.commits.isEmpty())
    }

    @Test fun unknownOffsetUsesSelectAllAndVerifiesBeforeCommitForEmptyAndNonEmptyFields() {
        // WebView / Chromium 默认回退恒返回 offset = -1:空框与非空框都应走 selectAll + 复核 + commit + 读回。
        val webConn = FakeConnection().apply {
            value = EditorText("", UNKNOWN_OFFSET, 0, 0)
            onSelectAll = {
                val cur = requireNotNull(value)
                value = EditorText(cur.text, UNKNOWN_OFFSET, 0, cur.text.length)
            }
            onCommit = {
                val cur = requireNotNull(value)
                value = EditorText(cur.text, UNKNOWN_OFFSET, cur.text.length, cur.text.length)
            }
        }
        state.start(owner.packageName, InputType.TYPE_CLASS_TEXT, owner, webConn)
        val emptyEditor = state.editor(owner) { owner }!!
        assertEquals("", emptyEditor.read())
        assertEquals(Delivery.Sent, emptyEditor.replace("你好"))
        assertEquals("你好", emptyEditor.read())
        assertEquals("你好", state.editor(owner) { owner }!!.readAfterCommit())
        assertEquals(0, webConn.selectRanges)
        assertEquals(1, webConn.selectAlls)

        webConn.value = EditorText("old text", UNKNOWN_OFFSET, 8, 8)
        val nonEmptyEditor = state.editor(owner) { owner }!!
        assertEquals("old text", nonEmptyEditor.read())
        assertEquals(Delivery.Sent, nonEmptyEditor.replace("new text"))
        assertEquals("new text", nonEmptyEditor.read())
        assertEquals("new text", state.editor(owner) { owner }!!.readAfterCommit())
        assertEquals(0, webConn.selectRanges)
        assertEquals(2, webConn.selectAlls)
        assertEquals(listOf("你好", "new text"), webConn.commits)
    }

    @Test fun unknownOffsetFailsClosedToFallbackWhenSelectAllRevealsLongerOrTruncatedText() {
        // 空框全选后若露出原正文,说明此前窗口并非完整空框,必须安全退回 Fallback。
        val emptyRevealed = FakeConnection().apply {
            value = EditorText("", UNKNOWN_OFFSET, 0, 0)
            onSelectAll = { value = EditorText("hidden", UNKNOWN_OFFSET, 0, 6) }
        }
        state.start(owner.packageName, InputType.TYPE_CLASS_TEXT, owner, emptyRevealed)
        assertEquals(Delivery.Fallback, state.editor(owner) { owner }!!.replace("typed"))
        assertEquals(0, emptyRevealed.selectRanges)
        assertEquals(1, emptyRevealed.selectAlls)
        assertTrue(emptyRevealed.commits.isEmpty())

        // 非空框全选后若正文变长、截断或出现正偏移,必须安全退回 Fallback。
        val grewConn = FakeConnection().apply {
            value = EditorText("tail", UNKNOWN_OFFSET, 4, 4)
            onSelectAll = { value = EditorText("head tail", UNKNOWN_OFFSET, 0, 9) }
        }
        state.start(owner.packageName, InputType.TYPE_CLASS_TEXT, owner, grewConn)
        assertEquals(Delivery.Fallback, state.editor(owner) { owner }!!.replace("typed"))
        assertTrue(grewConn.commits.isEmpty())

        val truncatedConn = FakeConnection().apply {
            value = EditorText("tail", UNKNOWN_OFFSET, 4, 4)
            onSelectAll = {
                val huge = "x".repeat(SURROUNDING_LIMIT)
                value = EditorText(huge, UNKNOWN_OFFSET, 0, huge.length)
            }
        }
        state.start(owner.packageName, InputType.TYPE_CLASS_TEXT, owner, truncatedConn)
        assertEquals(Delivery.Fallback, state.editor(owner) { owner }!!.replace("typed"))
        assertTrue(truncatedConn.commits.isEmpty())

        val positiveOffsetConn = FakeConnection().apply {
            value = EditorText("tail", UNKNOWN_OFFSET, 4, 4)
            onSelectAll = { value = EditorText("tail", 1, 0, 4) }
        }
        state.start(owner.packageName, InputType.TYPE_CLASS_TEXT, owner, positiveOffsetConn)
        assertEquals(Delivery.Fallback, state.editor(owner) { owner }!!.replace("typed"))
        assertTrue(positiveOffsetConn.commits.isEmpty())
    }

    @Test fun secretSelectAllFailureNeverReportsUncertain() {
        val secret = owner.copy(secret = true)
        start(secret)
        val editor = state.editor(secret) { secret }!!
        connection.onSelectAll = { error("selectAll unsupported") }
        assertEquals(Delivery.Fallback, editor.replace("secret1"))
        assertTrue(connection.commits.isEmpty())

        var focused: A11yInputEditorKey? = secret
        val drifting = state.editor(secret) { focused }!!
        connection.onSelectAll = { focused = secret.copy(displayId = 0); error("focus lost") }
        assertEquals(Delivery.NotSent, drifting.replace("secret2"))
        assertTrue(connection.commits.isEmpty())
        assertFalse(state.active)
    }

    @Test fun focusMovesAfterSelectionOrDuringReadReportsNotSent() {
        start()
        var focused = owner
        val editor = state.editor(owner) { focused }!!
        connection.afterSelect = { focused = owner.copy(displayId = 0) }
        assertEquals(Delivery.NotSent, editor.replace("wrong screen"))
        assertTrue(connection.commits.isEmpty())
        assertFalse(state.active)

        val secret = owner.copy(secret = true)
        start(secret)
        var secretFocused = secret
        val secretEditor = state.editor(secret) { secretFocused }!!
        connection.afterSelect = { secretFocused = secret.copy(displayId = 0) }
        assertEquals(Delivery.NotSent, secretEditor.replace("wrong screen secret"))
        assertTrue(connection.commits.isEmpty())
        assertFalse(state.active)

        start()
        connection.duringRead = { state.focusChanged(owner.displayId, owner.windowId, Any()) }
        assertNull(state.editor(owner) { owner }!!.read())
        assertFalse(state.active)

        start()
        connection.duringRead = { state.focusChanged(owner.displayId, owner.windowId, Any()) }
        assertEquals(Delivery.NotSent, state.editor(owner) { owner }!!.replace("drifted during read"))
        assertTrue(connection.commits.isEmpty())
        assertFalse(state.active)
    }

    @Test fun restartBetweenValidationAndDispatchReportsNotSentAndCannotRedirectEitherConnection() {
        val next = FakeConnection()
        val secret = owner.copy(secret = true)
        start(secret)
        val editor = state.editor(secret) { secret }!!
        connection.afterSelect = { state.start(secret.packageName, InputType.TYPE_CLASS_TEXT, secret, next) }
        assertEquals(Delivery.NotSent, editor.replace("no"))
        assertTrue(connection.commits.isEmpty())
        assertTrue(next.commits.isEmpty())
        assertEquals(Delivery.Sent, state.editor(secret) { secret }!!.replace("yes"))
        assertEquals(listOf("yes"), next.commits)
    }

    @Test fun focusReturnsToTheSameNodeAfterAWindowSwitchButTheOldSessionStaysInvalid() {
        start()
        val old = state.editor(owner) { owner }!!
        state.focusChanged(owner.displayId, owner.windowId + 1, owner.node, owner.packageName)
        state.focusChanged(owner.displayId, owner.windowId, owner.node, owner.packageName)
        assertNull(old.read())
        assertEquals(Delivery.NotSent, old.replace("stale"))
        assertTrue(connection.commits.isEmpty())
        assertFalse(state.active)
    }

    @Test fun multiDisplayFocusEventsOnlyInvalidateOnSameDisplaySamePackageOrUnknownPackage() {
        start()
        state.focusChanged(displayId = 0, windowId = 99, node = Any(), packageName = "com.user.other")
        assertTrue(state.active)

        state.focusChanged(displayId = 0, windowId = 99, node = Any(), packageName = owner.packageName)
        assertFalse(state.active)

        start()
        state.focusChanged(displayId = 0, windowId = 99, node = Any(), packageName = null)
        assertFalse(state.active)

        start()
        state.focusChanged(displayId = -1, windowId = owner.windowId, node = owner.node, packageName = "com.user.other")
        assertFalse(state.active)
    }

    @Test fun multiDisplayOwnFocusResolvesUniqueMainAndVirtualDisplayEditorsAndFailsClosedOnAmbiguity() {
        val mainEditor = A11yInputEditorKey(0, 10, "com.user.chat", Any())
        val virtualEditor = A11yInputEditorKey(7, 42, "com.agent.shop", Any())
        val mainWindow = FocusedWindowSnapshot(0, 0, 10, true, "com.user.chat", mainEditor)
        val virtualWindow = FocusedWindowSnapshot(7, 7, 42, true, "com.agent.shop", virtualEditor)

        // Android 14+ 主屏与虚拟屏同时存在 isFocused 窗口时,可各自唯一解析。
        assertEquals(virtualEditor, resolveUniqueFocusedEditor("com.agent.shop", listOf(mainWindow, virtualWindow)))
        assertEquals(mainEditor, resolveUniqueFocusedEditor("com.user.chat", listOf(mainWindow, virtualWindow)))

        // 主屏焦点为系统窗口时不影响虚拟屏唯一应用焦点解析。
        val systemWindow = FocusedWindowSnapshot(0, 0, 1, false, "com.android.systemui", null)
        assertEquals(virtualEditor, resolveUniqueFocusedEditor("com.agent.shop", listOf(systemWindow, virtualWindow)))

        // 同包在主屏和虚拟屏同时存在焦点窗口(即使另一屏没有可读编辑器)时必须 fail-closed。
        val samePkgOnMainWithEditor = FocusedWindowSnapshot(0, 0, 11, true, "com.agent.shop", A11yInputEditorKey(0, 11, "com.agent.shop", Any()))
        val samePkgOnMainNoEditor = FocusedWindowSnapshot(0, 0, 11, true, "com.agent.shop", null)
        assertNull(resolveUniqueFocusedEditor("com.agent.shop", listOf(samePkgOnMainWithEditor, virtualWindow)))
        assertNull(resolveUniqueFocusedEditor("com.agent.shop", listOf(samePkgOnMainNoEditor, virtualWindow)))

        // 存在不可读焦点应用窗口(包名未知,无法证明不是同一应用)时必须 fail-closed。
        val unreadableAppWindow = FocusedWindowSnapshot(0, 0, 12, true, null, null)
        assertNull(resolveUniqueFocusedEditor("com.agent.shop", listOf(unreadableAppWindow, virtualWindow)))

        // 同屏多个相关焦点窗口或屏号不一致时必须 fail-closed。
        val secondOnVirtual = FocusedWindowSnapshot(7, 7, 43, true, "com.agent.shop", A11yInputEditorKey(7, 43, "com.agent.shop", Any()))
        assertNull(resolveUniqueFocusedEditor("com.agent.shop", listOf(virtualWindow, secondOnVirtual)))
        val mismatchedDisplay = virtualWindow.copy(windowDisplayId = 0)
        assertNull(resolveUniqueFocusedEditor("com.agent.shop", listOf(mismatchedDisplay)))
    }

    @Test fun applyCommitReadbackUpdatesFrozenTextWithoutClobberingEmptyHintSemantics() {
        val hintField = uiField(name = "搜索商品", hint = true, placeholder = "搜索商品")
        assertEquals(hintField.copy(name = "蓝牙耳机", hint = false), applyCommitReadback(hintField, "蓝牙耳机"))
        assertEquals(hintField.copy(name = "搜索商品", hint = false), applyCommitReadback(hintField, "搜索商品"))
        assertEquals(hintField, applyCommitReadback(hintField, ""))

        val hintWithoutPlaceholder = uiField(name = "请输入", hint = true, placeholder = null)
        assertEquals(hintWithoutPlaceholder, applyCommitReadback(hintWithoutPlaceholder, ""))

        val frozenWithPlaceholder = uiField(name = "旧文字", hint = false, placeholder = "搜索商品")
        assertEquals(frozenWithPlaceholder.copy(name = "搜索商品", hint = true), applyCommitReadback(frozenWithPlaceholder, ""))

        val frozenWithoutPlaceholder = uiField(name = "旧文字", hint = false, placeholder = null)
        assertEquals(frozenWithoutPlaceholder.copy(name = "", hint = false), applyCommitReadback(frozenWithoutPlaceholder, ""))
    }

    @Test fun shouldBlockInputPackageStopsBlankDeniedAndSensitiveOwnUiEarly() {
        assertTrue(shouldBlockInputPackage(null, "com.wangzan101.mika", sensitiveUi = false, denied = false))
        assertTrue(shouldBlockInputPackage("  ", "com.wangzan101.mika", sensitiveUi = false, denied = false))
        assertTrue(shouldBlockInputPackage("com.bank.app", "com.wangzan101.mika", sensitiveUi = false, denied = true))
        assertTrue(shouldBlockInputPackage("com.wangzan101.mika", "com.wangzan101.mika", sensitiveUi = true, denied = false))
        assertFalse(shouldBlockInputPackage("com.wangzan101.mika", "com.wangzan101.mika", sensitiveUi = false, denied = false))
        assertFalse(shouldBlockInputPackage("com.agent.shop", "com.wangzan101.mika", sensitiveUi = true, denied = false))
    }

    @Test fun disconnectWhileReadingDropsTheResultAndDoesNotBlockTheNewSession() {
        start()
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        connection.duringRead = { reading.countDown(); resume.await(5, TimeUnit.SECONDS); Unit }
        val editor = state.editor(owner) { owner }!!
        var result: String? = "stale"
        val worker = thread { result = editor.read() }
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            state.finish()
            assertNull(state.editor(owner) { owner })
            state.start(owner.packageName, InputType.TYPE_CLASS_TEXT, owner, FakeConnection())
            assertEquals("旧😀", state.editor(owner) { owner }!!.read())
        } finally {
            resume.countDown()
            worker.join(5_000)
        }
        assertFalse(worker.isAlive)
        assertNull(result)
        assertEquals(Delivery.NotSent, editor.replace("late"))
    }

    @Test fun concurrentRetriesAndLostCommitReplyNeverSendTwice() {
        start()
        val editor = state.editor(owner) { owner }!!
        connection.onCommit = { error("reply lost") }
        val workers = List(2) { thread { editor.replace("one") } }
        workers.forEach { it.join(5_000); assertFalse(it.isAlive) }
        assertEquals(Delivery.Uncertain, editor.replace("one"))
        assertEquals(listOf("one"), connection.commits)
    }

    private class FakeTreeNode(
        val id: String,
        val focused: Boolean = false,
        val editable: Boolean = false,
        val visible: Boolean = true,
        val enabled: Boolean = true,
        val inWindow: Boolean = true,
        val children: List<FakeTreeNode> = emptyList(),
    )

    private fun resolveNode(root: FakeTreeNode, maxNodes: Int = MAX_FOCUS_SCAN_NODES): FakeTreeNode? =
        resolveFocusedEditorNode(
            root = root,
            isFocused = { it.focused },
            isEditable = { it.editable },
            isVisible = { it.visible },
            isEnabled = { it.enabled },
            isInWindow = { it.inWindow },
            childrenOf = { it.children },
            maxNodes = maxNodes,
        )

    @Test fun webViewContainerResolvesUniqueFocusedEditableChildAndFailsClosedOnAmbiguity() {
        val direct = FakeTreeNode("native", focused = true, editable = true)
        assertEquals(direct, resolveNode(direct))

        // WebView / FrameLayout 外层容器 isFocused=false, isEditable=false 时解析唯一聚焦可编辑虚拟子节点。
        val input = FakeTreeNode("dom-input", focused = true, editable = true)
        val other = FakeTreeNode("dom-other", focused = false, editable = true)
        val webView = FakeTreeNode("webview", focused = false, editable = false, children = listOf(other, input))
        val frame = FakeTreeNode("frame", focused = false, editable = false, children = listOf(webView))
        assertEquals(input, resolveNode(frame))

        // 容器自身 isFocused=true 但不可编辑时,也应优先解析内部唯一聚焦可编辑子节点。
        val focusedContainer = FakeTreeNode("focused-webview", focused = true, editable = false, children = listOf(input))
        assertEquals(input, resolveNode(focusedContainer))

        // 子树出现多个聚焦可编辑节点时必须 fail-closed。
        val secondInput = FakeTreeNode("dom-input-2", focused = true, editable = true)
        val ambiguous = FakeTreeNode("ambiguous-webview", focused = false, editable = false, children = listOf(input, secondInput))
        assertNull(resolveNode(ambiguous))

        // 唯一聚焦可编辑子节点不可见/不可用/跨窗口时必须 fail-closed,不得回落到外层容器。
        val hiddenInput = FakeTreeNode("hidden-input", focused = true, editable = true, visible = false)
        assertNull(resolveNode(FakeTreeNode("focused-wrap", focused = true, editable = false, children = listOf(hiddenInput))))
        val wrongWindowInput = FakeTreeNode("wrong-win", focused = true, editable = true, inWindow = false)
        assertNull(resolveNode(FakeTreeNode("focused-wrap-2", focused = true, editable = false, children = listOf(wrongWindowInput))))

        // 无聚焦可编辑后代时:自绘自定义编辑器(自身聚焦)可解析,未聚焦容器则 fail-closed。
        val customCanvas = FakeTreeNode("custom-editor", focused = true, editable = false, children = listOf(other))
        assertEquals(customCanvas, resolveNode(customCanvas))
        val unfocusedContainer = FakeTreeNode("unfocused-frame", focused = false, editable = false, children = listOf(other))
        assertNull(resolveNode(unfocusedContainer))

        // 超过扫描上限无法证明唯一性时 fail-closed。
        assertNull(resolveNode(frame, maxNodes = 2))
    }

    @Test fun webViewContainerFocusEventKeepsSessionOnlyWhileChildStaysFocused() {
        start()
        val container = Any()
        state.focusChanged(owner.displayId, owner.windowId, container, owner.packageName, containerKeepingOwner = true)
        assertTrue(state.active)

        state.focusChanged(owner.displayId, owner.windowId, container, owner.packageName, containerKeepingOwner = false)
        assertFalse(state.active)
    }

    @Test fun pendingSessionSurvivesAmsLagBindsOnceAfterVerificationAndProtectsSecretsEarly() {
        val virtualOwner = A11yInputEditorKey(7, 42, "com.agent.shop", Any(), resourceId = "com.agent.shop:id/search")
        val mainWindow = FocusedWindowSnapshot(0, 0, 10, true, "com.user.launcher", A11yInputEditorKey(0, 10, "com.user.launcher", Any()))
        var windows = listOf(mainWindow)

        // IMMS onStartInput 先于 AMS 刷新 windowsOnAllDisplays:先保留待绑定会话,不丢失连接。
        state.startPending("com.agent.shop", InputType.TYPE_CLASS_TEXT, connection, fieldId = 101)
        assertTrue(state.active)
        assertTrue(state.hasPendingFor("com.agent.shop"))
        assertNull(state.activeOwner())

        // AMS 尚未切到虚拟屏时无法绑定,但不销毁待绑定连接。
        assertNull(state.editor(virtualOwner, observe = { resolveUniqueFocusedEditor("com.agent.shop", windows) }))
        assertTrue(state.hasPendingFor("com.agent.shop"))

        // 期间主屏无关包事件与目标包 AMS 聚焦到达事件均不误杀待绑定会话。
        state.focusChanged(displayId = 0, windowId = 10, node = Any(), packageName = "com.user.launcher")
        state.focusChanged(displayId = 7, windowId = 42, node = virtualOwner.node, packageName = "com.agent.shop")
        assertTrue(state.hasPendingFor("com.agent.shop"))

        // AMS 更新后,若仍存在同包双屏焦点冲突或 fieldId 冲突则继续 fail-closed。
        val virtualWindow = FocusedWindowSnapshot(7, 7, 42, true, "com.agent.shop", virtualOwner)
        val samePkgOnMain = FocusedWindowSnapshot(0, 0, 11, true, "com.agent.shop", A11yInputEditorKey(0, 11, "com.agent.shop", Any()))
        windows = listOf(samePkgOnMain, virtualWindow)
        assertNull(state.editor(virtualOwner, observe = { resolveUniqueFocusedEditor("com.agent.shop", windows) }))

        windows = listOf(mainWindow, virtualWindow)
        assertNull(state.editor(
            virtualOwner,
            observe = { resolveUniqueFocusedEditor("com.agent.shop", windows) },
            verifyFieldId = { _, _ -> false },
        ))
        assertTrue(connection.commits.isEmpty())

        // 唯一焦点与 fieldId 校验通过后完成单次绑定并正常提交读回,且不能改绑其他目标。
        val editor = state.editor(
            virtualOwner,
            observe = { resolveUniqueFocusedEditor("com.agent.shop", windows) },
            verifyFieldId = { id, key -> id == 101 && key.resourceId == "com.agent.shop:id/search" },
        )!!
        assertFalse(state.hasPendingFor("com.agent.shop"))
        assertEquals(virtualOwner, state.activeOwner())
        assertNull(state.editor(virtualOwner.copy(node = Any()), observe = { virtualOwner }))
        assertEquals(Delivery.Sent, editor.replace("手机壳"))
        assertEquals("手机壳", editor.read())

        // 延迟绑定期间密码框属性同样立即生效:未绑定前即保护目标包(不误伤无关包),绑定后仍只写不读。
        val secretConn = FakeConnection()
        state.startPending("com.agent.bank", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, secretConn)
        val pwdNode = Any()
        assertTrue(state.protects(pwdNode, "com.agent.bank"))
        assertTrue(state.protects(pwdNode, null))
        assertFalse(state.protects(pwdNode, "com.user.other"))
        val pwdOwner = A11yInputEditorKey(7, 50, "com.agent.bank", pwdNode)
        val secretEditor = state.editor(pwdOwner, observe = { pwdOwner })!!
        assertTrue(secretEditor.secret)
        assertTrue(state.protects(pwdNode, "com.agent.bank"))
        assertFalse(state.protects(Any(), "com.agent.bank"))
        assertNull(secretEditor.read())
        assertEquals(Delivery.Sent, secretEditor.replace("s3cr3t"))
        assertEquals(0, secretConn.reads)
        assertEquals(listOf("s3cr3t"), secretConn.commits)
    }

    @Test fun pendingSessionFinishOrInvalidFocusRaceNeverBindsStaleConnection() {
        val observing = CountDownLatch(1)
        val resume = CountDownLatch(1)
        state.startPending(owner.packageName, InputType.TYPE_CLASS_TEXT, connection)
        var bound: A11yInputMethodState.Editor? = null
        val worker = thread {
            bound = state.editor(owner, observe = {
                observing.countDown()
                resume.await(5, TimeUnit.SECONDS)
                owner
            })
        }
        try {
            assertTrue(observing.await(5, TimeUnit.SECONDS))
            state.finish()
        } finally {
            resume.countDown()
            worker.join(5_000)
        }
        assertFalse(worker.isAlive)
        assertNull(bound)
        assertFalse(state.active)

        state.startPending(owner.packageName, InputType.TYPE_CLASS_TEXT, connection)
        state.focusChanged(displayId = 0, windowId = 1, node = null, packageName = null)
        assertFalse(state.active)

        state.startPending(owner.packageName, InputType.TYPE_CLASS_TEXT, connection)
        state.focusChanged(displayId = -1, windowId = 1, node = null, packageName = owner.packageName)
        assertFalse(state.active)
    }
}
