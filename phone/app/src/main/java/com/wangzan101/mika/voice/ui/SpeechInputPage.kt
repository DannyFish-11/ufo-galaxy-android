package com.wangzan101.mika.voice.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.ui.models.MediaAddProvider
import com.wangzan101.mika.settings.ui.models.MediaTest
import com.wangzan101.mika.settings.ui.models.MediaTryPill
import com.wangzan101.mika.settings.ui.models.ModelIdStyle
import com.wangzan101.mika.settings.ui.models.ModelSetupUi
import com.wangzan101.mika.settings.ui.models.Page
import com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.mika.settings.ui.models.VendorFilter
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.SpeechChoice
import com.wangzan101.mika.voice.model.SttSelection
import com.wangzan101.mika.voice.model.SttSelectionController
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.ondevice.VoicePackStatus

/**
 * 设置 › 模型 › 语音输入(语音目录迁移后):和图片、视频模型页一个样子。
 * 最上面「不用」;「这台手机」一组是系统识别和下载好的语音包,最后一行「语音包」进去下载、删除;
 * 已接服务商里能转文字的模型一家一组;选中的那一行右边「说一句试试」,结果写在按钮上,听到的话写在那一行下面;
 * 最下面「添加服务商」打开按语音筛好的目录。出错时换用(备援链)在 模型 › 高级设置 › 备用模型 里。
 */
@Composable
internal fun SpeechInputPage(
    ui: ModelSetupUi, actions: SpeechPickActions, onBack: () -> Unit,
    onOpenVoicePacks: (() -> Unit)?, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val environment = remember { VoiceModelEnvironment.get(context) }
    val voiceVm = rememberVoiceCatalogViewModel(environment)
    val packsVm = remember { VoicePacksViewModel.forApp(context, scope) }
    val packCards by packsVm.cards.collectAsState()
    // 语音包可能在语音包页刚下好、删掉:回到这一页时重看
    val resumed = rememberResumeCount()
    LaunchedEffect(resumed) { packsVm.refresh() }
    val catalog = requireNotNull(ui.sttCatalog)
    val system = ui.systemSpeech
    val selection = catalog.selections.stt
    val selectedRef = (selection as? SttSelection.Model)?.ref
    val systemSelected = system.usable &&
        (selection == SttSelection.Model(SttSelectionController.SYSTEM_STT_REF) || selection == SttSelection.Auto)
    val all = voiceOptions(VoiceCapability.STT, catalog, ui.providers)
    val systemOption = all.firstOrNull { it.source == VoiceSource.Device }
    val badge = voicePackBadge(environment, catalog, resumed)
    // 只列下载好的语音包;选着的那个文件没了(从备份恢复、被删)也留着,标「需要下载」
    val packs = all.filter { it.source == VoiceSource.OnDevice && (badge(it) == null || it.ref == selectedRef) }
    val online = all.filter { it.source is VoiceSource.ChatAccount || it.source is VoiceSource.Service }
        .groupBy { (it.source as? VoiceSource.ChatAccount)?.name ?: (it.source as VoiceSource.Service).name }
    val entries = packCards.associateBy { it.entry.id }

    Page(tr(R.string.voice_hub_stt), onBack) {
        PageIntro(tr(R.string.speech_hint))
        GroupCard {
            RadioRow(
                tr(R.string.models_off), selected = selection == SttSelection.Off, first = true,
                onClick = { actions.pick(SpeechChoice.Off) }, subtitle = tr(R.string.speech_off_note),
                modifier = Modifier.testTag("speech-off"),
            )
        }
        GroupLabel(tr(R.string.voice_this_phone))
        GroupCard {
            val systemNote = when {
                !system.available -> tr(R.string.speech_system_none_note)
                !system.responsive -> tr(R.string.speech_system_silent_note)
                else -> listOf(
                    tr(R.string.voice_trait_live),
                    tr(if (system.onDevice) R.string.speech_system_offline else R.string.speech_system_online),
                    tr(R.string.voice_trait_free),
                ).joinToString(" · ")
            }
            SttRow(
                tr(R.string.voice_system_stt), systemNote, systemSelected, first = true, enabled = system.available,
                option = systemOption?.takeIf { system.usable }, viewModel = voiceVm, mono = false, tag = "speech-system",
                onPick = { actions.pick(SpeechChoice.System) },
            )
            packs.forEach { option ->
                val entry = entries[option.ref.modelId]?.entry
                val note = listOf(tr(R.string.voice_trait_after), tr(R.string.voice_trait_offline), tr(R.string.voice_trait_free)).joinToString(" · ") +
                    (entry?.let { "\n" + languagesText(it) } ?: "")
                SttRow(
                    voiceModelDisplayName(option.model), note, option.ref == selectedRef, option = option, viewModel = voiceVm,
                    badge = badge(option),
                    onPick = { actions.pickRef(voiceVm.ensureInCatalog(option)) },
                )
            }
            if (packsVm.visible && onOpenVoicePacks != null) {
                val installed = packCards.count { it.status != VoicePackStatus.NotInstalled }
                val left = packCards.size - installed
                ListRow(
                    MikaIcons.Download, tr(R.string.voice_packs_title),
                    subtitle = when {
                        installed == 0 -> tr(R.string.voice_packs_entry_sub)
                        left == 0 -> tr(R.string.voice_packs_entry_manage)
                        else -> tr(R.string.voice_packs_entry_more, left)
                    },
                    onClick = onOpenVoicePacks, modifier = Modifier.testTag("speech-voice-packs"),
                ) {
                    RowValue(if (installed == 0) tr(R.string.voice_pack_status_not_installed) else tr(R.string.voice_packs_installed, installed))
                    RowChevron()
                }
            }
        }
        online.forEach { (name, options) ->
            GroupLabel(name)
            GroupCard {
                options.forEachIndexed { i, option ->
                    val note = (option.traits.mapNotNull { traitText(it) } + tr(R.string.voice_trait_paid)).joinToString(" · ")
                    SttRow(
                        voiceModelDisplayName(option.model), note, option.ref == selectedRef, first = i == 0,
                        option = option, viewModel = voiceVm,
                        onPick = { actions.pickRef(voiceVm.ensureInCatalog(option)) },
                    )
                }
            }
        }
        MediaAddProvider(Ability.Listen, VendorFilter.Voice, ui.providers, noneConnected = false, onAsk = onAsk)
    }
}

/** 服务商模型副标题里的那几个字:边说边出字 / 说完再出字(按用量计费另外加)。 */
@Composable
private fun traitText(trait: VoiceTrait): String? = when (trait) {
    VoiceTrait.Live -> tr(R.string.voice_trait_live)
    VoiceTrait.AfterSpeech -> tr(R.string.voice_trait_after)
    else -> null
}

/**
 * 一行能选的识别:名字、怎么转(副标题)、选中时右边「说一句试试」。
 * 试的时候波形和听到的字在下面,说完再出字的带「完成」;通过后按钮写「能用」、下面写听到的话,失败写原因。
 */
@Composable
private fun SttRow(
    title: String, subtitle: String, selected: Boolean, onPick: () -> Unit,
    option: VoiceOption?, viewModel: VoiceCatalogViewModel,
    first: Boolean = false, enabled: Boolean = true, mono: Boolean = true,
    badge: String? = null, tag: String? = null,
) {
    val c = MikaTheme.colors
    val probes by viewModel.probes.collectAsState()
    val transcripts by viewModel.transcripts.collectAsState()
    val fp = option?.takeIf { it.offer == null }?.let { viewModel.probeFingerprint(it.ref) }
    val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
    val heard = fp?.let { transcripts[it] }.orEmpty()
    val rowTag = tag ?: option?.let { "voice-choice-${it.ref.serviceId}-${it.ref.modelId}" } ?: "speech-row"
    RadioRow(
        title, selected = selected, onClick = onPick, subtitle = subtitle, first = first, enabled = enabled,
        titleStyle = if (mono) ModelIdStyle else com.wangzan101.mika.ui.theme.MikaType.Body,
        modifier = Modifier.testTag(rowTag),
        below = if (badge == null && !(selected && probe != VoiceProbeUi.Idle)) null else {
            {
                Column {
                    badge?.let { StatusPill(it, PillTone.Warn, Modifier.padding(top = 4.dp).testTag("voice-badge-${option?.ref?.modelId}")) }
                    if (selected) when (probe) {
                        is VoiceProbeUi.Listening -> SttListeningPanel(probe) { option?.let { viewModel.finishStt(it.ref) } }
                        is VoiceProbeUi.Failed -> Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = c.bad)
                        VoiceProbeUi.Verified -> if (heard.isNotBlank()) {
                            Text(tr(R.string.voice_heard, heard), Modifier.padding(top = 4.dp).testTag("speech-heard"), fontSize = 13.sp, lineHeight = 18.sp, color = c.ink2)
                        }
                        else -> Unit
                    }
                }
            }
        },
    ) {
        if (selected && option != null) {
            val test = when (probe) {
                VoiceProbeUi.Idle -> MediaTest.Idle
                VoiceProbeUi.Verified -> MediaTest.Ok
                is VoiceProbeUi.Failed -> MediaTest.Failed("")
                else -> MediaTest.Running
            }
            MediaTryPill(
                test, tr(R.string.voice_try_stt), tr(R.string.voice_try_listening),
                onTest = { if (probe.isActive) viewModel.stopProbe(option.ref) else viewModel.tryChoice(option, "") },
                stoppable = true, tag = "speech-try",
            )
        }
    }
}

