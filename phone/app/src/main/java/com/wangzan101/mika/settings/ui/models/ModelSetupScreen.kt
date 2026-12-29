package com.wangzan101.mika.settings.ui.models

import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.chatgpt.ChatGptAuth
import com.wangzan101.mika.core.model.oauth.OpenRouterAuth
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.voice.SystemSpeech
import com.wangzan101.mika.settings.ChatGptSignIns
import com.wangzan101.mika.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.settings.ModelContextSettings
import com.wangzan101.mika.settings.DecisionSettings
import com.wangzan101.mika.settings.ModelOption
import com.wangzan101.mika.settings.ModelOptions
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.VoiceChoice
import com.wangzan101.mika.voice.model.VoiceCatalogSnapshot
import com.wangzan101.mika.settings.VoiceSettings
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.ProgressDots
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.settings.ui.JevSettingsScreen
import com.wangzan101.mika.settings.ui.UsageCopy
import com.wangzan101.mika.setup.ui.Onboarding
import com.wangzan101.mika.setup.ui.OnboardingStep
import com.wangzan101.mika.ui.NavSlide
import com.wangzan101.mika.ui.rememberPageStates
import com.wangzan101.mika.ui.Route
import com.wangzan101.mika.ui.openInBrowser
import com.wangzan101.mika.voice.ui.VoiceHubSection
import com.wangzan101.mika.voice.ui.voiceState

/**
 * 配置模型:用途(主模型、看图模型、轻量模型)和服务商两块。首次上手时 [onboarding] 为真
 * (服务商在前,底部有分页点和「下一步」);设置 › 模型([ModelsScreen])也是这一页,标题和引导语不同,没有底部按钮。
 * 选用途、服务商详情、服务商的全部模型是这一页里的子页面。上手时「下一步」选好主模型才可点,点了调 [onDone];
 * 「稍后再说」一直能点,同样调 [onDone],没配模型也能进 App。
 */
@Composable
fun ModelSetupScreen(
    store: ProviderStore, onboarding: Boolean, onBack: () -> Unit, onDone: () -> Unit,
    /** 设置里点「语音转文字」卡片去选择页;上手流程不传,卡片就不出现。 */
    onOpenSpeech: (() -> Unit)? = null,
    /** 设置里点「声音模型」卡片去设置页;上手流程不传,卡片就不出现。 */
    onOpenVoice: (() -> Unit)? = null,
    /** 设置里点「图片模型」卡片去设置页;上手流程不传,卡片就不出现。 */
    onOpenImage: (() -> Unit)? = null,
    /** 设置里点「视频模型」卡片去设置页;上手流程不传,卡片就不出现。 */
    onOpenVideo: (() -> Unit)? = null,
    /** 设置里查看 Token 用量;上手流程不传。 */
    onOpenUsage: (() -> Unit)? = null,
    /** 设置里打开统一语音模型目录;上手流程不传。 */
    onOpenVoiceCatalog: (() -> Unit)? = null,
    /** 设置里打开「语音通话」选择页;上手流程不传。 */
    onOpenCallMode: (() -> Unit)? = null,
    /** 打开「网页搜索」;为 null 时模型页不显示这一行(上手流程)。 */
    onOpenWebSearch: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val vm = remember {
        val signIns = (context.applicationContext as? MikaApp)?.chatGptSignIn ?: ChatGptSignIns(scope)
        val voiceModels = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context.applicationContext)
        val voiceAccounts = voiceModels.credentialStore?.let {
            com.wangzan101.mika.voice.model.VoiceAccountManager(voiceModels.catalog, it)
        }
        ModelSetupViewModel(
            store, scope, browser = AndroidSignInBrowser(context.applicationContext), signIns = signIns,
            speech = (context.applicationContext as? MikaApp)?.speech,
            systemSpeech = {
                val silent = (context.applicationContext as? MikaApp)?.speech?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            voiceAccounts = voiceAccounts,
        )
    }
    val ui by vm.state.collectAsState()
    val voiceSettings = if (onOpenVoice != null) (context.applicationContext as? VoiceSettings.Owner)?.voiceSettings else null
    val voiceState = voiceSettings?.state?.collectAsState()?.value
    val voiceChoice = voiceState?.choice
    // 子页里改了朗读/通话的选择,回到这页要马上看到,所以直接跟目录走,不等 vm 下次同步
    val liveVoiceCatalog = if (onOpenCallMode != null) {
        remember { com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context) }.catalog.state.collectAsState().value
    } else null
    var picking by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackRole by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var groupsOpen by rememberSaveable { mutableStateOf(false) }
    // "" 表示新建,null 表示不在编辑组
    var groupEditing by rememberSaveable { mutableStateOf<String?>(null) }
    var openProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var allModels by rememberSaveable { mutableStateOf(false) }
    var openDecision by rememberSaveable { mutableStateOf(false) }
    var fallbacksOpen by rememberSaveable { mutableStateOf(false) }
    var showProviders by rememberSaveable { mutableStateOf(false) }
    // 「服务商」页里摊开的「添加服务商」目录按哪一样筛好;从别的页带着用途进来时用
    var providersFilter by rememberSaveable { mutableStateOf<VendorFilter?>(null) }
    var formOnly by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // 打开填 Key 页,只给这几个预设(一家的几个地址;本地模型两个;自定义一个),先选好 [preset]
    fun openKeyForm(presets: List<String>, preset: String) {
        formOnly = presets
        vm.selectPreset(preset)
        vm.openForm()
    }
    // 「用账号登录」:目录底部点开的小面板,列三家
    var accountsSheet by rememberSaveable { mutableStateOf(false) }
    // 别的页(图片、视频)要求打开目录并筛好:直接到服务商页的目录
    val requested by VendorDirectoryRequest.pending.collectAsState()
    LaunchedEffect(requested) {
        val ask = requested ?: return@LaunchedEffect
        VendorDirectoryRequest.pending.value = null
        if (onOpenImage == null) return@LaunchedEffect
        showProviders = true
        val v = com.wangzan101.mika.settings.Vendors.byId(ask.vendor)
        if (v != null && v.presets.isNotEmpty()) {
            providersFilter = null
            openKeyForm(v.presets, v.presets.first())
        } else {
            providersFilter = VendorFilter.of(ask.ability)
        }
    }
    // 从服务商页的目录添加成功(服务商多了一家):在选择页/上手流程里打开的服务商页收起来,回到原来那页;
    // 从设置里进的留在服务商页看新加的这家
    var providerCount by remember { mutableStateOf(ui.providers.size) }
    LaunchedEffect(ui.providers.size, ui.formOpen) {
        // 填 Key 页存好后留着看结果,那时不收(看完点「完成」再收)
        if (!ui.formOpen) {
            if (ui.providers.size > providerCount && showProviders &&
                (onboarding || picking != null || pickingFallbackSlot != null)
            ) {
                showProviders = false
                providersFilter = null
            }
            providerCount = ui.providers.size
        }
    }
    // 表单关上(存好或返回)时忘掉「只给这一家」
    var formWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.formOpen) { if (formWasOpen && !ui.formOpen) formOnly = null; formWasOpen = ui.formOpen }
    val searchSettings = remember { if (onOpenWebSearch != null) com.wangzan101.mika.settings.WebSearchSettings.get(context) else null }
    // 「高级设置」开着时,从它进去的各页返回落回它
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    // 账号登录的面板:在添加表单和服务商详情里都能打开,登录中关掉也不打断登录
    var signInSheet by rememberSaveable { mutableStateOf<SignInKind?>(null) }

    // 用账号登录成功:收起面板,打开这一家的详情(看账号和模型、设主模型)
    LaunchedEffect(ui.signedInProvider) {
        val id = ui.signedInProvider ?: return@LaunchedEffect
        signInSheet = null
        if (picking == null && pickingFallbackSlot == null) {
            openProvider = id
            allModels = false
            showProviders = false
            providersFilter = null
        } else if (showProviders) {
            showProviders = false
            providersFilter = null
        }
        vm.signedInShown()
    }
    // ChatGPT 登录成功照旧留在这一页(第一次会说明在用套餐额度),面板收起
    LaunchedEffect(ui.chatGptAccount?.signedIn, ui.chatGptSignIn) {
        if (signInSheet == SignInKind.ChatGpt && ui.chatGptAccount?.signedIn == true && ui.chatGptSignIn == ListState.Idle) signInSheet = null
    }

    val provider = openProvider?.let { id -> ui.providers.firstOrNull { it.id == id } }
    val role = picking
    // 目录里点了一家去哪:已经接了的开详情;有聊天预设的去填 Key 页(目录留着,返回落回目录);
    // 只有语音的去语音账号,只有搜索的去网页搜索,只做视频的(可灵)去视频页
    val directoryActions = VendorDirectoryActions(
        pick = { v ->
            val connected = ui.providers.firstOrNull { com.wangzan101.mika.settings.Vendors.of(it) == v }
            when {
                connected != null -> { openProvider = connected.id; allModels = false }
                v.presets.isNotEmpty() -> openKeyForm(v.presets, v.presets.first())
                v.voice != null -> onOpenVoiceCatalog?.invoke()
                v.search != null -> onOpenWebSearch?.invoke()
                else -> { VideoVendorRequest.pending.value = v.id; onOpenVideo?.invoke() }
            }
        },
        signIn = { accountsSheet = true },
        local = { openKeyForm(LOCAL_PRESETS, LOCAL_PRESETS.first()) },
        custom = { com.wangzan101.mika.settings.ProviderPresets.custom.label.let { openKeyForm(listOf(it), it) } },
    )
    val actions = ModelSetupActions(
        selectPreset = vm::selectPreset, setKind = vm::setKind, setBaseUrl = vm::setBaseUrl, setAccountId = vm::setAccountId, setApiKey = vm::setApiKey,
        setModel = vm::setModel, setManual = vm::setManual, setName = vm::setName, setNickname = vm::setNickname,
        testAndSave = vm::testAndSave,
        saveUntested = vm::saveWithoutTest,
        openForm = vm::openForm, closeForm = vm::closeForm,
        // 从服务商页面进详情时留着 showProviders:返回落回服务商页面,不是模型页
        openProvider = {
            if (ui.formOpen) vm.closeForm()
            openProvider = it
            allModels = false
        }, pickRole = { picking = it },
        openDirectory = { providersFilter = it; showProviders = true },
        directory = directoryActions.takeIf { onboarding },
        pickFallback = { pickingFallbackRole = ModelRole.Main; pickingFallbackSlot = it },
        pickRoleFallback = { r, s -> pickingFallbackRole = r; pickingFallbackSlot = s },
        clearFallback = vm::clearFallback,
        moveFallback = vm::moveFallback,
        openProviders = { providersFilter = null; showProviders = true },
        openGroups = { groupsOpen = true },
        openFallbacks = { fallbacksOpen = true },
        next = onDone, openSpeech = onOpenSpeech,
        openVoice = onOpenVoice, openImage = onOpenImage, openVideo = onOpenVideo, openUsage = onOpenUsage,
        openVoiceCatalog = onOpenVoiceCatalog, openCallMode = onOpenCallMode,
        openDecision = { openDecision = true }, openSignIn = { signInSheet = it },
        openAdvanced = { advancedOpen = true }, openWebSearch = onOpenWebSearch,
        setReasoningEffort = vm::setReasoningEffort, setModelContext = vm::setModelContext,
    )
    // 内部子页:标识稳定(换数据不重演动画)、带着层级(决定滑动方向)
    // 服务商页、详情叠在打开它的那一页上面,深一层
    val base: ModelSubPage = when {
        pickingFallbackSlot != null -> ModelSubPage.FallbackPick(pickingFallbackRole ?: ModelRole.Main, pickingFallbackSlot!!, fallbacksOpen)
        fallbacksOpen -> ModelSubPage.Fallbacks
        role != null -> ModelSubPage.RolePick(role)
        advancedOpen -> ModelSubPage.Advanced
        else -> ModelSubPage.Main
    }
    val under: ModelSubPage = if (showProviders) ModelSubPage.Providers(base.depth + 1) else base
    val origin: ModelSubPage = when {
        openDecision -> ModelSubPage.Decision
        groupEditing != null -> ModelSubPage.GroupEdit(groupEditing ?: "")
        groupsOpen -> ModelSubPage.Groups
        provider != null && allModels -> ModelSubPage.AllModels(provider.id, under.depth + 2)
        provider != null -> ModelSubPage.Detail(provider.id, under.depth + 1)
        else -> under
    }
    // 「只给哪几个预设」跟着页面走:表单关上时会清掉,滑出去的那一页照着自己的画完
    val subPage = if (ui.formOpen) ModelSubPage.AddProvider(origin.depth + 1, formOnly) else origin
    // 换页动画期间旧页还在渲染:服务商刚删掉时详情页也能从缓存里拿到数据画完退出
    var heldProviders by remember { mutableStateOf(ui.providers) }
    if (ui.providers.isNotEmpty()) heldProviders = ui.providers
    // 填 Key 页同理:返回时表单马上清空,滑出的那几帧用关上前最后的样子,不闪出别的表单
    var heldUi by remember { mutableStateOf(ui) }
    if (ui.formOpen) heldUi = ui
    // 子页的滚动位置等:返回到上一层时原样恢复,退出的子页丢掉(规则见 PageStates)
    val pageStates = rememberPageStates()
    NavSlide(subPage, depth = { it.depth }, states = pageStates) { page ->
    when (page) {
        is ModelSubPage.AddProvider -> {
            val shown = if (ui.formOpen) ui else heldUi
            // 存好看完结果再关:从选择页/上手流程进来的,服务商页也一起收起,回到原来那页
            val close = {
                if (ui.saved != null && showProviders && (onboarding || picking != null || pickingFallbackSlot != null)) {
                    showProviders = false
                    providersFilter = null
                }
                vm.closeForm()
            }
            BackHandler(onBack = close)
            // 标题写这一家;本地模型、自定义接口用目录里那一行的名字
            val presets = page.only ?: listOf(shown.form.preset)
            val vendor = com.wangzan101.mika.settings.Vendors.byPreset(presets.first())
            val title = when {
                vendor != null -> vendor.name
                presets.all { AddForm.presetFor(it).selfHosted } -> stringResource(R.string.vendor_local)
                presets == listOf(com.wangzan101.mika.settings.ProviderPresets.custom.label) -> stringResource(R.string.vendor_custom)
                else -> ModelsCopy.ADD_PROVIDER
            }
            Page(title, onBack = close) {
                VendorKeyForm(shown, actions, presets, vendor, VendorFormActions(
                    useCustomUrl = vm::useCustomUrl, testAndSave = { vm.testAndSave(stay = true) }, done = close,
                ))
            }
        }
        is ModelSubPage.Decision -> JevSettingsScreen(remember { DecisionSettings.get(context) }, onBack = { openDecision = false })
        is ModelSubPage.Detail, is ModelSubPage.AllModels -> {
            val pid = if (page is ModelSubPage.Detail) page.id else (page as ModelSubPage.AllModels).id
            val p = ui.providers.firstOrNull { it.id == pid } ?: heldProviders.firstOrNull { it.id == pid }
            if (p != null) {
                LaunchedEffect(p.id) { vm.ensureListed() }
                val accountKind = when {
                    p.kind == ProviderConfig.Kind.Xai -> SignInKind.Xai
                    p.signIn == ProviderStore.OPENROUTER_SIGN_IN -> SignInKind.OpenRouter
                    else -> null
                }
                val detailActions = ProviderDetailActions(
                    refresh = { vm.refresh(p.id) }, changeKey = { vm.changeKey(p.id, it) },
                    addKey = { vm.addProviderKey(p.id, it) },
                    removeKey = { vm.removeProviderKey(p.id, it) },
                    reactivateKeys = { vm.reactivateProviderKeys(p.id) },
                    remove = { vm.removeProvider(p.id); openProvider = null; allModels = false },
                    use = { r, model, done -> vm.useFromProvider(r, p.id, model, done) },
                    clearPick = vm::clearManualPick,
                    setVision = { model, sees -> vm.setModelVision(p.id, model, sees) },
                    setServiceTier = { model, tier -> vm.setModelServiceTier(p.id, model, tier) },
                    showAll = { allModels = true },
                    retestModel = { model -> vm.retestModel(p.id, model) },
                    voiceUsage = vm::providerVoiceUsage,
                    // ChatGPT 照旧直接去浏览器登录;xAI、OpenRouter 先打开说明面板
                    signIn = { if (accountKind != null) signInSheet = accountKind else vm.signInWithChatGpt() },
                    signOut = { if (accountKind != null) vm.signOutAccount(p.id) else vm.signOutChatGpt(p.id) },
                    manageUsage = {
                        openInBrowser(context, when (accountKind) {
                            SignInKind.Xai -> ModelsCopy.ACCOUNT_MANAGE_URL
                            SignInKind.OpenRouter -> OpenRouterAuth.KEYS_PAGE
                            else -> ChatGptAuth.USAGE_URL
                        })
                    },
                    useAsMain = { vm.useAsMain(p.id) },
                    rename = { vm.renameProvider(p.id, it) },
                    updateBaseUrl = { vm.updateBaseUrl(p.id, it) },
                    saveHeaders = { headers, done -> vm.saveProviderHeaders(p.id, headers, done) },
                )
                if (page is ModelSubPage.AllModels) {
                    BackHandler { allModels = false }
                    AllModelsContent(ui, p, detailActions, onBack = { allModels = false })
                } else {
                    BackHandler { openProvider = null }
                    ProviderDetailContent(ui, p, detailActions, onBack = { openProvider = null })
                }
            }
        }
        is ModelSubPage.Advanced -> {
            BackHandler { advancedOpen = false }
            Page(stringResource(R.string.models_advanced), onBack = { advancedOpen = false }) {
                AdvancedModelsContent(ui, actions)
            }
        }
        is ModelSubPage.Fallbacks -> {
            BackHandler { fallbacksOpen = false }
            Page(stringResource(R.string.models_fallbacks), onBack = { fallbacksOpen = false }) {
                for (r in ModelRole.entries) FallbackSection(ui, r, actions.pickRoleFallback, actions.clearFallback, actions.moveFallback)
                // 语音输入、朗读出错时换用的模型也放在这里(两个用途页只管选哪个)
                (liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog)?.let { voiceCatalog ->
                    val voiceVm = com.wangzan101.mika.voice.ui.rememberVoiceCatalogViewModel(
                        remember { com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context) },
                    )
                    com.wangzan101.mika.voice.ui.VoiceFallbackSection(
                        com.wangzan101.mika.voice.model.VoiceCapability.STT, voiceCatalog, ui.providers, voiceVm,
                    )
                    com.wangzan101.mika.voice.ui.VoiceFallbackSection(
                        com.wangzan101.mika.voice.model.VoiceCapability.TTS, voiceCatalog, ui.providers, voiceVm,
                    )
                }
            }
        }
        is ModelSubPage.Groups -> {
            BackHandler { groupsOpen = false }
            ModelGroupsScreen(
                ui, onBack = { groupsOpen = false },
                onNew = { groupEditing = "" },
                onEdit = { groupEditing = it },
            )
        }
        is ModelSubPage.GroupEdit -> {
            BackHandler { groupEditing = null }
            ModelGroupEditorScreen(
                ui, page.id.takeIf { it.isNotEmpty() },
                onBack = { groupEditing = null },
                onSave = { vm.saveGroup(it) },
                onDelete = { vm.deleteGroup(it) },
                ensureConfig = { p, m -> vm.ensureConfig(p, m) },
                onSetContext = vm::setModelContext,
            )
        }
        is ModelSubPage.Providers -> {
            val close = { showProviders = false; providersFilter = null }
            BackHandler(onBack = close)
            Page(ModelsCopy.PROVIDERS, onBack = close) {
                val added = AddedVendors(ui.providers, liveVoiceCatalog, remember(ui.providers) { searchSettings?.get() })
                VendorProvidersSection(ui, actions, added, directoryActions, providersFilter ?: VendorFilter.All)
            }
        }
        is ModelSubPage.FallbackPick -> {
            val role = page.role
            val slot = page.slot
            BackHandler { pickingFallbackSlot = null; pickingFallbackRole = null }
            LaunchedEffect(role, slot) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model ->
                        vm.pickFallback(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    pickManual = { pid, model ->
                        vm.pickFallbackManual(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { pickingFallbackSlot = null; pickingFallbackRole = null },
                titleOverride = ModelsCopy.fallbackLabel(role, slot),
                hintOverride = "",
                pickedOverride = { pid, model ->
                    ui.roles.fallbacks(role).getOrNull(slot)?.let { id -> ui.configs.firstOrNull { it.id == id } }
                        ?.let { it.providerId == pid && it.model == model } == true
                },
                exclude = { pid, model ->
                    val primaryCfg = ui.configs.firstOrNull { it.id == ui.roles.resolve(role) }
                    primaryCfg != null && primaryCfg.providerId == pid && primaryCfg.model == model
                },
                clearAction = { vm.clearFallback(role, slot); pickingFallbackSlot = null; pickingFallbackRole = null },
                clearSelected = ui.roles.fallbacks(role).getOrNull(slot) == null,
            )
        }
        is ModelSubPage.RolePick -> {
            val role = page.role
            BackHandler { picking = null }
            LaunchedEffect(role) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model -> vm.pick(role, pid, model) { picking = null } },
                    pickManual = { pid, model -> vm.pickManual(role, pid, model) { picking = null } },
                    choose = { vm.choose(role, it); picking = null },
                    chooseGroup = { vm.chooseGroup(role, it); picking = null },
                    manageGroups = { picking = null; groupsOpen = true },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { picking = null },
            )
        }
        is ModelSubPage.Main -> {
            if (ui.chatGptWelcome) ChatGptWelcome(vm::dismissChatGptWelcome)
            BackHandler(onBack = onBack)
            ModelSetupContent(ui, onboarding, actions, voiceChoice = voiceChoice, readAloudOn = voiceState?.enabled ?: false,
                liveVoiceCatalog = liveVoiceCatalog, onDevice = (context.applicationContext as? MikaApp)?.onDevice?.first, onBack = onBack)
        }
    }
    }

    if (accountsSheet) AccountsSheet(
        ui, onOpen = { accountsSheet = false; signInSheet = it },
        openProvider = { accountsSheet = false; openProvider = it; allModels = false },
        dismiss = { accountsSheet = false },
    )
    signInSheet?.let { kind ->
        SignInSheet(
            ui, kind,
            SignInSheetActions(
                start = { k -> k.account?.let(vm::signInWithAccount) ?: vm.signInWithChatGpt() },
                cancel = { k -> if (k.account != null) vm.cancelAccountSignIn() else vm.cancelChatGptSignIn() },
                // 改用 API Key:去这一家自己的填 Key 页
                useApiKey = { k ->
                    signInSheet = null
                    k.keyPreset?.let { preset ->
                        openKeyForm(com.wangzan101.mika.settings.Vendors.byPreset(preset)?.presets ?: listOf(preset), preset)
                    }
                },
                dismiss = {
                    signInSheet = null
                    // 失败的原因看过了;还在登录的不打断
                    if (!ui.accountSignIn.running) vm.dismissAccountFailure()
                },
            ),
        )
    }
}

/** 本地模型的两个预设。 */
private val LOCAL_PRESETS = listOf("Ollama", "LM Studio")

/**
 * 模型页内部的子页:标识用稳定值(服务商 id、用途、槽位),数据变了不重演换页动画;
 * [depth] 决定滑动方向——主页 0,服务商列表和各选择页 1,详情 1(主页直进)或 2(从服务商列表进),全部模型再深一层。
 */
private sealed class ModelSubPage(val depth: Int) {
    data object Main : ModelSubPage(0)
    /** 「高级设置」:轻量模型、思考强度、上下文、备用模型、模型组、决策模型的入口。 */
    data object Advanced : ModelSubPage(1)
    data object Decision : ModelSubPage(2)
    /** 「服务商」页(含下面摊开的「添加服务商」目录):比打开它的那一页深一层。 */
    data class Providers(val level: Int) : ModelSubPage(level)
    data object Groups : ModelSubPage(2)
    /** id 为空串表示新建组。 */
    data class GroupEdit(val id: String) : ModelSubPage(3)
    data class AddProvider(val level: Int, val only: List<String>? = null) : ModelSubPage(level)
    data class Detail(val id: String, val level: Int) : ModelSubPage(level)
    data class AllModels(val id: String, val level: Int) : ModelSubPage(level)
    /** 「备用模型」:各用途的故障转移链。 */
    data object Fallbacks : ModelSubPage(2)
    data class FallbackPick(val role: ModelRole, val slot: Int, val fromFallbacks: Boolean = false) : ModelSubPage(if (fromFallbacks) 3 else 1)
    /** 轻量模型从「高级设置」里选,比主页直进的两个用途深一层。 */
    data class RolePick(val role: ModelRole) : ModelSubPage(if (role == ModelRole.Light) 2 else 1)
}

/** 主页面上的全部动作。 */
class ModelSetupActions(
    val selectPreset: (String) -> Unit = {},
    val setKind: (ProviderConfig.Kind) -> Unit = {},
    val setBaseUrl: (String) -> Unit = {},
    val setAccountId: (String) -> Unit = {},
    val setApiKey: (String) -> Unit = {},
    val setModel: (String) -> Unit = {},
    /** 「手动填写模型名」的开和收。 */
    val setManual: (Boolean) -> Unit = {},
    val setName: (String) -> Unit = {},
    /** 添加时填的账号备注(见 [com.wangzan101.mika.settings.Provider.nickname])。 */
    val setNickname: (String) -> Unit = {},
    val testAndSave: () -> Unit = {},
    /** 不测试,直接保存(见 [ModelSetupViewModel.saveWithoutTest])。 */
    val saveUntested: () -> Unit = {},
    val openForm: () -> Unit = {},
    val closeForm: () -> Unit = {},
    val openProvider: (String) -> Unit = {},
    val pickRole: (ModelRole) -> Unit = {},
    val pickFallback: (Int) -> Unit = {},
    val pickRoleFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val clearFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val moveFallback: (ModelRole, Int, Int) -> Unit = { _, _, _ -> },
    /** 打开「服务商」页(已连接的服务商 + 添加表单)。 */
    val openProviders: () -> Unit = {},
    /** 打开「添加服务商」目录,按这一样筛好。 */
    val openDirectory: (VendorFilter) -> Unit = {},
    /** 上手时还没有服务商:目录直接摊在页面上,点一家的去向。设置里不用。 */
    val directory: VendorDirectoryActions? = null,
    /** 打开「语音转文字」的选择页;为 null 时不显示这张卡(上手流程)。 */
    val openSpeech: (() -> Unit)? = null,
    /** 打开「声音模型」设置页;为 null 时不显示这张卡(上手流程)。 */
    val openVoice: (() -> Unit)? = null,
    /** 打开「图片模型」设置页;为 null 时不显示这张卡(上手流程)。 */
    val openImage: (() -> Unit)? = null,
    /** 打开「视频模型」设置页;为 null 时不显示这张卡(上手流程)。 */
    val openVideo: (() -> Unit)? = null,
    /** 打开「备用模型」子页(各用途的故障转移链)。 */
    val openFallbacks: () -> Unit = {},
    /** 打开 Token 用量;为 null 时不显示入口(上手流程)。 */
    val openUsage: (() -> Unit)? = null,
    /** 打开统一语音模型目录;为 null 时不显示入口(上手流程)。 */
    val openVoiceCatalog: (() -> Unit)? = null,
    /** 打开「语音通话」选择页;为 null 时不显示(上手流程)。 */
    val openCallMode: (() -> Unit)? = null,
    /** Independent opt-in decision service; the three model roles remain unchanged. */
    val openDecision: (() -> Unit)? = null,
    val next: () -> Unit = {},
    /** 打开一家账号登录的说明面板。 */
    val openSignIn: (SignInKind) -> Unit = {},
    /** 打开模型组管理页;上手流程不显示入口。 */
    val openGroups: () -> Unit = {},
    /** 打开「高级设置」子页。 */
    val openAdvanced: () -> Unit = {},
    /** 打开「网页搜索」;为 null 时不显示这一行(上手流程)。 */
    val openWebSearch: (() -> Unit)? = null,
    val setReasoningEffort: (ModelRole, String?) -> Unit = { _, _ -> },
    val setModelContext: (String, ModelContextSettings) -> Boolean = { _, _ -> false },
)

/**
 * 不带状态的主页面,便于测试。改动当场生效(测试通过就存下服务商,用途选完就用),
 * 所以设置里进来只有返回;上手时底部留「下一步」,键盘弹出时藏起来,把地方让给表单。
 */
@Composable
fun ModelSetupContent(
    ui: ModelSetupUi, onboarding: Boolean, actions: ModelSetupActions,
    voiceChoice: VoiceChoice? = null, readAloudOn: Boolean = false,
    liveVoiceCatalog: VoiceCatalogSnapshot? = null, onDevice: com.wangzan101.mika.ondevice.OnDeviceFiles? = null, onBack: () -> Unit,
) {
    val c = MikaTheme.colors
    // 表单收起(测试通过存好了,或取消)后页面上没有要打字的地方,顺手收起键盘
    val focus = LocalFocusManager.current
    LaunchedEffect(ui.showForm) { if (!ui.showForm) focus.clearFocus() }
    val onPick = actions.pickRole
    // 手机自带模型装好了或者正在下,也算有模型了
    val onDeviceChosen = onDevice != null && (onDevice.installed.collectAsState().value ||
        onDevice.progress.collectAsState(null).value?.phase == com.wangzan101.mika.about.DownloadPhase.Downloading)
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(initial = 0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(if (onboarding) ModelSetupCopy.TITLE else ModelsCopy.TITLE, MikaIcons.Back, onBack, stringResource(R.string.back))
            Column(Modifier.weight(1f).verticalScroll(scrollState).padding(horizontal = 16.dp)) {
                if (onboarding) {
                    PageIntro(stringResource(R.string.model_setup_optional))
                    onDevice?.let { OnDeviceSection(it) }
                }
                // 上手时先连服务商再选模型;设置里先看用途
                if (onboarding) {
                    ProvidersSection(ui, actions)
                    // 还没服务商时主模型选不了:不放这张卡,页面只做「选一家」;连好后紧跟在服务商下面
                    if (ui.providers.isNotEmpty()) {
                        RolesSection(ui, onPick)
                        FooterNote(ModelSetupCopy.ONBOARDING_NOTE)
                    }
                } else {
                    // 服务商入口的副标题:写服务商数,池里有多把 Key 时再带上 Key 数
                    val providerSubtitle = KeyPoolCopy.providersSubtitle(
                        ui.providers.size,
                        ui.providers.sumOf { p -> ui.providerKeyMap[p.id]?.size ?: 0 },
                    )
                    // 服务商和 Token 用量放一张卡;服务商数写在右边
                    GroupCard {
                        ListRow(MikaIcons.Key, ModelsCopy.PROVIDERS, first = true, onClick = actions.openProviders) {
                            RowValue(providerSubtitle)
                            RowChevron()
                        }
                        actions.openUsage?.let { openUsage ->
                            ListRow(MikaIcons.Chart, UsageCopy.TITLE, onClick = openUsage) { RowChevron() }
                        }
                    }
                    // 存下服务商、推荐的模型没试通过时的说明和「选主模型」(上手时在服务商一组下面)
                    ProbeNote(ui, actions)
                    // 迁移到语音目录后,三种用途和来源账号收成一组「语音」;迁移前仍是旧的分散入口
                    // 设置页的 vm 不带语音控制器,迁移与否直接看目录本身
                    val voiceCatalog = liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog
                    val hubOpen = voiceCatalog != null && actions.openSpeech != null && actions.openVoice != null &&
                        actions.openCallMode != null && actions.openVoiceCatalog != null
                    if (voiceCatalog != null && hubOpen) {
                        RolesSection(ui, onPick)
                        GenerateSection(actions.openImage, actions.openVideo)
                        VoiceHubSection(
                            voiceCatalog, ui.providers, readAloudOn,
                            onStt = actions.openSpeech!!, onTts = actions.openVoice!!,
                            onCallMode = actions.openCallMode!!,
                        )
                    } else {
                        RolesSection(ui, onPick, actions.openVoice, voiceChoice)
                        SpeechSection(ui, actions.openSpeech)
                        GenerateSection(actions.openImage, actions.openVideo)
                        VoiceCatalogSection(actions.openVoiceCatalog)
                    }
                    WebSearchSection(actions.openWebSearch)
                    onDevice?.let { OnDeviceSection(it) }
                    // 不设也能正常用的调法(轻量模型、思考强度、上下文、备用模型、模型组、决策模型)收在一页里
                    GroupCard {
                        ListRow(MikaIcons.Sliders, stringResource(R.string.models_advanced), stringResource(R.string.models_advanced_sub),
                            first = true, onClick = actions.openAdvanced, modifier = Modifier.testTag("models-advanced")) { RowChevron() }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            // 看键盘实际占的高度;isImeVisible 在系统第一次报告前默认是 true,会把按钮误藏
            if (onboarding && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                    ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Model), Modifier.padding(bottom = 14.dp))
                    MikaButton(ModelSetupCopy.NEXT, actions.next, Modifier.fillMaxWidth().testTag("setup-next"), enabled = ui.canNext || onDeviceChosen)
                    // 没有 Key、不想登录也能先进 App:和「下一步」一样往后走,和手机操作那一步的「稍后再说」一个样子
                    MikaButton(
                        stringResource(R.string.phone_later), actions.next, Modifier.fillMaxWidth().testTag("setup-later"),
                        kind = ButtonKind.Text, size = ButtonSize.Medium,
                    )
                }
            }
        }
    }
}

/** 配置模型页(上手时)和添加服务商表单的文字(纯函数,便于测试)。用途的说法在 [ModelsCopy]。 */
object ModelSetupCopy {
    val TITLE: String get() = tr(R.string.model_setup_title)
    val LEAD: String get() = tr(R.string.model_setup_lead)
    val ONBOARDING_NOTE: String get() = tr(R.string.model_setup_onboarding_note)
    val CANCEL: String get() = tr(R.string.cancel)
    val KIND: String get() = tr(R.string.model_kind)
    val BASE_URL: String get() = tr(R.string.model_base_url)
    val NAME: String get() = tr(R.string.model_provider_name)
    val NAME_HINT: String get() = tr(R.string.model_provider_name_hint)
    const val API_KEY = "API Key"
    val KEY_OPTIONAL: String get() = tr(R.string.model_key_optional)
    /** 填 Key 的大输入框:可以一次贴多把,逗号或换行分开,自动轮换。 */
    val KEY_POOL_HINT: String get() = tr(R.string.model_key_pool_hint)
    val KEY_INVISIBLE_REMOVED: String get() = tr(R.string.model_key_invisible_removed)
    val KEY_ILLEGAL: String get() = tr(R.string.model_key_illegal_chars)
    val KEY_WEBSITE: String get() = tr(R.string.model_key_website)
    val TEST_AND_SAVE: String get() = tr(R.string.model_test_save)
    val TESTING: String get() = tr(R.string.model_testing)
    val PICK_MAIN: String get() = tr(R.string.model_pick_main)
    val SELF_HOSTED_NOTE: String get() = tr(R.string.model_self_hosted_note)
    val MODEL_NAME: String get() = tr(R.string.model_manual_name)
    val MANUAL_ON: String get() = tr(R.string.model_manual_on)
    val MANUAL_OFF: String get() = tr(R.string.model_manual_off)
    val SAVE_UNTESTED: String get() = tr(R.string.model_save_untested)
    val SAVE_UNTESTED_TITLE: String get() = tr(R.string.model_save_untested_title)
    val SAVE_UNTESTED_BODY: String get() = tr(R.string.model_save_untested_body)
    val SAVE_UNTESTED_CONFIRM: String get() = tr(R.string.model_save_untested_confirm)

    /** 手填模型名时举的例子,按接口类型(各家模型名的样子不同)。 */
    fun modelExample(kind: ProviderConfig.Kind): String = tr(
        when (kind) {
            ProviderConfig.Kind.Gemini -> R.string.model_example_gemini
            ProviderConfig.Kind.Anthropic -> R.string.model_example_anthropic
            ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt -> R.string.model_example_openai
            ProviderConfig.Kind.Xai -> R.string.model_example_grok
            ProviderConfig.Kind.OpenAiCompat -> R.string.model_example_compat
        },
    )

    /** 自定义地址是某家官方地址时的建议;接口类型和那家对不上时补一句。 */
    fun presetSuggestion(f: AddForm): String {
        val preset = f.suggestedPreset ?: return ""
        val match = tr(R.string.model_preset_match, preset.label)
        return if (!f.presetKindMismatch) match
        else match + tr(R.string.sentence_sep) + tr(R.string.model_preset_kind_mismatch, preset.label, ModelsCopy.kindLabel(preset.kind), ModelsCopy.kindLabel(f.kind))
    }

    fun usePreset(label: String) = tr(R.string.model_use_preset, label)
    val NEXT: String get() = tr(R.string.next)

    fun failed(reason: String) = tr(R.string.model_failed, reason)

    /** 模型的能力标签:(文字, 是否强调色)。接口没给、用户也没说、按预设推断的标「未确认」。只作参考,不拦选择。 */
    fun tags(o: ModelOption, forVision: Boolean = false): List<Pair<String, Boolean>> = buildList {
        val caps = o.capabilities
        val visionKnown = o.visionKnown || o.visionByUser != null
        if (o.typed) add(tr(R.string.cap_typed) to false)
        if (forVision) {
            add((if (visionKnown) tr(R.string.cap_vision) else tr(R.string.cap_vision_unconfirmed)) to false)
        } else {
            when {
                !caps.toolCalls -> add(tr(R.string.cap_no_tools) to false)
                o.toolCallsKnown -> add(tr(R.string.cap_tools) to true)
                else -> add(tr(R.string.cap_tools_unconfirmed) to false)
            }
            if (caps.vision && visionKnown) add(tr(R.string.cap_vision) to false)
        }
        if (caps.reasoning) add(tr(R.string.cap_reasoning) to false)
        if (o.contextKnown) add(ModelOptions.contextLabel(caps.contextTokens) to false)
    }
}
