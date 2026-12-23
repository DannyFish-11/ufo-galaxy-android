package com.wangzan101.mika.voice.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.media.streamable
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.VoiceSettings
import com.wangzan101.mika.settings.normalizeVoiceSpeed
import com.wangzan101.mika.settings.ui.models.MediaAddProvider
import com.wangzan101.mika.settings.ui.models.MediaTest
import com.wangzan101.mika.settings.ui.models.MediaTryPill
import com.wangzan101.mika.settings.ui.models.ModelIdStyle
import com.wangzan101.mika.settings.ui.models.Page
import com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.mika.settings.ui.models.VendorFilter
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.voice.VoicePlayback
import com.wangzan101.mika.voice.VoicePlayer
import com.wangzan101.mika.voice.model.TtsProtocol
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceModel
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.model.VoiceModelError
import com.wangzan101.mika.voice.model.VoiceVoices
import com.wangzan101.mika.voice.model.settingsProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 设置 › 模型 › 朗读回答(语音目录迁移后):和语音输入、图片、视频模型页一个样子。
 * 最上面「不用」(对话里不出现朗读按钮,即 [VoiceSettings] 的总开关关掉);「这台手机」一组是系统语音合成;
 * 已接服务商里能朗读的模型一家一组;选中的那一行右边「听一下」,结果写在按钮上,没成功的原因写在那一行下面,
 * 引擎(只有系统语音)、音色、语速挂在选中那一行下面;再下面「添加服务商」,最后「什么时候读」。
 * 出错时换用(备援链)在 模型 › 高级设置 › 备用模型 里;流式、存音频、字数都不再是设置。
 */
@Composable
internal fun ReadAloudPage(
    voiceModels: VoiceModelEnvironment,
    settings: VoiceSettings,
    store: ProviderStore,
    onBack: () -> Unit,
    onAsk: (VendorDirectoryRequest.Ask) -> Unit,
) {
    val context = LocalContext.current
    val voiceVm = rememberVoiceCatalogViewModel(voiceModels)
    val providers by store.providers.collectAsState()
    val state by settings.state.collectAsState()
    val catalog by voiceModels.catalog.state.collectAsState()
    val selection = catalog.selections.tts
    val off = !state.enabled
    val selectedModel = selection?.let { ref -> catalog.models.firstOrNull { it.tts != null && it.serviceId == ref.serviceId && it.id == ref.modelId } }

    // 音色面板里的试听:同一时间只播一条,面板关掉、换了模型、离开页面都停
    val player = remember { VoicePlayer(context) }
    val playback by player.state.collectAsState()
    var auditioningVoice by remember { mutableStateOf<String?>(null) }
    var auditionStarted by remember { mutableStateOf(false) }
    var auditionJob by remember { mutableStateOf<Job?>(null) }
    fun stopAudition() {
        auditionJob?.cancel()
        auditionJob = null
        auditioningVoice = null
        auditionStarted = false
        player.stop()
    }
    LaunchedEffect(playback) {
        if (auditioningVoice != null) {
            if (playback is VoicePlayback.Loading || playback is VoicePlayback.Playing) {
                auditionStarted = true
            } else if (auditionStarted && (playback is VoicePlayback.Idle || playback is VoicePlayback.Error)) {
                auditioningVoice = null
                auditionStarted = false
            }
        }
    }
    DisposableEffect(player, selection) { onDispose { stopAudition(); voiceVm.stopAllProbes() } }
    val previewScope = key(selection) { rememberCoroutineScope() }
    fun audition(voice: String, locale: Locale? = null) {
        if (auditioningVoice == voice) return stopAudition()
        val ref = selection ?: return
        val protocol = selectedModel?.tts?.protocol?.settingsProtocol() ?: return
        val model = try {
            voiceModels.tts.createTts(context, ref, settings.capabilities(protocol))
        } catch (_: VoiceModelError) {
            return
        }
        auditionJob?.cancel()
        voiceVm.stopAllProbes()
        auditioningVoice = voice
        auditionStarted = false
        val request = TtsRequest(voiceSample(context, locale), voice, state.speed, "wav")
        auditionJob = previewScope.launch {
            try {
                player.play(model, request, streaming = streamable(state.speed))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (auditioningVoice == voice) {
                    auditioningVoice = null
                    auditionStarted = false
                }
            }
        }
    }

    Page(tr(R.string.voice_hub_tts), onBack) {
        // 服务商到期停用的朗读模型已从目录去掉、朗读退回系统语音:提示一次,点掉清空
        if (catalog.shutDownNotice.isNotEmpty()) {
            GroupCard(Modifier.testTag("voice-tts-shut-down")) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    Text(
                        tr(R.string.voice_tts_shut_down, catalog.shutDownNotice.joinToString(", ")),
                        style = MikaType.Caption, color = MikaTheme.colors.ink2,
                    )
                    TextButton(onClick = { voiceModels.catalog.clearShutDownNotice() }) { Text(tr(R.string.ok_got_it)) }
                }
            }
        }
        PageIntro(tr(R.string.read_aloud_hint))
        GroupCard {
            RadioRow(
                tr(R.string.models_off), selected = off, first = true,
                onClick = { stopAudition(); voiceVm.stopAllProbes(); settings.setEnabled(false) },
                subtitle = tr(R.string.read_aloud_off_note), modifier = Modifier.testTag("read-aloud-off"),
            )
        }

        val all = voiceOptions(VoiceCapability.TTS, catalog, providers)
        val pick: (VoiceOption) -> Unit = { option ->
            stopAudition()
            selectReadAloud(voiceModels, settings, voiceVm.ensureInCatalog(option))
            settings.setEnabled(true)
        }
        @Composable
        fun option(option: VoiceOption, title: String, subtitle: String, first: Boolean, mono: Boolean) {
            val selected = !off && option.ref == selection
            TtsRow(
                title, subtitle, selected, first, mono, option, voiceVm,
                onPick = { pick(option) },
                onTest = {
                    stopAudition()
                    voiceVm.tryChoice(
                        option, tr(R.string.voice_try_sample),
                        TtsRequest(voiceSample(context), state.voice.ifBlank { null }, state.speed),
                    )
                },
            )
            if (selected && selectedModel != null) {
                // 跟着选中的模型走的几行:缩进到和名字对齐
                Column(Modifier.padding(start = 34.dp)) {
                    VoiceRows(
                        selectedModel, voiceModels, settings,
                        onChanged = { stopAudition(); voiceVm.stopProbe(option.ref) },
                        onAudition = ::audition, auditioningVoice = auditioningVoice, onVoicesClosed = { stopAudition() },
                    )
                }
            }
        }

        all.firstOrNull { it.source == VoiceSource.Device }?.let { system ->
            GroupLabel(tr(R.string.voice_this_phone))
            GroupCard {
                option(
                    system, tr(R.string.voice_system_tts),
                    listOf(tr(R.string.voice_trait_offline), tr(R.string.voice_trait_free)).joinToString(" · "),
                    first = true, mono = false,
                )
            }
        }
        all.filter { it.source is VoiceSource.ChatAccount || it.source is VoiceSource.Service }
            .groupBy { (it.source as? VoiceSource.ChatAccount)?.name ?: (it.source as VoiceSource.Service).name }
            .forEach { (name, options) ->
                GroupLabel(name)
                GroupCard {
                    options.forEachIndexed { i, o ->
                        val note = (o.traits.mapNotNull { traitText(it) } + tr(R.string.voice_trait_paid)).joinToString(" · ")
                        option(o, voiceModelDisplayName(o.model), note, first = i == 0, mono = true)
                    }
                }
            }
        MediaAddProvider(Ability.Speak, VendorFilter.Voice, providers, noneConnected = false, onAsk = onAsk)

        if (!off) {
            GroupLabel(tr(R.string.read_aloud_when))
            GroupCard {
                ListRow(
                    null, tr(R.string.voice_auto_read), first = true,
                    trailing = { MikaSwitch(state.autoRead, settings::setAutoRead) },
                )
                ListRow(
                    null, tr(R.string.voice_speak_tool), subtitle = tr(R.string.voice_speak_tool_note),
                    trailing = { MikaSwitch(state.speakTool, settings::setSpeakTool) },
                )
            }
        }
    }
}

/** 服务商模型副标题里的那几个字:马上开始读 / 整段生成后再读(按用量计费另外加)。 */
@Composable
private fun traitText(trait: VoiceTrait): String? = when (trait) {
    VoiceTrait.StreamingRead -> tr(R.string.voice_trait_streaming_read)
    VoiceTrait.WholeRead -> tr(R.string.voice_trait_whole_read)
    else -> null
}

/** 一行能选的朗读模型:名字、怎么读(副标题)、选中时右边「听一下」,没成功的原因写在下面。 */
@Composable
private fun TtsRow(
    title: String, subtitle: String, selected: Boolean, first: Boolean, mono: Boolean,
    option: VoiceOption, viewModel: VoiceCatalogViewModel, onPick: () -> Unit, onTest: () -> Unit,
) {
    val probes by viewModel.probes.collectAsState()
    val fp = option.takeIf { it.offer == null }?.let { viewModel.probeFingerprint(it.ref) }
    val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
    RadioRow(
        title, selected = selected, onClick = onPick, subtitle = subtitle, first = first,
        titleStyle = if (mono) ModelIdStyle else MikaType.Body,
        modifier = Modifier.testTag("voice-choice-${option.ref.serviceId}-${option.ref.modelId}"),
        below = if (selected && probe is VoiceProbeUi.Failed) {
            { Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = MikaTheme.colors.bad) }
        } else null,
    ) {
        if (selected) {
            val test = when (probe) {
                VoiceProbeUi.Idle -> MediaTest.Idle
                VoiceProbeUi.Verified -> MediaTest.Ok
                is VoiceProbeUi.Failed -> MediaTest.Failed("")
                else -> MediaTest.Running
            }
            MediaTryPill(
                test, tr(R.string.voice_try_tts), tr(R.string.voice_try_reading),
                onTest = { if (probe.isActive) viewModel.stopProbe(option.ref) else onTest() },
                stoppable = true, tag = "read-aloud-try",
            )
        }
    }
}

/** 选中模型下面的几行:系统语音是引擎、音色、语速;服务商模型是音色、语速。 */
@Composable
private fun VoiceRows(
    model: VoiceModel, voiceModels: VoiceModelEnvironment, settings: VoiceSettings,
    onChanged: () -> Unit, onAudition: (String, Locale?) -> Unit, auditioningVoice: String?, onVoicesClosed: () -> Unit,
) {
    val state by settings.state.collectAsState()
    if (model.tts?.protocol == TtsProtocol.AndroidSystem) {
        SystemTtsRows(
            voiceModels, settings, onChanged = onChanged,
            onAudition = { onAudition(it.name, it.locale) }, auditioningVoice = auditioningVoice,
            onVoicesClosed = onVoicesClosed, first = false,
        )
    } else {
        var voicesOpen by remember { mutableStateOf(false) }
        ListRow(null, tr(R.string.voice_voice), onClick = { voicesOpen = true }, modifier = Modifier.testTag("tts-voice")) {
            RowValue(state.voice.ifBlank { tr(R.string.voice_voice_default) }.let { VoiceVoices.label(model, it) })
            RowChevron()
        }
        if (voicesOpen) {
            VoicePickerSheet(
                VoiceVoices.withCurrent(VoiceVoices.tts(model), state.voice),
                onPick = { settings.setVoice(it); onChanged() },
                onDismiss = { voicesOpen = false; onVoicesClosed() },
                model = model,
                onAudition = { onAudition(it, null) },
                auditioningVoice = auditioningVoice,
            )
        }
    }
    NumericSettingRow(
        label = tr(R.string.voice_speed),
        value = state.speed.toString(),
        placeholder = "1.0",
        keyboard = KeyboardType.Decimal,
        parseValid = { it.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f } != null },
        onSave = { raw ->
            raw.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f }?.let { v ->
                settings.setSpeed(normalizeVoiceSpeed(v))
                onChanged()
            }
        },
    )
}
