package com.wangzan101.mika.chat.ui

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.MarkdownText
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.launch

/**
 * 前台的一轮在对话里的几行(按原型):用户的话(汇报那一轮没有)、前台回的话(和别的回答一样的浅灰块,顶上可带一个工具小标签)。
 * 前台这一轮派出去的事在回话下面各一张任务卡片([deskTaskCards]),进度、要你处理都在卡片里;汇报带着任务导出的文件时下面一行文件卡片。
 * 行 key 与 [chatItemKeys] 一致。
 */
internal fun LazyListScope.deskExchange(
    index: Int, ex: Exchange, conversationId: String?, reduceMotion: Boolean, highlightKey: String?,
    gapAbove: androidx.compose.ui.unit.Dp, vm: ChatViewModel,
    cards: List<com.wangzan101.mika.core.frontdesk.DeskTaskView> = emptyList(), onTaskDetail: (String) -> Unit = {},
    via: String? = null,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                source = via?.let { stringResource(R.string.chat_source_via, it) })
        }
    }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) { DeskReply(ex, "r$index", conversationId, reduceMotion, gapAbove) }
    }
    deskTaskCards(cards, highlightKey, reduceMotion, vm, onTaskDetail)
    // 汇报那一行带着后台任务导出的文件(存到「下载/Mika」的),和任务卡片下面一样出文件卡片
    // 汇报那一行带着后台任务建的、写进的小应用：和任务卡片下面一样出小应用卡片和「已记进… · 撤销」
    // 汇报里的图和音视频从任务子会话的工作区读。正文里已引用的图和视频不再画一遍。
    val owner = ex.deskRef ?: conversationId
    if (ex.audios.isNotEmpty()) item("au$index") { GeneratedAudioCards(ex.audios, vm, owner) }
    val photos = ex.deskPhotos
    val videos = ex.deskVideos
    if (photos.isNotEmpty()) item("p$index") {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { GeneratedPhotos(photos, owner, 292.dp) }
    }
    if (videos.isNotEmpty()) item("vi$index") { GeneratedVideoCards(videos, vm, owner) }
    if (ex.miniapps.isNotEmpty()) item("ma$index") { com.wangzan101.mika.miniapp.ui.MiniAppCards(ex.miniapps) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
}

/**
 * 前台回的话:浅灰块,短的贴字宽、长的铺满;在想时块里三个点加「在想」,边说边长(末尾带光标);
 * 说完后回话里引用的 `/workspace/...` 图和文件(画的图、做的表)排在块下面,和任务卡片的回答一样;
 * 汇报那一轮(没有用户的话)是后台任务的结果原文,文件在那个任务子会话的工作区里,按它去读。
 * 没说出话就收尾的那一轮(只派了单)整行不画;没回成的在下面写一句,再写原因([deskFailureReason])。
 */
@Composable
private fun DeskReply(ex: Exchange, key: String, conversationId: String?, reduceMotion: Boolean, gapAbove: androidx.compose.ui.unit.Dp) {
    if (!deskReplyShown(ex)) return
    val c = MikaTheme.colors
    val text = ex.deskReply.orEmpty()
    val working = ex.status == ExchangeStatus.Working
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(top = gapAbove, bottom = ReplyGap).testTag("desk-reply")) {
        ex.deskTool?.let { tool ->
            Text(
                tool, Modifier.padding(bottom = 4.dp).background(c.fill, MikaShapes.Chip).padding(horizontal = 8.dp, vertical = 1.dp),
                style = MikaType.Micro, color = c.ink3, maxLines = 1,
            )
        }
        when {
            text.isNotBlank() && working -> MarkdownText(text, AnswerText.copy(color = c.ink), Modifier.answerSurface(), streaming = true)
            text.isNotBlank() -> AnswerArea(key, text, Modifier.answerSurface()) { MarkdownText(text, AnswerText.copy(color = c.ink)) }
            working -> Thinking(reduceMotion)
        }
        if (!working && remember(text) { outputRefsParsed(text).hasAttachments }) Box(Modifier.padding(top = 6.dp)) {
            val owner = ex.deskRef ?: conversationId
            OutputRefs(text, owner) { item ->
                val id = owner ?: return@OutputRefs
                scope.launch { if (!AttachFiles.openSent(context, id, item.path)) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show() }
            }
        }
        if (ex.status is ExchangeStatus.Failed) {
            Text(stringResource(R.string.desk_reply_failed), Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3)
            deskFailureReason(ex)?.let { Text(it, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3) }
        }
    }
}

/** 还没开口:灰块里三个起伏的点加一句「在想」。 */
@Composable
private fun Thinking(reduceMotion: Boolean) {
    val c = MikaTheme.colors
    Row(Modifier.answerSurface(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThinkingDots(reduceMotion)
        Text(stringResource(R.string.desk_thinking), style = MikaType.Caption, color = c.ink3, maxLines = 1)
    }
}

/** 前台在想:三个依次起伏的小点;关了动画时静止。 */
@Composable
private fun ThinkingDots(reduceMotion: Boolean) {
    val c = MikaTheme.colors
    Row(
        Modifier.padding(vertical = 6.dp, horizontal = 2.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(3) { i ->
            val phase = if (reduceMotion) 1f else rememberInfiniteTransition(label = "desk-think").animateFloat(
                0f, 1f,
                infiniteRepeatable(tween(600, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(i * 150)),
                label = "desk-think-$i",
            ).value
            Box(
                Modifier.size(6.dp).graphicsLayer {
                    alpha = 0.25f + 0.75f * phase
                    translationY = -3.dp.toPx() * phase
                }.background(c.ink3, CircleShape),
            )
        }
    }
}

/** 前台那一行下面画的图、视频:这一轮记着的,去掉回话正文里已经以 `/workspace/...` 引用过的(那些已在回话下面画出)。 */
internal val Exchange.deskPhotos: List<com.wangzan101.mika.core.agent.GeneratedPhoto> get() = notInReply(photos, deskReply) { it.path }
internal val Exchange.deskVideos: List<com.wangzan101.mika.core.agent.GeneratedVideo> get() = notInReply(videos, deskReply) { it.path }

private fun <T> notInReply(items: List<T>, reply: String?, path: (T) -> String): List<T> {
    if (items.isEmpty() || reply.isNullOrBlank()) return items
    val refs = com.wangzan101.mika.ui.MarkdownModel.workspaceRefs(reply)
        .mapNotNull { com.wangzan101.mika.core.workspace.SandboxPaths.normalize(it) }.toSet()
    if (refs.isEmpty()) return items
    return items.filterNot { (com.wangzan101.mika.core.workspace.SandboxPaths.normalize(path(it)) ?: path(it)) in refs }
}
