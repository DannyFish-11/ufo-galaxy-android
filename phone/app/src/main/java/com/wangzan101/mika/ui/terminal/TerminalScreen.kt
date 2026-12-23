package com.wangzan101.mika.ui.terminal

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.core.workspace.SandboxError
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.terminal.TerminalSession
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaRadius
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** 终端页的入口:打开(或附着)这个工作区或对话的会话,把状态交给 [TerminalScreen]。 */
@Composable
internal fun TerminalRoute(
    app: MikaApp,
    conversationId: String?,
    workspaceKey: WorkspaceKey?,
    title: String?,
    onDone: () -> Unit,
) {
    val targetKey = workspaceKey ?: WorkspaceResolver.resolveFor(app, requireNotNull(conversationId))
    var attempt by remember { mutableIntStateOf(0) }
    var session by remember {
        mutableStateOf(
            (if (workspaceKey != null) app.terminals.sessionForWorkspace(workspaceKey)
            else app.terminals.session(requireNotNull(conversationId)))
                ?.takeIf { it.phase.value == TerminalSession.Phase.Running },
        )
    }
    var opening by remember { mutableStateOf(session == null) }
    var error by remember { mutableStateOf<SandboxError?>(null) }

    LaunchedEffect(conversationId, workspaceKey, attempt) {
        if (session != null) { opening = false; return@LaunchedEffect }
        opening = true
        error = null
        try {
            session = if (workspaceKey != null) app.terminals.openWorkspace(workspaceKey, title)
            else app.terminals.open(requireNotNull(conversationId), title)
        } catch (e: SandboxError) {
            error = e
        } catch (e: Exception) {
            error = SandboxError("terminal_failed", e.message ?: "terminal failed", recoverable = true)
        } finally {
            opening = false
        }
    }

    val closed = remember { MutableStateFlow(TerminalSession.Phase.Closed) }
    val noExit = remember { MutableStateFlow<Int?>(null) }
    val phase by (session?.phase ?: closed).collectAsState()
    val exitCode by (session?.exitCode ?: noExit).collectAsState()
    val network = session?.network ?: app.sandboxState.networkAllowed
    val running = app.taskState.activeConversations.collectAsState().value.any { WorkspaceResolver.resolveFor(app, it) == targetKey }

    TerminalScreen(
        session = session,
        conversationTitle = title,
        network = network,
        taskRunning = running,
        opening = opening,
        error = error,
        phase = phase,
        exitCode = exitCode,
        onRetry = {
            session?.let {
                if (workspaceKey != null) app.terminals.closeWorkspace(workspaceKey)
                else app.terminals.close(requireNotNull(conversationId))
            }
            session = null
            attempt++
        },
        onClose = {
            if (workspaceKey != null) app.terminals.closeWorkspace(workspaceKey)
            else app.terminals.close(requireNotNull(conversationId))
            onDone()
        },
        onBack = onDone,
    )
}

@Composable
private fun TerminalScreen(
    session: TerminalSession?,
    conversationTitle: String?,
    network: Boolean,
    taskRunning: Boolean,
    opening: Boolean,
    error: SandboxError?,
    phase: TerminalSession.Phase,
    exitCode: Int?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onBack: () -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    var confirmClose by remember { mutableStateOf(false) }
    var moreExpanded by remember(session) { mutableStateOf(false) }
    val finished = phase != TerminalSession.Phase.Running

    val modifierController = remember(session) { TerminalModifierController() }
    val modifiers by modifierController.state.collectAsState()
    val handle = remember(session, modifierController) {
        session?.let { createTerminalWebView(context, it, modifierController) }
    }
    LaunchedEffect(session, finished) {
        if (finished) {
            modifierController.reset()
            moreExpanded = false
        }
    }
    DisposableEffect(handle, modifierController) {
        onDispose {
            modifierController.reset()
            (handle?.view?.parent as? ViewGroup)?.removeView(handle.view)
            handle?.close()
        }
    }

    BackHandler {
        if (finished) onBack() else confirmClose = true
    }

    fun send(bytes: ByteArray) {
        val s = session ?: return
        runCatching { s.writeBytes(bytes) }
        handle?.focus()
    }

    PageBackground {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar(
                title = tr(R.string.terminal_title),
                left = MikaIcons.Back,
                onLeft = { if (finished) onBack() else confirmClose = true },
                leftLabel = stringResource(R.string.back),
                subtitle = listOfNotNull(
                    conversationTitle?.takeIf { it.isNotBlank() },
                    tr(if (network) R.string.terminal_network_on else R.string.terminal_network_off),
                ).joinToString(" · "),
                right = {
                    BarIconButton(
                        MikaIcons.Keyboard,
                        tr(R.string.terminal_keyboard),
                        onClick = { handle?.showKeyboard() },
                        enabled = handle != null && !finished,
                        modifier = Modifier.testTag("terminal-keyboard"),
                        iconSize = 20.dp,
                    )
                    BarIconButton(
                        MikaIcons.Copy,
                        tr(R.string.terminal_copy_all),
                        onClick = { handle?.copyAll() },
                        enabled = handle != null,
                        modifier = Modifier.testTag("terminal-copy-all"),
                        iconSize = 20.dp,
                    )
                    BarIconButton(
                        MikaIcons.Close,
                        tr(R.string.terminal_close),
                        onClick = { if (finished) onBack() else confirmClose = true },
                        modifier = Modifier.testTag("terminal-close"),
                        iconSize = 20.dp,
                    )
                },
            )

            if (taskRunning) {
                Text(
                    tr(R.string.terminal_task_running),
                    Modifier.fillMaxWidth().background(c.warn.copy(alpha = 0.12f)).padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MikaType.Hint,
                    color = c.warn,
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth().background(ConsoleBg)) {
                when {
                    opening -> Message(tr(R.string.terminal_preparing))
                    error != null -> ErrorBox(error, onRetry)
                    session == null -> Message(tr(R.string.terminal_unavailable))
                    else -> {
                        val h = handle
                        if (h != null) {
                            key(h) {
                                AndroidView(factory = { h.view }, modifier = Modifier.fillMaxSize())
                            }
                        } else {
                            Message(tr(R.string.terminal_unavailable))
                        }
                        if (finished) {
                            ResultBanner(phase, exitCode, onRetry, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                        }
                    }
                }
            }

            if (!opening && error == null && session != null && !finished) {
                ExtraKeys(
                    modifiers = modifiers,
                    moreExpanded = moreExpanded,
                    onKey = { send(modifierController.encodeKey(it)) },
                    onChar = { send(modifierController.encodeChar(it)) },
                    onCombo = { send(modifierController.encodeCombo(it)) },
                    onTapCtrl = { modifierController.tapCtrl(); handle?.focus() },
                    onLongPressCtrl = { modifierController.longPressCtrl(); handle?.focus() },
                    onTapAlt = { modifierController.tapAlt(); handle?.focus() },
                    onLongPressAlt = { modifierController.longPressAlt(); handle?.focus() },
                    onToggleMore = { moreExpanded = !moreExpanded; handle?.focus() },
                )
            }
        }
    }

    if (confirmClose) {
        MikaDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(tr(R.string.terminal_close_title)) },
            text = { Text(tr(R.string.terminal_close_body)) },
            confirmButton = {
                TextButton({ confirmClose = false; onClose() }) { Text(tr(R.string.terminal_close_confirm), color = c.bad) }
            },
            dismissButton = {
                TextButton({ confirmClose = false }) { Text(tr(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopStart) {
        Text(text, style = MikaType.Body, color = ConsoleDim)
    }
}

@Composable
private fun ErrorBox(error: SandboxError, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text(errorText(error), style = MikaType.Body, color = ConsoleFg)
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onRetry) { Text(tr(R.string.terminal_retry), color = MikaTheme.colors.ink) }
    }
}

@Composable
private fun ResultBanner(phase: TerminalSession.Phase, exitCode: Int?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    Row(
        modifier.fillMaxWidth().background(c.surface.copy(alpha = 0.96f)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(resultText(phase, exitCode), Modifier.weight(1f), style = MikaType.Body, color = c.ink)
        TextButton(onClick = onRetry) { Text(tr(R.string.terminal_retry), color = c.ink) }
    }
}

@Composable
internal fun ExtraKeys(
    modifiers: TerminalModifiers,
    moreExpanded: Boolean,
    onKey: (TerminalKey) -> Unit,
    onChar: (Char) -> Unit,
    onCombo: (TerminalCombo) -> Unit,
    onTapCtrl: () -> Unit,
    onLongPressCtrl: () -> Unit,
    onTapAlt: () -> Unit,
    onLongPressAlt: () -> Unit,
    onToggleMore: () -> Unit,
) {
    val c = MikaTheme.colors
    Column(Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        if (moreExpanded) {
            MorePanel(onKey = onKey, onChar = onChar, onCombo = onCombo)
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        }
        // 快捷栏含倒 T 方向键，固定从左到右排列，避免 RTL 语言把左右箭头镜像。
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp).testTag("terminal-extra-keys"),
            ) {
                // 窄屏或大字体下每行改为可横向滚动，按键保留最小宽度，文字不被挤没。
                val compact = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f
                val slot: RowScope.() -> Modifier = {
                    if (compact) Modifier.width(CompactKeyWidth) else Modifier.weight(1f)
                }
                val rowModifier = if (compact) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(rowModifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Key("Esc", "terminal-key-esc", onClick = { onKey(TerminalKey.Esc) }, modifier = slot())
                        Key("Tab", "terminal-key-tab", onClick = { onKey(TerminalKey.Tab) }, modifier = slot())
                        ModifierKey("Ctrl", modifiers.ctrl, "terminal-key-ctrl", onTapCtrl, onLongPressCtrl, slot())
                        ModifierKey("Alt", modifiers.alt, "terminal-key-alt", onTapAlt, onLongPressAlt, slot())
                        Key("Home", "terminal-key-home", onClick = { onKey(TerminalKey.Home) }, modifier = slot())
                        RepeatableKey("↑", tr(R.string.terminal_key_up), "terminal-key-up", { onKey(TerminalKey.Up) }, slot())
                        Key("End", "terminal-key-end", onClick = { onKey(TerminalKey.End) }, modifier = slot())
                    }
                    val secondRowModifier = if (compact) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                    Row(secondRowModifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Key("/", "terminal-key-slash", onClick = { onChar('/') }, modifier = slot())
                        Key("-", "terminal-key-dash", onClick = { onChar('-') }, modifier = slot())
                        Key(
                            "^C",
                            "terminal-key-ctrl-c",
                            onClick = { onCombo(TerminalCombo.CtrlC) },
                            modifier = slot(),
                            contentDescription = "Ctrl+C, ${tr(R.string.terminal_combo_interrupt)}",
                        )
                        Key(
                            tr(R.string.terminal_key_more),
                            "terminal-key-more",
                            onClick = onToggleMore,
                            modifier = slot(),
                            active = moreExpanded,
                        )
                        RepeatableKey("←", tr(R.string.terminal_key_left), "terminal-key-left", { onKey(TerminalKey.Left) }, slot())
                        RepeatableKey("↓", tr(R.string.terminal_key_down), "terminal-key-down", { onKey(TerminalKey.Down) }, slot())
                        RepeatableKey("→", tr(R.string.terminal_key_right), "terminal-key-right", { onKey(TerminalKey.Right) }, slot())
                    }
                }
            }
        }
    }
}

@Composable
private fun MorePanel(
    onKey: (TerminalKey) -> Unit,
    onChar: (Char) -> Unit,
    onCombo: (TerminalCombo) -> Unit,
) {
    val c = MikaTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f
        val symbolColumns = if (compact) 6 else 8
        val comboColumns = if (compact) 2 else 3
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .testTag("terminal-more-panel"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PanelSectionLabel(tr(R.string.terminal_group_symbols))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TerminalShellSymbols.chunked(symbolColumns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { sym ->
                                Key(
                                    text = sym.text,
                                    tag = "terminal-sym-${sym.tag}",
                                    onClick = { onChar(sym.text[0]) },
                                    modifier = Modifier.weight(1f),
                                    height = PanelKeyHeight,
                                )
                            }
                        }
                    }
                }
            }

            PanelSectionLabel(tr(R.string.terminal_group_nav), Modifier.padding(top = 4.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                val navSlot: RowScope.() -> Modifier = {
                    if (compact) Modifier.width(CompactKeyWidth) else Modifier.weight(1f)
                }
                val navModifier = if (compact) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                Row(navModifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Key("PgUp", "terminal-key-pgup", onClick = { onKey(TerminalKey.PgUp) }, modifier = navSlot(), height = PanelKeyHeight)
                    Key("PgDn", "terminal-key-pgdn", onClick = { onKey(TerminalKey.PgDn) }, modifier = navSlot(), height = PanelKeyHeight)
                    Key("Ins", "terminal-key-ins", onClick = { onKey(TerminalKey.Ins) }, modifier = navSlot(), height = PanelKeyHeight)
                    RepeatableKey("Del", "Del", "terminal-key-del", { onKey(TerminalKey.Del) }, navSlot(), height = PanelKeyHeight)
                    val bksp = tr(R.string.terminal_key_backspace)
                    RepeatableKey(bksp, bksp, "terminal-key-backspace", { onKey(TerminalKey.Backspace) }, navSlot(), height = PanelKeyHeight)
                    Key(tr(R.string.terminal_key_enter), "terminal-key-enter", onClick = { onKey(TerminalKey.Enter) }, modifier = navSlot(), height = PanelKeyHeight)
                }
            }

            PanelSectionLabel(tr(R.string.terminal_group_combos), Modifier.padding(top = 4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TerminalCombo.entries.chunked(comboColumns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { combo ->
                            val label = tr(comboLabelRes(combo))
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = ComboKeyHeight)
                                    .clip(KeyShape)
                                    .background(c.fill, KeyShape)
                                    .clickable(role = Role.Button, onClickLabel = label, onClick = { onCombo(combo) })
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "${combo.badge}, $label"
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("terminal-combo-${combo.tag}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        combo.badge,
                                        style = MikaType.Hint.copy(fontWeight = FontWeight.Medium),
                                        color = c.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        label,
                                        style = MikaType.Micro,
                                        color = c.ink2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(horizontal = 2.dp),
        style = MikaType.Micro,
        color = MikaTheme.colors.ink3,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Key(
    text: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = MainKeyHeight,
    active: Boolean? = null,
    contentDescription: String? = null,
) {
    val c = MikaTheme.colors
    val isActive = active == true
    Box(
        modifier
            .heightIn(min = height)
            .clip(KeyShape)
            .background(if (isActive) c.accentSoft else c.fill, KeyShape)
            .then(if (isActive) Modifier.border(1.dp, c.accent, KeyShape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = contentDescription ?: text, onClick = onClick)
            .semantics(mergeDescendants = true) {
                if (contentDescription != null) this.contentDescription = contentDescription
                if (active != null) selected = active
            }
            .padding(horizontal = 2.dp, vertical = 2.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = if (isActive) MikaType.Caption.copy(fontWeight = FontWeight.Medium) else MikaType.Caption,
            color = if (isActive) c.accent else c.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModifierKey(
    label: String,
    state: ModifierState,
    tag: String,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    val bg = when (state) {
        ModifierState.Off -> c.fill
        ModifierState.OneShot -> c.accentSoft
        ModifierState.Locked -> c.accent
    }
    val fg = when (state) {
        ModifierState.Off -> c.ink
        ModifierState.OneShot -> c.accent
        ModifierState.Locked -> c.onAccent
    }
    val stateDesc = when (state) {
        ModifierState.Off -> null
        ModifierState.OneShot -> tr(R.string.terminal_mod_armed)
        ModifierState.Locked -> tr(R.string.terminal_mod_locked)
    }
    val holdLabel = tr(if (state == ModifierState.Locked) R.string.terminal_mod_hold_unlock else R.string.terminal_mod_hold_lock)
    Box(
        modifier
            .heightIn(min = MainKeyHeight)
            .clip(KeyShape)
            .background(bg, KeyShape)
            .then(if (state == ModifierState.OneShot) Modifier.border(1.dp, c.accent, KeyShape) else Modifier)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = tr(R.string.terminal_mod_tap),
                onLongClickLabel = holdLabel,
                onClick = onTap,
                onLongClick = onLongPress,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = label
                selected = state.active
                if (stateDesc != null) stateDescription = stateDesc
            }
            .padding(horizontal = 2.dp, vertical = 2.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = if (state == ModifierState.Off) MikaType.Caption else MikaType.Caption.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RepeatableKey(
    label: String,
    contentDescription: String,
    tag: String,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = MainKeyHeight,
) {
    val c = MikaTheme.colors
    val currentTrigger by rememberUpdatedState(onTrigger)
    var pressed by remember { mutableStateOf(false) }
    val repeatLabel = tr(R.string.terminal_key_repeat)
    Box(
        modifier
            .heightIn(min = height)
            .clip(KeyShape)
            .background(if (pressed) c.greySoft else c.fill, KeyShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = contentDescription
                onClick(label = contentDescription) {
                    currentTrigger()
                    true
                }
                onLongClick(label = repeatLabel) {
                    currentTrigger()
                    true
                }
            }
            .pointerInput(Unit) {
                coroutineScope {
                    this@pointerInput.awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        var repeated = false
                        var inside = true
                        val repeatJob = launch {
                            delay(REPEAT_INITIAL_DELAY_MS)
                            while (inside) {
                                repeated = true
                                currentTrigger()
                                delay(REPEAT_INTERVAL_MS)
                            }
                        }
                        try {
                            val id = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == id } ?: break
                                if (!change.pressed) {
                                    if (inside && !repeated) {
                                        change.consume()
                                        currentTrigger()
                                    }
                                    break
                                }
                                val x = change.position.x
                                val y = change.position.y
                                if (x < 0f || y < 0f || x >= size.width || y >= size.height) {
                                    // 手指滑出按键区域：立即停止连发，本次手势不再触发按键。
                                    inside = false
                                    pressed = false
                                    repeatJob.cancel()
                                    break
                                }
                            }
                        } finally {
                            repeatJob.cancel()
                            pressed = false
                        }
                    }
                }
            }
            .padding(horizontal = 2.dp, vertical = 2.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MikaType.Caption,
            color = c.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun comboLabelRes(combo: TerminalCombo): Int = when (combo) {
    TerminalCombo.CtrlC -> R.string.terminal_combo_interrupt
    TerminalCombo.CtrlD -> R.string.terminal_combo_eof
    TerminalCombo.CtrlZ -> R.string.terminal_combo_suspend
    TerminalCombo.CtrlL -> R.string.terminal_combo_clear
    TerminalCombo.CtrlR -> R.string.terminal_combo_search
    TerminalCombo.CtrlU -> R.string.terminal_combo_kill_line
    TerminalCombo.CtrlW -> R.string.terminal_combo_kill_word
    TerminalCombo.CtrlA -> R.string.terminal_combo_line_start
    TerminalCombo.CtrlE -> R.string.terminal_combo_line_end
}

private val KeyShape = RoundedCornerShape(MikaRadius.BubbleTail)
private val MainKeyHeight = 36.dp
private val CompactKeyWidth = 52.dp
private val PanelKeyHeight = 32.dp
private val ComboKeyHeight = 34.dp
private const val REPEAT_INITIAL_DELAY_MS = 400L
private const val REPEAT_INTERVAL_MS = 55L

private fun resultText(phase: TerminalSession.Phase, exitCode: Int?): String = when (phase) {
    TerminalSession.Phase.Revoked -> tr(R.string.terminal_revoked)
    TerminalSession.Phase.Exited -> exitCode?.let { tr(R.string.terminal_exited, it) } ?: tr(R.string.terminal_closed)
    else -> tr(R.string.terminal_closed)
}

private fun errorText(error: SandboxError): String = when (error.code) {
    "sandbox_unsupported" -> tr(R.string.terminal_unsupported)
    "storage_low" -> tr(R.string.terminal_storage_low)
    "terminal_limit" -> tr(R.string.terminal_limit)
    "sandbox_busy" -> tr(R.string.terminal_busy)
    "sandbox_network_isolation_unavailable" -> tr(R.string.sandbox_isolation_unavailable)
    else -> error.message ?: tr(R.string.terminal_unavailable)
}

private val ConsoleBg = Color(0xFF101210)
private val ConsoleFg = Color(0xFFE8E8DF)
private val ConsoleDim = Color(0xFF8A8F86)
