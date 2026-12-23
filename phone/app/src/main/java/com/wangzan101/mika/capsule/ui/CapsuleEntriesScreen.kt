package com.wangzan101.mika.capsule.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.capsule.CapsuleLauncher
import com.wangzan101.mika.capsule.LaunchEntry
import com.wangzan101.mika.capsule.LaunchSlot
import com.wangzan101.mika.capsule.launchIcon
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.ReorderableRow
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.components.rememberReorderableRowsState
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.SpeechChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * 设置 › 悬浮胶囊 › 点开胶囊后的入口:
 * 上面是「自动出现」的状态入口和隐藏(灰字,不能点);中间是固定四格,点一行从候选里换一个,按住把手拖动排序
 * (读屏下每行有「上移」「下移」);下面是「长按胶囊直接说话」。改了当场存下,胶囊那边跟着变。
 */
@Composable
fun CapsuleEntriesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val flags = remember { FeatureFlags.get(context) }
    // 常用任务和对话页同一份;还没读过时先读一次(和设置 › 常用任务一样)
    val store = remember {
        (context.applicationContext as? MikaApp)?.recommendedTasks?.apply {
            ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(context.applicationContext) })
        }
    }
    val saved by remember(store) { store?.tasks ?: MutableStateFlow(emptyList()) }.collectAsState()
    val slots by remember(flags) { flags.capsuleSlotsChanges() }.collectAsState(flags.capsuleSlots())
    val holdToTalk by remember(flags) { flags.capsuleHoldToTalkChanges() }.collectAsState(flags.capsuleHoldToTalk())
    // 没开语音时扇形里没有「说话」,删了的那格也不换成它(和扇形同一套,见 CapsuleLauncher.resolve)
    val speech by remember { (context.applicationContext as? MikaApp)?.speech?.choice ?: MutableStateFlow(SpeechChoice.Off) }.collectAsState()
    // 钉在四格里的小应用的名字:有这样的格子时才在后台读一次登记;没读到(null)时那格用「小应用」兜底,不当成删了
    val hasMiniApp = slots.any { it.entry == LaunchEntry.MiniApp }
    val miniApps by produceState<Map<String, String>?>(null, hasMiniApp) {
        value = if (!hasMiniApp) null else withContext(Dispatchers.IO) {
            runCatching { MiniApps.get(context).store.list().associate { it.id to it.name } }.getOrNull()
        }
    }
    val shown = CapsuleLauncher.resolve(slots, saved, canTalk = speech != SpeechChoice.Off, miniApps = miniApps)
    var swapping by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    val reorder = rememberReorderableRowsState(
        ids = slots.map(CapsuleLauncher::key), scroll = scroll,
        onStart = {},
        onSave = { order ->
            // 拖完的顺序换回四格;不是这四格的一种排法时 reorder 原样返回,不会存成重复或缺格
            flags.setCapsuleSlots(CapsuleLauncher.reorder(slots, order))
            true
        },
    )
    val c = MikaTheme.colors

    PageScaffold(stringResource(R.string.capsule_entries_title), onBack, scrollState = scroll,
        viewportModifier = Modifier.onGloballyPositioned { reorder.viewport = it.boundsInWindow() }) {
        GroupLabel(stringResource(R.string.capsule_entries_auto))
        GroupCard(note = stringResource(R.string.capsule_entries_auto_foot)) {
            ListRow(
                MikaIcons.Spark, stringResource(R.string.capsule_entries_status), stringResource(R.string.capsule_entries_status_detail),
                first = true, titleColor = c.ink3,
            )
            ListRow(MikaIcons.EyeOff, stringResource(R.string.capsule_arc_hide), stringResource(R.string.capsule_entries_hide_detail), titleColor = c.ink3)
        }

        GroupLabel(stringResource(R.string.capsule_entries_fixed))
        GroupCard(note = stringResource(R.string.capsule_entries_fixed_foot)) {
            slots.forEachIndexed { index, slot ->
                val id = CapsuleLauncher.key(slot)
                key(id) {
                    ReorderableRow(reorder, id, index, "capsule-entry-drag-$index") { first, dragHandle ->
                        val task = savedTask(slot, saved)
                        ListRow(
                            launchIcon(slot.entry), slotLabel(slot, task, miniApps),
                            // 删了的那条(常用任务、小应用):写明扇形里此刻用哪个入口代替
                            subtitle = shown.getOrNull(index)?.takeIf { slot.entry.hasId && it != slot }
                                ?.let { stringResource(R.string.capsule_entries_deleted_detail, slotLabel(it, savedTask(it, saved), miniApps)) },
                            first = first, titleMaxLines = 1,
                            onClick = { if (!reorder.busy) swapping = index },
                            modifier = Modifier.testTag("capsule-entry-$index"),
                        ) { dragHandle() }
                    }
                }
            }
        }

        GroupCard(note = stringResource(R.string.capsule_entries_hold_to_talk_foot)) {
            ListRow(
                MikaIcons.Mic, stringResource(R.string.capsule_entries_hold_to_talk), first = true,
                onClick = { flags.setCapsuleHoldToTalk(!holdToTalk) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HOLD_TO_TALK),
            ) {
                MikaSwitch(holdToTalk, flags::setCapsuleHoldToTalk, Modifier.testTag("capsule-hold-to-talk"))
            }
        }
    }

    val index = swapping
    val current = index?.let(slots::getOrNull)
    if (index != null && current != null) {
        val title = stringResource(R.string.capsule_entries_swap, slotLabel(current, savedTask(current, saved), miniApps))
        val actions = CapsuleLauncher.candidates(slots, saved).map { candidate ->
            SheetAction(slotLabel(candidate, savedTask(candidate, saved)), launchIcon(candidate.entry)) {
                // 候选里没有已在四格里的,换上去总是四个不重复的(replace 另外再守一道)
                flags.setCapsuleSlots(CapsuleLauncher.replace(slots, index, candidate))
            }
        }
        ActionSheet(title, actions, onDismiss = { swapping = null })
    }
}

/** 这一格换进来的那条常用任务;不是常用任务那格,或那条已经删了时为 null。 */
private fun savedTask(slot: LaunchSlot, saved: List<RecommendedTask>): RecommendedTask? =
    if (slot.entry == LaunchEntry.Saved) saved.firstOrNull { it.id == slot.taskId } else null

/**
 * 一格的名字:常用任务用它的标题,已经删了的写明「已删除的常用任务」;小应用用它的名字([miniApps] 还没读到时用「小应用」),
 * 读到了却没有它时写明「已删除的小应用」。
 */
@Composable
private fun slotLabel(slot: LaunchSlot, task: RecommendedTask?, miniApps: Map<String, String>? = null): String = when (slot.entry) {
    LaunchEntry.MiniApp -> when (val name = miniAppSlotName(slot.taskId, miniApps)) {
        MiniAppSlotName.Loading -> CapsuleLauncher.label(slot.entry)
        is MiniAppSlotName.Named -> name.name
        MiniAppSlotName.Deleted -> stringResource(R.string.miniapp_capsule_deleted)
    }
    LaunchEntry.Saved -> task?.title ?: stringResource(R.string.capsule_entries_deleted)
    else -> CapsuleLauncher.label(slot.entry)
}

/** 钉着小应用的那格叫什么：登记还没读到、读到了它的名字、读到了却没有它（已删除）。 */
internal sealed interface MiniAppSlotName {
    data object Loading : MiniAppSlotName
    data class Named(val name: String) : MiniAppSlotName
    data object Deleted : MiniAppSlotName
}

/** [miniApps] 是登记里的 id → 名字，还没读到时为 null。 */
internal fun miniAppSlotName(appId: String?, miniApps: Map<String, String>?): MiniAppSlotName = when {
    miniApps == null -> MiniAppSlotName.Loading
    else -> miniApps[appId]?.let(MiniAppSlotName::Named) ?: MiniAppSlotName.Deleted
}
