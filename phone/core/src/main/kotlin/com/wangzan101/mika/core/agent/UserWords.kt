package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.core.tool.ToolDispatcher

/**
 * 用户一句话里他自己的话(开局、插话、回答追问、前台核对派单的话一个口径)。语言提示和回答的语言检查只看他这次打的字([typed]);
 * 记忆、技能的引文、前台派单时核对的原话还认用户写的批注和引的自己说过的话([said]),引的 Mika 的回答不算。
 * 小应用页面填进派活目标的值([PageValues])在这里一律去掉,哪个调用方都一样(任务里、前台、引的自己那段里)。
 */
object UserWords {
    /**
     * [text] 是去掉屏幕说明后的那句(见 [UserScreenTurns]);再先后去掉浏览器页的页面说明([ToolDispatcher.userWords])、
     * 最前面引的那一段([QuoteMessage])和末尾的附件行([AttachmentLines])。都没有时是原话;只引了一段、只选了字、只带了附件时为空。
     */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** [typed] 之外,还认用户引的自己的话和亲手写的批注。旧批注和 Mika 原文的缩进行无法区分。 */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    /**
     * 前台用的口径:前台手里没有工具分发器,屏幕的说明([UserScreenMessage])和浏览器页的页面说明([AttachedPage])都先去掉,再同 [said]。
     * 引的 Mika 的回答、附件行都不算用户说的话,前台派单时核对不过。
     */
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    /** [text] 已去掉各能力的说明。 */
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val words = PageValues.ownWords(text)
        val parsed = QuoteMessage.parseQuotes(words)
        val quotes = parsed.quotes
        return buildList {
            if (quotes != null) {
                val own = quotes.from == QuoteMessage.From.You
                for (item in quotes.items) {
                    if (own) add(item.text)
                    if (own || !item.legacyNote) add(item.note)
                }
            }
            add(AttachmentLines.words(parsed.words))
        }.filter { it.isNotBlank() }.joinToString("\n")
    }
}
