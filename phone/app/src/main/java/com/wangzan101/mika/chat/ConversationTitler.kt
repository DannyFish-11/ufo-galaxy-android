package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.AttachedPage
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.agent.SystemPrompt
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelName
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 对话的标题:第一句话发出时请模型起一次,之后不再改。模型只拿到第一句话的文字(不带屏幕、历史和别的内容);
 * 起不出来(没模型、出错、超时、回得不像标题,见 [clean])就换下一个模型,都不行就什么都不记,界面照旧用第一句话。
 */
object ConversationTitler {
    const val TIMEOUT_MS = 8_000L
    private const val MAX_INPUT = 400

    /**
     * 对话 [id] 还没有标题、也还没存过任何一轮时,按 [first] 起一个记下。[models] 依次试(轻量模型在前,主模型兜底)。
     * 只发了屏幕、照片或文件,没有文字时不起。从不抛(取消照常往外抛)。
     */
    suspend fun ensure(
        store: ConversationStore,
        id: String,
        first: String,
        models: () -> List<ChatModel>,
        language: String? = null,
    ) {
        if (store.title(id) != null || store.turns(id).isNotEmpty()) return
        val title = generate(models(), first, language = language) ?: return
        store.setTitle(id, title)
    }

    suspend fun generate(
        models: List<ChatModel>,
        first: String,
        timeoutMs: Long = TIMEOUT_MS,
        language: String? = null,
    ): String? {
        // 网页说明不算第一句话;只带着选中的字、没写话时按选中的字起
        val page = AttachedPage.parse(first)
        val said = page.words.ifBlank { page.page?.selection.orEmpty() }
        val words = AttachmentLines.parse(UserScreenMessage.parse(said).words).words.take(MAX_INPUT)
        if (words.isBlank()) return null
        val input = "<message>\n" + words.replace(TAG, "") + "\n</message>"
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.User))
        val systemPrompt = SystemPrompt.withLanguage(Prompts.role("conversation_title"), language)
        for (m in models.distinct()) {
            val title = try {
                withTimeoutOrNull(timeoutMs) {
                    val reply = m.complete(systemPrompt, messages, emptyList())
                    clean(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (title != null) return title
        }
        return null
    }

    private val TAG = Regex("</?\\s*message\\s*>", RegexOption.IGNORE_CASE)

    /** 回复当标题收不收,规则见 [ModelName]:超长(在回答、解释、拒绝而不是起标题)、空的为 null,不截一段凑数。 */
    fun clean(raw: String): String? = ModelName.accept(raw, ModelName.Title)
}
