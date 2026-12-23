# 语音输入

从 [architecture.md](architecture.md) 第 16 节拆出,按代码现状写,带类名和文件路径。

原生豆包流式语音识别 2.0 在语音目录里是火山引擎服务的识别模型，在「语音服务」页填这家服务的凭据接入（还没迁移到语音目录的老装法仍在语音输入页「边说边转的语音服务」一组里配置），实时上传 PCM 并返回中间全文；凭据独立加密，不经方舟聊天模型路径。协议、生命周期与测试限制见 [doubao-asr.md](doubao-asr.md)。

「千问实时语音识别」也在同一组里配置（设置页三个分页：自建服务、百炼·北京、百炼·新加坡），共用 `LiveSpeech`（`voice/LiveAsr.kt`）：文字控制消息加二进制 PCM，按住时边传边出字，松开后等服务端的结束事件（`stopped` / `task-finished`）才交出最终文字，断开或超时算失败，不把中间结果当最终文字发给模型。自建服务只填地址，百炼的 API Key 按地域独立加密，可选填业务空间 ID；保存前试连一次，不送音频。见 [live-asr.md](live-asr.md)。

按住说话有两处入口:对话页输入框和悬浮胶囊。两处只经 `VoiceSource`(`voice/VoiceInput.kt`,App 里是 `VoiceInput`)拿会话,界面测试换成假的;识别和转写的逻辑都在 `app/voice/`,界面只管手势、画面和接线。

- **统一的语音目录**(`app/voice/model/`):朗读、语音转文字、实时通话三类能力共用一个目录,不再各自记一份选择。
  `VoiceCatalogStore` 存服务(`VoiceService`,账号是现有服务商、目录自管凭据或没有)、模型(`VoiceModel`,一个模型可同时带 `stt`/`tts`/`realtime` 三种绑定)和选择(`VoiceSelections`:转写是 `SttSelection.Auto`/`Off`/某个模型,朗读和实时是 `VoiceModelRef`),一张快照一段 JSON(`VoiceCatalogSnapshot`)。
  三个选择控制器(`SttSelectionController`/`TtsSelectionController`/`RealtimeSelectionController`)经 `VoiceModelEnvironment` 共享;`VoiceAdapterRegistry` 按绑定的协议把已解析的模型(`ResolvedVoiceModel`)对应到三族带类型的适配器(`SttAdapter`/`TtsAdapter`/`RealtimeAdapter`,实现放 `adapters/`),界面和运行时都不再自己判断用谁。
  旧选择(`SpeechChoice`/`VoiceChoice`/`CallVoiceProfile`,以及序列化里保留的 `ttsModels` 字段)只在一次性迁移时读一次(`LegacyVoiceMigration`,先整份建好、写自管凭据、再原子生效),之后由 `legacyMigrationComplete` 关上门;迁移失败照旧走旧路径并把原因记在 `VoiceModelEnvironment.migrationError`,旧字段仍可读、不回滚删除。
- **语音厂商与借用的聊天账号**(`app/voice/model/VoiceVendors.kt`):内置的每家语音厂商(`VoiceVendor`)声明它提供的识别、朗读、实时通话模型、要填的字段,以及 `chatAccounts`:哪些聊天服务商账号和它用同一把 Key(`ChatAccountLink`:https、host 相同、路径前缀、接口类型都对上才算)。
  对上的聊天账号自动带上这家的语音模型(`ProviderVoiceOffers`),在「语音服务」页的「来自聊天账号」一组里列出,选用时直接借聊天服务商的 Key;Key 不通用的不声明(例如火山方舟的文本 Key 和豆包语音控制台的 Key 是两套,智谱 Coding Plan 的 Key 不含语音)。

- **语音的密钥池与备援链**(`voice/model/VoiceFallbacks.kt`、`VoiceAccountResolver.withPooledKey`、`FallbackTtsModel.kt`):借用对话服务商账号的语音模型不另起一套轮换,每次请求向那家的 `KeyPoolManager.shared` 现取一把密钥(和对话模型的 `keySupplier` 同一个 `activeApiKey`),被拒(429/401/403,`core/model/KeyRotation.kt` 的 `keyRejectionOf`)就照对话那边记冷却/耗尽、换下一把,每把一次;语音自管凭据的服务仍是一把密钥。
  语音输入和朗读各有一条备援链(`VoiceSelections.sttFallbacks`/`ttsFallbacks`,最多 `VoiceFallbacks.MAX` 个,改法和对话备援链一样,删模型、换链头时 `VoiceCatalogStore` 顺手收拾)。
  整个模型限流、过载(5xx)、连不上、超时才换下一个,判断只在 `VoiceFailover.canTryNext`,服务商错误交给对话链同一个 `FailoverPolicy.canFailover`。
  语音输入只有「说完再转写」的模型能当链头和备援,同一段录音依次交出去,每个最多等 `ProviderSpeech.TRANSCRIBE_TIMEOUT_MS`;流式识别、系统识别没有链。
  朗读的备援用自己的默认音色(`TtsProtocol.GeminiTts` 的请求必须带音色,模型没记音色时用 `VoiceVoices.tts` 列的第一个)。朗读不限字数,整条回答按句子分段一段一段读(`media/ReadAloud.kt`),模型能流式且语速是 1.0 时边合成边播,否则播这一段时先合成下一段(`VoicePlayer.playRequests`);没有流式、字数、保存音频这些开关。每一段各走一次备援链,只在这一段交出声音前换,已经开始播了就照常报错。
  只在真正运行时用链(`SttSelectionController.backupsFor`、`TtsSelectionController.createSpeaker`),设置页的试听、测试只试选中的那一个;转写音频文件和实时通话没有备援链。
  界面是 `voice/ui/VoiceFallbackSection.kt`,和对话备援链共用 `ui/components/FallbackChainCard.kt`。
- **手机自带的朗读**(`voice/SystemTtsModel.kt`,适配器 `adapters/AndroidSystemTtsAdapter.kt`):内置模型 `android-system/system-tts` 走标准 `TextToSpeech`,每次合成新建引擎、合成到临时 WAV、用完即 shutdown;初始化和合成各有上限(`SystemTtsModel.INIT_TIMEOUT_MS`、`SYNTHESIS_TIMEOUT_MS`),引擎不响应或中途死掉按超时失败。
  用哪个引擎记在目录里这个模型的 `TtsBinding.engine`(包名,空 = 手机默认引擎;环境初始化重写内置绑定时保留它),和音色(`VoiceSettings.voice`,使用偏好)分开存。
  朗读页选系统朗读时多出「引擎」「音色」两行(`voice/ui/SystemTtsRows.kt`):引擎按 `TTS_SERVICE` 查服务(清单 `<queries>` 登记)、音色用 `getVoices` 列已装好数据的,都只用公开接口、不认具体厂商的包名;换引擎先写目录、写成了才把音色清回默认。
  合成时选过的音色这个引擎有就用它(不再按界面语言挑),没有(换过引擎、旧设置留下的别家音色名)就按界面语言用默认音色;设音色出错算系统不可用。
  指定的引擎没装时 `TextToSpeech` 自己连默认引擎,连上却初始化失败时再退回默认引擎一次。
- **自己接的语音服务**(`voice/model/VoicePresets.kt`):「OpenAI 兼容服务」是协议,不是某一家,没有预设地址,地址由用户填(本机、局域网或任何说 OpenAI 音频接口的服务)。
  地址收 `http://` 和 `https://`,带路径、带非默认端口都行;query、fragment、账号密码一律不收。
  默认端口(http 80、https 443)不写进服务编号,所以以前存下的服务编号和凭据编号都不变;编号里有不合法字符时凭据编号换成合法字符再接一段摘要(`VoicePresets.secretId`)。
  识别、朗读、实时语音各一组,朗读的音色记在模型的 `TtsBinding.voice`,是没选音色时的默认(`adapters/TtsAdapters.kt` 的 `withDefaultVoice`)。
  「自建识别服务」(Fun-ASR / Qwen3-ASR 自己部署)带识别语言,记在 `SttBinding.language`,空 = 自动、不指定,运行时不跟界面语言。
  换朗读模型(`selectReadAloud`)和换系统朗读引擎一样:先写目录,写成了才把音色清回默认。
- **`voice/` 包的职责**:`SpeechChoice` 是用户的选择(自动、手机自带、不用、某服务商的某个模型)和它在设置里的存取(`SpeechSettings`,一个键一段 JSON,读不出来当自动)。
  `SpeechResolver` 把选择、手机能力(`SystemCapability`)、现有服务商对起来,得出这次的引擎 `SpeechEngineSpec`。
  `SpeechSession` 是一次会话的接口,只发 `SpeechEvent`(音量、中间结果、转文字中、最终结果、失败);两种实现:`SystemSpeech`(手机自带识别,边说边出字)和 `ProviderSpeech`(用 `PcmRecorder` 录音,松开后把整段 `Wav` 交给 `Transcriber`)。
  `HoldToTalk` 是按住说话的状态机(按下、上滑取消、松开、到点收尾),不碰界面和手势,输入框和胶囊共用。
  手还按着时会话自己先结束了(自带识别一段说完不再重开、中途出错但已听到字),结果先留着、界面照旧显示听到的字,等手指离开按那时的落点处理:停在取消上就丢掉,否则才交出去,所以想取消时不会把字填进去或发出去;按着时出错不等松开就提示,只有停在取消上时才先留着、松开在取消上就不提示。
  `Segments` 把识别服务按段结束又重开的各段拼起来,`Restarts` 决定空段后要不要重开、隔多久。
- **引擎只在 `SpeechResolver` 里选**:界面和 `VoiceInput` 不自己判断用谁。选「自动」(没选过)时,手机自带识别能用就用它;自带的系统说有、但在这台手机上试过不响应时,给出 `Unavailable(SystemNoResponse)` 让界面照实说、指去设置,**不会悄悄改用要花钱的服务商模型**。选了服务商模型就用它,服务商被删了给 `Why.ProviderGone`。`Unavailable` 的各种原因由界面换成「还不能语音输入」的说明,按钮直达设置里的选择页。
- **手机自带识别不响应的兜底**:系统只能说有没有这个识别服务,理不理要试了才知道。
  `SystemSpeech` 开始听后 3 秒(`NO_RESPONSE_MS`,留出识别服务进程冷启动的时间)一个回调都没有,这次报「没有响应」收尾;松开后再等 2 秒(`FINAL_WAIT_MS`)仍没有最终结果也按同一套收尾:回过话用已听到的字,一个回调都没有就是不响应,不会停着不结束;同一次会话不响应只记一次。
  连着两次(`SpeechSettings.SILENT_STRIKES`)都这样才记成「没响应」(`SpeechSettings.noteSystemSilent`,次数也存在设置里,一次卡住多半只是冷启动慢),中间任何一次回了话就重新数(`noteSystemAnswered`)。
  记上之后 `SpeechResolver` 不再把它当可用,设置页的标签显示「没响应」。
  用户在设置里选「自动」或「手机自带」时记号和次数都清掉,换了识别服务、更新过系统的手机可以再试。
- **本机识别的语言写法对不上**:各家本机识别登记语言的写法不一,Pixel 把台湾中文登记成 `zh-Hant-TW`、`cmn-Hant-TW`,送 `zh-TW` 它按「语言包没装」报错(13)。
  本机识别报语言用不了(12、13)时,`SystemSpeechSession` 先用 `checkRecognitionSupport`(安卓 13 起)问它装了哪些语言,`SystemSpeech.installedTag` 从里面找同一种语言、同一地区的写法(不看文字子标签,`cmn` 当作 `zh`),找到就换那个写法接着用本机识别;找不到、问不了或 3 秒没回答才换联网识别,语言照原来的写法送。
  一次会话只问一次。
- **换一个识别服务再试**:系统默认的识别服务可能只给系统自己的语音助手用,对别的 App 一个回调都不给。
  手机上登记了不止一个识别服务时(`SystemSpeech.services`),默认的不回话、手还按着,就点名试下一个,对别的 App 开放的先试,一次最多试 `SystemSpeech.MAX_ATTEMPTS` 个(`SystemSpeech.attempts`);点名试通的那个记下(`SpeechSettings.systemService`),下次先试它。
  通常只有一个服务时仍只试默认入口。
  对 `SystemSpeech.serviceCompatibility` 限定的设备(设备档案认出安卓 14 起的 HyperOS),即使只登记一个服务也保留点名候选,默认入口回客户端错误、手还按着且尚未听到字时改试下一个;松开或已有文字时只收尾,不再新开录音。
  客户端初始化失败说明「自带识别未能启动」,不再归为麦克风被占用。
  诊断信息的 `[Speech]` 一段列出选择、自带识别的情况和手机上登记的识别服务(组件名、开不开放、要的权限)。 Mika 是默认数字助理时,系统的默认识别是 Mika 的占位服务,这时不试默认入口、直接点名试其余的(`SystemSpeech.defaultIsSelf`,见 [assistant.md](assistant.md))。
- **服务商转文字与记住的方式**:`Transcriber` 按 `TranscribeMethod` 发请求,只按协议、不按模型名特判,报错走和对话模型同一套 `ModelHttp` 映射。
  五种形态:音频转写接口上传文件(`TranscribeMethod.AudioTranscriptions`)、对话接口里裸 base64 的 `input_audio` 加一句转写指令(`TranscribeMethod.ChatInputAudio`)、同样但 `data` 用 data URI(`TranscribeMethod.ChatInputAudioUri`)、Gemini 的 inline 数据(`TranscribeMethod.GeminiInline`)、对话接口里 data URI 的 `input_audio` 且只发音频不带指令(`TranscribeMethod.ChatInputAudioOnly`)。
  方法(`method`)是选择的一部分:旧选择里存的 `SpeechChoice.Provider.method` 迁移进目录时映射成 `SttBinding`(音频转写/裸 base64/URI/Gemini 各自对应一种绑定),运行时适配器再从绑定得出 `TranscribeMethod`(`ProviderSttAdapter.spec`),每次转写直接用它,不再按模型名猜。
  枚举只能往后加、不能改名或删,旧设置才读得回来。
  设置页选模型即触发试转,通了才选上并返回;列表里没有的可以手填模型名。
- **点名服务的前台能力兼容**:只在上述限定构建的点名路径上,由 `SpeechServiceLease` 暂时绑定调用方本来就有权访问的公开服务,携带调用方已有的前台能力;识别仍经 `SpeechRecognizer`,不调用私有 Binder 协议,不更改系统默认服务或权限。连接建立后才开始听,连接同样限时3秒;松开时若还没连上就结束,正常识别则等最终结果/收尾超时后再解绑。切换、失败、取消都清连接,旧识别器和旧连接的迟到回调不能作用于新会话。
- **识别服务自己没有录音权限**:识别服务是另一个应用,有它自己的录音权限;Mika 的给了、它的没给,它照样录不了音,报的是「没有权限」。
  这时让用户去 Mika 的权限页是指错了地方。
  `SystemSpeechSession` 收到这个错误时问 `SpeechServiceMic.missing`:Mika 自己有录音权限、这次用的是哪个服务认得出来(点名的就是它;没点名的看系统设的默认识别服务;本机识别认不出来,不拿登记的第一个去猜)、那个应用申请了录音权限却没拿到——三样都确定才报 `SpeechFailure.ServiceNoPermission`,带着它的包名和系统里的名字;有一样不确定就照原来的 `NoPermission`。
  对话页弹的说明写明是哪个应用缺权限,「去设置」打开的是它的应用详情页(打不开时提示到系统的应用管理里找);悬浮胶囊给一句提示、点了回 Mika。
  只查询,不替别的应用申请或授予权限;回来后不自己重新录音,下次按住时重新判断。
  诊断信息的 `[Speech]` 一段另写出系统设的默认识别服务,和每个登记的服务自己的录音权限。

- **对话输入框**(`voice/ui/VoiceHold.kt`):手势盖在**没聚焦**的输入框上,点一下照旧聚焦弹键盘,按住约 300 毫秒才开始听;输入框已聚焦时不装这个手势,长按仍是系统自己的选字、粘贴;这时输入框和发送键之间多一颗话筒,按住它才听,点一下只提示「按住说话」。
  松开的落点由 `voiceAim` 定:手指往上滑进「在听」卡片(且上滑过 32dp,拇指稍微一动不算)是「松开 发送」,输入栏、卡片边框和卡片上的点变绿(和取消的红一个样式),松开后字接在输入框已有的字后面直接发出(和点发送键同一条路,任务在跑时是插话;发不出去就留在输入框里),服务商那条路转好后再发;滑过卡片上沿(「上滑 发送/取消」的小胶囊在那里)是「松开 取消」;卡片还没排好版时照旧上滑过 80dp 算取消。
  其余落点松开后说的话**只填进输入框、不发送**,由用户改了再发;服务商那条路松开当下就显示「转文字…」,转好再填;转写最多等 30 秒(`ProviderSpeech.TRANSCRIBE_TIMEOUT_MS`),超时按网络不通提示,不会一直转圈。
  松开后还在转(或自带识别还在收尾)时可以再按住,上一段丢掉、重新开始听,胶囊也一样。
  按得太短(从手指按下算不到 0.5 秒)当误触,不去转,免得白花额度。
  离开页面、转屏、App 到后台都丢掉这一段。
- **悬浮胶囊**(`capsule/CapsuleVoice.kt`、`CapsuleController` 的 `talkHold` 与 `CapsuleTalk`):长按走 `cap/phone/a11y/OverlayHost.kt` 的 `OverlayHold`,手指按下后不动满 400 毫秒才算长按(`HoldGesture` 判断,先移过触摸阈值就是拖,之后不再算长按),`start/move/end/cancel` 回调给控制器。
  按着时整屏压暗,胶囊旁边浮出面板和「取消」「改一改」两个落点;松开在别处就直接发给它此刻对着的那件事(接着聊的对话、等回答的一次运行等),拖到「改一改」打开卡片接着改(说的话接在输入框里没发出的字后面,和对话页同一个接法 `HoldToTalk.join`),拖到「取消」丢掉。
  读屏用户用「说话」操作:点一下开始、再点一下发出,没有手指所以只能发出。
  胶囊上说着话时它换成「你来处理」那一条(或不能再说),这段话直接丢掉、麦克风放开。
  录音发生在无障碍服务的悬浮窗手势里,按着时手指就在屏幕上,不另起前台服务。
  说话面板是第三个浮层窗口:在说时铺满整屏、显出来,收起时先显式设为不可见再缩回没有大小(和一颗、卡片同一套:内容清空后可能不再出新帧,零尺寸也撤不掉系统画布上的旧帧,面板会一直停在「转文字…」);松开后过了引擎自己的收尾时限(自带识别 2 秒、流式约 20 秒、整段转写 30 秒)再留一点余量还没有结果,就收起面板、当没听清,会话卡住时不会一直留着。
- **听到的字太多**:按着时卡片里放不下(输入框 6 行、胶囊 5 行)时,按真实排版量行数,从前面去掉已经说完的整句(句号、问号等之后断开)、前面加「…」,最新的字一直看得见;只剩还在说的那句也放不下时留它的末尾(`VoiceCopy.fitHeard`;显示的那段在 `voice/ui/VoiceHold.kt`,输入框和胶囊共用)。只改显示,交出去的文字不变。
- **60 秒封顶**:输入框和胶囊都是一次最多听 60 秒(`MAX_MS`),到点当松开处理,不会憋着不发;输入框最后 10 秒卡片右下角倒数。`HoldToTalk.tick` 到点调 `release`,因为录音到点自己停、不另外通知,不收尾字就丢了。例外是边说边传、不攒整段录音的会话(`SpeechSession.unlimited`,目前是「千问实时语音识别」的自建和百炼):按住多久都行,不倒数、不到点收尾,录音器也不留整段录音(`PcmRecorder` 的 `unbounded`);字太多时预览按上一条去掉前面说完的句子。
- **录音权限**:只在第一次按住时才要(`RECORD_AUDIO`)。
  输入框里:没有权限时弹系统框;拒过且系统不再弹框时,改弹说明,按钮直达系统里 Mika 的权限页。
  已经允许录音、识别服务仍报没有权限,或报录音出错(`ERROR_AUDIO`,`SpeechFailure.AudioError`)时,改弹另一则说明:快捷设置里的麦克风使用总开关(安卓 12 起)有没有关、系统权限管理里 Mika 的麦克风有没有被单独关掉,也可能正被别的应用占用;按钮仍打开系统里 Mika 的应用详情。
  识别服务报客户端出错、开始听时抛错、服务商那条路的录音起不来,照旧只提示麦克风可能被别的应用占着。
  胶囊里:没有权限不开始,弹一条提示、点开回 Mika(`capsule_voice_need_mic`)去授权。
  `VoiceInput.start` 在没权限、引擎用不了时返回只发一个 `Failed` 的会话,界面按同一套失败处理,不用各自判断。

## 本机离线识别(语音包)

手机没有可用的自带识别、用户也没配语音模型时,下载一个语音包就能离线按住说话;语音包也能放进语音输入的备援链。设计见 [离线语音识别设计](../design/specs/2026-11-26-offline-speech-recognition-design.md)。只支持 arm64-v8a;别的设备不提供这个来源,界面写明「此设备不支持离线识别」。

- **识别库**:sherpa-onnx 2.0.3 静态链接 onnxruntime 的 AAR,放在 `app/libs/`(校验值见 `app/libs/README.md`),打包时排除 arm64-v8a 以外的 sherpa/onnxruntime 库。模型权重不进 APK,也不从网络下载可执行代码。
- **清单**(`voice/ondevice/VoicePackCatalog.kt`):随 APK 发布的 `assets/voice-models/catalog.json` 是唯一的信任锚,App 不从网络读清单。
  顶层是 `schema`(当前 1,对不上算打包错误)、`release`(Mika 仓库 `voice-models-v1` 发布的下载前缀)和 `packs`。
  每个包:`id`、`version`、`backend`(推理后端,如 `sherpa-onnx`)、`family`(后端里的模型类型:`sense_voice`、`whisper`、`dolphin`)、`displayName`、`languages`(模型能识别的语言,ISO 639 语言部分)、`recommendedFor`(推荐给哪些界面语言,`AppLanguage` 的代码)、`files`(每个文件的 `name`、`role`、`size`、`sha256`;不在 `upstream + name` 的文件另带绝对地址 `url`,如许可证原文)、`license`(`name`、`file`、`attribution`)、`upstream`(HuggingFace 固定提交的 `resolve/<提交>/` 目录)。
  许可证文件也是 `files` 里的一项,一起校验、一起安装。
  解析时丢掉后端不在注册表里、`supports(family)` 为假、或包 id/文件名不是安全单段名字的包,其余照常。
  清单由 `tools/voice-models/publish.py` 从手写的 `packs.json` 生成,单测会拦住没更新的清单。
- **存放**(`VoicePackStore`):`filesDir/voice-models/<包id>/<版本>/`,staging 在 `voice-models/.staging/<包id>-<版本>/`。
  没有「已安装」记录文件:装没装只看版本目录在不在、清单里每个文件(含许可证)都在且大小对得上;装好后只核大小,不再重算哈希。
  下好的文件先在 staging 里逐个核过大小和 SHA-256,全部通过才整体改名成版本目录(同版本的旧目录先挪到 `<版本>.previous`,成功后删、失败挪回),然后删旧版本;中途失败只清 staging,已装的不受影响。
  清理、提交、删除在同一把进程级的锁里。
  App 启动时清掉残留 staging 和清单里已没有的包,每个包只留一个能用的版本(当前版本,没有就留装着的旧版本),并给「文件装好、目录里却没登记」(在提交和写目录之间被杀)的包补登记。
  `BackupEngine` 不备份 `voice-models`。
- **下载**(`download/VerifiedDownload.kt`、`VoicePackInstaller`):通用下载器一个任务按顺序下一组文件,每个文件各自按来源顺序试,先写 `.part`,下完整改名后再校验,失败就换下一个来源;任务按 key 区分,App 更新和各个语音包互不取消,同一个包同时只有一个任务。
  来源顺序:开着镜像时「用户镜像前缀 + Release 地址」(用户排的顺序)→ 官方 Release 地址(附件名是 `<包id>--<文件名>`)→ 上游地址。
  每个地址都过 `DownloadUrls.requireTrusted`:只认清单给出的地址本身,或 HTTPS 镜像前缀套在 Release 地址上;上游只认 HuggingFace 固定提交,和清单写明的、同样固定提交的 `raw.githubusercontent.com` 原始文件。
  下载走 `NetProxy`,不绑定 Wi-Fi;按流量计费的网络先弹窗写明大小;剩余空间少于包大小加 50 MB(`VoicePackStore.SPACE_MARGIN`)不开始。
  只在用户点「下载」时开始;进程被杀算失败,重试即可。
- **推理后端与扩展点**(`OnDeviceBackend.kt`):`OnDeviceSttBackend`(`id`、`supports(family)`、`abiSupported()`、`load(InstalledVoicePack, EngineOptions)`)加载出 `OnDeviceSttEngine`(`transcribe(pcm, language)`,16 kHz 单声道 PCM 进、文字出,`language` 为 null 是自动;`close` 释放)。
  `OnDeviceBackends` 是后端注册表,和 `VoiceAdapterRegistry` 一样构造时传入列表,测试换成假的;`InstalledVoicePack.file(role)` 按 `role` 取文件,不按文件名;加载失败抛 `OnDeviceSttException`(`Missing`、`Corrupt`、`Kind.OutOfMemory`、`Timeout`、`Unsupported`)。
  接新模型分三种,越往后改动越大:sherpa-onnx 已接的 `family` 只在清单加一条、发一版 App;sherpa-onnx 支持但这里没接的类型,在 `SherpaOnnxBackend.modelConfig` 加一个分支;别的推理库新写一个 `OnDeviceSttBackend`,登记进注册表,库随 APK 发布。
  `OnDeviceSttAdapter` 只认这两个接口,不知道 sherpa-onnx。
  用户自己导入清单外的模型第一版不做。
- **模型常驻**(`OnDeviceEngines`):每个包(id + 版本)只加载一次,按下说话时就在后台预加载(`prewarm`),加载不算进识别的时间上限,自己最多等 60 秒;之后常驻,闲置 5 分钟或 `onTrimMemory`(`TRIM_MEMORY_RUNNING_LOW` 及以上,界面退到后台不算)时释放,换版本或删除时释放旧的。
  识别也在后台作用域里跑(原生解码取消不了,调用方的超时要能立刻返回),线程数取 CPU 核数和 4 中较小的;Whisper 每个流设 `max_tokens_per_second=25`,否则短指令会被截断。
  语言取识别语言标签的语言部分(`OnDeviceLanguage.pick`),在模型的 `languages` 里就指定,否则自动;Dolphin 总是自动。
  SenseVoice 和 Dolphin 对繁体中文输出简体,第一版不转换。
- **接进语音目录**:协议 `SttProtocol.OnDevice`。
  装包时往目录快照写固定服务 `on-device`(`VoiceAccount.None`)和这个包的 `VoiceModel`(`SttBinding(OnDevice, endpoint = 包id)`,`origin = Builtin`),和别的模型一样存在快照里,所以备援链和整理逻辑不用特殊处理。
  文件不在(从备份恢复、被删)时模型和选择都保留,用到时报 `VoiceModelError.PackMissing`,界面标「需要下载」,下载后不用重选。
  用户删除语音包时删文件和目录里的模型:选中的是它就回到「自动」(不是删别的模型时的「不用」:「自动」只会用自带识别或别的语音包,不花钱也不出手机),备援链里的照常删掉。
  适配器 `OnDeviceSttAdapter` 是「WAV 进、文字出」的整段转写,所以既能当备援链的链头,也能当备援;时间上限是录音时长 × 3、最少 30 秒(`OnDeviceTimeout`),超时不记成网络错误;各种失败(`PackMissing`、`OnDeviceFailed`;损坏时界面说「语音包已损坏,请重新下载」)都换链上的下一个。
  识别出空文本按「没听清」处理。
- **「自动」的顺序**(`SpeechResolver` 的 `SpeechChoice.Auto` 分支、`VoiceInput` 开会话,挑包在 `OnDeviceAuto`):① 手机自带识别能用 → 用它(能边说边出字,不变);② 否则,装好的、推荐给这次识别语言的语音包;③ 否则,装好的任意一个(按清单顺序,模型不支持这种语言时自动检测);④ 否则维持原来的 `Why.SystemNoResponse` / `Why.NoSystemNoModel`,提示里多一个「下载离线语音包」入口。
  只有自带识别不能用时才会走离线模型。
  「自动」没有备援链:`backupsFor` 只在选了具体模型时才返回链。
- **通话里哪些识别能用**:手机自带识别听不到通话的声音;本机语音包只用一次出整句的(`OnDeviceCatalog.callCapable`:SenseVoice、Dolphin),Whisper 这类逐字生成的太慢,`CascadeEngine.listenRef` 和通话的听写模型列表(`callListenOptions`)都把它们滤掉,只有它们时通话得到 `StandardBlocker.NoListenModel`。本机包排在链头时,语音输入选的云端模型接在后面(`CascadeEngine.listenBackups`),本机加载失败、一句超时(`SttSelectionController.CALL_ON_DEVICE_BUDGET_MS`)或包被删了,这一句改走云端,电话不断。
- **界面**(`voice/ui/VoicePacksSection.kt`、`VoicePacksViewModel.kt`):「设置 › 模型 › 语音 › 语音输入 › 语音包」单独一页,每个包一行(名称、语言、大小或「已下载」),右边一个按钮(下载 / 取消带百分比 / 删除;有新版是更新加删除,损坏是重新下载),下载失败的原因写在那一行下面;最下面一行「通过镜像下载」。推荐给当前界面语言的排最前并标「推荐」。语音输入页(`voice/ui/SpeechInputPage.kt`)的「这台手机」一组只列装好的包,选着的包文件不在时也列出并标「需要下载」;最后一行「语音包」进这一页。不在首次启动时推销下载。

`content-transcribe` 技能是 Agent 转写**音频文件**,和这里的语音输入是两件事,互不依赖。
