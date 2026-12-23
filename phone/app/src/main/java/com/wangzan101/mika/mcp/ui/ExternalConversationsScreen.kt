package com.wangzan101.mika.mcp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationSummary
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.conversationTime
import com.wangzan101.mika.chat.ui.originLabel
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold

/**
 * 「别的 AI 的对话」:别的 AI 说过话的对话(第一句经它说的),以及 CLI 开的老对话(`mcp-` 开头),新的在前。
 * 一行一段:标题,下面写经谁、什么时候;点一下回到聊天页打开它。对话本身就是记录,这里不另存流水。
 */
@Composable
internal fun ExternalConversationsScreen(
    conversations: List<ConversationSummary>,
    onOpen: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val now = System.currentTimeMillis()
    PageScaffold(stringResource(R.string.mcp_external_title), onBack) {
        GroupCard(Modifier.testTag("external-conversations"), note = stringResource(R.string.mcp_external_foot)) {
            if (conversations.isEmpty()) ListRow(null, stringResource(R.string.mcp_external_empty), first = true)
            conversations.forEachIndexed { i, s ->
                val sub = listOfNotNull(originLabel(s.origin), s.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) }).joinToString(" · ")
                ListRow(
                    null, ChatCopy.plainTitle(s.title), sub, first = i == 0, titleMaxLines = 1,
                    onClick = onOpen?.let { open -> { open(s.id) } },
                    modifier = Modifier.testTag("external-conversation-$i"),
                )
            }
        }
    }
}

/** 别的 AI(或 CLI)来过的对话,新的在前;归档的也算。 */
internal fun externalConversations(all: List<ConversationSummary>): List<ConversationSummary> =
    all.filter { it.origin != null }.sortedByDescending { it.updatedAt }
