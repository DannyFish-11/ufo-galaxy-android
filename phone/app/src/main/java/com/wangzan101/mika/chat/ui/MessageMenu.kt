@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.wangzan101.mika.chat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalSelectionRegistrar
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionRegistrar
import androidx.compose.foundation.text.selection.SelectionRegistrarImpl
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.wangzan101.mika.R
import com.wangzan101.mika.core.agent.QuoteMessage
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.wangzan101.mika.ui.components.GlassBlurSupported
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.cardSurface
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.MikaRadius
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.settings.ui.models.edit
import com.wangzan101.mika.ui.Route

/**
 * 对话页里长按的一条消息:[key] 认是哪一条(「选择文字」记的就是它),[from] 是谁说的,[text] 是复制、引用用的纯文字
 * (回答去掉了 Markdown 符号,用户的话去掉了附件、屏幕、引用那几行),[bounds] 是它在窗口里的位置和大小,[lifted] 画抬起的那一张。
 */
internal class MessageTarget(
    val key: String,
    val from: QuoteMessage.From,
    val text: String,
    val bounds: Rect,
    val lifted: @Composable () -> Unit,
)

/** 对话页给消息的长按菜单:[selecting] 是此刻处在「选择文字」里的那一条,[open] 弹出菜单,[quoteSelection] 把选中文字加进待发引用。 */
internal class MessageMenuHost(
    val selecting: String?,
    val quote: (QuoteMessage.From, String) -> Unit,
    val open: (MessageTarget) -> Unit,
    val quoteSelection: (QuoteMessage.From, String) -> Unit = { _, _ -> },
)

/** 没有时(单独测某个部件)消息照旧长按就选中文字。 */
internal val LocalMessageMenu = compositionLocalOf<MessageMenuHost?> { null }

/** Callback when the user taps the Resend action under an edited user message bubble. */
internal val LocalResendEditedTurn = compositionLocalOf<((Int) -> Unit)?> { null }

/** 从选区范围切出文字:没有范围、范围重合、或切出来全是空白 → null(等于没选中)。 */
internal fun sliceSelection(text: String, range: TextRange?): String? =
    range?.let { text.substring(it.min, it.max) }?.trim()?.takeIf { it.isNotEmpty() }

/** 把跨多个文本块选中的片段按阅读顺序(上到下、同行左到右)拼成一段;空列表或拼出来是空 → null。 */
internal fun readingOrderText(parts: List<Pair<Offset, String>>): String? =
    parts.sortedWith(compareBy({ it.first.y }, { it.first.x }))
        .joinToString("\n") { it.second }
        .takeIf { it.isNotEmpty() }

/** 当前 registrar 里非空选区的文字(跨块时按阅读顺序拼);没有选区或 registrar 不是标准实现 → null。Compose 1.7 里 Selection / SelectionRegistrarImpl 都是 internal,这里和 Compose 自己一样抑制可见性去读。 */
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
private fun SelectionRegistrar?.currentSelectedText(): String? {
    val impl = this as? SelectionRegistrarImpl ?: return null
    val parts = mutableListOf<Pair<Offset, String>>()
    impl.subselections.forEach { id, sel ->
        val selectable = impl.selectableMap[id] ?: return@forEach
        val text = selectable.getText().text
        val lo = minOf(sel.start.offset, sel.end.offset).coerceAtLeast(0)
        val hi = maxOf(sel.start.offset, sel.end.offset).coerceAtMost(text.length)
        if (lo >= hi) return@forEach
        val frag = sliceSelection(text, TextRange(lo, hi)) ?: return@forEach
        parts += (selectable.getLayoutCoordinates()?.positionInRoot() ?: Offset.Zero) to frag
    }
    return readingOrderText(parts)
}

/** 选中文字时浮在消息上的「引用并批注」按钮:点一下把选中文字加进待发列表并退出选择态。 */
@Composable
private fun SelectQuoteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val label = stringResource(R.string.chat_quote_select)
    Row(
        modifier
            .cardSurface(c, QuoteShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .testTag("quote-select-button")
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MikaIcons.Quote, null, Modifier.size(14.dp), tint = c.accent)
        Text(label, Modifier.padding(start = 6.dp), style = MikaType.Caption, color = c.accent, maxLines = 1)
    }
}

/** 当前这条 SelectionContainer 里选中的文字;没选中或选中全是空白 → null。LocalSelectionRegistrar 在 Compose 1.7 是 internal,这里和 Compose 自己一样抑制可见性去读。 */
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
@Composable
private fun rememberSelectedQuote(): String? {
    val registrar = LocalSelectionRegistrar.current
    val state = remember(registrar) { derivedStateOf { registrar.currentSelectedText() } }
    return state.value
}

/**
 * 一条消息的文字部分:长按(振一下)弹出复制 / 引用 / 选择文字的菜单;选了「选择文字」的那条换回系统的长按选中([selectTag] 标在选区上)。
 * 文字里的链接照旧点开(点击由里面的文字先处理)。文件卡片、「查看过程」不包在里面。[text] 为空时不弹菜单。
 * [modifier] 是这条消息自己的底(背景、宽度、内边距),抬起的那张按它的位置和大小摆;外边距放在外面。
 */
@Composable
internal fun MessageArea(
    key: String,
    from: QuoteMessage.From,
    text: String,
    selectTag: String,
    modifier: Modifier = Modifier,
    lifted: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val host = LocalMessageMenu.current
    if (host == null || text.isBlank()) {
        SelectionContainer(modifier.testTag(selectTag)) { content() }
        return
    }
    if (host.selecting == key) {
        SelectionContainer(Modifier.testTag(selectTag).then(modifier)) {
            val selected = rememberSelectedQuote()
            Box {
                content()
                if (selected != null) {
                    SelectQuoteButton(
                        onClick = { host.quoteSelection(from, selected) },
                        modifier = Modifier
                            .align(if (from == QuoteMessage.From.You) Alignment.BottomEnd else Alignment.BottomStart)
                            .padding(8.dp),
                    )
                }
            }
        }
        return
    }
    val haptic = LocalHapticFeedback.current
    val label = stringResource(R.string.chat_message_actions)
    // 在窗口里的位置和大小(不裁掉滚出列表的部分);只在回调里读,不引起重组
    val bounds = remember { mutableStateOf(Rect.Zero) }
    // 手势一直用最新的这一份(流式回答时会不停重组),不因重组重启、丢掉按到一半的长按
    val open by rememberUpdatedState({ host.open(MessageTarget(key, from, text, bounds.value, lifted)) })
    Box(
        Modifier
            .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
            .swipeToQuote(host, key, bounds) { host.quote(from, text) }
            .then(modifier)
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = {
                    // 和系统里长按一样振一下
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    open()
                })
            }
            .semantics { onLongClick(label) { open(); true } }
            .testTag("message-$key"),
    ) { content() }
}

/**
 * 长按一条消息后的菜单(和侧栏里长按对话同一个样子,见 [LongPressMenu]):那条消息抬起,下面是复制、引用、选择文字;
 * 一条已答完的回答还能「从这里分支」,用户自己的话能「从这里重新问」(见 [onBranch]、[onBranchRetry])。用户自己的话靠右,菜单也靠右。
 */
@Composable
internal fun MessageMenu(
    target: MessageTarget,
    progress: () -> Float,
    onCopy: () -> Unit,
    onQuote: () -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onWithdraw: (() -> Unit)? = null,
    onBranch: (() -> Unit)? = null,
    onBranchRetry: (() -> Unit)? = null,
    onSaveTask: (() -> Unit)? = null,
    onRead: (() -> Unit)? = null,
) {
    LongPressMenu(
        target.bounds, progress, pane = stringResource(R.string.chat_message_actions), tag = "message-menu",
        entries = buildList {
            add(MenuEntry(stringResource(R.string.chat_copy), MikaIcons.Copy, "message-menu-copy", onClick = onCopy))
            onRead?.let { add(MenuEntry(stringResource(R.string.voice_cap_tts), MikaIcons.Sound, "message-menu-read", onClick = it)) }
            add(MenuEntry(stringResource(R.string.chat_quote), MikaIcons.Quote, "message-menu-quote", onClick = onQuote))
            add(MenuEntry(stringResource(R.string.chat_select_text), MikaIcons.SelectText, "message-menu-select", onClick = onSelect))
            onSaveTask?.let { add(MenuEntry(stringResource(R.string.saved_task_save), MikaIcons.Star, "message-menu-save-task", onClick = it)) }
            onBranch?.let { add(MenuEntry(stringResource(R.string.chat_branch), MikaIcons.Route, "message-menu-branch", onClick = it)) }
            onBranchRetry?.let { add(MenuEntry(stringResource(R.string.chat_branch_retry), MikaIcons.Route, "message-menu-branch-retry", onClick = it)) }
            onEdit?.let { add(MenuEntry(stringResource(R.string.chat_edit_message), MikaIcons.Edit, "message-menu-edit", onClick = it)) }
            onWithdraw?.let { add(MenuEntry(stringResource(R.string.chat_withdraw_message), MikaIcons.Close, "message-menu-withdraw", onClick = it)) }
        },
        onDismiss = onDismiss,
        alignEnd = target.from == QuoteMessage.From.You,
        lifted = target.lifted,
    )
}

/** 菜单开着时后面那层:安卓 12 起按出现的进度模糊([MenuBlur]),无障碍也只读菜单。菜单没开时什么也不加。 */
internal fun Modifier.behindMenu(open: Boolean, progress: () -> Float): Modifier =
    if (!open) this else this
        .then(
            if (GlassBlurSupported) Modifier.graphicsLayer {
                val r = MenuBlur.toPx() * progress()
                renderEffect = if (r >= 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
            } else Modifier,
        )
        .clearAndSetSemantics {}

/** 把消息的纯文字放进剪贴板,提示一句「已复制」。 */
internal fun copyMessage(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Galaxy", text))
    Toast.makeText(context, context.getString(R.string.chat_copied), Toast.LENGTH_SHORT).show()
}

/** 引用怎么念给读屏:「引用 Mika:……」「引用你的话:……」。 */
@Composable
private fun quoteDescription(q: QuoteMessage.Quote): String =
    stringResource(if (q.from == QuoteMessage.From.Mika) R.string.chat_quoting_mika else R.string.chat_quoting_you, q.text)

/** 输入框上方待发的引用列表:每条一道竖线、引文摘要(最多两行)、单行批注输入框、右侧 × 删掉。 */
@Composable
internal fun QuoteList(
    quotes: QuoteMessage.Quotes,
    onRemove: (Int) -> Unit,
    onNote: (Int, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().testTag("quote-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        quotes.items.forEachIndexed { index, item ->
            QuoteRow(quotes.from, item, index, onRemove, onNote)
        }
    }
}

@Composable
private fun QuoteRow(
    from: QuoteMessage.From,
    item: QuoteMessage.AnnotatedQuote,
    index: Int,
    onRemove: (Int) -> Unit,
    onNote: (Int, String) -> Unit,
) {
    val c = MikaTheme.colors
    val remove = stringResource(R.string.chat_quote_remove)
    val said = quoteDescription(QuoteMessage.Quote(from, item.text))
    Column(
        Modifier.fillMaxWidth().testTag("quote-item-$index").cardSurface(c, QuoteShape).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(30.dp).background(c.accent, CircleShape))
            Text(
                item.text, Modifier.weight(1f).padding(start = 10.dp).semantics { contentDescription = said },
                style = MikaType.Caption, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = remove, onClick = { onRemove(index) })
                    .semantics { contentDescription = remove }
                    .testTag("quote-remove-$index"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MikaIcons.Close, null, Modifier.size(14.dp), tint = c.ink3)
            }
        }
        MikaTextField(
            value = item.note,
            onValueChange = { onNote(index, it) },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("quote-note-$index"),
            textStyle = MikaType.Caption,
            placeholder = { Text(stringResource(R.string.chat_quote_note_hint), style = MikaType.Caption, color = c.ink3, maxLines = 1) },
            singleLine = true,
        )
    }
}

/** 用户的话里引的那条:气泡上方一小块淡色;多段时逐条列出,有批注时下面一行小字。 */
@Composable
internal fun SentQuote(quotes: QuoteMessage.Quotes, maxWidth: Dp) {
    val c = MikaTheme.colors
    val said = quoteDescription(QuoteMessage.Quote(quotes.from, quotes.items.joinToString("；") { it.text }))
    Column(
        Modifier.padding(bottom = 4.dp).widthIn(max = maxWidth).background(c.ink.copy(alpha = 0.05f), QuoteShape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .testTag("sent-quote"),
    ) {
        quotes.items.forEachIndexed { index, item ->
            if (index > 0) Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(2.dp).height(16.dp).background(c.ink3, CircleShape))
                Text(item.text, Modifier.padding(start = 8.dp), style = MikaType.Caption, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (item.note.isNotBlank()) {
                Text(item.note, Modifier.padding(start = 10.dp, top = 2.dp), style = MikaType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun EditMessageBanner(editing: EditingMessage, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val cancelLabel = stringResource(R.string.chat_edit_cancel)
    val title = stringResource(R.string.chat_editing_message)
    Row(
        modifier.fillMaxWidth().testTag("composer-edit-banner").cardSurface(c, QuoteShape).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(30.dp).background(c.accent, CircleShape))
        Icon(MikaIcons.Edit, null, Modifier.padding(start = 10.dp).size(15.dp), tint = c.accent)
        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, style = MikaType.Caption, color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (editing.previewText.isNotEmpty()) {
                Text(editing.previewText, style = MikaType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = cancelLabel, onClick = onCancel)
                .semantics { contentDescription = cancelLabel }
                .testTag("composer-edit-cancel"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MikaIcons.Close, null, Modifier.size(14.dp), tint = c.ink3)
        }
    }
}

private val QuoteShape = MikaShapes.Chip
