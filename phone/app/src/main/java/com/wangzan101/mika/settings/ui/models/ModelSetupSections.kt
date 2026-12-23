package com.wangzan101.mika.settings.ui.models

import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.settings.ModelContextSettings
import com.wangzan101.mika.settings.RoleChoice
import com.wangzan101.mika.settings.VoiceChoice
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * 上手时的服务商一组。还没有服务商:「添加服务商」目录直接摊在这里,点一家进它的填 Key 页;
 * 接好以后:每家一行(写明在给哪些用途干活),加「添加服务商」(打开目录)。
 */
@Composable
internal fun ProvidersSection(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = MikaTheme.colors
    if (ui.providers.isEmpty()) {
        actions.directory?.let { VendorDirectoryContent(AddedVendors(ui.providers, null, null), VendorFilter.All, it) }
        return
    }
    GroupCard {
        ui.providers.forEachIndexed { i, p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui)
            // 有用着却没试通过的模型、或跳过测试存下且已经在用:这一行就提醒「没测试通过」
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, line, first = i == 0, warning = warning) { actions.openProvider(p.id) }
        }
        ListRow(
            MikaIcons.Plus, ModelsCopy.ADD_PROVIDER, titleColor = c.ink, tone = TileTone.Accent,
            onClick = { actions.openDirectory(VendorFilter.Chat) }, modifier = Modifier.testTag("vendor-add"),
        )
    }
    ProbeNote(ui, actions)
    FooterNote(ModelsCopy.KEY_NOTE)
}

/** 存下服务商时的说明;推荐的模型没试通过、还没有主模型时,给「选主模型」(选的时候先试调用)。 */
@Composable
internal fun ProbeNote(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = MikaTheme.colors
    // 首次上手:服务商一存下,摊开的表单就收起了,推荐的模型还在试调用,这里接着说一声
    if (ui.form.test == ListState.Running && !ui.formOpen && ui.providers.isNotEmpty()) {
        FooterNote(ModelSetupCopy.TESTING, Modifier.testTag("setup-probe-running"))
    }
    ui.probeNote?.let { FooterNote(it, Modifier.testTag("setup-probe-note"), color = c.warn) }
    // 刚存下的那家一个模型都没试通过:直接去选主模型(选的时候先试调用)
    if (ui.pickToProbe != null && !ui.roles.hasMain) {
        Text(
            ModelSetupCopy.PICK_MAIN,
            Modifier.padding(start = 16.dp, bottom = 12.dp).clickable { actions.pickRole(ModelRole.Main) }.testTag("setup-pick-main").padding(vertical = 4.dp),
            style = MikaType.Label, color = c.ink,
        )
    }
}

/** 模型页上列出来的用途:主模型、看图模型。轻量模型不设也照常工作(跟主模型),收在「高级设置」里。 */
internal val PAGE_ROLES = listOf(ModelRole.Main, ModelRole.Vision)

/** 对话和声音模型共用一组用途卡。思考强度、上下文这些调法在「高级设置」([AdvancedModelsContent])。 */
@Composable
internal fun RolesSection(ui: ModelSetupUi, onPick: (ModelRole) -> Unit,
    onVoice: (() -> Unit)? = null, voiceChoice: VoiceChoice? = null,
) {
    GroupCard {
        PAGE_ROLES.forEachIndexed { i, role ->
            RoleCard(ModelsCopy.roleIcon(role), ModelsCopy.roleLabel(role), ModelsCopy.roleLine(ui, role), first = i == 0, tag = "role-${role.name.lowercase()}") {
                onPick(role)
            }
        }
        if (onVoice != null) {
            RoleCard(
                ModelsCopy.VOICE_ICON, stringResource(R.string.role_voice), ModelsCopy.voiceLine(ui.providers, voiceChoice),
                tag = "role-voice", onClick = onVoice,
            )
        }
    }
}

/**
 * 模型 › 高级设置:不设也能正常用的调法都在这里——轻量模型、各用途的思考强度和上下文、出错时换谁、决策模型。
 * 每一项点进去还是原来那个页面或对话框。
 */
@Composable
internal fun AdvancedModelsContent(ui: ModelSetupUi, actions: ModelSetupActions) {
    GroupLabel(stringResource(R.string.models_advanced_run))
    GroupCard {
        val light = ModelRole.Light
        RoleCard(ModelsCopy.roleIcon(light), ModelsCopy.roleLabel(light), ModelsCopy.roleLine(ui, light), first = true, tag = "role-light") {
            actions.pickRole(light)
        }
        for (role in ModelRole.entries) ReasoningRow(ui, role, first = false) { actions.setReasoningEffort(role, it) }
        for (role in ModelRole.entries) ModelContextRow(ui, role, first = false, actions.setModelContext)
    }
    GroupLabel(stringResource(R.string.models_advanced_failover))
    GroupCard {
        val anyFallback = ModelRole.entries.any { ui.roles.fallbacks(it).isNotEmpty() }
        ListRow(ModelsCopy.FALLBACK_ICON, stringResource(R.string.models_fallbacks), first = true, onClick = actions.openFallbacks,
            modifier = Modifier.testTag("models-fallbacks")) {
            RowValue(if (anyFallback) stringResource(R.string.state_on) else ModelsCopy.UNSET)
            RowChevron()
        }
        ListRow(MikaIcons.Copy, ModelsCopy.GROUPS, onClick = actions.openGroups) { RowChevron() }
    }
    actions.openDecision?.let { openDecision ->
        GroupLabel(stringResource(R.string.settings_advanced_other))
        GroupCard {
            val context = androidx.compose.ui.platform.LocalContext.current
            val decision by remember { com.wangzan101.mika.settings.DecisionSettings.get(context) }.state.collectAsState()
            ListRow(MikaIcons.Route, stringResource(R.string.models_decision), first = true, onClick = openDecision,
                modifier = Modifier.testTag("models-decision")) {
                RowValue(stringResource(if (decision.enabled) R.string.state_on else R.string.state_turned_off))
                RowChevron()
            }
        }
    }
    FooterNote(stringResource(R.string.models_advanced_note))
}

/** 模型页上的「网页搜索」一行:右边写开没开、用的哪家;页面本身在设置里([com.wangzan101.mika.settings.ui.SettingsPage.WebSearch])。 */
@Composable
internal fun WebSearchSection(onOpen: (() -> Unit)?) {
    if (onOpen == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by androidx.compose.runtime.produceState<com.wangzan101.mika.settings.WebSearchConfig?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.wangzan101.mika.settings.WebSearchSettings.get(context).get()
        }
    }
    GroupLabel(stringResource(R.string.models_group_web))
    GroupCard {
        ListRow(MikaIcons.Search, stringResource(R.string.web_search_title), first = true, onClick = onOpen,
            modifier = Modifier.testTag("models-web-search")) {
            config?.let { RowValue(com.wangzan101.mika.settings.ui.WebSearchCopy.value(it)) }
            RowChevron()
        }
    }
}

/** 语音转文字独立设置。 */
@Composable
internal fun SpeechSection(ui: ModelSetupUi, onSpeech: (() -> Unit)?) {
    if (onSpeech == null) return
    GroupCard {
        ListRow(ModelsCopy.SPEECH_ICON, stringResource(R.string.role_speech), first = true, onClick = onSpeech) {
            RowValue(ModelsCopy.speechLine(ui).title)
            RowChevron()
        }
    }
}

/** 「生成」一组:图片模型、视频模型各一行,右边写用的哪个模型;没选是「未设置」,选了但关着是「已关闭」。 */
@Composable
internal fun GenerateSection(onImage: (() -> Unit)?, onVideo: (() -> Unit)?) {
    if (onImage == null && onVideo == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    GroupLabel(stringResource(R.string.models_group_generate))
    GroupCard {
        if (onImage != null) {
            val state by remember { com.wangzan101.mika.settings.ImageModelSettings.get(context) }.state.collectAsState()
            ListRow(ModelsCopy.IMAGE_ICON, stringResource(R.string.role_image), first = true, onClick = onImage) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
        if (onVideo != null) {
            val state by remember { com.wangzan101.mika.settings.VideoSettings.get(context) }.state.collectAsState()
            ListRow(ModelsCopy.VIDEO_ICON, stringResource(R.string.role_video), first = onImage == null, onClick = onVideo) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
    }
}

/** 统一语音模型目录入口:能力与协议在此声明;语音输入、朗读和通话页只负责选择与使用偏好。 */
@Composable
internal fun VoiceCatalogSection(onOpenVoiceCatalog: (() -> Unit)?) {
    if (onOpenVoiceCatalog == null) return
    GroupCard {
        ListRow(
            ModelsCopy.VOICE_ICON, stringResource(R.string.models_voice_catalog),
            first = true, onClick = onOpenVoiceCatalog,
        ) { RowChevron() }
    }
}
