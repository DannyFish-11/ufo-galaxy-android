package com.wangzan101.mika.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.KlingVideo
import com.wangzan101.mika.core.model.VideoBackends
import com.wangzan101.mika.core.model.VideoRequest
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.MediaKind
import com.wangzan101.mika.settings.MediaModelOptions
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.Vendor
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.settings.VideoChoice
import com.wangzan101.mika.settings.VideoProviders
import com.wangzan101.mika.settings.VideoSelection
import com.wangzan101.mika.settings.VideoSettings
import com.wangzan101.mika.settings.videoModel
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.openInBrowser
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException

/**
 * 设置 › 模型 › 视频模型:和图片模型页一个样子。已接服务商里能生成视频的([VideoProviders.compatible])一家一组,
 * 合并内置模型([com.wangzan101.mika.core.model.VideoBackend.models])与服务商已拉取/可刷新的目录直接单选,
 * 选中的那一行右边「试生成」;以前在这页单独加的视频服务照旧列成一组,能选、能删。
 * 时长、比例、清晰度由 Mika 每次按用户的话定,不在这里设。存着的选择对不上现在的服务商时说明原因,任务里也不会用它。
 * 和语音转写、声音模型一样不在 [com.wangzan101.mika.core.model.ModelRole] 里。
 */
@Composable
fun VideoModelScreen(store: ProviderStore, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit = {}) {
    val context = LocalContext.current
    val settings = remember { VideoSettings.get(context) }
    // 只做视频的那家(可灵)自己的填 Key 页:从目录点进来,或在本页「能做、还没接」里点
    var keyFor by rememberSaveable { mutableStateOf<String?>(null) }
    val asked by VideoVendorRequest.pending.collectAsState()
    LaunchedEffect(asked) {
        val id = asked ?: return@LaunchedEffect
        VideoVendorRequest.pending.value = null
        // 已经接过这家就直接看列表,不再开填 Key 页
        val backends = Vendors.all.firstOrNull { it.id == id }?.video.orEmpty()
        if (settings.state.value.services.none { it.backendId in backends }) keyFor = id
    }
    val vendor = keyFor?.let { id -> Vendors.all.firstOrNull { it.id == id } }
    if (vendor != null) {
        BackHandler { keyFor = null }
        VideoVendorKeyPage(vendor, settings, onDone = { keyFor = null })
        return
    }
    VideoModelPage(store, settings, onBack, onAsk = { ask ->
        if (ask.vendor != null && Vendors.all.firstOrNull { it.id == ask.vendor }?.let(::ownVideoKeyPage) == true) keyFor = ask.vendor
        else onAsk(ask)
    })
}

@Composable
private fun VideoModelPage(store: ProviderStore, settings: VideoSettings, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit) {
    val state by settings.state.collectAsState()
    val providers by store.providers.collectAsState()
    val scope = rememberCoroutineScope()
    val c = MikaTheme.colors
    val trials = remember(scope) { MediaTrials<VideoChoice>(scope) }
    val tests by trials.states.collectAsState()
    val loader = remember(store, scope) { MediaCatalogLoader(store, scope) }
    val listing by loader.listing.collectAsState()
    val serviceModels by loader.serviceModels.collectAsState()
    val compatible = VideoProviders.compatible(providers)
    LaunchedEffect(compatible) { loader.ensureListed(compatible.map { it.provider }) }
    val selection = VideoProviders.resolve(state.choice, providers, state.services)
    val target = when (selection) {
        is VideoSelection.Ready -> selection.target
        is VideoSelection.NoModel -> selection.target
        else -> null
    }
    val choice = state.choice
    val activeModel = choice?.model?.takeIf { target != null }
    val backends = compatible.associate { (p, b) -> p.id to b } +
        state.services.mapNotNull { s -> VideoBackends.of(s.backendId)?.let { s.id to it } }
    val groups = compatible.map { (p, b) ->
        val selected = activeModel?.takeIf { target?.id == p.id }
        val candidates = MediaModelOptions.resolve(MediaKind.Video, b.models, p.models.orEmpty(), selected)
        val emptyHint = when {
            p.savedUntested && p.models.isNullOrEmpty() -> ModelsCopy.UNTESTED_NOTE
            p.models?.isEmpty() == true -> ModelsCopy.NO_LIST_NOTE
            else -> null
        }
        MediaGroup(
            id = p.id,
            name = ModelsCopy.providerName(p),
            candidates = candidates,
            example = b.modelHint,
            onRefresh = if (loader.canList(p)) ({ loader.refreshProvider(p) }) else null,
            listState = listing[p.id],
            emptyHint = emptyHint,
        )
    } + state.services.map { s ->
        val b = VideoBackends.of(s.backendId)
        val selected = activeModel?.takeIf { target?.id == s.id }
        val candidates = MediaModelOptions.resolve(MediaKind.Video, b?.models.orEmpty(), serviceModels[s.id].orEmpty(), selected)
        MediaGroup(
            id = s.id,
            name = s.name,
            candidates = candidates,
            example = b?.modelHint ?: "",
            onRefresh = if (s.backendId != KlingVideo.id) {
                { loader.refreshService(s.id, ProviderConfig.Kind.OpenAiCompat, s.baseUrl, settings.serviceKey(s.id)) }
            } else null,
            listState = listing[s.id],
            emptyHint = if (serviceModels[s.id]?.isEmpty() == true) ModelsCopy.NO_LIST_NOTE else null,
            onDelete = { settings.removeService(s.id) },
        )
    }

    Page(tr(R.string.role_video), onBack) {
        Text(tr(R.string.video_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), fontSize = 14.5.sp, lineHeight = 22.sp, color = c.ink2)
        if (selection is VideoSelection.Stale) FooterNote(tr(R.string.video_choice_stale), Modifier.padding(bottom = 8.dp))
        GroupCard {
            RadioRow(
                tr(R.string.video_none), selected = choice == null, first = true, subtitle = tr(R.string.video_none_sub),
                onClick = { settings.setChoice(null) },
                modifier = Modifier.testTag("video-none"),
            )
        }
        MediaModelGroups(
            groups, target?.id, activeModel,
            onPick = { g, m ->
                val b = backends[g.id] ?: return@MediaModelGroups
                settings.setChoice(VideoChoice(g.id, m, b.id))
            },
            test = choice?.let { tests[it] } ?: MediaTest.Idle,
            onTest = {
                val current = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                val ready = VideoProviders.resolve(current, store.providers.value, settings.state.value.services) as? VideoSelection.Ready
                    ?: return@MediaModelGroups
                val port = store.videoModel(current, settings)
                val caps = ready.capabilities
                trials.start(current) {
                    if (port == null) return@start MediaTest.Failed(tr(R.string.video_test_failed, tr(R.string.video_test_no_key)))
                    try {
                        val out = port.generate(
                            VideoRequest(
                                "A red apple slowly rotating on a white table",
                                caps.durations.first, caps.aspects.first(),
                                caps.resolutions.minBy { r -> r.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE },
                            ),
                        )
                        if (out.url == null && out.bytes == null) MediaTest.Failed(tr(R.string.video_test_failed, "no video")) else MediaTest.Ok
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MediaTest.Failed(tr(R.string.video_test_failed, e.message ?: e.javaClass.simpleName))
                    }
                }
            },
            copy = MediaTryCopy(tr(R.string.video_try), tr(R.string.video_trying), tr(R.string.video_service_delete)),
            idleNote = tr(R.string.video_test_note),
        )
        MediaAddProvider(Ability.Video, VendorFilter.Video, providers, noneConnected = groups.isEmpty(), onAsk = onAsk, ownKeyPage = ::ownVideoKeyPage)
    }
}

/** 目录里点了只做视频的一家:视频页打开它的填 Key 页。 */
object VideoVendorRequest {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/** 只做视频、没有聊天接口、在视频页单独接的那几家(可灵)。 */
internal fun ownVideoKeyPage(v: Vendor): Boolean =
    v.presets.isEmpty() && v.video.any { VideoBackends.of(it)?.defaultBaseUrl != null }

/** 只做视频的一家的填 Key 页:地址是这家官方的,填 Key 保存,存好选中它的第一个模型,回到视频模型页。 */
@Composable
private fun VideoVendorKeyPage(vendor: Vendor, settings: VideoSettings, onDone: () -> Unit) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val backend = vendor.video.firstNotNullOfOrNull { VideoBackends.of(it) } ?: return
    val url = backend.defaultBaseUrl ?: return
    var key by rememberSaveable { mutableStateOf("") }
    Page(vendor.name, onDone) {
        GroupCard(Modifier.padding(top = 8.dp)) {
            // 地址是这家官方的,只显示不让改
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(tr(R.string.models_url), style = MikaType.Body, color = c.ink)
                Text(url, Modifier.padding(top = 4.dp), fontSize = 13.5.sp, fontFamily = FontFamily.Monospace, color = c.ink2)
            }
            InputRow("API Key", key, onChange = { key = it }, placeholder = "sk-…", secret = true, first = false, modifier = Modifier.testTag("video-vendor-key"))
        }
        vendor.keyUrl?.let { site ->
            Text(
                ModelSetupCopy.KEY_WEBSITE + " ↗",
                Modifier.padding(start = 16.dp, top = 8.dp).clickable { openInBrowser(context, site) },
                style = MikaType.Caption, color = c.ink,
            )
        }
        FooterNote(tr(R.string.models_key_note))
        MikaButton(
            tr(R.string.save),
            onClick = { settings.addService(vendor.name, url, key.trim(), backend.id, backend.models.first()); onDone() },
            enabled = key.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("video-vendor-save"),
        )
    }
}
