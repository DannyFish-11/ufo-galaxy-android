# AI 电话与语音通话

从 [architecture.md](architecture.md) 第 19 节拆出,按代码现状写,带类名和文件路径。

两件事共用前台和「听 → 想 → 说」的语音链路,但对面不同:语音通话是用户本人在 App 里和 Mika 说话;AI 电话是 Mika 替用户接打真实电话,对面是第三方。

- **语音通话**(`app/voicecall/`):`VoiceCallSession` 编排一次通话(音频焦点、开麦、播放、插话打断),`VoiceCallService` 是麦克风型前台服务,同一时刻只托管一通。通话里模型调的是前台工具,经 `VoiceDeskBridge` 交给前台:派单马上回结果,任务在后台跑,通话不等;前台的汇报排在当前这句后面说,用户插话只打断正在说的话,不碰后台任务。
- **两种通话方式**:标准(`app/voice/cascade/`,`CascadeEngine` 按语音目录的选择拼出识别、聊天、合成三段;手机自带识别听不到通话音频,所以用服务商的识别模型,或一次出整句的本机语音包——`OnDeviceCatalog.callCapable` 按模型族认,SenseVoice、Dolphin 能用,Whisper 这类逐字生成的太慢不用;本机语音包是链头时,语音输入选的云端识别接在后面,本机一句超过 2.5 秒(`SttSelectionController.CALL_ON_DEVICE_BUDGET_MS`)或加载失败就这句改走云端)和实时(`CallRealtimeProvider`,服务商的实时语音会话)。
- **标准通话打运营商电话的回声**:线路会把 Mika 自己的声音晚一点传回来。`CascadeVoiceSession` 按送出时长估的「还在出声」(`audibleUntil`)早于真实播放(桥接队列、管道、播放轨都在排),所以桥接(`CallPcmBridge`)在还有声音没播完时每 100ms 按助手回报的播放头把剩余时长报给会话(`playbackPending`,清空或重建过的那段不采信)。判断输入时再加 600ms 回声尾巴(移动网络往返延迟的量级),这段里按「Mika 还在说」处理;打断、收尾等待和开场白不加尾巴。插话打断照用户设置。电话下行录音比手机麦克风小,开口门槛按电话电平放低(`CascadeEngine.PHONE_LEVELS`,底噪很低的线路也认得出轻声的后半句;一句里按这句自己的响度跟踪,降到它的 5% 以下才算静音),所以回声尾巴之后再有 1.5 秒(`PHONE_STRICT_TAIL_MS`)只认更响、更长的声音。电话里对方说完 0.7 秒就算一句(设置里更短照用户的)。
- **标准电话的出声和思考**:朗读服务支持流式 PCM、语速是默认时,一句回复的第一块边合成边播,后面几块在后台先合成(`CascadeVoiceSession.speakStream`、`prepareSpeech`);开场白在拿静音、开音频的同时就开始合成。电话里的思考档位压到 low 以下(`phoneEffortCap`,模型仍是「通话方式 › 想」选的那个)。
- **AI 电话的入口**(`core/calls/PhoneCallsCapability.kt`):任务里的 `phone_call_state`、`phone_call_dial`、`phone_call_answer`、`phone_call_hangup`、`phone_call_takeover`;只拨用户明确要求的号码,结果不明时先查状态、不重拨。安卓实现是 `app/calls/AndroidPhoneCallPort.kt`。
- **通话运行时**(`app/calls/CallRuntime.kt`):同一时刻只有一次 AI 通话;运营商通话本身仍归系统拨号器,Mika 经 `MikaInCallService` 拿通话状态和音频。来电待命是前台服务 `CallStandbyService`,开了自动接听时接起来电。
- **自动接听的前提**:AI 电话准备好(权限、电话伴侣、内置助手、通知)、通话语音配好凭据、接听范围有可接的号码就能打开,不要求先打测试电话、也不要求先测连接;实时语音的连接测试只是语音服务页上的状态。接听范围默认陌生号码(`CallConfig.incomingScope = STRANGERS`,要通讯录权限,打开开关时顺带申请);存过设置的沿用原来的范围(`CallSettings.read`)。
- **双方声音的确认**(`app/calls/CallAudioCheck.kt`):第一通 AI 接打的电话(`Work.aiActive`)结束后,在通话结束通知的频道里发一条「双方声音正常吗？」,带「正常」「不正常」两个按钮(`CallNotifications.audioCheck`,回到 `CallNotificationAction`)。每次安装只问一次(`CallSettings.claimAudioCheck`);「不正常」关掉自动接听,后台待命随设置一起停。
- **手机通话音频的两种走法**(`app/cap/phone/shell/ShellCallAudio.kt`,内置助手里跑):直连(`USAGE_VOICE_COMMUNICATION` 指定电话上行设备)和重定向(安卓 13 起的 PSTN 通话转接)。设置里选的那种先试,走不通(上行路由不上、开场写入被系统作废等)时同一次接通里接着试另一种(`ShellCallAudio.candidates`),两种都失败才把通话交还系统,报错里两种各带一句和当时的收发设备。准备清单的「就绪」也按「两种里有一种给得出」算。接通后下行录音一直没声音(有的机型录音会悄悄停在静音上),助手重建录音,一通电话最多 4 次(`CaptureLivenessPolicy`);播放端的重建仍有次数上限,用完照旧交还系统。
- **AI 通话时静音手机麦克风**:通用做法是请 Telecom 静音手机麦克风,免得手机周围的声音进上行,助手全程核对静音还在。有的机型静音会把整条上行静掉,连注入的 AI 音频也发不出去,这些机型登记在 `VendorFamily.callMuteSilencesInjectedUplink`(目前只有华为系 EMUI / HarmonyOS),App(`TelecomMuteLease`)和助手(`ShellCallAudio`)按同一判断不静音、不核对静音;代价是手机周围的声音对方可能听到。荣耀 MagicOS 待真机确认。
- **通话音频被占**(`app/calls/CallAudioConflicts.kt`):手机自带的通话自动录音、AI 通话助手会先占住通话音频(安卓同一时刻一般只让一方录通话),Mika 只通一个方向,自己又读不到是谁占着。
  所以只提示用户关掉:「手机通话音频」页常驻一句(这一页平时不露面:第一通电话后的声音检查答了「不正常」,`CallConfig.audioCheckFailed` 记下,准备清单多一步 `CallSetupStep.Audio` 指向它,换过接法清掉);通话记录疑似单向(音频桥中途断了记成 `CallRecord.audioFailed`,或 `audioReport` 里 Mika 说了话却没检测到对方说话、Mika 的声音电话一个字节没收)时在结果下面说一句;`mika_call_state` 也带这条提示(字段 audio_conflict_hint)。
  按设备档案的厂商族(`DeviceProfiles.family`,`CallAudioConflicts.vendorHint`)认出小米族(小米、红米、POCO)时再点名系统电话里的「通话录音」自动录音和「小爱通话」,认不出的只给通用说法。
- **电话里的前台**(`app/calls/PhoneDesk.kt`):只有 `ask_owner`(请示主人),没有派活、取消和查询;问题写进这通电话所属的对话,同时发一条能直接回复的通知(`OwnerQuestions`),先到的回答算数。主人的回复和任务状态只交给模型转述,不原样念给对方。
- **通话模板**(`app/calls/templates/CallTemplateStore.kt`,页面 `CallTemplatesScreen`):用户把常打的那类电话各存一份任务,可带类别(core 的 `PhoneCallScene`,英文 id)和预存号码,和通话交代一样加密存在本机;没有内置模板。外拨页目标下面一行选模板,任务填进目标再改;号码旁可从系统联系人选择器选号码(不要通讯录权限)。Agent 那边,用户存了模板时拨号工具的说明里列出来(`PhoneCallsCapability.templatesSection`),一个都没有就不出这一段;拨号任务的 `scene` 只认 `PhoneCallScene` 里的 id。带类别的任务在通话提示词里多一行「这类电话对方常问什么」(`CallScenes`,中英两份),不改授权边界。
- **通话人设**(`app/calls/persona/`,页面 `CallPersonaScreen`):只用于中文电话,其他语言的电话不受影响;设置和机主资料加密存在本机(`CallPersonaStore`)。开着时 `PersonaPrompt.systemBlock` 把在用的人设卡和说话规则接在电话提示后面,外拨时再带打开的机主资料(来电不带);实时语音的提示放不下就照常不带。人设卡里第一项「不用人设」就是关着(`CallPersonaConfig.enabled`)。用人设时「只接对 Mika 说的话」只给标准通话:模型整句回 `[忽略]` 时 `CascadeVoiceSession` 不说这句,实时语音不带这条规则。外拨带任务的标准通话、配了决策服务时(用人设就预备台词,不另设开关),`CallPlanner` 拨号时让电话的思考模型写好来意、对方可能的回应和常驻问答(带类别时按 `CallScenes` 列的常问事项),交给会话先合成;对方每说完一句,决策服务在这些句子、卡上的常用句、「只是应一声」「无关的话」和「另外回应」里选,概率够就直接播,否则先垫一句再交给模型现想,选句限时 2 秒。模型写的话原样用,说话上的要求都在提示词里,不在代码里改。
- **设置与记录**:「AI 接打电话」的页面在 `app/calls/ui/`(号码规则、开场白、交代、声音、录音)。以前开场白弹窗里的「通话目的与说明」(`CallConfig.systemPrompt`)启动时转成一条一直有效的交代再清空(`moveCallNotesToInstructions`,两者本来都对所有电话生效);AI 最长通话时长固定 `CallPolicy.DEFAULT_SECONDS`,不放出来;通话记录和可选的录音只存在本机(`CallHistory`、`CallRecorder`)。
- **给用户看的电话提示**(`app/calls/CallMsg.kt`):反馈、失败和结束原因都是码加参数(`CallText`),界面按码取当前语言;通话记录里存的就是这个结构,不存某种语言的文案。
  `CallMsg` 每一项带中文原文(交给模型的工具结果、日志用它,也给只存了中文原文的旧记录认码)和界面资源;项名存进通话记录,不改名,新说法加新的一项。

## 通话结束后的摘要与跟进草稿

`CallRuntime.summarizeCall`（`app/calls/CallRuntime.kt`） 沿用通话摘要开关与发送前授权检查，在结束后的摘要请求中由 `CallSummaryGenerator` 同时生成结构化摘要及可空的 `CallSummary.followUpDraft`。
不增加额外模型请求；草稿最多保存 600 个字符。
缺少或格式不正确的可选草稿不影响其余摘要，旧记录默认没有草稿。
`CallHistory.saveFollowUpDraft` 通过既有互斥锁、加密文件与写成功后发布的路径保存编辑，不覆盖转写、待办或处理状态，不复活已删除记录。
`app/calls/ui/CallFollowUpDraft.kt` 仅提供编辑、保存、复制，保存失败保留编辑内容；没有联系人查找或发送能力。

## 来电待命的恢复

来电待命是一个前台服务（`app/calls/CallStandbyService.kt`）。主人在电话页点「开始待命」后，授权存进 `CallSettings`，重启、进程被回收后都还在。之后系统有两条路把它重新拉起，只恢复来电待命，从不重放外拨：

- **看得见时**：Mika 在前台、可交互时，`CallRuntime` 的恢复门重新请求待命。
- **周期检查**：`CallStandbyRecoveryJob` 是一个持久化的 JobScheduler 周期任务（约 15 分钟，系统可能推迟），开机后照样在，用来兜住系统没有重启粘性服务的情况。授权在时任务就一直排着；电池优化豁免（安卓 12 起才需要）、后台限制和通知权限都在每次运行时才查，所以权限收回时只是这次不启动，权限一回来下一次检查就重新待命，不用打开 App。

两条路走同一条规则 `CallStandbyPolicy.mayRequestIncomingStandby`（`StandbyTrigger.Visible` / `Scheduled`）：授权、自动接听就绪、通知可用，并且没有配置中、启动中、已在待命、通话或外拨工作、锁屏拨号、未接管的托管通话；只是系统允许启动的条件不同（前台可交互 / 允许任务启动前台服务）。

明确停止就是在 App 里关掉待命、自动接听或 AI 电话（撤销授权、取消任务）。在最近任务里划掉不算停止；系统设置里的强行停止由系统自己取消任务和粘性重启。

待命受阻时通知点开电话页已有的待命检查页（`MainActivity.EXTRA_OPEN_CALL_STANDBY`，一次性请求，检查页打开后清掉），不另设状态。
