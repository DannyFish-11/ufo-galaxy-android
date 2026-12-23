package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.frontdesk.DeskNeed
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskTaskView
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.takeover.Takeover
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * 没经过前台、直接交给任务服务的一轮(电脑交来、渠道发来、定时任务、胶囊、浏览器页面提问、小应用……)在对话里的画法,
 * 和前台派出的事一样:交来的话是右边的气泡(不是在这页打的字时上面一行来源),下面一张任务卡片([TaskCard]),
 * 要你处理的事就在卡里;办完收成一行([TaskDoneRow]),回答、没办成的原因、停下的交代在下面的灰块里([TurnReply])。
 * 行 key 与 [chatItemKeys] 一致:气泡 `u`、插话 `m<i>-<id>`、卡片 `s`、正在写的回答 `d`、回答 `r`。
 */
internal fun LazyListScope.directTurnHead(
    index: Int, ex: Exchange, conversationId: String?, title: String, vm: ChatViewModel, stage: Takeover.Stage,
    reduceMotion: Boolean, highlightKey: String?, openRun: (String) -> Unit,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            Column {
                val runId = ex.recordedRun
                // 运行记录在开跑准备好之后才写下发起方:在办时读不到就隔一会儿再读,办完再读一次
                val active = ex.status.isActive()
                val origin by produceState<String?>(null, runId, active) {
                    val id = runId ?: return@produceState
                    repeat(if (active) ORIGIN_READS else 1) { attempt ->
                        vm.runOrigin(id)?.let { value = it; return@produceState }
                        if (attempt < ORIGIN_READS - 1) kotlinx.coroutines.delay(ORIGIN_RETRY_MS)
                    }
                }
                UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                    source = sourceLabel(origin)?.let { stringResource(it) })
            }
        }
    }
    ex.steers.filterNot { it.state == com.wangzan101.mika.task.SteerState.Withdrawn }.forEach { n ->
        item("m$index-${n.id}") {
            JumpHighlight(highlightKey == "m$index-${n.id}", reduceMotion) { SteerSupplement(n.text) }
        }
    }
    if (directCardShown(ex)) item("s$index") {
        val detail = ex.recordedRun?.let { id -> { openRun(id) } }
        val phase = directPhase(ex.status)
        if (ex.status.isActive()) DirectTaskCard(ex, "s$index", conversationId, title, phase, vm, stage, reduceMotion, detail)
        else TaskDoneRow(title, phase, "s$index", detail)
    }
}

/** 在办时读运行记录里的发起方最多读几次、隔多久(开跑准备阶段之后才写下,可能要十几秒)。 */
private const val ORIGIN_READS = 60
private const val ORIGIN_RETRY_MS = 1_000L

/** 卡里问题那块的标题里,这件事的名字最多带这么多字。 */
private const val NEED_TITLE_CHARS = 14

/** 这一轮画不画卡片那一行:在办的都画;办完的只有真跑过、有运行记录可看的才收成一行(通知那一轮之类没有)。 */
internal fun directCardShown(ex: Exchange): Boolean = ex.status.isActive() || ex.recordedRun != null

/** 运行记录里记下的发起方(`RunOrigin` 小写名)对应气泡里那行来源小字;手机上发起的(胶囊、浏览器、在这页打字)不写。 */
internal fun sourceLabel(origin: String?): Int? = when (origin) {
    RunOrigin.Mcp.name.lowercase() -> R.string.chat_source_mcp
    RunOrigin.Channel.name.lowercase() -> R.string.chat_source_channel
    RunOrigin.Trigger.name.lowercase() -> R.string.chat_source_trigger
    else -> null
}

/** 这一轮此刻在任务卡片上算哪个阶段(和前台的事同一套)。 */
internal fun directPhase(status: ExchangeStatus): DeskTaskPhase = when (status) {
    ExchangeStatus.Working -> DeskTaskPhase.Running
    is ExchangeStatus.Queued -> DeskTaskPhase.Queued
    is ExchangeStatus.Done -> DeskTaskPhase.Done
    is ExchangeStatus.Failed -> DeskTaskPhase.Failed
    is ExchangeStatus.Cancelled -> DeskTaskPhase.Cancelled
    ExchangeStatus.WaitingUnlock, is ExchangeStatus.NeedsInput, is ExchangeStatus.NeedsConfirmation,
    is ExchangeStatus.NeedsTakeover, is ExchangeStatus.Paused -> DeskTaskPhase.NeedsYou
}

/**
 * 在办的一轮的卡片:步骤是这一轮实际做过的事([deskActionSteps]);要你处理时卡里是和前台问题卡同一块
 * (回答、同意一次、接管、点继续、解锁),按钮作用于这条对话里在跑的任务。
 */
@Composable
private fun DirectTaskCard(
    ex: Exchange, key: String, conversationId: String?, title: String, phase: DeskTaskPhase, vm: ChatViewModel,
    stage: Takeover.Stage, reduceMotion: Boolean, onDetail: (() -> Unit)?,
) {
    val steps = remember(ex.activities) { deskActionSteps(ex.activities, vm.toolLabels::label, vm.appLabel) }
    val status = ex.status
    val line = when {
        ex.seatHolder != null && ex.line.isNotBlank() -> ex.line
        status is ExchangeStatus.Queued -> deskPhaseStyle(phase).label
        status is ExchangeStatus.NeedsInput -> status.prompt.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        status is ExchangeStatus.NeedsConfirmation -> status.title
        status is ExchangeStatus.NeedsTakeover -> status.message.ifBlank { null }
        status is ExchangeStatus.Paused -> status.why.ifBlank { null }
        status == ExchangeStatus.WaitingUnlock -> stringResource(R.string.chat_wait_unlock)
        else -> null
    } ?: if (phase == DeskTaskPhase.NeedsYou) deskPhaseStyle(phase).label else null
    TaskCard(
        key, "$conversationId/${ex.runId ?: key}", title, phase, line, ex.seatHolder?.let { to -> { vm.openConversation(to) } },
        ex.startedAt.takeIf { it > 0L && phase != DeskTaskPhase.Queued }, steps, reduceMotion,
        onStop = vm::cancel, onDetail = onDetail,
        need = if (phase == DeskTaskPhase.NeedsYou) ({ DirectNeed(status, title, conversationId, stage, vm) }) else null,
    )
}

/** 卡里要你处理的那一块:问题走前台问题卡的问法([DeskNeedCard]),接管、同意、暂停用同一种按钮([NeedStatusCard])。 */
@Composable
private fun DirectNeed(status: ExchangeStatus, fullTitle: String, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel) {
    val ops = NeedOps.of(vm)
    // 名字就在卡头上;问题那块的标题里只带个短名(之后几件的名字是整句话,全写会把问题挤下去)
    val title = if (fullTitle.length > NEED_TITLE_CHARS) fullTitle.take(NEED_TITLE_CHARS - 1).trimEnd() + "…" else fullTitle
    when (status) {
        is ExchangeStatus.NeedsInput -> {
            val view = DeskTaskView(
                conversationId.orEmpty(), title, DeskTaskPhase.NeedsYou, null, null,
                need = DeskNeed(status.prompt.trim().ifBlank { null }, status.options?.takeIf { it.isNotEmpty() }),
            )
            DeskNeedCard(view, "need-direct", onAnswer = vm::answer, onCancel = vm::cancel, vm = vm)
        }
        ExchangeStatus.WaitingUnlock -> NeedCard(stringResource(R.string.chat_wait_unlock), stringResource(R.string.chat_unlock_body))
        is ExchangeStatus.NeedsTakeover -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_takeover, title))
        is ExchangeStatus.NeedsConfirmation -> NeedStatusCard(status, stage, ops)
        is ExchangeStatus.Paused -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_handle, title))
        else -> Unit
    }
}

/** 卡片上的名字:这条对话的第一件用对话标题(起好了的话),之后各件用各自那句话的第一行。 */
internal fun directTitle(exchanges: List<Exchange>, index: Int, conversationTitle: String?): String {
    val ex = exchanges[index]
    val first = exchanges.indexOfFirst { it.deskReply == null && it.goal.isNotBlank() }
    return (if (index == first) conversationTitle?.takeIf { it.isNotBlank() } else null) ?: ChatCopy.plainTitle(ex.goal)
}
