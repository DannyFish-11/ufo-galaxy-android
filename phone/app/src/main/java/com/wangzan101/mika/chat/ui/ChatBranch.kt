package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.AttachedPage
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.screen.user.UserScreenMessage

/**
 * 第 [turn] 轮(0 起)此刻能不能作为分支点:轮次在范围内、这一轮已经结束、对话没有被挡住([blocked]:有任务在跑或排队、
 * 正在删、输入框正忙等,由调用方算好)。菜单显不显示「从这里分支」和点了之后做不做,都只看它。
 */
internal fun canBranchAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    !blocked && turn in exchanges.indices && exchanges[turn].status.branchable

/** 第 [turn] 轮此刻能不能「从这里重新问」,也能不能原地编辑、编辑后重发:能分支([canBranchAt]),而且这一轮用户说的话不是空的。菜单和动作都只看它。 */
internal fun canRetryAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    canBranchAt(exchanges, turn, blocked) && exchanges[turn].goal.isNotBlank()

/** 消息键 `<prefix><轮次>` 里的轮次;不是这一类消息时为 null。 */
private fun turnOf(key: String, prefix: String): Int? =
    if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull() else null

/** 只认这条回答自己的完成状态，后面还有任务在跑也能读。 */
internal fun readableReply(exchanges: List<Exchange>, key: String): Boolean {
    val turn = turnOf(key, "r") ?: return false
    val done = exchanges.getOrNull(turn)?.status as? ExchangeStatus.Done ?: return false
    return done.answer.isNotBlank()
}

/**
 * 长按的这条消息能不能作为分支点:只有 Mika 的回答(`r<轮次>`)且 [canBranchAt] 成立时返回轮次,否则 null。
 * 用户的话、插话、状态卡、过程行都不算。
 */
internal fun branchableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "r")?.takeIf { canBranchAt(exchanges, it, blocked) }

/** 这一轮已经结束(成功、失败、被停止都算);在跑、等你处理、排队的不算。 */
internal val ExchangeStatus.branchable: Boolean
    get() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> true
        else -> false
    }

/** 「从这里重新问」的结果:新对话编号、预填的文字、原消息是否带了要重新添加的附件/屏幕。 */
data class BranchRetry(
    val conversationId: String,
    val prefill: String,
    val needsReattach: Boolean,
    val failures: List<com.wangzan101.mika.chat.RetryAttachmentResult> = emptyList(),
    val screenNeedsReattach: Boolean = false,
)

/**
 * 长按的是哪条用户自己的话能「从这里重新问」:`u<轮次>` 且 [canRetryAt] 成立时返回轮次,否则 null。
 * 插话(`m…`)、回答、状态卡都不算。
 */
internal fun retryableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "u")?.takeIf { canRetryAt(exchanges, it, blocked) }

/** 原来那句话里能重新问的文字:去掉网页说明、引用、附件行和屏幕行;只发了附件/屏幕时为空。 */
internal fun retryText(raw: String): String =
    UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))).words).words.trim()

/** 原话带了附件或屏幕:重新问时不会自动带上,界面据此提示重新添加。 */
internal fun needsReattach(raw: String): Boolean {
    val attached = AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw)))
    return attached.hasAttachments || UserScreenMessage.parse(attached.words).hasScreen
}

/**
 * Decomposes a sent user message `goal` into its editable text + quote and any attached
 * web-page / attachment / screen metadata that must be preserved across in-place edits.
 */
internal data class EditableMessageParts(
    val page: AttachedPage.Page?,
    val quote: QuoteMessage.Quotes?,
    val files: List<Pair<String, String>>,
    val screens: List<String>,
    val words: String,
) {
    val hasNonTextPayload: Boolean
        get() = page != null || files.isNotEmpty() || screens.isNotEmpty()

    fun canSave(newWords: String): Boolean = newWords.trim().isNotEmpty() || hasNonTextPayload

    /**
     * 编辑界面把引用放在待发列表里(可以写批注、可以有多段):按 [QuoteMessage.compose] 的多段写法拼回,
     * 存下的话才读得回来;只有一段、没有批注时和单条的写法逐字节一致。
     */
    fun compose(newWords: String, newQuotes: QuoteMessage.Quotes?): String {
        var body = screens.foldRight(PageValues.plain(newWords).trim()) { id, acc -> UserScreenMessage.compose(id, acc) }
        if (files.isNotEmpty()) body = com.wangzan101.mika.core.agent.AttachmentLines.compose(body, files)
        body = if (newQuotes != null) QuoteMessage.compose(newQuotes, body) else body
        if (page != null) body = AttachedPage.compose(page, body)
        return body
    }

    /** 不带附件行的这句话(重发时附件另走带附件发送,由它把文件行接回去)。 */
    fun withoutFiles(): String = copy(files = emptyList()).compose(words, quote)

    companion object {
        fun canSave(rawGoal: String, newWords: String): Boolean = parse(rawGoal).canSave(newWords)

        fun parse(raw: String): EditableMessageParts {
            val paged = AttachedPage.parse(raw)
            val quoted = QuoteMessage.parseQuotes(paged.words)
            val attached = com.wangzan101.mika.core.agent.AttachmentLines.parse(quoted.words)
            val screened = UserScreenMessage.parse(attached.words)
            return EditableMessageParts(
                page = paged.page,
                quote = quoted.quotes,
                files = attached.files,
                screens = screened.screens,
                words = PageValues.plain(screened.words),
            )
        }
    }
}
