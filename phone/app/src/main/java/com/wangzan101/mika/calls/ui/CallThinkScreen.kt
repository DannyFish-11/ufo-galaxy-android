package com.wangzan101.mika.calls.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.frontdesk.resolveDeskModel
import com.wangzan101.mika.frontdesk.resolveDeskModelList
import com.wangzan101.mika.settings.ModelOption
import com.wangzan101.mika.settings.ModelOptions
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.ensureConfigId
import com.wangzan101.mika.settings.fallbackChain
import com.wangzan101.mika.settings.ui.models.ModelsCopy
import com.wangzan101.mika.settings.ui.models.Page
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.voice.model.ThinkModel
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.model.VoiceSelections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PickerMode { OwnPrimary, OwnBackup }

private sealed interface TestStatus {
    data object Idle : TestStatus
    data object Running : TestStatus
    data class Ok(val model: String, val ms: Long) : TestStatus
    data class Failed(val message: String) : TestStatus
}

/**
 * Call mode → Think configuration screen.
 * Supports Own model (+ its own ordered failover chain), Use Main model, or Use Light model,
 * with a toggle to also include the source's configured failover chain, plus a live model test.
 */
@Composable
fun CallThinkScreen(
    store: ProviderStore,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
) {
    val context = LocalContext.current
    val catalog = remember { VoiceModelEnvironment.get(context).catalog }
    val snapshot by catalog.state.collectAsState()
    val providers by store.providers.collectAsState()
    val configs by store.configs.collectAsState()
    val roles by store.roles.collectAsState()
    val s = snapshot.selections
    val c = MikaTheme.colors
    val scope = rememberCoroutineScope()

    var pickerMode by remember { mutableStateOf<PickerMode?>(null) }
    var editingBackupIndex by remember { mutableStateOf<Int?>(null) }
    var testStatus by remember { mutableStateOf<TestStatus>(TestStatus.Idle) }

    val mainCfg = remember(configs, roles) { roles.resolve(ModelRole.Main)?.let { id -> configs.firstOrNull { it.id == id } } }
    val lightCfg = remember(configs, roles) { roles.resolve(ModelRole.Light)?.let { id -> configs.firstOrNull { it.id == id } } }
    val ownCfg = remember(configs, s.thinkOwnConfigId) { s.thinkOwnConfigId?.let { id -> configs.firstOrNull { it.id == id } } }
    val ownBackups = remember(configs, s.thinkOwnConfigId, s.thinkOwnFallbacks) {
        s.thinkOwnFallbacks.mapNotNull { id ->
            if (id == s.thinkOwnConfigId) null else configs.firstOrNull { it.id == id }
        }
    }

    val activeBackupCount = remember(s, configs, roles) {
        when (s.think) {
            ThinkModel.Own -> ownBackups.size
            ThinkModel.Main -> store.fallbackChain(ModelRole.Main).size
            ThinkModel.Light -> {
                if (lightCfg != null) store.fallbackChain(ModelRole.Light).size
                else store.fallbackChain(ModelRole.Main).size
            }
        }
    }
    val resolvedModelsCount = remember(s, configs, roles) {
        resolveDeskModelList(store, s).size
    }

    Page(stringResource(R.string.call_mode_think), onBack) {
        Text(
            stringResource(R.string.call_think_lead),
            Modifier.padding(top = 4.dp, bottom = 8.dp),
            style = MikaType.Body,
            color = c.ink2,
        )

        GroupLabel(stringResource(R.string.call_think_source_label))
        GroupCard {
            RadioRow(
                stringResource(R.string.call_think_source_own),
                selected = s.think == ThinkModel.Own,
                onClick = { catalog.setCallStyle(think = ThinkModel.Own); testStatus = TestStatus.Idle },
                subtitle = ownCfg?.let { formatConfigLabel(store, it) } ?: stringResource(R.string.call_think_own_none),
                first = true,
                modifier = Modifier.testTag("call-think-source-own"),
            )
            RadioRow(
                stringResource(R.string.call_think_source_main),
                selected = s.think == ThinkModel.Main,
                onClick = { catalog.setCallStyle(think = ThinkModel.Main); testStatus = TestStatus.Idle },
                subtitle = mainCfg?.let { formatConfigLabel(store, it) } ?: stringResource(R.string.call_think_main_missing),
                modifier = Modifier.testTag("call-think-source-main"),
            )
            RadioRow(
                stringResource(R.string.call_think_source_light),
                selected = s.think == ThinkModel.Light,
                onClick = { catalog.setCallStyle(think = ThinkModel.Light); testStatus = TestStatus.Idle },
                subtitle = lightCfg?.let { formatConfigLabel(store, it) } ?: stringResource(R.string.call_think_light_missing),
                modifier = Modifier.testTag("call-think-source-light"),
            )
        }

        AnimatedVisibility(
            visible = s.think == ThinkModel.Own,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                GroupLabel(stringResource(R.string.call_think_own_primary))
                GroupCard {
                    ListRow(
                        MikaIcons.Spark,
                        ownCfg?.model ?: stringResource(R.string.call_think_pick_model),
                        subtitle = ownCfg?.let { store.provider(it.providerId)?.let { p -> ModelsCopy.providerName(p) } },
                        first = true,
                        onClick = { pickerMode = PickerMode.OwnPrimary },
                        modifier = Modifier.testTag("call-think-own-primary"),
                    ) {
                        if (ownCfg == null) StatusPill(stringResource(R.string.voice_hub_setup), PillTone.Warn)
                        RowChevron()
                    }
                }

                GroupLabel(stringResource(R.string.call_think_backups_title))
                GroupCard(note = stringResource(R.string.call_think_backups_note, VoiceSelections.MAX_THINK_FALLBACKS)) {
                    ownBackups.forEachIndexed { index, cfg ->
                        ListRow(
                            null,
                            cfg.model,
                            subtitle = store.provider(cfg.providerId)?.let { ModelsCopy.providerName(it) },
                            first = index == 0,
                            onClick = { editingBackupIndex = index },
                            modifier = Modifier.testTag("call-think-backup-$index"),
                        ) { RowChevron() }
                    }
                    if (ownCfg != null && ownBackups.size < VoiceSelections.MAX_THINK_FALLBACKS) {
                        ListRow(
                            MikaIcons.Plus,
                            stringResource(R.string.call_think_add_backup),
                            first = ownBackups.isEmpty(),
                            titleColor = c.ink,
                            tone = TileTone.Accent,
                            onClick = { pickerMode = PickerMode.OwnBackup },
                            modifier = Modifier.testTag("call-think-add-backup"),
                        )
                    }
                }
            }
        }

        GroupLabel(stringResource(R.string.call_think_failover_section))
        GroupCard(note = stringResource(R.string.call_think_use_fallback_note)) {
            val backupSummary = if (activeBackupCount > 0) {
                stringResource(R.string.call_think_use_fallback_count, activeBackupCount)
            } else {
                stringResource(R.string.call_think_use_fallback_empty)
            }
            ListRow(
                MikaIcons.Shield,
                stringResource(R.string.call_think_use_fallback),
                subtitle = backupSummary,
                first = true,
                modifier = Modifier.testTag("call-think-use-fallback"),
            ) {
                MikaSwitch(s.thinkUseFallbackChain, {
                    catalog.setThinkUseFallbackChain(it)
                    testStatus = TestStatus.Idle
                })
            }
            if (s.think != ThinkModel.Own) {
                ListRow(
                    MikaIcons.Spark,
                    stringResource(R.string.call_think_manage_models),
                    onClick = onOpenModels,
                    modifier = Modifier.testTag("call-think-manage-models"),
                ) { RowChevron() }
            }
        }

        GroupLabel(stringResource(R.string.call_think_test_section))
        GroupCard {
            val isRunning = testStatus is TestStatus.Running
            ListRow(
                MikaIcons.Check,
                stringResource(R.string.call_think_test),
                subtitle = when (val st = testStatus) {
                    TestStatus.Idle -> null
                    TestStatus.Running -> stringResource(R.string.call_think_testing)
                    is TestStatus.Ok -> stringResource(R.string.call_think_test_ok, st.model, st.ms)
                    is TestStatus.Failed -> st.message
                },
                first = true,
                tone = when (testStatus) {
                    is TestStatus.Ok -> TileTone.Ok
                    is TestStatus.Failed -> TileTone.Bad
                    else -> TileTone.Neutral
                },
            ) {
                MikaButton(
                    stringResource(if (isRunning) R.string.call_think_testing else R.string.call_think_test),
                    onClick = {
                        if (isRunning) return@MikaButton
                        testStatus = TestStatus.Running
                        scope.launch {
                            val start = System.currentTimeMillis()
                            val model = resolveDeskModel(store, s)
                            if (model == null) {
                                testStatus = TestStatus.Failed(context.getString(R.string.call_think_not_configured))
                                return@launch
                            }
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    model.complete(
                                        system = "Reply with OK.",
                                        messages = listOf(Message(Role.User, listOf(Part.Text("OK")), Author.Mika)),
                                        tools = emptyList(),
                                    )
                                }
                            }
                            val elapsed = System.currentTimeMillis() - start
                            testStatus = result.fold(
                                onSuccess = {
                                    TestStatus.Ok(model.name.ifBlank { ownCfg?.model ?: "OK" }, elapsed)
                                },
                                onFailure = { err ->
                                    TestStatus.Failed(err.message ?: context.getString(R.string.op_failed))
                                },
                            )
                        }
                    },
                    enabled = !isRunning && resolvedModelsCount > 0,
                    kind = ButtonKind.Primary,
                    size = ButtonSize.Small,
                    modifier = Modifier.testTag("call-think-test-btn"),
                )
            }
        }
    }

    editingBackupIndex?.let { index ->
        val cfg = ownBackups.getOrNull(index)
        if (cfg != null) {
            val actions = buildList {
                if (index > 0) {
                    add(SheetAction(stringResource(R.string.call_think_move_up)) {
                        val fromRaw = s.thinkOwnFallbacks.indexOf(cfg.id)
                        val toRaw = s.thinkOwnFallbacks.indexOf(ownBackups[index - 1].id)
                        if (fromRaw >= 0 && toRaw >= 0) catalog.moveThinkFallback(fromRaw, toRaw)
                    })
                }
                if (index < ownBackups.lastIndex) {
                    add(SheetAction(stringResource(R.string.call_think_move_down)) {
                        val fromRaw = s.thinkOwnFallbacks.indexOf(cfg.id)
                        val toRaw = s.thinkOwnFallbacks.indexOf(ownBackups[index + 1].id)
                        if (fromRaw >= 0 && toRaw >= 0) catalog.moveThinkFallback(fromRaw, toRaw)
                    })
                }
                add(SheetAction(stringResource(R.string.confirm_delete), destructive = true) {
                    // Find actual index in s.thinkOwnFallbacks in case stale IDs were filtered
                    val rawIndex = s.thinkOwnFallbacks.indexOf(cfg.id)
                    if (rawIndex >= 0) catalog.removeThinkFallback(rawIndex)
                })
            }
            ActionSheet(
                formatConfigLabel(store, cfg),
                actions,
                onDismiss = { editingBackupIndex = null },
            )
        }
    }

    pickerMode?.let { mode ->
        val excludedKeys = remember(mode, ownCfg, ownBackups) {
            if (mode == PickerMode.OwnPrimary) emptySet()
            else buildSet {
                ownCfg?.let { add(it.providerId to it.model) }
                ownBackups.forEach { add(it.providerId to it.model) }
            }
        }
        ThinkModelPickerDialog(
            providers = providers,
            configs = configs,
            excludedKeys = excludedKeys,
            onDismiss = { pickerMode = null },
            onOpenModels = {
                pickerMode = null
                onOpenModels()
            },
            onPick = { provider, option ->
                val cfgId = store.ensureConfigId(provider.id, option.id, option.capabilities)
                if (cfgId != null) {
                    if (mode == PickerMode.OwnPrimary) {
                        catalog.setThinkOwnModel(cfgId)
                    } else {
                        catalog.addThinkFallback(cfgId)
                    }
                    testStatus = TestStatus.Idle
                }
                pickerMode = null
            },
        )
    }
}

private fun formatConfigLabel(store: ProviderStore, cfg: ProviderConfig): String {
    val providerName = store.provider(cfg.providerId)?.let { ModelsCopy.providerName(it) }
    return if (!providerName.isNullOrBlank()) "$providerName · ${cfg.model}" else cfg.model
}

@Composable
private fun ThinkModelPickerDialog(
    providers: List<Provider>,
    configs: List<ProviderConfig>,
    excludedKeys: Set<Pair<String, String>>,
    onDismiss: () -> Unit,
    onOpenModels: () -> Unit,
    onPick: (Provider, ModelOption) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val normalized = query.trim().lowercase()
    val grouped = remember(providers, configs, excludedKeys, normalized) {
        providers.mapNotNull { provider ->
            val opts = ModelOptions.ofProvider(provider, configs)
                .filter { opt -> (provider.id to opt.id) !in excludedKeys }
                .filter { opt ->
                    normalized.isEmpty() ||
                        opt.id.lowercase().contains(normalized) ||
                        opt.displayName.lowercase().contains(normalized) ||
                        ModelsCopy.providerName(provider).lowercase().contains(normalized)
                }
            if (opts.isEmpty()) null else provider to opts
        }
    }

    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.call_think_pick_model)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(R.string.call_think_search_models),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                if (grouped.isEmpty()) {
                    Text(
                        stringResource(
                            if (providers.isEmpty()) R.string.call_think_no_providers
                            else R.string.call_think_no_matching_models,
                        ),
                        style = MikaType.Body,
                        color = MikaTheme.colors.ink3,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        grouped.forEach { (provider, opts) ->
                            GroupLabel(ModelsCopy.providerName(provider))
                            GroupCard {
                                opts.forEachIndexed { idx, opt ->
                                    ListRow(
                                        null,
                                        opt.id,
                                        subtitle = opt.displayName.takeIf { it.isNotBlank() && it != opt.id },
                                        first = idx == 0,
                                        onClick = { onPick(provider, opt) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenModels) {
                Text(stringResource(R.string.call_think_manage_models))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
