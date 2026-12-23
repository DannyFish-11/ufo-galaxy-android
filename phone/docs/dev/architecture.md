# Mika 架构

这份文档按代码现状描述 Mika 的整体结构,方便找代码。还没做的、做了一半的写在 [`roadmap.md`](roadmap.md)。

路径缩写:`core/…` = `core/src/main/kotlin/com/wangzan101/mika/core/`,`app/…` = `app/src/main/java/com/wangzan101/mika/`。

## 1. 模块与分层

仓库有两个 Gradle 模块:

- `:core`:纯 Kotlin(JVM),不依赖安卓。主循环、工具、能力的平台无关部分、上下文、核查、记忆、知识、触发器、运行记录都在这里,可以在电脑上用单测和假模型跑。提示词、内置知识与技能是它的资源(`core/src/main/resources/`)。
- `:app`:安卓宿主。界面、前台服务、虚拟屏、无障碍、内置手机助手、WebView、沙箱、文件存储,以及 `:core` 里各个接口的安卓实现。

另有可选的独立 Go 网关 `companions/relay/`,用于单用户、单设备的公网远程 CLI / MCP。它不进入 APK,手机通过出站 WSS 接入;部署和手机鉴权见 [remote-mcp.md](remote-mcp.md)。

```
 聊天页(app/chat/ui DeskChatOps)  语音通话(VoiceDeskBridge)
          └──────────┬──────────┘
          FrontDesk(core/frontdesk,每条对话一个,DeskRegistry 管):陪用户说话,派单、补充、转达回答、取消
                     │ DeskTaskPort(app/frontdesk/AppDeskTaskPort.kt)
 其他来源  定时/条件触发 │ 父任务(子任务)│ 电脑(CLI / MCP)│ 微信/Telegram/Discord/Slack 渠道
                     │
          TaskService(前台服务,安卓宿主)
          TaskCenter(每个对话一个 Run、并行上限、排队)· RunStore · Outbox
                     │
          TaskRun ── 一次运行:装能力、建 AgentLoop、收尾
                     │
          AgentLoop(只调度)← RunInbox(插话、回答、确认、交回、取消)
            ModelCaller · ContextBuilder/ContextCompressor · TurnPolicy/StopRules
            ToolDispatcher → ActionExecutor(唯一执行入口)
                     │  CapabilityProvider(核心不认识具体能力)
          phone   web   sandbox   calls(AI 电话)  其余能力(见 §6)  (mcp 客户端)
```

前台派出的每件事开一个挂在原对话下的子对话,进 `TaskService`;子对话里打的字不经前台,直接对它的任务说。AI 电话由任务里的 `phone_call_dial` 拨出、或来电待命接起,通话里的前台(`app/calls/PhoneDesk.kt`)只能请示主人,不派活(见 §19)。通知主动学习(§21)不直接开任务:值得提醒的通知在用户点开时写成对话里 Mika 的一条消息,归纳出的话题和当日归纳按档位带进任务上下文。

`:core` 里包之间的依赖方向(`PackageDependencyTest` 检查):

- 能力(`core/cap/<能力>/`)依赖核心,核心不引用任何能力,能力之间也互不引用;只有装配层(`core/assembly/`)同时认识几种能力。App 里 `cap/` 下各能力的目录同样互不引用。
- App 的能力层(`cap/`)在下、各功能在上:能力层不引用界面(共用的 `ui/theme/` 除外,各功能的 `ui/` 子包都不行),也不引用对话、电话、任务、教学、胶囊、接管这些功能包。上层要的东西由上层注入(构造参数、回调)或向能力层注册:无障碍的原始事件经 `ScreenAccessibility.addEventListener` 分发,AI 电话认来电标签、教 Mika 收示范各自注册;要打开主界面按组件名(`SystemIntents.MAIN_PAGE_CLASS`)。「手机操作」的文案(`PhoneSetupCopy`)在 `cap/phone/setup/`,导出到下载目录的文件卡片(`SharedFile`)在 `cap/sandbox/`。
- 工具引擎(`core/tool/`:`ToolDispatcher`、`ToolContext`、`AgentTool` 等)不引用界面状态(`core/screen/uistate/`)。引擎只经 `SurfaceLayer`(`core/tool/SurfaceLayer.kt`)用到有界面的那一层,接口里只有屏的 id、工具、参数和结果;实现是 `Interfaces`,由装配层开局造好、放进工具上下文,有界面的工具经 `core/screen/uistate/ScreenContext.kt` 里的扩展从上下文取读屏状态。

按品牌、系统皮肤分别适配(开发者选项引导、调试安全开关提示、通话音频提示、系统识别兼容……)统一查设备档案 `DeviceProfile`(`core/device/DeviceProfile.kt`):
厂商族 `VendorFamily` 按 `Build.MANUFACTURER` 认、认不出再看 `Build.BRAND`,系统皮肤 `SystemSkin` 和版本按系统属性认;输入只用公开信息,由 App 读好传进来(`app/device/DeviceProfiles.kt`)。
认不出皮肤按厂商族走,厂商族也认不出是 `VendorFamily.Generic`,走通用(AOSP)做法;续加品牌只往对应一族的名单里加,不在各处各自维护品牌名单。

### 目录

仓库根:

| 目录 | 放什么 |
|---|---|
| `app/`、`core/` | 两个 Gradle 模块 |
| `companions/` | 不进 APK、单独发布给用户的配套程序:`mika`(电脑端 CLI 与 Agent 技能)、`mika-feishu`(飞书连接器)、`relay`(Go 远程网关) |
| `plugins/` | 官方插件;`plugins/examples/` 是给插件作者看的示例 |
| `tools/` | 只给开发用的脚本:翻译检查、MCP 目录生成、标志资源生成、沙箱运行环境构建、日志拉取、离线语音包发布 |
| `eval/` | 真机评测题 |
| `docs/` | 用户文档(中英);`docs/dev/` 开发文档;`docs/design/` 设计稿、计划、原型和验收记录 |
| `openspec/` | OpenSpec 变更记录(工具约定在根目录) |

`:core`(`core/…`)按职责分组,组下再分包:

| 组 | 包 |
|---|---|
| `agent/` | 主循环、上下文、压缩、停止规则;一轮对话里生成的音频、图片、视频记录(`GeneratedAudio` 等) |
| `run/` | 运行契约、子任务、资源协调;`run/record/` 运行事件,`run/trace/` 追踪 |
| `tool/`、`general/`、`action/` | 工具引擎与插件工具;通用工具;唯一执行入口 |
| `capability/`、`assembly/`、`cap/<能力>/` | 能力接口;装配层;各能力(含 `cap/wechat/`、`cap/telegram/`、`cap/discord/`、`cap/slack/` 的协议客户端) |
| `screen/` | 读屏:`uistate/`、`observation/`、`map/`(屏图,§20)、`user/`(用户发来的屏)、`vision/`、`visual/` |
| `safety/` | `gate/`(确认闸、不可逆判定)、`guard/`(含脚本源码检查 `JsSource`)、`verify/`(核查与来源) |
| `learn/` | `memory/`、`knowledge/`、`skills/`、`teach/`、`replay/` |
| `model/` | 模型调用;`chatgpt/`、`oauth/`(账号登录)、`decision/`、`usage/`(用量);16 位 PCM 与 WAV 的小工具 `Pcm16`(写头、读 WAV、重采样、音量,声音模型和 App 的语音、通话、录音共用) |
| `device/` | 设备访问;`adb/`、`shell/`(内置手机助手)、`access/`(App 访问名单) |
| `miniapp/` | 小应用:清单与校验(`MiniAppManifest`、`ManifestCheck`)、每个小应用的版本与库(`MiniAppStore`)、写入与撤销(`ActionEngine`)、数据来源(`Feeds`)、导入导出包(`MiniAppPackage`)、开局索引(`MiniAppIndex`)和 `miniapp_*` 工具 |
| `frontdesk/` | 前台:陪用户说话、派单、任务板与汇报(§18) |
| `calls/` | AI 电话能力:`PhoneCallsCapability` 和 `phone_call_*` 工具、电话端口(§19) |
| `proactive/` | 通知主动学习:筛选、判定、归纳、话题与联系人(§21) |
| `trigger/` | 定时与条件触发(§10) |
| `remote/`、`mcp/` | `remote/`:电脑连接的本机服务、门口、中继客户端、任务服务与 HTTP 接口,以及和协议无关的手机工具(`PhoneTools`);`mcp/`:只做 MCP 的 JSON-RPC 适配(`McpRpc`、`McpEndpoint`)和对外的三件工具(`McpDeskTools`,话经 `remote/ExternalDesk` 交给对话的前台),依赖 `remote/`,反过来不引用 |
| `search/`、`net/` | 网页搜索服务商;HTTP、代理、本机地址与限流 |
| `export/` | 对话导出:Markdown、JSON 后端,脱敏与带附件时的 zip 打包(`ExportPackage`);警告文案和文档里的时间格式在 `ExportLabels`,各后端共用 |
| `prompt/` | 提示词加载与人格 |
| `self/`、`selfcheck/` | Mika 读自己的设置、打开自己页面的工具;兼容性自检 |
| `workspace/` | 沙箱工作区的路径与文件读写 |
| `eval/` | 评测的核对与打分 |

`:app`(`app/…`)顶层每个包就是一个功能,该功能的页面放在它自己的 `ui/` 子包(如 `chat/ui/`、`settings/ui/models/`):

| 包 | 放什么 |
|---|---|
| `chat/` | 对话、项目、附件与对话存储;聊天页接前台(`chat/ui/DeskChatOps.kt`) |
| `frontdesk/` | 前台的安卓一侧:每条对话一个前台(`DeskRegistry`)、派单端口、相关记忆、兜底通知(§18) |
| `task/` | 任务服务、任务中心、手机座位、定时触发、计划页 |
| `calls/`、`voicecall/` | AI 接打电话;应用内语音通话(§19) |
| `voice/` | 语音:语音目录、识别与朗读、按住说话,要读出来的文字怎么分段(`SpeechSplit.kt`:通话边收边切、朗读整条回答按长度切);`voice/ondevice/` 是本机离线识别(§16) |
| `channel/` | 远程渠道登记表 `RemoteChannels`、渠道运行时接口 `ChannelRuntime`,以及各渠道共用的保活服务、任务路由、收件规则、网络切换(§2「送达」) |
| `wechat/`、`telegram/`、`discord/`、`slack/` | 微信渠道,以及 Telegram Bot、Discord Bot、Slack 应用渠道(默认只收私聊,群聊开关打开后也收 @ 它的消息)(§2「送达」「群聊 @」) |
| `proactive/` | 通知主动学习的监听、判定与归纳(§21) |
| `teach/` | 教 Mika(§11) |
| `capsule/`、`assistant/` | 悬浮胶囊与扇形入口;Mika 当默认数字助理时叫出的面板 |
| `pocket/` | 口袋模式:任务运行时手机被遮挡且环境暗,盖上一层防误触,停下后还遮挡着就锁屏(一直开着,不给开关;手机没有距离、光线传感器时不起作用) |
| `browser/`、`web/` | 用户用的浏览器;网页接管与网页文件 |
| `cap/` | 各能力的安卓实现(`phone`、`web`、`sandbox`、`phonedata`、`audio`、`image`、`root`) |
| `mcp/` | 让 AI 用 Mika(MCP 服务端)与 MCP 服务器(客户端)的运行时和页面 |
| `miniapp/` | 小应用的安卓一侧(见下) |
| `memory/`、`skills/`、`knowledge/` | 记忆与个人技能的存储和页面;App 知识、经验路线和屏图的文件存储 |
| `settings/` | 设置、服务商与密钥、`FeatureFlags` |
| `media/`、`export/`、`files/`、`backup/` | 图片、音频、视频端口与朗读;对话导出(HTML 后端在 `export/html/`,PDF 经系统打印另存);文件页;备份 |
| `plugin/` | 插件的安装、登记与页面 |
| `terminal/` | 用户终端的会话管理(`TerminalHub`,按工作区开 shell,不经模型);页面在 `ui/terminal/` |
| `takeover/`、`device/` | 接管;锁屏识别与解锁,设备档案(`DeviceProfiles`),系统组件包名常量(`SystemPackages`) |
| `self/`、`selfcheck/` | 自身工具的安卓实现;兼容性自检 |
| `record/` | 运行记录存储与追踪导出 |
| `about/`、`download/` | 关于与 App 更新;通用的带校验下载器(`VerifiedDownload`)和下载地址白名单(`DownloadUrls`),App 更新和离线语音包共用 |
| `i18n/` | 界面语言与文字 |

`ui/` 只放全局共用的:`MainActivity`、`Navigation`、`components/`、`theme/`、`viewer/`、`terminal/`(终端页面)、Markdown 渲染。
顶层的 `MikaApp` 只做容器:进程里共用的服务各建一份。对话页 `ChatViewModel` 的装配在 `chat/ChatAssembly.kt`,聊天里在本机放的音频、视频、朗读和视频封面在 `media/ChatMedia.kt`,启动时清上次进程留下的东西、一次性整理的杂务是 `StartupChores.kt` 里的一张清单,每件在后台各自跑,一件失败不影响别的。
`miniapp/` 是小应用的安卓一侧:运行时(`MiniApps`,库连接用 `AndroidSqlDb`)、界面页(`MiniAppActivity`,经 `MiniAppBridge` 读写)、数据来源开关(`MiniAppFeeds`)、通知数据来源(`NoticeFeedListener` 监听、`NoticeFeedDispatcher` 分发)、导出导入与目录(`MiniAppTransfer`、`MiniAppMarket`),列表和各页在 `miniapp/ui/`。
备份(`BackupEngine`)导出前先把各小应用库的 WAL 写回主文件;恢复换文件前关掉全部库连接,换完再重开、按恢复的登记对齐通知监听和计划的闹钟。

对话存储(`app/chat/ConversationStore.kt`)在进程内维护一张摘要表:每个对话一项(标题、置顶、归档、分支、项目、前台父对话等旁挂字段和文件时间;首句、轮数、引用的记忆读过正文后才填)。
首次用到时在锁外全量扫一遍目录(只看旁挂文件和文件时间,不读正文),之后每个写入口就地更新这一项;侧栏列表、分页、项目成员、子对话都只读这张表,不再每次列目录。
对话文件的编解码只有一处(`ConversationCodec`):一个 JSON 数组、一轮一个对象,字段就是 `Turn` 的属性,读不懂的单独一轮跳过。

清单里登记的组件(Activity、Service、Receiver、Provider)保持原来的全名不动:系统里存着这些全名(无障碍授权、通知使用权、快捷设置磁贴、闹钟),改了包名会让用户的授权和已排的闹钟失效。`a11y/`、`assist/`、`sandbox/`、`shell/`、`setup/` 这几个小包就是为此留的入口。

## 2. 任务与运行

### Run

一次运行由 `RunSpec`(`core/run/RunContracts.kt`)描述:`id`、`goal`、`threadId`(对话)、`priorTurns`、`provenance`、能力子集 `capabilities`、`readOnly`、`parent`、`stepBudget`。

- `RunProvenance`(`core/run/RunProvenance.kt`)记这次运行从哪来、用户在不在:`RunOrigin` = Ui / Channel / Trigger / Mcp / Child;`Attendance` = Present / Reachable / Unattended。
- 电脑(Mcp)派来的、定时或条件触发(Trigger)的任务,原文不是用户在对话里当场说的:开局上下文在原文前多一段来源说明(`ContextKind.TaskSource`,Mika 的说明、压缩时保留),写明它从哪来。系统提示词把用户存下的限制(记忆、个人技能里的「不要…」「只在…时」)当作常设规则:只有用户在对话里明说才放开,这种原文和它里面「不行就自己判断」之类的兜底句都放不开;冲突或条件不满足时不动目标 App,报告是哪条规则拦下的。
- 各来源能拿到哪些能力(付款必问、子代理、自身端口、设备导入、建定时与管定时、通知原文、推机主渠道、存相册与媒体生成)只在 `OriginCapabilities`(`app/task/OriginCapabilities.kt`)这一张表里定义,按 `RunProvenance` 查:机主自己的任务(`RunProvenance.ownerTask`:手机上发起的、渠道私聊里机主交来的、定时触发的)能力一样,只有自身端口只给手机上发起的,建定时、管定时不给定时触发的;群聊里起的任务(`groupChat`,`TaskLaunchOps` 按对方是不是群设)只能建定时、管定时;MCP 有子代理且付款必问;子任务都没有。`RunToolStage` 装工具时查表,再叠加条件检查、只读、有没有人在、功能开关等本次条件。
- 运行阶段 `RunPhase`:Queued、Preparing、Running、WaitingUser、Parked、Paused、Finishing、Aftercare、Ended、Interrupted。
- 「这一步谁发起」是另一回事,见 §4 的 `Origin`。

### 任务中心

`TaskCenter`(`app/task/TaskRegistry.kt`,由 `TaskService` 持有)管运行的启动、排队与收尾:

- 每个对话同时只有一个 Run。同一对话里任务进行中用户又发消息，默认作为插话交给正在跑的 Run（`TaskService.begin`）；用户也可以在输入框上选「排队」，这句会进这个对话的持久队列（`FollowUpQueue`），当前任务结束后成为下一件。
- 不同对话的任务可以同时进行。任务总数有一个宽的常量上限(`TaskCapacity`:一般 4 个,低内存设备 2 个),只防一下子开太多;超过的进先进先出队列,有 Run 结束时依次补上(跳过对话里已有 Run 的)。真正受限的只有操作手机:同时操作手机的任务数由手机座位决定,见 §8。聊天页一律按对话跟进任务:任务进行中照样能切换、查看别的对话、新建对话,交给服务的另一个对话的任务(对话页、悬浮胶囊、浏览器页、定时、电脑)直接开始或进队列,不丢(`TaskService.begin`)。点停止只停这个对话的任务(`TaskActions.cancelIn`),不碰别的对话正在跑的那个。
- 定时任务到点时,如果原对话正有任务在跑,就在这个对话里排队等它结束(`queueInConversation`),不当成插话,也不丢。
- 运行状态写进 `runs-v3.json`(`app/task/FileRunStateStore.kt`,原子替换写入)。
- `app/task/TaskCenterState.kt` 只是界面要显示的状态(运行列表、并行上限、插话状态等)。

### 收件箱与插话

运行中从外面进来的东西都经 `RunInbox`(`core/run/RunInbox.kt`),种类是 `RunInput`:Steer(插话)、Redirect、Answer、Confirm、HandBack、Cancel。

- **插话是补充**:做过的一概保留。每句插话都撤掉此刻还在等的模型请求(`AgentLoop.routedOrRedirect`),接在已有历史后面重问,发过的消息一字不改,请求前缀照样只增不变。已经进了执行入口的工具调用照常做完、结果照记,下一次问模型之前再接上插话(`AgentLoop.appendSteers`)。Steer 和 Redirect 走同一条路。
- **打断时已经显示的字留下**:撤掉的那次请求如果已经流式显示出一段字(界面上的 `TaskState.Running.preview`),`AgentLoop.keepInterrupted` 把这段字作为一条只有文字的回复记进历史,接在插话前面,模型重问时看到的和用户看到的一样;思考内容和写了一半的工具调用本来就不显示,不记。
  没显示出字(没开流式显示、还没出字、重试时清空了)或这一批没有插话时什么也不记。
  界面上的实时文字当场清掉,撤掉之后网络线程迟到的字不再显示。
  这段字还发一个运行事件 `reply_interrupted`(截断、脱敏后),`TaskRun` 把它挂到紧接着交给模型的那句插话上(`SteerNote.interrupted`),对话页在这句插话上方用淡色显示,下面一行小字「被你的新消息打断」;随这一轮存进对话(`Turn.interruptedReplies`,和 `steers` 一一对应,没打断的是空串),重开对话时照样显示。
  它只给界面,不进以后几轮给模型的上文。
- **插话之前已经说完的回复留下**:不带调用的回复已经显示出来、记进了历史,这时才取到插话(回复刚好先说完、插话随后才到,或交出前整理来源时到的插话),`AgentLoop.keepFinished` 把界面上的那段字发成运行事件 `reply_finished_before_steer`(脱敏后,不截短:界面要显示全文),当场清掉实时文字,再接上插话。
  `TaskRun` 同样挂到这一批的第一句插话上(`SteerNote.finished`),对话页在插话上方照回答的样子显示(不标「打断」),随这一轮存下(`Turn.finishedReplies`,和 `steers` 一一对应);没显示过字时什么也不挂。
  对话页上还没交给模型的插话排在正在长出来的回答后面(`steersAroundDraft`):那段回答是插话到之前就在写的,写完或被打断时留在原处,不会从插话下面跳到上面。
- **插话什么时候进上下文**:`AgentLoop.appendSteers` 在每一步调模型之前取收件箱;模型给出不带工具的回答时先看一眼,有新插话就继续干。回答交出之前(核对、整理来源之后)用 `RunInbox.closeUnlessSteered` 在同一把锁里看和关:还有插话就不收尾、带着它接着做,没有才关上收件箱,此后的话才成为下一件事。模型自己调 end_not_done 时刚到的插话同样让它接着做;守卫叫停、出错照样结束。
- **等待提前结束**:收件箱给出「有插话还没交给模型」的信号(`core/run/SteerSignal.kt`),装在整个运行的协程上下文里。
  撤掉也什么都不丢的调用经 `waitOrSteer` 包起来,插话一到就提前结束:纯等待和只问看图模型的工具(声明 `AgentTool.yieldsToSteer`:wait、phone_wait、phone_event、web_wait_for、describe、find_visually,由分发器统一包)、`phone_run` 里的等字、`do_steps` 按条件等界面的每一段、网页换页之前的停留(`PageDwell`)、同一网站或 App 里两次对外动作之间的间隔(`ActionExecutor`)。
  被截断的调用报 `skipped_for_new_message`、这次什么也没做;在 `do_steps` 里这一步和后面的子步一起跳过。
  动作做完之后等界面安静、判效果的那一下不截断(它给的是动作的结果)。
  模型调用的重试等待本来就在模型请求里,随它一起撤掉。
- **节奏保护不丢**:停留和间隔被截断时,动作本身不做(工具结果说明为什么、要的话再调一次)。两者都按时刻算(间隔从上一次对外动作做完算起,停留从这一页来的时刻算起),没停够的部分不算停过,下一次换页或对外动作之前照样补足余下的时间;插话只是让模型现在就能想,不会让下一次动作来得更快。
- **一次多步途中**:`do_steps` 在两步之间发现有插话,就停在那里,结果写明「为处理新消息而跳过」(`skipped_for_new_message`),不算失败(`core/agent/BatchRunner.kt`)。某一步做完正在按条件等界面时有插话,等待也马上停下(那一步的 `wait.stopped` 是 `new_message`),后面的子步照样跳过。
- **界面上马上有回音**：`TaskRun.steer` 送进收件箱成功就把这句话标成「已收到，下一步调整当前任务」(`SteerState.Received`)；任务暂停/接管中显示「已收到，任务继续后处理」；交给模型时改成「已加入当前任务」；没赶上收尾、排到下一件时是「当前任务已结束，已排到下一件」。对话页和悬浮胶囊的对话卡片都在这句话下面写这行小字(`steerLabel`)。
- **撤回与编辑插话**:默认仍直接插给当前任务。
  对话页长按尚未交给模型的消息,可以撤回或取回编辑;`RunInbox.withdrawSteer` 与 `takeSteers`、收尾共用一把锁,已交给模型或已收尾时返回失败。
  成功后标为 `SteerState.Withdrawn`,对话页和胶囊不再显示,也不计入已加入的插话。
  任务尚未交给服务时从 `ChatViewModel.held` 撤回。
  编辑恢复正文与引用,输入框已有草稿、引用或附件时不提供编辑;悬浮胶囊带着屏幕、浏览器页带着页面说明插的话不提供编辑(`editableSteer`):取回来时输入框开头是屏幕标记或几行页面说明原文,删掉就丢了屏幕和页面,改坏就认不出页面。
  电脑追加的插话(`SteerNote.remote`)也显示在对话里,但不提供撤回和编辑,收件箱也拒绝撤回(编辑会把只归当前任务的话变成手机插话、可能转成下一件事;撤不撤由电脑定);`remoteSteers` 把 `Withdrawn` 按 `not_applied` 报,不多出对外状态。
- **没来得及处理的插话**:运行结束时还没消费的插话,如果用户没按停止,就成为这个对话的下一件;按了停止的丢掉(`TaskRun.handoffUnconsumed` 只管收尾时未消费的)。运行已关闭后才到的插话,由 `TaskRun.steer` 收不进收件箱时排成下一件,或 `TaskService.begin` 发现任务已收尾时排成下一件。
- **排队（`FollowUpQueue`，`app/task/FollowUpQueue.kt`）**：用户明确选「排队」的话和没赶上收尾的引导都进同一个按对话分开的 FIFO，落盘在 `files/followups-v1.json`（临时文件 + 落盘 + 原子改名；坏文件挪到 `.corrupt-时间戳`）。
  所有增删都先写盘再发布内存状态，写失败不出现「已排队」的界面状态；主对话先等服务空下来的那段也只落盘、不提前开始。
  附件先复制进对话工作区，再把其中的路径随原话入队；胶囊截图也先保存。
  服务用 `TaskCenter.tryStart(..., followUp)` 在同一个锁里决定开始还是放回队列；`onRunEnded` 只取**这个对话**的下一件，按 `claimNext` 一次一件；`cancelQueued` 之后也会取下一件，免得排在后面的项搁浅。
  容量队列里的项同样保留到真正 `markRunning` 才移除，容量排队时取消则同时移除。
  `claimed` 只在内存里：进程在取走和登记运行之间被杀，重启后这条仍是待处理；登记后运行记录里的 `followUpId` 负责去重和清账，不会重复执行。
  停止当前任务不取消明确排队的项；进程被杀或退出后队列文件保留，不在启动时自动开始，下次打开对话时 `ChatViewModel.openConversation/switchTo/refresh` 调 `TaskService.drainFollowUps`。
  界面用 `app.followUpQueue.changes` 显示输入框上方排队条；引导 fallback 由穿插话那行 `SteerState.Next` 表示，不重复显示。
- **停止**:Cancel 是控制信号,不在插话后面排队。`TaskRun.cancel` 同时取消子任务;接管中就结束接管;排队中的直接移出队列。
- **停止后的交代**:界面当场显示已停止,输入框空出来;随后补上几行交代当作这一轮的回答(做过什么、看到了什么、成批的事发出了几次和是哪些、哪些没做完),结局照旧是取消(评测、结果分类、学习都按取消算)。
  `TaskService` 收尾时先把运行编号登记进 `TaskCenterState.summarizing`(界面据此在「已停止」下面写「正在整理已做的事…」),记下「已取消」那一轮,再在进程级作用域里由 `TaskRun.stopSummary` 写,写好用 `ConversationStore.updateTurn` 改进那一轮,写好或写不成都拿掉登记;不挡着收尾、下一件事和再点停止。
  写法在 `StopSummary`(`core/agent/StopSummary.kt`):只读这次的运行记录(活动、那一步的用意、最近读到的两段、停下时写了一半的字,有上限,不带画面),请一次模型(轻量模型优先,出错换主模型,不给工具,总共 12 秒),没模型、出错、超时就按记录直接拼(`StopSummary.plain`)。
  对外动作(发送、提交)按活动上的 `outward`(`ActionExecutor` 照不可逆判定标上)数。
  什么也没做、也没写出字的只说已停止。
  下一轮的上文里写成「你中途停止了这次任务,停止前:…」(`Conversation.context`),「继续」知道从哪接着做。
  之前几轮读到的原文不进上文,要用时模型自己查(`history_read`,见「之前几轮的记录」)。

### 送达

结果、提问、通知经 `Outbox`(`core/run/Outbox.kt`)送出:先记下要发的,再发。状态 Pending → Attempting → Delivered / Failed / Uncertain;同一个送达编号只送一次;发到一半结果不明的标为 Uncertain,不自动重发。记录在 `outbox-v3.json`(`app/task/FileOutboxStore.kt`)。

渠道任务只发一次受理确认,不转发运行阶段或步数。任务持久化登记后,以 `accepted:<运行编号>` 的 `Notice` 进入 `Outbox`,发送不阻塞任务执行;同一渠道消息编号的重投不建任务也不再确认,不同编号即使文字相同也分别登记,并在同一对话里按先后顺序执行。提问、确认与接管仍只走 `ChannelInteraction`。结果链路另记主循环完成到送出、Outbox 加发送、微信 HTTP 各段毫秒数,不记消息内容。

本机渠道是 `LocalChannel`(`app/task/LocalChannel.kt`):本机界面加系统通知。
`WechatChannel`(`app/wechat/`)是第二渠道:单账号、本人私聊文字和图片,凭证加密保存在本机,独立前台服务长轮询,不建中继服务器,也不另建任务状态机。
入站消息先写待处理账本再推进同步游标,`TaskCenter` 按渠道消息编号持久化去重后才确认;进程重启会先补交未登记消息。
任务记录保存来源 `ChannelPeer`,提问、结果与 `RunRecovery` 都按来源路由。
渠道接口 `Channel`、`ChannelGateway`(主人身份、提问编号对应、按钮确认只在有按钮的渠道上收,`Channel.confirms`;文字回「1」在哪个渠道都算同意,只认绑定的机主)在 `core/run/`;微信 `confirms=false`,拨号、重置清空在私聊里回「1」确认,付款确认与手机接管仍走手机。

`TelegramChannel`(`app/telegram/`,协议客户端在 `core/cap/telegram/`)是同样形态的第三渠道:用户自建的 Telegram Bot,默认只收绑定主人的私聊文字和图片,群聊开关打开后也收群里 @ 它的消息(见下文「群聊 @」);bot token 加密保存在本机,配对时用户在 Telegram 里给 bot 发一次性 `/start` 配对码;独立前台服务长轮询 `getUpdates`,同样走 `ChannelGateway`、`TaskCenter` 去重和 `Outbox`,`confirms=false`。
token 被拒(401/404,`isRevokedToken`)时和微信凭证失效一样关掉接收、状态改回「需要重新绑定」、停掉保活服务,不无限重试。

`DiscordChannel`(`app/discord/`,协议客户端在 `core/cap/discord/`)是第四渠道,形态同 Telegram:用户自建的 Discord Bot,默认只收绑定主人在私信里发的文字和图片,服务器频道里 @ 它的消息要群聊开关打开才收(见下文「群聊 @」);配对时用户在私信里给 bot 发一次性 `!pair` 配对码。
它不轮询,而是连 Gateway WebSocket,默认只申请 `DIRECT_MESSAGES` intent:私信正文不受 Message Content 特权 intent 限制,用户不必去开发者后台打开它;群聊开关打开后连网关时再加申请服务器消息的 intent(DiscordGateway 的 INTENT_GUILD_MESSAGES)。
服务端要求重连或会话结束时带续接信息重连(配对等待也一样,不会因会话结束卡住);token 被拒(REST 401、Gateway 4004)同 Telegram 处理。
每次连上后补收离线期间漏掉的主人私信(`DiscordChannel.catchUp`):从收过的消息里编号最大的那条之后取私信历史(`after=`),一次最多 100 条、从紧挨着那条之后开始给(数组从新到旧),给满一页时用这一页最新那条接着 `after=` 往后翻,取完按从旧到新走和实时消息同一个 `handleIncoming`,按消息编号去重;刚配对还没收过消息时不补。
REST 和长连接都经 `NetProxy` 走用户的代理设置。

`SlackChannel`(`app/slack/`,协议客户端在 `core/cap/slack/`)是第五渠道,形态同 Discord:用户按应用里给的清单自建 Slack 应用,默认只收绑定主人在和应用的私信里发的文字和图片,频道里 @ 它的消息(`app_mention`)要群聊开关打开才收(见下文「群聊 @」);配对同样是在私信里发一次性 `!pair` 配对码(配对码和指令各渠道共用 `core/run/ChannelPairing.kt`)。
它走 Socket Mode(应用级 token 调 `apps.connections.open` 拿 WebSocket 地址),不需要公网服务器;清单申请的权限是私信用得到的(`im:history` 收私信、`chat:write` 回消息、`files:read`/`files:write` 收发图片)加上频道里收 @ 的 `app_mentions:read`,订阅 `message.im` 和 `app_mention`,并打开 App Home 的 Messages 标签让用户能私信应用。
每次连上后的第一轮收件先补收离线期间的主人私信(`SlackChannel.catchUp`):从收过的最大顶层 ts 之后取 `conversations.history`(`oldest=`),一次最多 100 条、从新到旧,还有更多(`has_more`)时把这一页最旧那条的 ts 当 `latest` 接着往前翻;对这批顶层消息(含机器人追问)里已有回复的消息列,以及当前未结束追问或最近活跃私信所在的消息列,再用 `conversations.replies`(`im:history`,单次上限 16 个消息列,跨页走 `next_cursor`)按列游标补齐回复,与顶层私信合并按 ts 去重并从旧到新走和实时事件同一个 `stageIncoming`。
Slack 下发 `disconnect` 或正常关闭时马上重连(配对等待也一样);token 被拒(`invalid_auth`、`token_revoked` 等)同 Discord 处理;Socket Mode 被关显示为连接失败并提示去打开,打开后退避重试自己连上。
REST 和长连接都经 `NetProxy`。

**群聊 @**(`ChannelGroupPolicy.kt`,Telegram、Discord、Slack 共用;微信只收私聊):三个开关默认全关——允许服务器与群聊 @ 回复(`allowGroupMentions`,只认主人)、允许群里任何人 @ 使用(`allowAnyone`)、允许他人控制手机执行任务(`allowNonOwnerPhoneTasks`),上层关掉时下层跟着关。`ChannelGroups` 把开关按渠道落盘(`TelegramStore`、`DiscordStore`、`SlackStore` 各一份),判群里的这一方是不是主人、现在还收不收;`ChannelLinkRuntime.setGroupPolicy` 改开关,收不收群消息变了时重连一次(Discord 的网关意图、Slack 的 @ 事件是连上时定的)。`ChannelGroupMentions` 认出群里 @ Mika 的消息并去掉标记:Telegram 认用户名 @ 或者回复机器人的消息,Discord、Slack 认对机器人的 @ 标记;只 @ 一下、什么也没带的直接忽略。群里每个人各有一条对话(对话按「群 + 发言人」分开,见 ChannelPeer 的 group),别人 @ 时能不能用主人的手机和资料由 `allowsPhoneTasks` 决定,不能时那一轮只聊天。

**渠道共用层**(`app/channel/`):微信、Telegram、Discord、Slack 各自只写协议部分(怎么收、怎么发、怎么配对),下面这些写一份共用:`ChannelKeepAliveService` 是保活前台服务的基类(进不了前台或渠道没开时停下、返回 `START_NOT_STICKY`,统一通知小图标和通知频道),子类只给渠道 id、通知编号、关闭动作和通知文字;`channelTaskGateway` 是进任务系统的统一路由(新任务、回答提问、停止、暂停回复);`ChannelInbox` 是收件规则(任务在等回答时新消息带上提问编号、没引用回复的「停止」不带编号、收图期间提问换了只确认不当回答、图片收不下来只回一条 `Notice` 再确认而不起任务),待处理记录统一用 `PendingChannelMessage`;`ChannelLinkRuntime` 是四个渠道运行时的基类:接收开关、保活服务拉起与停止、监听循环、断线退避(`ChannelBackoff`,1 秒起翻倍,封顶 30 秒,连上即复位)、凭证被拒时关接收并改回「需要重新绑定」、`ChannelNetworkWatch` 在默认网络切换时重连,子类只写一次会话怎么连(`runSession`)和怎么判断凭证被拒;`ChannelImagePolicy`(`ChannelImages.kt`)是入站图片的统一规则:每条最多 10 张,每张不超过「附件大小上限」与协议上限中较小的一个,任何一张下不来或超限整条消息不收(回一条说明),消息本身没图而引用的消息有图时用引用里的图(微信、Telegram、Discord;Slack 的私信线程回复事件不带原消息的文件,做不到)。出站文字统一走 `core/run/ChannelText.kt`:`ChannelText.format` 按 `ChannelMarkup` 转格式(Discord 原样、Slack 转 mrkdwn、微信与 Telegram 转纯文本,代码块内容不动),`ChannelText.split` 按单条上限切分(依次找空行、换行、句末标点、空格,硬切不拆代理对;纯文本渠道在换行处切开时下一条保留行首缩进);四个渠道的发文字接口(`DiscordApi.sendMessage`、`SlackApi.postMessage`、`TelegramApi.sendMessage`、`WechatApi.sendText`)都调 `ChannelText.prepare`,微信分条时首条沿用投递编号、后续加序号。
共用层不含网络客户端:各渠道的协议客户端(`core/cap/<渠道>/`)各自直接用 OkHttp,只经 `NetProxy` 共用用户的代理设置。
四个渠道都用共用的 `ChannelConnectionState` 表示连接状态。

**发给主人**:`ChannelRuntime.ownerDeliveryPeer()` 是各渠道主动发给主人的目标(微信要有主人留下的 context token,Telegram 用主人私聊的线程,Discord、Slack 用私信频道)。`ownerTargets` 按 `ChannelActivity`(主人最近一次在哪个渠道发起任务或回答)排序,第一个是默认渠道。模型用的 `channel_send_owner`(旧名 `wechat_send_owner` 经 `LegacyNames` 认)走 `AndroidChannelOwnerPort`,可带 `channel` 指定渠道;定时提醒、通话总结经 `pushToOwnerChannel` 以 `Notice` 推过去,没绑定渠道时什么也不做,本机通知照旧。

**渠道登记**:app 里的远程渠道都登记在 `MikaApp.channels`(`RemoteChannels`,`app/channel/RemoteChannels.kt`),每个渠道的运行时实现 `ChannelRuntime`:收发接口 `channel`、保活服务 `service`、是否支持远程解锁 `remoteUnlock` 与逐次复核的 `canUnlock(peer)`、`ensureRunning`、`stop`。
任务服务和 `RunRecovery` 按渠道 id 找收发接口(`channelFor`),解锁判定问「这个渠道能不能解锁」(`unlockCheck`),启动时逐个拉起(`ensureRunning`),导入备份后关闭 Mika(`MikaRestart.closeForRestore`)时逐个停下并停服务(`stopAll`),都遍历登记表,不按渠道逐个写死。
渠道保活服务统一经 `startChannelService` 拉起:Android 12+ 后台拉起前台服务会抛异常,这里接住、交给渠道把状态改成失败。
新增一个渠道:实现 `ChannelRuntime` 并在 `MikaApp.channels` 加一行;另在设置页入口(`SettingsNavigation`/`SettingsScreen`/`SettingsSearchIndex`)、清单里的保活服务(继承 `ChannelKeepAliveService`)、备份列表里的加密凭证(`BackupEngine`)各加一行。
`ChannelRuntime` 另有 `sync`(保活服务启动时调,决定继续监听还是停下)和 `setEnabled`(接收开关)。

微信图片收发复用现有工作区附件和任务导出文件：入站图片整批下载、解密并导入后，附件路径与原话先记入 pending，再交任务；出站只发送本任务明确交给用户的图片(存进「下载」的,或放在对话里的)，每张图片与文字都有独立的 Outbox 记录。截图工具可用 `savePath` 保存到工作区，再经 `share_file` 交付。图片限额、失败与恢复语义、验证入口见 [微信图片收发](wechat-images.md)。

渠道任务能不能自动亮屏解锁不再按渠道单设开关,只看 设置 › 手机操作 的「亮屏和解锁」(`DeviceAccessSettings.enabled`,所有来源共用);旧版微信的独立授权文件 `unlock.json` 启动时删掉。
关闭接收时不能解锁;关闭接收先在内存里生效,落盘失败也立刻停止接收和解锁。
`canUnlock` 每次核对当前绑定、渠道、主人与私聊线程(Telegram、Discord、Slack 的 `canUnlock` 同理),群消息永远不解锁。
`taskUnlockAuthorization`(`app/task/TaskUnlockPolicy.kt`)为定时任务,以及「亮屏和解锁」开着时的界面任务、电脑任务(MCP)和本人渠道任务提供 `TaskGate` 解锁回调:渠道任务经登记表问来源渠道是否声明 `remoteUnlock`,声明了再由该渠道的 `canUnlock` 核对;其他来源、不支持解锁的渠道或开关关着时仍等手动解锁。
回调在实际解锁时动态复核开关和渠道授权,不会沿用已撤销的权限。
此开关不修改 `DeviceAccessSettings.enabled` 或锁屏凭据,仍须满足已有本机设备访问许可,也不改变 `RunOrigin.Channel` 及付款、接管规则。

### 进程重启后

- `RunRecovery`(`app/task/RunRecovery.kt`)是运行善后的单一入口,对象是「中断了、还没告知过用户」的运行。
  两个时机:进程重启后,`MikaApp.onCreate` 一起来就调 `recover`(`TaskService.onCreate` 也调,但进程里只有第一次生效,后到的什么都不做);任务服务被销毁而进程还在时,`TaskService.onDestroy` 标中断后当场调 `settleInterrupted`,不等下次启动(善后用 App 级作用域,服务没了也做完;启动时的扫描再接住当场没做完就被杀的)。
  标记在调用里同步做完(`RunStore.interruptUnfinished()` 把没结束的运行标为 Interrupted,此刻在跑的运行经 `live` 排除,还没开始执行的定时运行除外,见 §10),善后在后台做:回复已存但没送达的补送一次(注明是恢复的);送达状态不明的不重发,只提示「上次结果可能已送达」;没有回复的,发「运行中断,可在对话里重新发起」的系统通知,并往对话记一轮失败状态的记录「任务中断了,可以重新发起」(和其他失败结果同一套,界面上显示为未完成的一轮)。
  **「已告知」不另设字段,看送达账本**:有 `interrupted:<运行>`、`uncertain:<送达>`、`failed:<送达>` 任一条提示记录就不再处理;回复送达了的运行转为 Ended。
  所以重复调用、两个时机撞上都只告知一次。
  任务没了之后,它等用户时发的「需要你」通知(带「回复」「同意」「我来处理」等按钮)一并撤掉(`TaskService.clearStaleAttention`,两个时机:进程里第一次做运行善后时由 `RunRecovery.recover()` 调,App 启动、任务服务启动都经过它;任务服务销毁时):进程或任务服务没了就轮不到任务自己收尾,留着的话任务已经不在,按钮点了没有反应,会让人以为任务还在等自己;同一频道上的回锁提醒不撤。约定是这个频道上带按钮的通知都属于在等用户的运行,进程重启时一律当残留撤。
  **从不从中间续跑**:屏幕状态回不去。
- `TaskRecovery`(`app/task/TaskRecovery.kt`,App 启动时运行)恢复的是系统状态而不是运行:任务期间静音的 App 恢复声音,任务借用过的剪贴板还给用户,任务期间关掉的系统动画还原。
- **系统动画只还原、不再关**(`app/task/AnimationHold.kt`):系统动画整台手机共用,任务在后台屏上跑时用户还在用手机,所以任务不再把动画关掉。
  旧版本关动画前把窗口、过渡、动画时长三项原值写进了 `TaskRecovery` 的记录;这一侧还留着:用手机的任务收尾时(`releaseAnimations`)、下次开工或启动时的恢复按记录还原,还原完清掉记录。
  有 WRITE_SECURE_SETTINGS(内置助手授过)时在本进程里直接写,否则经助手跑 `settings` 命令;用户在这期间自己改过的不覆盖。
  记录还在时 Mika 自己的界面(`ui/theme/Theme.kt` 的 `animationsOff`)按记录里的原值决定要不要动效。
- 子任务记录在加载时把 Running 改为 Unknown,不重跑(`app/task/FileChildRunStore.kt`)。
- 定时任务窗口的处理见 §10。

## 3. 主循环

`AgentLoop`(`core/agent/AgentLoop.kt`)只做调度,具体判断各在一个类里:

| 类 | 做什么 |
|---|---|
| `ModelCaller` | 组请求、调模型、流式输出;压缩与补回、临时错误重试、上下文超长重试、大小模型分流 |
| `RetryPolicy` | 429、5xx、断网有限重试(最多 3 次,指数退避,每个任务总等待有上限) |
| `ToolDispatcher` | 按名找工具、持有证据账本、拼各能力的提示词段落 |
| `TurnPolicy` | 进度检查(仅有步数上限时)、空回复或被截断时提醒一次、工具调用漏成文字时退回一次、该跟进时提醒一次、回答换了语言时退回一次、最后一轮只给 `end_not_done`(仅有步数上限时) |
| `StopRules` | 什么时候结束:放弃、守卫叫停(按守卫码 `GuardCode` 穷尽对应:动作没有效果、回到同一界面或兜圈、反复读、失败太多、沙箱打转;同一动作重复本身不算停滞)、模型失败、步数用完(仅有步数上限时) |
| `BatchRunner` | `do_steps`:一次给 1–20 个已知动作,逐个执行、逐个核对;一步可带等待条件(`expect` 出现、`expect_gone` 消失、`expect_app` 前台 App 或页面地址、`wait_stable: true` 界面稳定,`timeout_s` 默认 8 秒、最多 20 秒),做完由代码读屏等到成立再做下一步,不再为「还在加载」问模型;弹框、别的包的窗口盖上来、换了 App 时提前停,结果里写 `wait`(`met`、`stopped`、`waited_ms`)。等待本身在 `core/screen/uistate/UntilWait.kt`,手机、网页共用,经端口的 `awaitChange`(无障碍事件 / 页面变动)醒来;等的时间在运行小结里算等待,不算操作 |
| `StuckAdvice` | 卡住时在工具结果里加建议;第二次卡住提示可以放弃 |
| `NoticePolicy` | 看完一个界面后决定要不要补给模型对应 App/网站的知识 |
| `GuideRecommender` | 开局的索引:按任务文字挑出最多 3 条 App/网站知识,另列出全部技能(内置的和在用、试用的个人技能),全文由模型用 `skill_read` 自己读 |
| `RouteReplay` | 「照着上次的做法做」(一直开,评测可关)时,在第一次调模型前回放匹配的成功路线(见 §9) |
| `UserExchange` | 追问、确认、接管这三种要用户参与的交互 |

步数上限不设:主任务的 `RunSpec.stepBudget` 不传(Mika 内部定的,设置里不放出来,以前存过的不再读)。
`TaskRun` 开工时读一次,放进 `RunSpec.stepBudget`,再作为 `AgentLoop` 的 `maxSteps`(评测的 `EvalHooks.maxSteps` 优先;都没有时是 `AgentLoop.UNLIMITED_STEPS`);中途改设置只管之后开工的任务,任务被打断后不会接着跑,也就不会换上新值。
有上限时:守卫按它分级(`OperationGuards(maxSteps)`,回到同一状态、兜圈、一直没有新状态这三种叫停的门槛按上限的一部分算,见 `GuardRules.lateStop`;不限制时这几级叫停不会到),走到一半和四分之三时提醒进度(上限不少于 10 步时),步数用完后再给最后一轮收尾(只给 `end_not_done`,记作第上限加一步),收尾也没答出就以 `FailKind.StepLimit` 结束。
开始事件记下这次的上限(`RunEvent.TaskStarted.stepLimit`,不限制不写,概要里也有),运行详情页据此显示「用了几步 / 上限」(收尾那一轮不算,不超过上限);不限制时不显示这一行。

设置现在管的范围(都经 `TaskRun.execute`):对话界面(含悬浮胶囊、浏览器页上问)、定时触发的任务、电脑经 CLI / MCP 交来的任务都按设置;定时的条件核查(只读的那一次检查)不受它管,一直不限制;子任务不看设置,步数由 `spawn_agent` 自己定(默认 15 步,模型可要到 40 步,`SpawnAgent`),也不算进父任务的步数。

### 结果判定

- **没有「完成」工具**:模型不带任何工具调用的回复就是回答;带工具调用时附带的文字当作过程说明显示。被插话打断时记下的那段字不是回答,只是让模型知道用户已经看到了什么(见「收件箱与插话」)。
- **`end_not_done`**(`core/general/OutcomeTools.kt`):做不成或只能做一部分时用它结束,`message` 写清已确认做了什么、卡在哪、现在界面上是什么;`subtype` 是 `blocked`、`login_incomplete`、`captcha_incomplete`、`route_failed`、`device_unavailable`、`interaction_failed` 之一。
  说明里写明办成了的事不用它收尾、直接用文字回答。
  刚有一次调用把改动落定在用户的数据里(`ToolExecution.committed`,由工具在成功的结果上自己声明:存好小应用、小应用记进或撤销成了一批、存或改了记忆、建或改了计划、改了 Mika 的设置)、之后还没有调用失败过就调它的,多半是拿它当收尾(真机上 「任务已完成，无需结束失败。」)
  :第一次不结束,提醒一次(`loop.end_not_done_after_change`,运行记录里一条 end_not_done_questioned 状态),再调才按没办成结束;反问用掉的若是最后一步,收尾那一轮照常(文字回答就按办成,再调 end_not_done 就按没办成)。
  跑成了不等于改成了:命令退出码 0、派出子任务、外部工具调用成功、屏幕上的点按成功都不算。
- **失败码**(`core/agent/FailureCode.kt`):程序生成的任务失败、停止原因是结构化的码加参数(`FailureCode`,如步数用完、模型鉴权失败、额度用完、网络不通),不是写死的一句话。
  界面按码取当前语言的文案(`app/task/TaskFailureCopy.kt`);core 不替界面选语言,`FailureTexts` 是界面装进来的翻译,没装(命令行评测、单测)时用中文兜底。
  参数里的服务端原话、模型名、服务商名原样带着,不翻译。
- **交回答之前**:空回复或被截断提醒一次;有的推理服务偶尔没把模型的工具调用解析出来,调用原样成了正文(`LeakedToolCall`,`core/agent/LeakedToolCall.kt`:常见的调用标记后面跟着 Mika 的工具名),这不是回答:退回一次让模型经工具接口重新调用,运行记录里记 `tool_call_as_text`;紧接着又漏就以模型出错结束(`StopRules.toolCallAsText`),不把原样的标记交给用户,正常调过工具后重新算;用户刚回答了什么而 Agent 什么也没做,提醒一次;最后一次改变界面的动作没读回结果,提醒一次。
  回答的正文明显不是用户最近那句话的语言(`ReplyLanguage` 按字母所属的文字数,汉字按字、其余按词,引号括号里的原文和只列名字的行不算;用户那句只算他这次打的字,带的屏幕、浏览器页的页面说明、引的那一段、附件行和插话标记不算(`UserWords.typed`);开局只发了屏幕、只选了字或只带了附件时不查,插话只发了屏幕或只选了字时按上一句),退回一次让模型整段改写成用户的语言,改写后还不对照样交出。
- **来源由系统生成**:`AnswerSources`(`core/safety/verify/AnswerSources.kt`)从证据账本 `EvidenceLedger` 里挑出支持回答的观察(最多 6 条),作为回答下面的「来源」;不由模型自己写。
- **后台结果分类**:回答送达后,`TaskRun.settleOutcome` 在后台用 `OutcomeJudge`(`core/agent/OutcomeJudge.kt`,优先用轻量模型,30 秒超时)把这次运行分成 `RunOutcome` 的 Done / Partial / NotPossible / Unknown。
  它不改回答,结果写进运行记录和对话记录;定时任务据此标记这一次是否失败。
  学习与回放只认 Done:准入只有一处判断 `LearnGate.done`(`core/agent/LearnGate.kt`):交出了回答、判下来是 Done、没有退回一次后仍没对上的值;核查跑过的还要核实通过(跑过没通过照样挡住,没跑不挡)。
  个人技能和 App 知识的起草、试用转正式、经验路线的记录和成功计数都只问它(见 §9、§11);记不记路线由 `LearnGate.shouldSaveRoute` 一处判断(开着路线、办成、有运行编号、目标不带用户屏幕)。
- **独立核查**:`Grounding`(回答里的数字、编号、引文在读过的内容里有没有,算式对不对)和 `Verifier`(独立的核查模型)都在 `core/safety/verify/`,由 `reviewFinalAnswer` 开关控制。产品目前关着(`app/task/RunAgentStage.kt` 和 `app/task/RunToolStage.kt` 里 `reviewFinalAnswer = false`),所以回答都记为「未核实」,见 roadmap「已知问题」;学习看的是结局判定,不受它影响。
- **模型给的名字一律过 `ModelName`**(`core/model/ModelName.kt`):对话标题、前台派出去的事的名字都是模型起的,统一收:取第一行、去掉引号前缀和结尾标点,超过上限(标题中日韩文 16 字、其余 40;任务名 24 / 60)就不收,绝不截一段凑数。模型有时不起名字而是回答、解释或拒绝那句话(「抱歉，我无法……」),截下来的半句回答会一直挂在列表和卡片上。不收时各自退回:起标题换下一个模型、都不行就不记(界面用第一句话);任务名退回用户的原话。新加由模型起名字的地方照这条走。
- **一件事的名字只有一份**:派单时定下的名字记成那件事对话的标题(`DeskTaskPort.named`),卡片、汇报、重开对话后接回都用它,不在别处另起或从目标里截。模型起的标题和用户改的名字分开记(`ConversationStore.titleByModel`),以后要整理模型起的标题时不碰用户改的。

## 4. 唯一执行入口与工具

- **唯一入口**:所有改变外部世界的动作都经 `ActionExecutor`(`core/action/ActionExecutor.kt`)。`ToolDispatcher.execute` 要一个 `ActionPass`(`core/tool/ActionPass.kt`),它的构造函数是 internal,只有 `ActionExecutor` 能造,从编译层面杜绝绕过;只读调用走 `executeRead`,不是只读的会被拒绝。执行顺序固定:守卫已叫停就不做 → 锁屏检查 → 不可逆动作检查与同意 → 执行 → 动作后核对 → 记录。
- **对外动作之间的间隔**(`core/action/OutwardPacing.kt` 纯逻辑,`ActionExecutor` 照它等):不可逆判定认出的发送、提交(含一点就联系别人、投申请的按钮,如「立即沟通」「打招呼」「投递」「Say hi」「Easy Apply」)在同一网站(按可注册域名)或 App(按包名)里连着做时,只在操作节奏选了比「快」慢的档位(标准、像人,含按应用覆盖;网站跟随全局档位)的地方隔开(`AppPacePlan.outwardPacing`),默认「快」两次之间不另等;隔开时第一次不等,之后和上一次至少隔 8–20 秒随机的一段,最近 30 分钟里做得越多上下限各加 0.5 / 1 秒,至多 30 秒;从上一次做完算起,中间读页面、想下一步的时间算在内,换不换页都算(换页的停留另由网页的节奏管)。
  手机、网页同一个判定、同一套间隔;自主执行时判定照样跑来认对外动作(按模型手里那一屏,不另读屏),只是不拦。
  等在判定之后、动作开始之前,任务还能取消;等了多久记进这次调用的 `waitMs`,不算进操作用时。
  只由 App 的任务装上(`AgentLoop(outwardPacing = …)`),核心测试默认不等。
- **这一步谁发起**:`Origin`(`core/action/Origin.kt`)= Model / Batch / Script / Replay / McpTool,各有策略(能否用用户的同意放行付款、找不到目标时做不做、读的计数是否单独算等)。复合工具(一次多步、沙箱里的 `mika phone`、网页脚本)内部的每个动作经 `SubActions`(`core/tool/SubActions.kt`)回到同一个入口,和单步工具同一条执行、记录路径。
- **工具声明**:每个工具一个类,实现 `AgentTool`(`core/tool/AgentTool.kt`),声明自己的动词、风险(Read / Write / External)、所属能力、能否进一次多步、能否进经验路线、并发方式等;代码按这些属性办事,不写死工具名。`ToolRegistry` 按任务筛出可用工具,一个任务内工具定义冻结不变。
- **工具分两层,用到才展开**(`core/tool/ToolGroups.kt`、`ToolDispatcher.offeredNow`):一直都在的是通用工具(问用户、没办成就结束、等待、知识与技能、记忆、定时、子任务……)和不收的能力(MCP);手机、网页、沙箱各是一组(`Capability.folds`),开局只给入口工具(`AgentTool.entry`),用 `prompts/entries/<工具名>.md` 的短说明:`phone_launch_app`、`web_navigate`、`run_command` 调用后展开它那一组(`Entry.Opens`),`phone_list_apps`、`web_read_page`(读一个网址的正文)单用就够,不展开(`Entry.Alone`)。
  不靠屏幕也能用的工具(`offScreen`)在组收着时也得让模型知道有它:要么自己是入口(如手机安卓 shell 的 `phone_system_command`,不然模型会拿沙箱的 `run_command` 去跑 `pm`、`settings`),要么在同组入口的短说明里点名(`ToolGroupsTest.offScreenToolsAreNamedWhileTheirGroupIsFolded` 钉着)。
  接管、报障碍、回看画面、一次多步只在有屏的组展开后才给(`AgentTool.withScreens`,算作 `screens` 一组)。
  展开后下一次请求起给整组全文,入口换回全文,能力那一段说明(`capabilities/<能力>.md`)也拼进系统提示词,本任务里一直留着;结果里的 `moreTools` 说一句。
  模型凭记忆调了收着的工具照常执行,同样展开它那一组(参数不对也展开,下一次看得到全文再改)。
  顺序固定:一直都在的 → `screens` → 手机 → 网页 → 沙箱,展开一组只改从它那一组起的部分,请求前缀因展开最多失效一次。
  开局预先展开:上一轮真的用过的组(`Turn.groups`,`AgentLoop.usedGroups` 记下、会话文件里存着;单用就够的入口不算用过),和能力按这次的话认定一定用得上的(带着工作区里的文件时的沙箱,`Capability.preload`)。
  只读的任务里跑命令不给,沙箱一组没有入口,就一开始展开。
  子任务、定时触发和别的来源都一样。
  运行记录里展开记 `tools_opened`、预先展开记 `tools_preloaded`;`PromptVersion` 按每组都展开的样子算,同一版提示词不因这次展开了哪几组而不同。
- **审批**:`ApprovalPolicy`(`core/action/Approval.kt`)只问三种动作:花钱的那一步(`Risk.payment`:不可逆判定认出的付款、下单,或屏上有带币种(¥、元、$)的应付金额时命中判定的不归类动作,见 `RiskJudge`、`ClassifiedRisk`;「真付钱才算付款」是规则:撤销、收尾一类的词(取消订单、确认收货、退款)和发送、提交、删除一样不算付款,免费的预约、报名按提交算,屏上有应付金额才算下单;繁体界面的字先换成简体,按同一套词表判,`core/screen/uistate/Hant.kt`),以及工具自己声明要问的(`Risk.ask`:拨号、卸载 App、清 App 数据、小应用清数据)。
  别的一律直接做:发送、发短信、发帖、提交、删除(含删一条短信、通话记录、联系人、日程)、接听挂断电话、存视频、联系别人、改账号或安全设置、往密码框里打字、看图找到却看不出是什么的点、读不出目标的点击,都不问。
  花钱的一步只有手机上发起、用户在场时问(`Ask`),别的来源一律拒绝(`approval_unavailable`)。工具声明要问的,机主自己的任务都问:手机上发起的在手机上问;渠道私聊里交来的在那个私聊里问(`ChannelInteraction` 发出 `Delivery.Ask.Kind.Confirm`,机主回「1」同意、回别的不同意,`ChannelGateway` + `ChannelCommands.isApproval`;没回复按原来的等待和超时算不同意);定时触发的问机主最近用过的绑定渠道(`TaskRun.askPeer`),没有可问的渠道就拒绝这一步(`approval_unavailable`)。群聊里起的、MCP、子任务遇到不可逆或要问的一步一律拒绝。
  同意放行之后第一个匹配的操作(`ConfirmationGate`:同一 App、同类动作、对象在屏上、申报的金额在屏上),中间滑一下、点别处、返回都不作废,用过一次就没了。
  付款本身(判定是 pay)不经同意,交给用户亲手付(`hand_to_user`,reason=payment)。
  审批结论都记进运行记录(`RunEvent.Approval`,对外的、花钱的和没放行的),核查据此知道任务做过对外的事。
  没有审批档位,也没有任务内、长期授权。
- **询问 / 自主**:全局一个开关,在设置 › 手机操作的「做事时」一组(「自主模式」,测试标签 `work-autonomous`;安卓 12 以下手机操作用不了时也显示,渠道和定时任务照样用),**默认开即自主**;值存在 `ApprovalStore` 的 JSON 里(`approvals.json` 的 `autonomous`,没存过、读不懂都按开)。
  `ApprovalControl`(`settings/ApprovalControl.kt`)在每个任务开工时给一份 `RunApproval`(自主与否取全局的),`RunToolStage`、`RunAgentStage` 据此装(子任务也一样):自主时 `confirmations = null`、`autonomous = true`,`ConfirmDecision.judge` 开头直接放行(只认出对外动作给间隔用),付款、拨号、重置清空都不问,认不准目标也不拦;这个提前返回排在「不对 Mika 自己动手」(`ownApp`)检查之前,所以这层保护在自主模式下不生效。
  换开关(`ApprovalControl.setAutonomous`)存下来管之后的任务,正在跑的任务都跟着换:开工时是询问的任务中途换成自主,下一步起不再拦(已经弹出的确认照常等回答);开工时是自主的任务中途换成询问,留给下一个任务(工具和提示词一个任务内不变)。
  不管开关一律按询问开工、也不跟开关变的(`ApprovalControl.start(alwaysAsk = true)`):电脑经 CLI / MCP 交来的任务(`OriginCapabilities.alwaysAsk`)、对话里有通知提醒(别人写的字,`TaskRun.noticeTainted`)的任务,以及评测里给了 `EvalHooks.autoDecideConfirmation` 的运行(在测确认关卡)。
  询问时每个任务装 `confirmations = ConfirmationGate()`,花钱的一步被拦成 `confirmation_required`,下单一类由模型调 `request_confirmation`(必须写出屏上的金额,写不出金额的申请直接退回、不交给用户),用户在对话页的卡片、悬浮胶囊的卡片或通知上回答(只同意这一次 / 不同意;工具声明要问、不花钱的(`Risk.taskWide`,含打电话、卸载、清数据;付款和只在付款时问的 `request_confirmation` 不给)另有「本次任务内都允许」(`ConfirmChoice.Task`):`ConfirmationGate` 记下这一类(`SameKind`:动作、App 或能力、对象,不含内容),本任务里同类的下一步 `ConfirmDecision` 直接放行(这时不另留一次性同意;拨号的对象是号码),任务开始和结束时随 `reset` 清掉),回答经 `TaskService` → `TaskRun.confirm` → `RunInbox` 交给循环。
  12-14 曾去掉这个开关、一律先问,12-20 恢复并改成默认开。
  询问模式下定时任务这类无人在场的运行遇到花钱的一步不暂停等人:执行入口直接拒绝(`approval_unavailable`);遇到拨号、重置清空在机主的绑定渠道里问,没有渠道才拒绝;模型照实说没做成哪一步,别的照常做完,结果照常通知。电脑经 CLI / MCP 交来的任务,付款这一步永远不做(见「电脑连接」一节);子任务只读,花钱的一步一律拒绝。
- **小应用**(`core/miniapp/MiniAppTools.kt`,除条件检查外的任务都装):`miniapp` 一组收着时只给入口 `miniapp_open`(列出用户的小应用),用到时展开 `miniapp_query`(只读 SQL)、`miniapp_run`(按清单里的动作写)、`miniapp_undo`(撤销一批写入)、`miniapp_save`(新建、改小应用,存成新版本);绑定了小应用的对话、话里提到某个小应用的名字、数据来源排的运行开局就展开(`MiniAppCapability.preload`)。
  前台对话和它派活开的子对话算同一个对话:小应用绑在建它的子对话上,同一个前台对话里后来开的子对话(「改一改」后用户说的话)也按绑定的对话开局(`MiniApps.boundInDesk`)。
  前台自己不调小应用工具,但每句回复前的背景里有用户的小应用(每个一行名字和用处,`MiniAppIndex.desk`、`MiniApps.deskIndex`,300 token 以内;登记每次读,清单按版本记住、同一版不重读,`DeskApps`),用户的话是冲着某个小应用来的(要记、要查、要改)就直接派活、在 note 里写明是哪个,不反问记到哪。
  导入、目录来的小应用写的说明和数据包进带出处的不可信标记(§5)。
- **改名后的旧工具名**:`LegacyNames`(`core/tool/LegacyNames.kt`)把旧名对应到现在的工具,只用来读旧的路线、运行记录和个人技能;模型调用旧名时只提示新名,不替它执行。

## 5. 观察、动作、地方

- **观察**是核心消费的唯一单位:`Observation`(`core/screen/observation/Observation.kt`)带种类 `ObsKind`(Read / Output / Reply / UserSaid / Attachment / Fact)、出处(能力 id)、地方、标题、文字、画面、可信度、步数、时间和编号。证据账本、来源、核查、运行记录都读它。
- **不可信内容**(网页、子任务结果等)在构建观察时一次性包进 `<untrusted>…</untrusted>`(`core/screen/observation/Untrusted.kt`);开头的标记可以带 `source` 写明出处(别人写的小应用的内容、通知原文这类),系统提示词里说明了这种写法。
- **地方** `Place`(同一文件):App、Site、Page、Command、File。知识按地方补给模型(§11)。
- **界面状态**(`core/screen/uistate/`):控件树、元素编号与过期检测、等界面稳定、动作效果(`ActionEffect`,每个改变界面的动作报回实际效果、输入读回核对;手机上点、手势看不出变化而这一屏的树读不出那一处——树不能用,或缺了一块而点不在任何元素上——种类照旧是 `no_effect`,另标 `treeBlind`,提示改说「看不出变化不等于没点上」,不说多半没点上;按种类做的事(连着没效果的提醒、多步提前停、统计)不变;动作之后的界面里新出现「到上限了」的短文字——次数已用完、已达上限、明天再来、操作过于频繁、limit reached 一类,提示条、弹窗、页面弹框的话,动作前就在屏上的不算(`LimitNotice`)——结果里写 `limitReached` 和停下的提示,一次多步停在这一步)。
  手机和网页共用这一套。
  分发器每次调用前后经 `SurfaceLayer` 让它做界面上的准备与收尾(动作前看一眼、比出效果、附上动作之后的界面),工具引擎本身不认识它(见 §1)。
  执行入口的不可逆判定与审批、回放按读屏判定时直接用它(`ActionTarget`、按描述找目标)。
- **可视化**(`core/screen/visual/`):画面帧编号、`view_past_screens` 回看、画面差异。画面只是让用户看到 Mika 在做什么、以及文字读不出时的补充观察;办事靠的是界面状态。

## 6. 能力模块

能力按 `RunSpec` 每个 Run 开局装配一次:通用工具一直都在,手机(phone)、网页(web)、Linux 沙箱(sandbox)各是一组,开局只给入口工具;另有看图、视频、子任务、之前几轮的记录,以及电脑连接(CLI 与 MCP;USB、局域网 / 私有网络、自托管远程网关三种连法)。详见 [capabilities.md](capabilities.md)。

## 7. 上下文与压缩

- **缓存分区**(`core/agent/ContextBuilder.kt`、`ContextCompressor.kt`):区 0 是系统提示词和工具定义,一个任务内只在展开一组工具时变(每组至多一次,只改从那一组起的部分),其余时候一字不变(步数用完的最后一轮只给放弃用的工具、判成讨论时的重问不给工具,这两种请求例外);区 1 是开局上下文,写一次不改(以前的对话、记忆与画像、任务原话、可用渠道、App/网站知识、知识与技能索引;除用户原话外都包在 `<context kind=… source=… trust=…>` 里);区 2 是历史,只追加;区 3 是本步的结果、画面和运行时状态(在哪个界面、第几步、当地时间、用户最近一句话里他自己打的字的开头,附在最后一条消息末尾)。
  主循环写给模型的文字(外壳的来源与可信度、运行时状态、提醒、确认与接管的说明、回放经过、工具结果、折叠摘要)一律是英文,和系统提示词、工具说明一致,免得模型跟着中文回答;给用户看的文字照旧按界面语言。
- **小应用索引**:用户有小应用时,开局上下文里多一段 `miniapps`(`ContextKind.MiniApps`,属任务层、参考级可信度、压缩时保留):每个小应用一行,写编号、名字、给 Mika 看的用法和各表行数(`MiniAppIndex`)。
- **只追加**:平时已发出的消息不改写,完整历史从不被修改;只有压缩时在副本上统一改写一次。
  `AnthropicModel` 回传助手消息时块的顺序照收到的,思考块不挪位置。
  Claude 5.1 起的模型还会校验回传的思考块:签名和产生它时的系统提示词、工具、前面的消息绑定,展开一组工具、压缩之后(还有步数用完的最后一轮、判成讨论时不给工具的那次重问)就对不上,部分账号和模型上直接回 400。
  被拒时 `AnthropicModel` 把这次带的思考块都去掉再发一次,同一个模型实例(每个任务一个,子任务共用)之后的请求也不再带它们(历史里照留),重发以后收到的照常回传。
  按线上字节查区 0 与只追加的是 `PrefixStabilityTest`(OpenAI 兼容接口)和 `PrefixStabilityAdaptersTest`(Responses、Anthropic、Gemini 和标缓存的兼容接口),跑同一个 30 步的假任务:区 0 只在展开时变,历史只在压缩时改写;后者还查回放的加密思考、思考签名与 thoughtSignature 每一步都带齐,Anthropic 一次请求的缓存标记不超过 4 个。
- **token 预算**:开局上下文、记忆、之前几轮、App/网站知识都按 token 计(`TokenEstimate` 粗估):总额 8,000,Task 4,000,Knowledge 5,000,单份正文 2,000;记忆全量 4,000、检索 800;之前几轮 2,500(只剩一轮还超长时原话和结局分别截);结局判定带的之前几轮 800。
  按 token 计后各语言占的上下文一样多:和原来按字数的额度比,英文能放的字多了约一倍,中文少了约三分之一;自带的 App/网站知识正文单份都在 2,000 以内。
  压缩时算「大结果」的线是 1,000 token(原来 4,000 字符对应的 token 数,英文和 JSON 结果的裁法不变)。
  工具和界面自己的上限(`maxChars`、`OutputClip`、网页读取与脚本结果、摘要字段、引用、技能文档等)仍按字符,没有改。
- **何时压缩**:一律按**整份请求**(系统提示词 + 工具定义 + 消息,和服务商报的输入 token 同一口径)比。
  整份请求的大小由 `UsageMeter` 算:有同一模型最近一条带真实用量的回复时,= 那次的输入 token(已含当时的提示词和工具定义)+ 这条回复的输出减去服务商单独报出的思考 token(`Usage.reasoningTokens`:兼容接口 `completion_tokens_details.reasoning_tokens`、Responses `output_tokens_details.reasoning_tokens`、Gemini `thoughtsTokenCount`;Anthropic 不单独报,按全部输出算)+ 之后消息的估算 + 固定开销自那次以来的变化;没有锚点(第一步、换了模型、刚压缩过)时消息和固定开销全量估算。
  固定开销只算这一次。
  估算一律乘同一个「真实 / 粗估」比值:有真实用量后平滑校准,之前用偏保守的 1.2。
  触发点只在 `ContextLimits.of` 一处算:可用 = 窗口 − 输出预留(回复上限 `OutputLimit.of`:模型资料写明的上限或默认 32K,封顶 64K,小窗口按窗口的四分之一);触发点 = 可用 − 余量(最多 13K,小窗口按可用的四分之一),不低于窗口的一半;一次压缩压到「可用的一半,且比触发点低一个余量」以下。
  例(模型资料没写回复上限时):32K 窗口触发点 18K,128K 为 83K,1M 为 955K。
  压缩后至少再长一个余量才再压(回差),但不越过可用窗口;所以固定开销很大、压不动的历史也不会每步都压,真到了可用窗口边上才每步压。
  设置里的窗口和绝对触发点按服务商与模型保存，经 `ProviderStore.modelFor` 装配。
  未指定的触发点由 `ContextLimits.of` 自动计算，手填值沿用同一范围。
  服务商报上下文超长时,改用更激进的档位重发一次。
  OpenAI 兼容、Responses、Anthropic 三种接口回 HTTP 400 且内容说超出了上下文的长度、大小、上限或窗口(「exceed」「longer than」「larger than」「greater than」「max」后面同一句里跟着 context length / size / limit / window 或 model length(带图请求超长时的说法),以及原来认的 `context_length`、「maximum context」和旧版本机服务的「context length of only」;只提到「context window」这类词不算,报错可能回显了请求里的话)都算报超长(`ModelHttp.contextTooLong`);OpenAI 兼容接口流式请求回 200、在事件流里给一帧这样的错误也算。
  Anthropic 另认 413 和「prompt is too long」,Gemini 用自己的规则。
  窗口留空时沿用所选模型的上下文长度。
- **怎么压**(不调模型):先缩短最近 12 轮之前的旧结果(旧的界面读取换成占位,网页、命令、文件内容超长才截),再把旧轮次折叠成「Earlier steps (compressed)」:每步一行动作和结局,下面跟着这一步模型说的话和读到的要点(工具结果里的文字摘录,编号、坐标这类定位字段不进),要点总量按上下文大小给预算,步数太多时只给最近折叠的那些步写;不够再逐档收紧。
  动作自带屏幕时,折叠边界前最近一次全量读屏不折,留下的差异多半接在它后面(之间的差异读取已在缩短那一步换成占位);留下的往返里没被缩短的屏幕自己看得懂(至少有一份,每份差异的基准 `base` 都在其中)时照常折,狠压缩时也照折。
  只缩短、不折叠的那一档照旧留着它。
- **永不裁剪**:用户说的话(任务原话、插话、回答)从不裁剪;追问、确认、接管那几轮不折叠。压缩后 `ContextRecovery` 把缺了的用户消息和开局上下文(以前的对话、记忆、知识、技能、渠道)补回原位。

## 8. 并行

不同对话的任务可以同时进行;操作 App 的任务各用一块虚拟屏,占一个手机座位(`app/task/PhoneSeats.kt`,登记处持有),只聊天、查网页、用沙箱的任务不占。
座位数由 `ParallelCapability.detect`(`app/task/ParallelCapability.kt`)按设备和 `ParallelCapability.DEFAULT_MAX`(Mika 内部定为 2,设置里不放出来)决定:安卓 14 以下或低内存设备只有 1 个。
任务第一次要接手机时取座位,一直留到任务收尾(等用户回答、等接手时不放);没座位时先等先得、不设超时,状态写「等「某对话」用完手机」,可取消、暂停。
真正独占的是同一个 App、主屏接管和剪贴板,由 `ResourceScheduler`(`app/task/ResourceScheduler.kt`)统一协调:同一个 App 同时只归一个任务,接管排队,剪贴板加锁,网页标签页有总预算。

**等别的任务放开 App**:打开一个正被另一个任务用着的 App 时,结果是 `app_in_use_by_other_task`,说明里告诉模型可以先做别的,或带上 `wait`(秒,1–180,`LaunchApp.MAX_WAIT_S`)再调一次 `phone_launch_app`。
要不要等、等多久由模型按任务定,没有设置开关。
带了 `wait` 又被占着时,工具经 `ScreenPort.awaitAppFree` 等:`AndroidScreen` 把「别的屏上没有它、占用登记里也没有别的任务占着」当作放开,交给 `ResourceScheduler.awaitApp`(经 `TaskCenter.awaitApp`)——它登记「谁在等哪个 App」,有任务放开 App(`releaseOwner`,任务结束时)当场叫醒等着的,别的屏上的 App 自己关掉没有通知,每秒再看一眼;放开了就再开一次,到时限仍被占着返回 `app_wait_timed_out`。
开始等之前顺着「占着这个 App 的任务在等谁手里的 App」一路找,绕回自己就是互相等(两个、三个任务成圈都一样),当场不等、返回 `app_wait_would_deadlock`(查与登记在同一把锁里,两个任务同时开始等时后来的那个看得见先来的;先来的照样等着,后来的不等、做完收尾放掉手里的 App,先来的就等到了)。
等的这段时间任务仍是 `Running`,进展是 `RunProgress.WaitingForApp`(对话页、通知、胶囊都写「等另一个任务用完某 App」),不是暂停,也不算「要你处理」;等完放回原来那句。
这和等手机座位是两层:座位满了,任务在第一次碰手机前停在「等「对话」用完手机」,拿到座位才开始操作手机;这里是已经占着座位在跑的任务中途等一个 App。

## 9. 经验回放

成功路线可记录下来,同类任务直接回放、每步轻量核对、不调模型,对不上就交还模型(`core/learn/replay/`,回放的动作以 `Origin.Replay` 经唯一入口执行)。
运行参数 `RunSpec.replay` 为 false 时这次不回放、一开始就交给模型:产品路径一律回放,只有评测强制网页渠道的题由评测跑器经 `EvalHooks.skipReplay` 关掉(路线只记手机上的做法);目标里怎么说不影响。
同一步连续两次对不上,路线自动停用(`RouteReplay.ROUTE_MISSES_TO_DISABLE`);路线由 Mika 自己记、自己用、自己停用,界面上不列、不提示,之后换条路径办成,新路线按模板顶掉停用的那条(`RouteStore.putReplacing`)。只有路线本身对不上才计数(动作前的页面与记录不符、找不到目标、动作后没有出现预期的变化);
因为环境原因那一步没执行或没能判断的不算(用户正在用这个 App、别的任务占着它、用户中途接管、读不到屏、动作前那一页还在变,见 `ReplayOutcome.Diverged.blocked`),单独计数:同一步连续 `RouteReplay.ROUTE_BLOCKED_TO_DISABLE` 次也停用,一直在动的页面、一直读不到屏的路线不再每次白跑。
读屏时页面还在变、核对又没对上,先等它稳定(`ToolDispatcher.settle`)重读一次再核对。
路线只从办成的运行里记录(`LearnGate`,`TaskRun.settleOutcome` 判过结局后从落盘的运行事件里取,`RouteRecorder` 只管路线本身记不记得下);回放走完、这次又算办成的,路线成功计数加一(`RouteReplay.noteResult`)。
「照着上次的做法做」已转正、一直开:开发者选项里不再有开关,以前关掉过的由 `FeatureFlags` 升级一次打开(`speed_defaults_applied_v6`);只有评测经 `FeatureFlags.setSpeed` 临时关掉做对比。

## 10. 定时与条件触发

- **工具**:`schedule_task`(`core/general/ScheduleTask.kt`),`op` = create(默认)/ list / edit / pause / resume / delete / run_now / reschedule。
  create 一次性计划的 `at` 已过时不存下(固定间隔的照收,过去的 `at` 等于从现在开始),reschedule 的 `at` 已过时不改,都报 `time_not_future`(手动编辑和外部广播同样拒绝);按当地钟点重复的计划,`at` 只作为最早时间。
  edit 复用 PlanDraft/editedTrigger 校验，缺省字段保留，空字符串/空列表或0用于显式清空；宿主在同一锁内复核对话归属，保留计划ID和执行账本，返回接下来三次时间。
  在对话界面和消息渠道发起的运行里提供。渠道里建的计划记下来源 `channelPeer`(放在 `.conditions` sidecar):到点的办事任务带着它启动,结果、提问发回那个渠道(不回「已收到」);提醒也优先推到那里;那时渠道已解绑或换了主人(`Channel.isAlive` 不认)就退回只在本机。条件检查那一轮不带渠道。
  恢复认领过(跑过或正在跑)的一次性计划时(`TriggerEngine.setEnabled`)不改,报 `already_ran`(计划页对这种计划也不给开关),要再跑用 reschedule 或 run_now。改计划和开 / 关分开:开关只由 pause / resume 拨,edit 不认 `enabled`(只给 create 用,建一个暂停的计划)。改时间的两条路对两种「关着」一样:跑完被认领时自动关掉的一次性计划(这次时段已记过账,`slotTaken`)改时间后重新打开(reschedule 用 `rescheduledTo`,edit 由宿主套 `reopenedIfRanAndMoved`);用户暂停的计划改完仍是暂停,要再跑得另外 resume。edit、reschedule 的结果带 `enabled`;改完仍关着时带 `note`,写明是用户暂停的(对话里早先的回复可能还说它开着)、照实告诉用户并先问要不要打开;edit 带了和结果相反的 `enabled` 时也在 `note` 里说开关没动。list 里有关着的计划时同样带一句。
- **时间规则**(`TriggerDefinition`,`core/trigger/Triggers.kt`):一次性(`at`);固定间隔(`intervalMinutes`,错过多次合并成一次并记下错过几次);按当地时间每天或每周几(`repeatAt` 或多钟点 `repeatTimes` + `repeatZone` + `weekdays`),跨夏令时保持钟点不变。多钟点统一排序去重，预览和推进共用 nextCalendarAt；夏令时跳时让两个钟点落在同一瞬间时只执行一次。
- **三种做法**:固定提醒(`reminder`)到点直接送达,不调模型;办事任务到点作为无人在场的 Run 执行;带 `condition` 的先用只读的网页和沙箱检查条件,结果结构化为 `ConditionOutcome`(`core/trigger/ConditionOutcome.kt`),检查出错不算「不满足」。
  检查目标由 `conditionCheckGoal`(`core/trigger/ConditionCheck.kt`)生成:条件原文、比较基准、只输出 `{"met","value","evidence"}` 的要求;`value` 是下次拿来比的关键值(去掉格式字符、空白合成一个空格,至多 80 字);基准写进检查目标时按不可信内容套标记(`Untrusted`)。
  基准(`baselineValue`)是上次派发动作时的值,从没派发过时是第一次检查到的值。
  是否执行由 `afterCheck` 决定:`notifyWhen` 为 `ConditionNotify.BecomesMet`(默认)时只在条件从不满足变为满足时执行,`ConditionNotify.EachTimeMet` 时每次满足都执行;设了 `cooldownMs` 时,冷却从上次执行动作那次检查的计划时间算起(检查跑得快慢不影响),冷却期内想执行的这次跳过、不补跑(`lastConditionMet` 不动),冷却结束后的检查满足照样执行。
  跳过的时段记下原因 `condition_not_met`、`condition_unchanged` 或 `cooldown`。
  动作同步启动失败时 `revertFire` 把派发状态退回检查前;检查前已有基准时基准也退回,没有时留着这次记下的。
  动作已经登记或开始之后,无论成功、失败还是取消都保留这次派发基准,不自动重放同一变化。
  检查运行的目标是生成的检查指令;记进对话的那一轮(检查出错、排队时被取消、中断后的善后)和进度通知用用户写的条件原文(`StoredRun.userText`),不把检查指令记成用户的话。
  `whenIdle` 让它等到没有任务在跑时再做。
- **调度**(`app/task/TriggerRuntime.kt`):系统闹钟只是唤醒信号,`FileTriggerStore` 是真源。
  主计划文件保持旧 schema,新增的观测值、基准、通知方式、冷却和多钟点列表放在旁边的 `.conditions` sidecar;旧版本仍能读主计划（多钟点降级为首个钟点）,sidecar 损坏只丢掉扩展状态,不会清空整份计划。
  派发前先写好下次时间和这一次的窗口(编号 = 触发器 + 到期时间),同一窗口不会派发两次。
  发给任务服务之前再在运行账本留一条交接记录(`triggerHandoff`:排队、带这一次的时段编号),到点、立即执行、重启后重派、条件通过后的动作都经 `TriggerRuntime.startTrigger` 这一个出口;任务服务登记这次运行时在同一次写入里替下它(`RunStore.save` 的接手约定)。派发和登记之间进程被杀,账本里要么还是交接记录、要么已是新运行;交接记录或还在排队的新运行按排队重新派发,已开跑的标为结果不明。
  这一次的窗口已经记过账的计划不再认领,`rearm` 也不为它排闹钟(判断条件和认领时查账本的条件相同,见 `slotTaken`):按过期的到期时间排就是马上响,响了又认领不了,会一直空转。
  能用精确闹钟就用,没有权限时第一次会发通知引导用户去系统设置打开,`schedule_task` 的结果也告诉模型「可能不准时」;计划页显示提示。
  开机、改时间、改时区、精确闹钟权限变化时重新布置(`app/setup/BootRestoreReceiver.kt`),App 启动时也会。
  设备时区记在 `triggers` 里(`TriggerRuntime.syncTimeZone`):改时区时、App 启动时(关着时改了时区也补上;第一次只记下当前的)和记下的比,变了就把跟随旧设备时区的当地时间计划改到新时区重算(`TriggerEngine.rezone`),明确钉了别的时区的不动。
- **小应用数据来源**:定时、网页条件类的数据来源打开时排一条普通计划(`MiniAppFeeds`),`TriggerDefinition` 的 `miniappId`、`miniappFeed` 记下是哪个小应用的哪条数据来源;关掉数据来源、删除小应用、换了版本时按这两项撤掉或重排。通知类不排计划,由通知分发写进小应用。计划文件和小应用登记在同一份备份里,恢复后编号仍对得上。
- **结果回原对话**:到点的任务就在创建它的对话里运行,结果、提醒和失败说明都写回那个对话,通知点开就是它。
- **运行时长与连续失败**:定时任务不限运行时长(Mika 内部定的,设置里不放出来)。
  结果通知发出前按这个计划自己的时段记录往前数接连失败了几次(`failureStreakBefore`,送达过或结果不明就停,条件没满足而跳过的不算),连上这次到 3 次及以上时通知标题写明「已连续失败 N 次」,正文末尾提醒可以去定时任务页暂停或修改。
- **熄屏执行**:系统闹钟是 `setExactAndAllowWhileIdle`(没有精确闹钟授权时退回 `setAndAllowWhileIdle`,安卓 12 起这种闹钟可能起不了前台服务,起不了就按启动失败照实告知),闹钟广播 `goAsync` 期间系统撑着 CPU;派发方 `TaskService.startTrigger` 先拿 `TriggerHandoffWake`(进程一把 PARTIAL 锁,60 秒上限),服务处理完这次启动(开跑或排队)就放开。
  任务开跑当场拿自己那份 CPU 锁(`TaskService.cpuWake`,`SharedWakeLock` 分份;`KeepAwake(keepThroughEnd = true)` 按任务状态拿放:等你处理过了宽限就放开,终态后撑到结果送达、任务协程结束);工作流认领步骤到交给任务之间另持一份。
  留着的网页不持有 CPU 锁。
  亮屏只经解锁流程(内置助手的唤醒键)做,不给任何界面加 turnScreenOn/showWhenLocked。
- **进程中途被杀**:提醒还没记下的重新送达(按编号去重),已经存下、在等渠道回执的不按当前绑定的渠道重发,标为结果不明;那次还没登记(账本里只剩派发前的交接记录)或只是排着队、一次都没开始执行的任务不当成结果不明,也不提示用户去核实,按原来的时段重新派发,当它还在排队(进程重启和任务服务销毁两条路一样,都由 `RunStore.interruptUnfinished` 统一留下这种运行;派不出去时按「未能启动」交代,窗口记 Failed,不留在进行中);其他已认领的窗口标为结果不明,在原对话里说明并通知「Mika 不会自动重复操作」。
- **定时任务页**(`app/task/ui/PlansScreen.kt`):不分段,两张卡:开着的(含正在跑的)在上,关着的和跑完没成功的一次性任务在下(分法见 `planSection`),拨开关只在原地变、不跳走。每条三行:做什么;什么时候(`planRepeatText`:「每天 08:00」「每 30 分钟」「今天 19:00 · 一次」,时区和手机不同才写);上次结果(今天、明天直接写;跳过的分「还没到条件」「条件未变化」「冷却期内」,那次检查记下了值时一起显示)。不标来源、不另写「下次」。点一行升起操作面板:看对话、执行记录、立即执行、编辑、复制一份、删除；右上角可以直接新建。
  编辑器(`PlanEditorDialog`,草稿 `PlanDraft` 是唯一真源)不用打字:日期、钟点走选择器(`PlanTimePicker.kt`,12/24 小时制跟系统设置,上午/下午的写法和位置跟界面语言,钟点格式由 `PlanTimeFormat.timePattern` 从语言的短时间格式换算),每天/每周可加多个钟点,快捷时间从点下的那一刻算;时间下面一句写什么时候运行(几小时后);条件、运行时段(任意时间 / 自定义,自定义用钟点选择器、跟这条任务的时区;DeepSeek 半价时段不再给新任务选,以前设过的照旧显示和执行)、时区、空闲时再运行、允许直接拨打一个号码收在「更多选项」里,用过其中哪项打开时直接展开;编辑器里没有启用开关,新建和复制出来的都是开着的。时区选择(`PlanTimezonePicker.kt`)按界面语言显示城市名,本地化名字在后台建一次索引,可按城市、编号或偏移(「+8」「GMT+5:30」)搜。
  熄屏、锁屏时能不能干活是所有任务的事,设置在 设置 › 手机操作 的「熄屏和锁屏时」一组(`ScreenOffSetup.kt`):亮屏和解锁(所有来源共用的一个开关,和锁屏凭据合成一行,开着时凭据状态写在副标题、点这一行存或换;`DeviceAccessSection` 只画行,凭据编辑框开了 `SecureFlagPolicy.SecureOn`);锁屏时在虚拟屏上办(所有来源共用,默认开;开着时 `TaskGate` 的锁屏关不挡手机步骤,任务只在 Mika 的隐藏虚拟屏上读写,不唤醒也不物理解锁);电池、精确闹钟是系统权限,在 设置 › 权限(`PermissionsScreen`,状态读在 `SystemPermissions`)里开,这一组只在电池受限、闹钟没开时出一行提示,点了跳到权限页那一行;安卓 12 以下手机操作用不了,这一组照样显示。
  定时任务页底只在有要处理的项时出一行「熄屏时可能不准时 · N 项要处理」(精确闹钟没开、电池受限,以及「锁屏时在虚拟屏上办」关着时的解锁要补凭据或被停用;解锁判断与 `RunPhoneStage` 实际走的分流一致),点了经 `SettingsScreen` 的 `openPage` / `openFocus` 打开手机操作并亮出这一组。

## 11. 知识与技能

- **内置**(`core/src/main/resources/`):App 知识(`knowledge/apps/<id>/APP.md`)、网站知识(`knowledge/sites/<域名>/SITE.md`)、技能(`skills/<id>/SKILL.md`),一个目录一份,加一份就是加一个目录;现有哪些看这几个目录或构建生成的索引 `knowledge/index.json`,README 里的清单由 `./gradlew updateReadme` 从同一份索引生成。
  格式见 [`knowledge-format.md`](knowledge-format.md)。
  构建时 `KnowledgeIndex` 扫描头部、校验并生成索引,校验不过构建失败。
- **话里指的是哪个 App**(`core/learn/knowledge/AppCandidates.kt`,手机一侧 `app/cap/phone/SystemAppKinds.kt`):开局时从用户原话里找这台手机上可能指的已装 App,和「可用渠道」放在同一段交给模型,省掉先列出全部 App 的那一轮。
  两层共用一套「这段字算不算在说一个 App」的规矩:话里出现了某个已装 App 的完整显示名;或出现了某一类的说法(`AppKind`:计算器、备忘录、相机、闹钟……只记种类和人们怎么说它,不记任何厂商的包名),这一类的 App 由系统回答(标准 App 类别和能接这类动作的,`queryIntentActivities`),再加上显示名本身就是这一类说法的(说「备忘录」,手机上叫「笔记」)。
  长的名字优先(「微信读书」里的「微信」不算),紧跟在另一个 App 名字后面的不算(「小红书笔记」),英文要单词边界,「设置」「相机」这类泛的显示名不按名字算(「设置一个闹钟」)。
  一类多于 3 个就不给,App 知识已给过包名的不重复,系统查不了只按显示名找。
  只给候选、不打开也不替模型选;都对不上就不给,模型照旧自己列。
  给了哪些记成 `app_candidates` 状态事件。
- **自动补给**:开局按任务文字匹配;进入某个 App(读过它的界面)或某个网站(第一次成功打开或读取)时补上它的知识正文。每份只给一次,每个任务最多 3 份(`KnowledgeStore`、`NoticePolicy`)。
- **技能分两层给**(`GuideRecommender`、`ContextBuilder.start`):开局的索引里列出全部技能,不按任务文字挑——内置技能在前、个人技能在后,各按名字排,每份一行(id、显示名、描述;试用中的描述前标明还没验证过),停用的和待确认的草稿不列。
  索引在开局上下文里写一次,中途切换前台也不补、不改。
  索引有预算(`GuideRecommender.budget`:主模型上下文的约 2%,至少 4,000 字;不知道上下文时 8,000 字):描述先截到 200 字,超了按比例再截短(至少 60 字),还超就按「内置 → Mika 自己的个人技能 → 插件技能 → 导入的技能」的次序留,末尾写还有几份没列、用 `skill_search` 找;原文标了只能手动调用(`disable-model-invocation`)的导入技能不进索引,`skill_search` 照样查得到。
  用不用、用哪份由模型按描述判断,要用时用 `skill_read` 读全文;开头不再塞进任何技能的全文。
  读了个人技能记一次 `SkillUsed`(`how` = viewed;旧记录里的 injected 照样读,一样算用到),任务结局只记进这次照着做了的那份技能(`SkillFollow`):读完之后成功动过手,技能头部写了 App / 网站的(知识名、别名换成登记的包名、域名,App 和网站知识互相登记的一起算;认不出又不像包名、域名的按没写算,`GuideCatalog.skillPlaces`)还要读完之后进过其中一个(读屏记录,或调用结果里报的 `currentApp` / `currentSite`);只是读过的不记,照着做了的不止一份时分不清结果归谁,也不记(`RunLearning.recordOutcomes`)。
  要不要起草也只看照着做了的:只读过、没照着做、这次自己办成的照样起草。
- **查阅工具**(`core/general/LookupTools.kt`):`knowledge_search` / `knowledge_read` 查 App 与网站知识,`skill_search` / `skill_read` 查技能(内置的和个人的一起)。
- **按用户要求写技能**(`core/general/SkillSave.kt`,内置技能 `skills/skill-authoring`):用户在任务里要新建、导入或改写一份技能时,模型照内置的「写技能」技能写好整份文档,用 `skill_save` 存成个人技能。
  引文要出自用户本次说的话(页面、文件里的字不能让它写);和自学草稿过同一道校验(`SkillDrafter.validate`:名字、描述、五个小节、长度、工具名;用户亲口让存的不按密码、号码拦,自学草稿才查敏感内容);内置技能的名字不能占,和待确认草稿同名的不收;改已有的一份要带上 `skill_read` 返回的 version(原文指纹前 12 位,对不上说明中途被改过)。
  存下直接进试用、在技能页里标明「按你的要求写下」(`meta.json` 的 `source: user`),办成一次转正式;改名、删除留在设置里。
  这次存过技能的运行不再另起自学草稿(`Eligibility`)。
  用户本次说的话(`UserUtterances`)不再跟着记忆开关:只在内存里、每个任务开始清空,记忆关着时 memory_* 工具照样不提供、也不拿它提取记忆。
- **导入别处的技能**(`core/learn/skills/`:`SkillFetch`、`SkillDiscovery`、`SkillImporter`、`SkillDeps`、`SkillYaml`;`app/skills/SkillImportFlow.kt`、`app/skills/ui/SkillImportScreen.kt`):兼容 Agent Skills 标准(Claude、Codex 等用的 `SKILL.md` 目录),也认常见的非标准写法。
  - 来源:「技能 › 导入技能」里粘 GitHub 仓库(`owner/repo[@tag]`、仓库 / 目录 / 文件链接、raw 链接)、任意 https 链接(zip、tar.gz、`.skill`、单个 md)或全文,也能选文件、选文件夹;系统分享来的 SKILL.md、`.skill`、带 SKILL.md 的 zip 直接打开这一页;对话里用户给链接时模型用 `skill_import`。网络走 Mika 的代理设置(`SkillSources`)。GitHub 先问一次 API 拿 commit,再从 codeload 下整个仓库的 zip。
  - 找技能:目录里有 `SKILL.md` 的就是一份(`.claude-plugin/marketplace.json`、`plugin.json` 列的目录优先);没有 SKILL.md 的单个 md(Cursor 的 `.mdc`、`AGENTS.md`、`CLAUDE.md` 等)当成一份技能;头部 YAML 用 snakeyaml-engine 读,读不懂的按宽松规则修(`fixes` 记下修了什么,预览里能看到)。名字按标准规范化,和内置、已有的重名时改名;同一来源同一路径再导入算更新。
  - 存法:原样保存——SKILL.md 一字不改,附件(脚本、参考文件)全带上,`meta.json` 的 `origin` 记来源(种类、链接、ref、commit、路径、许可证、指纹、导入时的修正与提醒、本机改过没有)。这类技能也是个人技能,只是不过 `SkillDrafter.validate` 的五小节校验,也不起自学更新草稿。原文正好是 Mika 格式的照 Mika 技能对待。命中 `SensitiveFilter` 的只在预览里提醒,不拒收。
  - 加入:导入页点「加入试用」直接进试用;`skill_import` 也直接进试用(链接必须出自用户本次的话)。「让 Mika 改写」把原文交给对话,按「写技能」改成一份新的 Mika 技能。
  - 运行:导入技能的文件经 `SkillsSync.imported` 同步到沙箱 `/opt/mika/skills/imported/<名字>/`,另生成一份 `scripts/manifest.json`(`SkillDeps.manifest`:按扩展名和 shebang 定解释器,扫 Python import、`requirements.txt`、`package.json`、正文里提到的命令)。头一次跑它的脚本时补装缺的 `apk:` / `py:` / `npm:` 依赖(见 [`skill-scripts.md`](skill-scripts.md))。
  - 查更新、分享:从链接导入的能「查更新」(跟默认分支或导入时的标签,不钉 commit),列出改了的行和文件,点「更新」整份换掉,旧版归档,本机改过的先提醒会被覆盖。
    「分享」只有一项:原样导入的(带附件)导出标准目录 zip(`<名字>/SKILL.md` 加附件,`SkillImportFlow.exportZip`);
    Mika 格式的技能发全文(`SkillImport.shareable` 去掉 `source`、`learned_from`、`updates`)。
- **直接改已收下的技能**(`MemoryViewModel.editSkill`):点一份个人技能可以「编辑全文」,编辑框预填当前 SKILL.md,保存前过 `SkillDrafter.validate`,不过把原因留在框里;头部名字对齐目录名,来源、结果、状态都不动,旧版由 `PersonalSkills.update` 先归档,「恢复上一版」照常可用;恢复之后再点一次,回到恢复前的那份(`PersonalSkillFiles.revisions` 只列归档目录还在的版本)。
- **个人技能自学**(`core/learn/skills/`、`app/task/RunLearning.kt`):任务办成后(`LearnGate`,不要求跑过最终核查),按条件起草一份个人技能(动作够多、没有跳过的接管、用户没自己办完、没有不同意的确认、不是回放出来的,见 `Eligibility`);起草时把已有的个人技能(连同待确认的草稿)逐行列给模型,这次的事是其中哪一份的同一类事由模型在头部写 `updates: <名字>`,代码只核对确有这份:指向已收下的就作为它的更新起草(收下时覆盖它,带着原文指纹核对),指向待确认的草稿就换掉那份草稿,名字对不上的当作新的一份(新的一份不能占已有的名字);草稿起草好直接收下进试用(不等用户确认,出现在技能页「我的技能」里,结果卡片说一声),试用时办成转为正式,失败就停用;正式技能近 3 次里有 2 次不好也停用(`SkillOutcomes`,结局没判成的不算)。
  一直学,不给开关(`MemorySwitches`);访客模式和评测按次关掉。
- **教 Mika**(`core/learn/teach/`、`app/teach/`、[`teach-mika.md`](teach-mika.md)):对话「＋」和空闲胶囊都能进入。
  确认一句目标并点「开始示范」后,才从无障碍事件记下点击、长按、输入、滚动和窗口切换;连续的滚动和输入会合并。
  采集和暂停时屏幕上方有一条无障碍浮层(`TeachChip`,与悬浮胶囊同类窗口,不申请通知或悬浮窗权限),写着正在学习或已暂停,并能暂停或结束;加不上就不开始,中途消失或无障碍断开就停下并不再记录。
  通知只是附加提示。
  这和 `RunLearning` / `LearnGate` / 经验路线分开,不记 Mika 自己的界面,不保存整屏、全文或密码、验证码、支付内容。
  点「结束示范」后自动整理成技能(`TeachRuntime`,编排在 `core/learn/teach/TeachSummary.kt`),不再让用户逐步改:先由 `TeachRoute.fold` 确定性地折掉只因人在做才有的步骤(回桌面、找图标、点开 App 写成「启动 <App>」),再由 `TeachDraft` 写成技能——配了模型时用轻模型(没有就用主模型),发的是目标和步骤的脱敏摘要;没配模型时按本机规则整理。
  总结页显示整理好的技能和省掉了几步,用户点「收下这个技能」才启用,也可以「再整理一次」。
  整理期间丢弃或开始新的示范,晚到的结果不写。
  草稿 `source: demonstrated`,经 `TeachPublish.toPending` 进待确认,不走 `skill_save`。
  收下前不进技能目录;收下后仍是试用,读到时要求界面不符就停止套用,并写明还没有试跑成功。
  放弃、拒绝、删除或收下后删除本机轨迹。
  采集或暂停时不开始新任务;进程重启后不会自己接着采。
- **App 知识自学**(`core/learn/knowledge/AppKnowledgeLearning.kt`、`app/knowledge/AppKnowledgeFiles.kt`):同一个开关下,对话界面发起、在手机 App 里动过手的运行,每个动过手、有内置知识条目的 App 各判一次(没有条目的 App 没处附补充,不学)。
  值得学的有三种(`AppKnowledgeDrafter.kind`):办成了、这个 App 里生效的动作够数;办成了但磕绊(出错或界面没变的动作两次以上,或返回两次以上);没办成或只办成一部分(判下来 Partial / NotPossible,或放弃、步数用完),且在这个 App 里动过至少 3 步。
  取消的、跳过接管的、用户自己办完的、回放出来的不学。
  请一次模型(轻量模型优先;角色 `prompts/roles/app_knowledge.md`,请求的格式在 `app_knowledge_input.md`;已核实的补充遇上一次顺利办成不请),交给它这个 App 的内置说明、在用的补充、结局和精简动作清单(带出错码、界面变没变,不带屏幕原文和输入的字),要回补充改完以后的全文:只有「- 」开头的事实行,至多 12 条;没有值得补的回 NONE,什么也不出。
  请求里目标、回答或没办成的原因照原样给;交回的补充照原样收(数据只在手机上,不做脱敏),只有写了密码、验证码这类东西的整份不收(`SensitiveFilter`)。
  每个 App 至多一份待确认的修订,修订对着的不是现在注入的那份(另一份先收下了)就不收;在用的那份变了(收下、归档、试用改了阶段)之后,对着别的那份起草的待确认修订当场归档,收下过时的修订也只是把它归档,不会一直占着位置挡住这个 App 往后的草稿;收下后进试用,试用期间顶替它修订的那份(旧的不注入也不删),转正式才把旧的归档,被归档就换回旧的(`AppKnowledgeTrial.inUse`)。
  注入时附在 App 说明后面,试用中的标明还没被办成的任务用过(`feedback/loop.md` 的 `knowledge.learned_trial`,已核实的是 `knowledge.learned`)。
  用过试用稿的运行办成就转正式;从教训学来的连着两次不好才归档,别的一次不好就归档(`AppKnowledgeTrial`);和个人技能一样,模型出错、运行环境出问题、操作保护停下的运行不算好也不算不好(`SkillOutcomes.resultOf`)。
  起草好直接收下进试用(`RunLearning.draftApps`),不在界面上出现、结果卡片上也不提:转正和归档都按用过它的运行结果来。

## 12. 记忆与模型

- **思考强度**:服务商在模型列表里写明了档位(`supported_reasoning_levels` / `capabilities.reasoning.effort` / DeepSeek 的 `effort.supported_levels`)的模型都能选(OpenAI 兼容协议的列表没写 `none`、而预设里官方文档写了时补上 `none`,免得关不掉思考),四种协议各有自己的发法:`ResponsesModel` 发 `reasoning: {effort: ...}`;`OpenAiCompatModel` 发 `reasoning_effort`;`AnthropicModel` 发 `thinking: {type: adaptive, display: summarized}` 和 `output_config: {effort: ...}`(选 `none` 时发 `thinking: {type: disabled}`);`GeminiModel` 发 `generationConfig.thinkingConfig`(`thinkingLevel`,选 `none` 时用 `thinkingBudget: 0`,开启时 `includeThoughts: true`)。
  `ModelCatalog` 保留档位和顺序,随 `ListedModel.reasoningEfforts` 缓存;缺失与明确空列表区分。
  Anthropic 列表按 `capabilities.effort.<档位>.supported` 和 `capabilities.thinking.types.<方式>.supported` 逐项照填:接受 `adaptive` 时档位是标了支持的那几级(由浅到深),也接受 `disabled` 的前面加 `none`;不接受 `adaptive`(只能 `enabled` 按预算思考)或不分档位的为空列表;接受的思考方式另存 `ListedModel.thinkingTypes`,经 `ClientSetup.thinkingTypes` 交给 `AnthropicModel`,不接受的那种不发。
  Gemini 列表只有 `thinking` 一个布尔,不给档位。
  `ReasoningOptions` 优先用列表;没报告时 Responses 一族(含 ChatGPT、xAI 登录)和 OpenAI 兼容协议给档位(兼容协议先按预设里官方文档写明的档位,对不上预设的第三方网关给通用手动档位;都带提示、默认不发字段),Messages、generateContent 不猜(各模型认的档位和写法不同,猜错了每次请求都被拒)。
  实际走哪种协议由 `ProviderStore.adapterFor` 一处判断(订阅登录固定走这一家的接口,不跟列表里写的别的协议走),建模型和给档位共用。
  `ReasoningControl` 在模型页的「高级设置」里按用途选择,`RoleChoices.reasoningEfforts` 按用途保存到 `uses.<角色>.reasoningEffort`,同一模型不同用途可不同;「用主模型」继承主模型强度,更换该用途模型时清掉它的旧选择。
  默认不指定,旧配置不迁移出新默认;`ProviderStore.modelFor` 经 `ClientSetup` 传到适配器,只有明确选择才发。
  聊天输入框「＋」面板的「思考程度」给单个对话另选主模型档位,存在对话旁文件 `<id>.settings.json` 的 `effort`(`ConversationSettings.effort`,不选跟随全局),任务和前台建模型时经 `ConversationStore.runReasoningEffort` → `effectiveRoles(mainOverride, mainEffort)` 替换全局主模型档位(「用主模型」的用途跟着它),只影响下一次任务。
  回复上限按模型资料统一取值(`OutputLimit`;思考也算在 `max_tokens` 里);带工具调用的回合把思考块的签名连同收到它的地址存进 `Part.Thinking.opaque`(`SignedThinking`),只回传给同一个地址(`redacted_thinking` 同样回传),换了地址或关掉思考时不回传。
  服务端拒绝所选档位时照常报错,不悄悄降档;去掉不支持的 `include` 重试时仍保留强度。
  刷新列表后不再支持的已选档位保留并提示,可恢复默认。

- **记忆**(`core/learn/memory/`):三类 `MemoryKind`——事实、偏好、做法。
  三类都记下即用、可撤销(做法以前要用户批准,存成待批准的读进来按生效处理,见 `MemoryStore`);记忆页按这三类分组列出。
  只从用户自己说的话里记(`UserUtterances`,带着屏幕、浏览器页的页面说明、引的 Mika 的回答、附件时只收用户打的字,引的他自己说过的话也收,`UserWords.said`),不从屏幕和网页内容里记。用户亲口让记、内容又出自他自己的话的(`memory_save`、`memory_edit`、设置里手写、`profile_edit`、自动提取里引的是让它记的那句)照存,密码、号码也一样(`MemoryStore.add(userAsked = true)`);没开口让记的自动提取和 Mika 自己归纳的(`inferred`)才由 `SensitiveFilter` 挡密码、验证码、卡号、证件号。技能同理:用户亲口让存、自己写和改的不查(`SkillDrafter.validate(userAsked = true)`),自学和导入的草稿照查。
  按这些规矩不收的写入是对那一条的答复,结果里标 `counts_as_failure=false`,不计入操作连续失败。
  「让 Mika 自己归纳着记」(`MemoryStore.inferenceAllowed`,现在固定关,不给开关)打开时,用户本轮亲口让它记(认界面各语言里让它记的说法,见 `core/general/MemoryRequests.kt`)、引的又是让它记的那半句时,内容里带着用户没说过的具体值的也收,来源记成 `inferred`:开局注入、`memory_search` 的结果和记忆页都标明不是用户说的,交给核查时算工具查到的事实、不算用户给的事实。
  工具 `memory_save`、`memory_search`、`memory_edit`;保存的引文只认本次用户原话,唯一例外是上一轮用户明确确认了紧挨着的再上一轮助手建议或提问,且本轮要求保存时已讨论的内容;更新和删除不放宽到上一轮,必须用本轮明确请求和 `memory_search` 最近一次结果里的稳定编号;多候选时本轮引文还须包含该精确编号,未搜索、编号不在候选、编号重复或目标不清时不改,变更进现有结果卡并可撤销。
  任务结束后 `MemoryExtractor` 在后台从用户原话里提取(读过网页的运行不提取;还要求这次运行由对话界面发起、交出了回答,`RunLearning`)。
  开局注入记忆(`MemoryContext`):记忆总量在全量预算以内就一条不落全给(预算随主模型窗口走:窗口的 1/16,夹在 `FULL_MAX_TOKENS` 与 `FULL_CAP_TOKENS` 之间,见 `MemoryContext.fullBudget`;置顶在前,其余按更新时间倒序),超了才退回只带置顶与检索到的相关条目(`MemoryIndex` 的 BM25),全量时做法也全给,检索时做法按相关度最多带 `MAX_PROCEDURES` 条;产品路径(`AgentLoop`)用自动模式,`Mode.Relevant` 保留老行为。
  另有单独的用户画像(`ProfileStore`,工具 `profile_edit`,改动从下一个任务起生效)。
  记忆、画像和任务摘要明文存储(`app/memory/EncryptedMemoryFile.kt` 经 `PlainData.codec`),随安卓系统备份换机带走(见「备份」)。
  记忆没有开关:一直用、一直记、一直记任务摘要,只有访客模式和评测按次关掉(`MemorySwitches`);以前存的 `memory_settings.json` 不再读。记忆页没有全部清除,一条一条删;任务摘要不在页面上列,只给 Mika 查(`task_memory_search` 等)。
- **模型**:四种接口——OpenAI 兼容(Chat Completions)、OpenAI Responses、Anthropic、Gemini(`core/model/`);另可用 ChatGPT 账号登录、用套餐额度(见下「Responses 与用 ChatGPT 登录」)。
  模型分三个用途 `ModelRole`:主模型、看图模型、轻量模型。
  语音转文字是第四种用途,但不在 `ModelRole` 里,另外存在统一的语音目录里(见 [voice-input.md](voice-input.md))。
  每个用途选什么都是用户明说的(`RoleChoices`,在 `app/settings/ProviderTypes.kt`),没有按能力推断的默认分配:主模型是一个具体模型、一个模型组或还没选;看图是一个具体模型、「用主模型」或「不用」(新装默认不用);轻量是一个具体模型或「用主模型」(新装默认)。
  选择不按能力标记拦(`ProviderStore.choose` 不拒绝),选具体模型时把对应标记记下:选作主模型记工具调用、选作看图模型记看图,运行时按这两个标记决定发不发工具定义、附不附图;看图「用主模型」时 `configFor` 给出主模型那条配置并把看图标记当真(用户说了它能看图),主模型自己办事仍按它存着的标记。
  能力标签只作参考。
  结局判定、记忆提取、路线匹配、规划任务阶段优先用轻量模型;简单步骤也交给它(「简单步骤交给轻量模型」已转正,评测可关)(`core/agent/ModelRouter.kt`,轻量模型不支持工具调用时不接手机步)。
  「看图定位已验证」(`Capabilities.groundingVerified`)在设置 › 开发者选项里改,作用在当前看图模型那条配置上(`ProviderStore.setVisionGroundingVerified`),没有看图模型时不显示。
  API Key 用密钥库加密保存(`app/settings/KeyCipher.kt`)。
- **服务商预设**(`app/settings/ProviderPresets.kt`):预填接口类型、地址和能力初值,模型名和 Key 用户填。
  国内:DeepSeek、通义千问、Kimi、智谱、硅基流动、火山方舟(豆包,模型名可填模型 ID 或接入点 `ep-…`)、MiniMax(国内站 `api.minimax.cn`)、阶跃星辰、腾讯混元(TokenHub `tokenhub.tencentmaas.com`)、百度千帆(`qianfan.baidubce.com/v2`);国外:OpenRouter、OpenCode Go、Anthropic、Gemini、OpenAI、xAI、Mistral、Groq、Cloudflare Workers AI;自己机器上跑的:Ollama、LM Studio;最后是「自定义」。
  「OpenAI」的接口类型是 Responses(`ProviderConfig.Kind.OpenAiResponses`):官方文档写明新的主力模型调用工具必须走 Responses,Chat Completions 带工具会被拒;列模型同样是 `GET /models`。
  其余都是 OpenAI 兼容。
  Cloudflare Workers AI 的地址中带 `{account_id}` 占位符(`https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1`),表单对它不让改地址,单独给一个 Account ID 输入项(也收 dash.cloudflare.com 的账号页链接),由代码拼进地址。
  添加「自定义」服务商时接口类型可选 OpenAI 兼容、Anthropic、Gemini、OpenAI Responses(`ProviderConfig.Kind.withApiKey`,Responses 排最后),选 Responses 的经 `ResponsesModel` 调 `{base}/responses`,列模型照样是 `GET {base}/models`;自定义的 Responses 和 Anthropic、Gemini 一样要填 Key(自定义服务商里只有 OpenAI 兼容可以不填,多半是本地服务,见 `AddForm.keyRequired`)。
  `ProviderPreset.selfHosted` 的(Ollama、LM Studio)地址预填本机默认端口(`http://127.0.0.1:11434/v1`、`http://127.0.0.1:1234/v1`),表单里能改成电脑的局域网地址(`AddForm.urlEditable`,下面一句提示怎么改),Key 可不填(`AddForm.keyRequired`),存下的服务商名字仍用预设名。
  README 里的预设清单由 `./gradlew updateReadme` 从这个文件生成(见 `ReadmeSections`)。
- **列模型与连接服务商**:`ModelCatalog`(`core/model/ModelCatalog.kt`)调各家公开的列模型接口(OpenAI 兼容 `GET /models`、Anthropic `GET /v1/models`、Gemini `GET /v1beta/models`,后两者翻页),返回模型名和接口给出的能力(工具调用、看图、上下文长度、推理);接口没给的为空,由 `ModelOptions`(`app/settings/ModelOptions.kt`)沿用预设的初值并标为未确认。
  失败按原因分类(Key 无效、网络、不提供列表等);归不进这些原因的状态码记为「返回的内容看不懂」,细节是状态码加服务端 JSON 里的原话(`ModelAccessErrors.jsonDetail`,不是 JSON 的只留状态码),界面上照「原因(细节)」显示。
  列表接口 404 / 405 / 501 记为「不提供列表」,但单看它分不出这家真不提供列表还是地址、接口类型填错了,由下面的试调用来分。
- **一个服务商、几种协议**:有的服务商(如订阅制的聚合服务)一个 Key 下的模型走不同协议,列表里每个模型带一张 `api` 表,键是协议(`chat-completions`、`messages`、`generate-content`、`responses`…),值里有这个协议的 `base_url`(兼容接口还可写 `compatibility.reasoning_field`)。
  `ModelCatalog` 按 Chat Completions、Messages、generateContent、Responses 的次序取第一种会说的,记成 `ListedModel.endpoint`(`ModelEndpoint`:协议、地址、思考字段);一种也不会说的(如 `realtime`)记下协议名(`unsupportedApis`),`ListedModel.usable` 为假,`ModelOptions.merge` 不列出来、服务商的模型数也不算它,用户选不到必然失败的模型。
  同一种写法里的能力也认:`capabilities.tools.supported`、`capabilities.reasoning.supported`、`limit.context`、`modalities.input`(有 `image/…` 即能看图)。
  `endpoint` 随模型列表存在 `providers.json` 的 `services[].models[].api` 里(`unsupportedApis` 同处)。
  建模型时 `ProviderStore.modelFor` 现查服务商记住的列表里这个模型的 `endpoint`,有就按协议选适配器(`ProviderConfig.Kind.of`:Chat Completions → `OpenAiCompatModel`、Messages → `AnthropicModel`、generateContent → `GeminiModel`、Responses → `ResponsesModel`)、用它的地址,没有就照旧按服务商的接口类型和地址;重新列过、地址换了,下一次建模型就用新的。
  适配器自己接版本路径(Anthropic 接 `/v1/messages`、Gemini 接 `/v1beta/models/…`),列表地址末尾已有的 `/v1`、`/v1beta` 由 `ModelEndpoint.adapterBaseUrl` 去掉,不会重复。
  服务商地址或语音服务自带的地址末尾带这一段的(如 `…/v1beta`),对话适配器(`AnthropicModel`、`GeminiModel`)、`GeminiTtsModel`、`GeminiImageModel`、联网搜索(`GoogleGroundingSearch`)、列模型(`ModelCatalog`)和转写(`Transcriber` 的 Gemini 分支)拼地址时也先去掉。
  Key 都用服务商那一个。
  兼容接口的思考回传(`OpenAiCompatModel`,不按服务商名字、地址或模型名判断):各家把思考放在 `reasoning_content`、`reasoning`,或 `content` 是分块数组、思考在 `thinking` 块里(文字块是回答);收到的思考记下收到它的地址和位置(`ReasoningVia`,存在 `Part.Thinking.opaque`),带工具的请求里原样放回原处(字段同名;分块的那家整条按分块放回,思考块在前)。
  只回传从同一个地址收到的,别的地址、别的适配器给的思考不发,不认这些字段的服务商不会收到;不带工具的旁路调用不回传。
  列表写明了 `reasoning_field`(`reasoning_content` 或 `reasoning`)的,来历不明的思考(旧版本存下的历史)也按它回传。
  预设「OpenCode Go」就是这样:列表地址 `https://opencode.ai/zen/go/v1`(列表不要 Key),接口类型 OpenAI 兼容只是没写协议时的退路;只写了 `responses` 的模型(地址如 `https://opencode.ai/inference/go/openai/v1`)由 `ResponsesModel` 调用。
- **Responses 与用 ChatGPT 登录**:`ResponsesModel`(`core/model/ResponsesModel.kt`)调 `POST {base}/responses`,一律 `stream:true`、`store:false`,每次把上下文都放进 `input` 数组:系统提示词放 `instructions`,对话里的系统消息改成 developer 消息,图片是 `input_image`(模型不能看图时换成一句占位),工具是 function 工具(`strict:false`),工具调用和结果是 `function_call` / `function_call_output` 条目。
  默认只发 `model`、`instructions`、`input`、`tools`、`store`、`stream`、`include`;用户选择思考强度、速度档位时另发 `reasoning.effort`、`service_tier`,温度和输出上限不发(用 ChatGPT 套餐额度时不收)。
  推理模型的思考请求加密内容(`include: reasoning.encrypted_content`),原样存进这一回合第一个工具调用的 `Part.ToolCall.opaque`,回放时放回工具调用前面(去掉只在服务端有意义的 `id`);服务端说不收 `include` 时去掉再发一次。
  只有收到 `response.completed`(或 `response.incomplete`:`max_output_tokens` 记为输出被截断)才算成功,`response.failed` / `error` 按 `error.code` 归到 `ModelError`,流在收尾前断开当作网络故障(会重试)。
  令牌由 `BearerToken` 给:API Key 固定不变;能换新的(ChatGPT)遇到 HTTP 401 先换一个再发一次。
  用量从 `response.usage`(`input_tokens`、`output_tokens`、`input_tokens_details.cached_tokens`)记进 Token 用量。
  「用 ChatGPT 登录」(`core/model/chatgpt/`,接口类型 `ProviderConfig.Kind.ChatGpt`)走 OpenAI 给开源、本机运行的 App 的那条路:公开客户端、没有密钥,授权码 + PKCE(S256),每次登录新生成 state、nonce、校验串。
  `LoopbackCallback`(`core/model/oauth/`,和 OpenRouter 共用)在 `127.0.0.1` 上开一个系统挑的空闲端口,只收 `GET /auth/callback` 一次(别的路径回 404,state 对不上的回 400、接着等);回调到了先把登录做完——核对回调、换令牌、验 ID 令牌、看套餐权限,至多 20 秒——再把结果回给浏览器(浏览器那边一直等着这个连接):成功写「登录成功，回到 Mika」,失败写和界面同一句原因,页上的按钮是打开 Mika 的 intent 链接;超时或取消就关掉。
  授权页 `https://auth.openai.com/api/accounts/authorize` 用系统浏览器打开:第一次用 `client_id=dynamic_agent_client` 注册,带 `agent_name_hint=Mika` 和本机标识 `ext_agent_host_id`(`urn:uuid:…`,每台设备生成一次);回调给出这个账号专属的 client_id,换令牌前就记下(`settings/chatgpt-host.json`,和本机标识放在一起,都不是密钥),之后换令牌、刷新、再登录都用它(再登录带上次的 ID 令牌和邮箱当提示,退出登录后不带 ID 令牌)。
  `scope` 是 `openid profile email offline_access resource.invoke chatgpt.tokens.use.direct`,`resource` 是 `https://api.openai.com/v1`。
  换令牌(`/api/accounts/oauth/token`,表单)后验 ID 令牌:按 `/.well-known/jwks.json` 验 RS256 签名,核对签发方、受众(= client_id)、过期和 nonce;授予的权限里没有 `chatgpt.tokens.use.direct` 就不算登录成功(`signInWithChatGpt` 把这些串起来)。
  被拒的原因按 `ChatGptAuth.failureOf` 归类,界面和回调页说同一句人话、诊断信息里记下错误代码:返回的不是 JSON 的 403 / 429 是被防护拦下(`SignInFailure.Blocked`,换网络或稍后再试),代码或说明里有 `unsupported_country` / `region` / `territory` 是地区不支持(`SignInFailure.Region`),`invalid_grant` 是登录码过期或用过(`SignInFailure.CodeExpired`),`access_denied` 一类是用户没同意(`SignInFailure.Denied`),代码或说明里说了套餐、权限(`invalid_scope`、`plan`、`subscription`、`scope`)或授予的权限里没有套餐那一项才提 Plus、Pro(`SignInFailure.NoPlanScope`),其余是「ChatGPT 拒绝了这次登录(错误:代码)」(`SignInFailure.Exchange`);授权页带回的 `error` 也这样归,说不出地区、套餐的都算 `SignInFailure.Denied`。
  登录期间 Mika 在后台、用户在浏览器里输密码和两步验证,安卓会冻结或回收后台进程,本机端口还开着却没人接,浏览器就一直等到超时、授权码也可能过期:所以登录不跑在界面的作用域里,而跑在 App 那一份 `ChatGptSignIns`(`app/settings/ChatGptSignIns.kt`,界面重建、退到后台都不断,同一时刻只有一次),开始时起前台服务 `ChatGptSignInService`(`specialUse`,挂在安静的「任务进度」频道上:「正在等你在浏览器里登录 ChatGPT」,带「取消」),起不来只记一句、登录照常;服务看着 `ChatGptSignIns.running`,登录一结束(成功、失败、取消、超时)就自己停。
  最近一次登录失败(时间、类别、错误代码、脱敏后的一小段说明)只记在内存里,写进「复制诊断信息」。
  整份登录(`ChatGptSession`:client_id、身份、令牌、到期时间、授予的权限)当作这家服务商的「Key」,经同一个 `KeyCipher` 加密存在 `provider-keys.json`。
  访问令牌一小时过期:`ChatGptTokens` 在快到期(不到 5 分钟)或被拒时用刷新令牌换一组新的,新的刷新令牌和访问令牌一起存下,同一时刻只有一个在换;刷新令牌不能再用(`invalid_grant` 等)就清掉令牌、报「登录已失效」,网络或服务端一时出错令牌留着。
  退出登录先在服务端注销刷新令牌(`/api/accounts/oauth/revoke`),确认不了也清掉本机令牌并说明;服务商、模型和用途都留着,再登录接着用。
  删掉 ChatGPT 服务商时忘掉 client_id(下次重新注册,可以换账号),本机标识留着。
  模型列表是 `GET https://api.openai.com/v1/models`(访问令牌),返回的 `models` 表只留 `visibility` 为 `list` 的、按服务端次序,名字取 `slug`、显示名取 `display_name`,`input_modalities`、`context_window`、`supported_reasoning_levels` 给了就填能力;都经 `ResponsesModel` 调用(`chatGptPlan`)。
  套餐额度的错误:`subscription_sharing_usage_limit_exceeded`(或 HTTP 429)是额度到了上限(`ModelError.ChatGptLimitReached`),`subscription_sharing_user_not_eligible`(或 HTTP 403)是账号不能这样用(`ChatGptNotEligible`),都不重试,任务结局里说清原因和去哪看用量(chatgpt.com/settings/usage);`subscription_sharing_usage_unavailable` 等一时不可用的按 503 稍后重试。
  界面:添加服务商目录里筛选下面那一行「用账号登录」面板里的 ChatGPT 一行,点开的面板里是「用你的 ChatGPT 套餐」和「使用 ChatGPT 继续」按钮(写明 Plus、Pro 可用、Mika 不另收费),第一次登录成功后说明一次用量走 ChatGPT 套餐;服务商详情里是账号(邮箱)、管理用量(打开 chatgpt.com/settings/usage)、退出登录或再登录,没有接口类型、地址和 Key。
- **用账号登录(xAI、OpenRouter)**(`core/model/oauth/`):和 ChatGPT 并排,在「添加服务商」目录里筛选下面那一行点「用账号登录」打开的面板里(`settings/ui/models/AccountSignIn.kt`:三行,ChatGPT、xAI / Grok、OpenRouter;已登录的写「已登录」、点进详情,没登录的点开说明面板,点「继续登录」才开始;xAI 有风险提示;xAI、OpenRouter 的「改用 API Key」打开这一家自己的填 Key 页)。
  登录都跑在 `ChatGptSignIns` 里(`SignInTarget` 认是哪一家,前台通知用账号登录的那两句),成功后列模型、存下、还没有主模型时选一个,再打开这一家的详情(`ModelSetupUi.signedInProvider`);详情(`ModelsScreen.kt`)是账号、状态、设为主模型、打开对方的账号页、退出或再登录,退出只清本机。
  失败的类别和错误代码记进诊断信息。
  本机回调 `LoopbackCallback` 和 `Pkce` 在 `core/model/oauth/`,ChatGPT 和 OpenRouter 共用;`SignInBrowser` 打开浏览器、回到 Mika、给回调后的结果页。
  **xAI**(接口类型 `ProviderConfig.Kind.Xai`):登录、加密保存、刷新、调用 xAI 自己的接口四步分开。
  走设备码(RFC 8628,`DeviceCodeClient`、`awaitDeviceGrant`):用户在浏览器里打开验证页、核对短码,App 按服务端给的间隔轮询换令牌(`slow_down` 再加 5 秒,连着 3 次连不上才算失败);面板上显示同一个短码、有效期和「复制码并重新打开确认页」;验证页的主机不在允许名单里就改开固定的官方页。
  访问令牌、刷新令牌、设备码不进日志。
  整份登录(`AccountSession`)按 API Key 同样加密存在 `provider-keys.json`;`AccountTokens` 在快过期或被拒时用刷新令牌换新的,刷新令牌不能再用就清掉、报「xAI 登录已失效」(`ModelError.SignInExpired.account`)。
  `XaiAuth` 先读 `https://auth.x.ai/.well-known/openid-configuration`,签发方和设备码、令牌地址必须是 https 的 `auth.x.ai`(`OauthUrls`),否则停止。
  客户端复用 xAI 官方命令行工具的公开登录入口(不是给 Mika 注册的),scope 含 `grok-cli:access` 和 `api:access`;面板在登录前写明复用风险。
  调用是 `https://api.x.ai/v1` 的 Responses(`ResponsesModel`,`accountLogin`),HTTP 403 是订阅档位不能用这个接口(`ModelError.AccountPlanNotAllowed`,不重试,说明改用 xAI 的 API Key)。
  **OpenRouter**(`OpenRouterAuth`、`signInWithOpenRouter`):官方 OAuth PKCE。
  授权页 `https://openrouter.ai/auth` 带本机回调(`http://localhost:<端口>/auth/callback`,监听只绑 127.0.0.1)、S256 校验、`key_label=Mika` 和 state;回调 state 对不上回 400 接着等,没 code 没 state 是用户拒绝;`POST /api/v1/auth/keys`(JSON:code、code_verifier、code_challenge_method)换到一把 OpenRouter Key。
  按 OpenRouter 预设存成 OpenAI 兼容服务商,Key 照常加密,`Provider.signIn` 记 `openrouter`(存在 `providers.json` 的 `services[].signIn`);授权来的和用户自己填 Key 的各是一家(`findOrAddProvider` 按来历分开),授权不顶掉用户的 Key,界面上写作「OpenRouter（账号登录）」。
  退出登录删本机的 Key(`ProviderStore.signOutOpenRouter`),提示到 OpenRouter 的 Keys 页面删。
  说明见 `docs/dev/account-signin.md`(也写了 Claude 订阅、Google 账号、MiniMax 账号为什么不做)。
- **请求头与会话号**(`core/model/ClientHeaders.kt`):发给模型服务的每个请求(四种协议的适配器 Chat Completions、Messages、generateContent、Responses,一次性和流式,以及 `ModelCatalog` 列模型)都带 `ClientHeaders.of` 给的头,Key(或 ChatGPT 的访问令牌)的头仍由适配器自己加;「用 ChatGPT 登录」也带 `User-Agent`,它没声明会话头,会话号只在请求体里(见下)。
  `User-Agent` 是 `Mika/<版本>`(App 用 `BuildConfig.VERSION_NAME` 交给 `ProviderStore`,core 不写版本号)。
  有的服务商要求每段对话带一个固定的会话号(据此路由、复用提示词缓存,不带就拒绝):预设用 `ProviderPreset.sessionHeader` 声明头名(「OpenCode Go」的 `x-opencode-session`、xAI 的 `x-grok-conv-id`),连上时记在服务商上(`Provider.sessionHeader`,存在 `providers.json` 的 `services[].sessionHeader`;旧版本存下的没有这一项,读入时按地址对得上的预设补上)。
  没声明的服务商不在头里发会话号,代码里不按服务商名字判断。
  会话号是 `ModelSession.of(对话 id)`(UUID v3,不可逆,不把对话 id 本身发出去):`TaskEnvironment` 的三个模型工厂多一个 `ModelSession` 参数,`TaskRun` 按自己的对话建出主、轻量、看图模型,核查、结局判定、停止后的交代都用这几个,`TaskService` 起对话标题时也按同一个对话 id 取;同一段对话里每次运行、每个旁路调用的会话号都一样,换一段对话就不同。
  会话号另外不论服务商声没声明都写进请求体:Chat Completions 和 Responses 发 `prompt_cache_key`(`ClientSetup.promptCacheKey`)。OpenAI 一系按提示词开头加这个键路由,Mika 所有用户的系统提示词和工具都一样,不带键时同一段对话的各步落在不同机器上,缓存几乎不中(#1500)。不认这个字段的服务端回 400(Chat Completions 也认 422)点了名时去掉再发,这个模型之后不带,和 `parallel_tool_calls` 同一套。
  不属于任何对话的请求(列模型、连接测试)每次用 `ModelSession.fresh()` 的新号。
- **明文 http**(`res/xml/network_security_config.xml`,清单里 `networkSecurityConfig` 引用):用户自己在本机、局域网跑的模型服务多半只有 http,所以整个 App 允许明文(`base-config cleartextTrafficPermitted="true"`),证书信系统的和用户自己装的(企业内网自签的模型服务要靠它)。
  代码里没有别处拒绝 http:`ModelCatalog` 和适配器只要求是合法的 http(s) 地址,添加表单只要求以 `http://` 或 `https://` 开头。
  添加服务商时,明文 http 又不在本机或局域网(`LocalHosts.isLocal`:localhost、127/8、::1、10/8、172.16/12、192.168/16、169.254/16、fc00::/7、fe80::/10、`.local`)的地址在表单下提醒一句(`AddForm.unencryptedWarning`),不拦着。
  内置浏览器因此也能直接打开 http 网页:以前系统先拒绝(`ERR_CLEARTEXT_NOT_PERMITTED`)、`WebScreen` 再换 https 重开,现在按原地址打开,那段换 https 的重试只在设备策略或 WebView 仍拒绝明文时才用得上;https 页面里的明文子资源仍按 `MIXED_CONTENT_NEVER_ALLOW` 拒绝。
- **网络代理**(`core/net/NetProxy.kt`、`ProxyAddress.kt`、`LocalHosts.kt`;设置在 `app/settings/NetProxyStore.kt`):设置 › 高级 ›「网络」组里的「网络代理」(`settings/ui/NetProxySettings.kt`,只在这一处改),填 `http://[用户:密码@]主机:端口`,也认 socks5、socks5h、https(`ProxyAddress.parse` 核对,写错了不存),空着是直连。
  地址可能带账号密码,和服务商的 Key 一样经 `KeyCipher`(安卓密钥库)加密存成 `settings/net-proxy.bin`,不进明文偏好设置、不写日志,界面上只显示协议、主机和端口(`ProxyAddress.toString` 也不带账号密码)。
  早先它只给容器用、存在 `container-proxy.bin`(另一把密钥):`NetProxyStore` 第一次读时解出来按新的存好、删掉旧文件。
  - 谁走它:`NetProxy.shared.client(…)` 建的 OkHttp 客户端——`ProviderStore` 的模型客户端(四种适配器一次性和流式、语音转写、连接测试)和列模型、账号登录换令牌的客户端,`UpdateChecker`,内置浏览器的下载(`WebStack`);沙箱命令经环境变量(见第 6 节 sandbox)。不走它的:远程中转(`RelayGateway`)、运行记录导出(`OtlpSender`)。
  - 怎么走:客户端装的是 `NetProxy.selector`(`ProxySelector`),每个请求现问:`LocalHosts.bypassesProxy`(`isLocal` 那几段,加不带点的机器名、`.lan`/`.home.arpa`/`.internal`、100.64/10)直连,别的走 HTTP 或 SOCKS 代理;SOCKS 时域名交给代理解析(socks5 与 socks5h 一样)。
    `https://` 代理(先和代理握 TLS)OkHttp 不支持,`ProxyAddress.forApp` 为假,Mika 自己的连接直连、设置页写明只给容器用。
    流式回复照旧逐段读,代理不改变读法。
    设置改了 `NetProxyStore` 调 `NetProxy.changed()`:重新解析、清掉各客户端的空闲连接(正在进行的请求照旧走完)。
  - 账号密码:HTTP 代理由 `NetProxy.authenticator`(OkHttp 的 `proxyAuthenticator`)在代理回 407 时、以及建 https 隧道前带上 `Proxy-Authorization: Basic`;同一请求带过还被拒就不再试。SOCKS 代理只能经全进程一个的 `java.net.Authenticator` 给:`MikaApp` 启动时装上 `NetProxy.socksAuthenticator`,它只回答协议是 SOCKS、主机端口都对上当前代理的询问,别的一律不答。
  - 报错:`HttpSupport` 连接失败时,走了代理的请求按 `NetProxy.classify` 归类成 `ModelError.Proxy`(`ProxyFailure.Unreachable`:拒绝连接、找不到代理主机、连接超时、建隧道失败、SOCKS 握手出错;`ProxyFailure.AuthFailed`:代理拒了账号密码),HTTP 407 也算后者;读回复时断了之类照旧是 `Network`。
    任务失败说明(`FailureCode.of` → `FailureTexts`)、试调用(`ModelSetupViewModel.proxyReason`)、列模型(`ListFailure.ProxyUnreachable` / `ListFailure.ProxyAuth`)都说是代理的问题,不说成 Key 或模型不对;连不上可重试,账号密码不对不重试,也不停用模型。
  - 更新下载:系统下载服务(`DownloadManager`)不走 App 的代理,所以设了代理时 `ApkUpdater` 改由 `ProxiedApkDownload` 经代理在进程里下(先写 `.part`,完整了再改名;进程被杀算失败,重试即可),装的时候经 `UpdateFilesProvider` 给系统安装器只读地址;校验和以前一样。
  - 内置浏览器(`cap/web/WebProxy.kt`):WebView 支持 `PROXY_OVERRIDE` 时经 androidx.webkit 的 `ProxyController` 给本进程所有 WebView 设上同一个代理,直连规则是 `LocalHosts.BYPASS_RULES` 加简单主机名;HTTP 代理要账号密码时 `WebTab.onReceivedHttpAuthRequest` 只回答当前代理的主机(每个标签的每次主文档加载至多 3 次,下次导航或刷新重新计数)。
    WebView 不支持、或代理是带账号密码的 SOCKS(内核不支持 SOCKS 认证)时浏览器直连,设置页那一行写明。
    没设代理时启动不为此加载 WebView。
- **流式回复的读超时**(`core/model/SseStallWatch.kt`;读循环在 `HttpSupport.stream`):每个模型的读超时(「上下文与压缩」里的「读超时」,留空 120 秒,`ProviderModelFactory.buildModel` 按它派生客户端)是 OkHttp 的套接字读超时,按字节计:多久没有新字节才算超时。
  SSE 允许服务端发注释行(`:` 开头)保活,OpenRouter 的文档写明它在等上游时会发 `: OPENROUTER PROCESSING`,目的就是防止连接超时;这样的流停住时(上游卡住、网关一直替它保活)字节不断,读超时就永远不触发。
  所以读循环另记最近一行带内容的 `data:` 的时刻:之后来的只是保活行(注释、空行、`event:` / `id:` / `retry:`、数据为空白的事件——有的网关用空的 `data:` 行保活,分帧层不交出这种事件)、且距那一刻已超过两倍读超时,就抛 `SocketTimeoutException`,由同一个 catch 包成 `ModelError.Network`,和套接字读超时同样算一时的故障,照常重试、换备援。
  取两倍而不是一倍:网关在模型思考期间也会保活,经这类网关用思考久的推理模型不能掐;用户调大读超时,这道上限跟着放大。
  读超时为 0(不设)时没有这道限制;服务端完全静默时仍由套接字读超时在一倍内结束;带 `data:` 的心跳(Anthropic 的 `ping`)算数据,不触发。
  非流式回复(整份 JSON)不经这个读循环。
- **服务商与模型配置的存储**(`app/settings/ProviderStore.kt`):`Provider` 是一个已连接的服务商(id、名字、接口类型、地址,和最近一次列出的模型),`ProviderConfig` 是挂在它下面的一个模型(记 `providerId`,接口类型、地址照抄服务商的,建模型时 Key 取服务商的)。
  模型配置是存储内部的一层,用户看不到:选模型时当场建(`ProviderStore.use`),没有用途再用它就删掉(每次改用途、删服务商和读入时整理;Key 按服务商存,删配置不动 Key)。
  `providers.json` 里 `services` 存服务商(含记住的模型列表)、`providers` 存模型配置、`uses` 存三个用途的选择(`{"use":"model","config":<配置 id>}`、`{"use":"main"}` 或 `{"use":"none"}`);Key 经 `KeyCipher` 加密后存在 `provider-keys.json`,每个服务商一份。
  旧版本只有模型配置、Key 按配置 id 存:读入时按 `ProviderConnection.keyOf`(接口类型、地址、名字)归成服务商,Key 取组里任一条的,再清掉按配置 id 存的。
  旧版本的 `roles` 只记显式指定的配置 id:读入时把那时实际生效的分配写成 `uses`——主模型没指定就取第一个配置,看图没指定时主模型能看图就「用主模型」、否则不用,轻量没指定就「用主模型」(都只做一次,已迁移好的不再动,重复执行没有副作用)。
  删除服务商时它下面的配置和 Key 一起删,用着它的用途退回默认(主模型变成没选,看图不用,轻量用主模型)。
- **配置模型页**(`app/settings/ui/models/ModelSetupScreen.kt`,状态在 `ModelSetupViewModel`):上手时的「配置模型」和设置 ›「模型」(`app/settings/ui/models/ModelsScreen.kt` 只是不带引导的同一页)共用页面和状态,用户只管两块:用途(主模型、看图模型两张卡,每张写明选了什么:模型名、「用主模型」和主模型是谁、「不用」或未设置)、「高级设置」(轻量模型、各用途的思考强度和上下文、备用模型、模型组、决策模型)和服务商(每家一行,写明在给哪些用途干活)。
  上手时服务商在前、没有服务商时添加表单直接摊在页面上,底部「下一步」选好主模型才可点;设置里用途在前,没有底部按钮,改动当场生效。
  添加服务商选预设或自定义、填 Key 后「测试并保存」:先列一次模型,列得出(或服务不提供列表)后再试一次真调用——按 `ModelOptions.candidates` 的先后(这家自己的模型在前:模型名或显示名里有预设的 `ProviderPreset.familyTokens`,如通义千问的 qwen;再是列表明说能调用工具的;自家的同一档里按模型名里的版本新的在前(`settings/ModelOptions.kt` 的 `ModelVersion`:`x-3.1-pro`、`qwen3`、`claude-4-5`、`4o` 这类版本号,b / k 结尾的参数量、上下文长度不算;同版本正式版在前,`latest` 别名其次,`preview` / `exp` / `beta` 等在后;同一档里没写日期的在前,再按 `-2025-08-07`、`-0827` 这类日期新的在前;读不出版本的排在读得出的后面;不评 flash、pro、lite 哪档好,同版本照列表顺序;别家的模型不按版本排——服务商列表常常老模型在前,老模型可能已下线);其余照列表顺序;明说不会调用工具的、像向量 / 重排 / 语音 / 画图的不试——列表的 `type`、输出模态写明了照它(`ListedModel.chat`),没写看模型名里的词;一个候选都没有就试第一个)给模型一个无参数的工具 `get_time`、请它调用,回复上限 1024 个 token(够一次工具调用连同先想一想的模型的思考;Messages、generateContent 给;Chat Completions 不给,`max_tokens` 和 `max_completion_tokens` 各家认的不同,给错整个请求被拒;Responses 也不给,ChatGPT 套餐那条路不收 `max_output_tokens`),和真实任务走同一条建模型的路(`ProviderStore.probe` 用同一个 `modelFactory`,请求头、会话号照带,会话号用新的),最多等 20 秒(用 ChatGPT 登录不走这张表单,不试:登录本身就核对过了);Key 不对、少了服务商要的请求头在这里就露出来,服务端的报错原样显示、不存。
  `ProviderStore.probe` 回 `ProbeResult`:回了工具调用(`ToolCalled`)算通过;只回了话(`NoToolCall`)说明接口通、这个模型却不会调用工具。
  主模型只试一个(手填了模型名的用它,否则按上面的先后取第一个,即 `ModelOptions.defaultMain`;列表里写明 Mika 调不了的手填名不试),列模型这一步已经证明 Key 和地址是对的,所以试调用没通过时照样存下服务商和列表、不定主模型:页面在服务商列表下说为什么没通过(`ModelSetupUi.probeNote`),下面一个「选主模型」,这家记在 `ModelSetupUi.pickToProbe`;在它里面选主模型同样先试调用(从列表选走 `pick`,手填走 `pickManual`,主模型都经 `verifyMain`),不通在那家下面说原因、不选;再测试或选好主模型时收起。
  适配器认「这个模型不行」用同一个 `core/model/ModelAccessErrors.kt`:HTTP 400 / 403 / 404 的报错内容里有不支持工具(「does not support tools」…)、这个账号用不了(「not activated」「not authorized to access this model」「does not have access to the model」「Model.AccessDenied」「未开通」「无权限」…,带上服务端原话)、没有这个模型(400 / 403 里的「model_not_found」「model not exist」「not found for API version」…,带上 JSON 报错里的原话)这几类说法时分别给出 `ToolsUnsupported`、`ModelNotAvailable`、`ModelNotFound`,模型已下线(「no longer available」「has been retired」「model … is deprecated」「已下线」…)也算 `ModelNotAvailable`、带原话;HTTP 429 只有说这个账号在这个模型上额度为零(「limit: 0」「"quotaValue": "0"」「doesn't have a free quota tier」)时算 `ModelNotAvailable`(等也没用,换模型才行,试调用接着试下一个),别的 429 照旧是限流或额度用完;其余照各适配器按状态码处理,401 一律是 Key 的问题,404 给出 `ModelNotFound`,同样带上 JSON 报错里的原话(不是 JSON 的不带)。
  没列出模型(列表接口不存在,或列出来是空的)时不直接存:表单要一个模型名(`AddForm.noList`,输入框的例子按接口类型,`ModelSetupCopy.modelExample`),再测试就用它试调用,通了存成不提供列表的服务商并拿它当主模型,不通不存。
  表单上随时有「手动填写模型名」(`AddForm.manual`,列模型出错且没手填时自动展开):填了(`AddForm.typedModel`)就只试这一个,列表列得出(有没有它)、列不出、出了别的错(Key 不对、5xx、回的不是 JSON)都照样试,试调用的结论说了算,通了连同列得出的列表一起存;列表里没有的记进 `Provider.typedModels`(随服务商存下,刷新列表不丢,`ModelOptions.ofProvider` 照样列出、`ModelOption.typed` 标「手填」);没手填时列模型出错照旧说原因(Key 不对就说 Key 不对)、不存;试调用回 404 时适配器给出 `ModelError.ModelNotFound(model)`,表单说清是哪个模型、模型名大概长什么样,自定义的还说地址或接口类型可能填错了。
  自定义填的地址主机名和某个预设一样(`ProviderPresets.forHost`,自己跑的服务除外)时提醒改用那个预设,一点就换、Key 留着;地址就是预设的那个、接口类型却不同时一并说。
  试调用得到回复的模型名记在 `Provider.verifiedModels`(随服务商存下;旧文件没有,那时不提供列表的不试调用)。
  都成了才经 `ProviderStore.connect` 存下这家和列表(同接口类型、地址、名字的更新原来那家),名字是预设名;自定义的可以在表单里起名字(`AddForm.name`,至多 `ModelSetupViewModel.MAX_NAME` 个字符(按码点算,emoji 不会被截成半个),不填用 `AddForm.defaultName`:地址的主机名,地址是某家预设的用预设名,输入框的提示里写着这个默认名),同一个地址起不同的名字存成两家(例如同一个中转站的两个 Key),列不出说原因、不存。
  连上第一家且还没有主模型时自动选它的一个模型。
  选用途页(在 `app/settings/ui/models/ModelsScreen.kt`)看图顶上有「用主模型」「不用」、轻量顶上有「用主模型」,下面按服务商分组列全部模型(多时可按名字筛),标签只作参考、不过滤不置灰,每家下面都能手填模型名(不提供列表的、列表里没有要的),手填的先试调用(`ModelSetupViewModel.pickManual`,主模型还要会调用工具),通了才选上、记为核实过(列表里没有的也记为手填),不通在那家下面说原因;其余点一下即生效并返回。
  不提供列表的服务商里在用、却没核实过的模型(`ModelSetupUi.unverified`),服务商那一行提醒「没测试通过」,详情页有「重新测试」(`ModelSetupViewModel.retest`)。
  任务里模型调用 404 时,失败原因写明哪个模型不存在、去设置 › 模型检查模型名或改用对应的预设;服务端 JSON 报错里有原话时不断定模型不存在,改为照引原话(「服务端回复：…」)、说可能是模型名不对或服务那边暂时不可用,再给同样的检查建议(引在句中的原话去掉末尾一个句号,ChatGPT 额度、订阅档位两种的「服务端说明」也一样);这个账号用不了的模型写明是哪个、去设置 › 模型换一个或到服务商后台开通;不支持工具的写明换一个会调用工具的(`core/agent/FailureCode.kt` 的 `FailureCode.of` 与 `FailureTexts`;这几种轻量模型遇到了,本任务余下的步都用主模型)。
  服务商详情(同一文件)是连接(状态、接口、地址、Key 可更换)、最多三个模型(在用的在前,标着给哪个用途干活)和「查看全部 N 个模型」、删除(删除前说清哪些用途要重新选);「全部模型」页搜索框固定在顶上,右上角刷新重新列一次。
  点任一模型从底部弹出「用作」主模型 / 看图模型 / 轻量模型,和选用途页走同一个操作。
  三个用途的名字、做什么和说明只在 `ModelsCopy` 里写一次。
  打开选用途页或服务商页时,还没记住列表的服务商(例如旧版本迁移来的)列一次。
- **Token 用量**(`core/model/usage/`):在源头记账,不靠各调用方自己记。
  App 里能调用的模型只从 `ProviderStore.modelFor` 拿(`buildModel` 是它私有的),出去前一律经 `metered` 套上计量(`MeteredModel.kt`):名字、能力照旧,异常原样抛出,逐段文字照常回调;每次调用结束记一笔——服务商 id、当时的服务商名、模型名、用途(`UsagePurpose`,就是拿模型时的 `ModelRole`:「用主模型」的看图、轻量调用记在看图、轻量名下),带用量的记输入(含缓存命中)、输出、缓存命中的 token,没报用量的、抛错的(含取消)只记次数,不估算。
  主循环、结局判定、看图、记忆提取、路线匹配、技能与 App 知识起草等旁路调用因此全都算上;列模型不是对话调用,不记。
  Anthropic 流式回复的用量照接口文档按累计值取:`message_delta` 里带了整数值的字段(输出,也可能有输入和缓存)覆盖 `message_start` 的,没带的、null 或不是整数的沿用;有的兼容接口 `message_start` 里全是 0,真实数字只在 `message_delta` 里。
  账本 `UsageLedger` 按 UTC 整点 × 服务商 × 模型 × 用途累计(本地午夜落在整点中间时,午夜之后的部分另记一格,主动能力的每日预算按本地日期算今天用了多少;本地时区每次现取,进程没退出时手机改了时区也跟着变),只存在本机 `files/usage-v1.json`(和其他设置一样是 JSON;键表一份,行是紧凑数组):记账只在内存里加,多线程安全,改动后约 2 秒由后台线程整份原子写出,进程被杀最多丢最后几秒;只留 400 天。
  统计 `UsageQuery` 是纯函数,本地时区在统计时换算:「24 小时」是滚动的最近 24 个整点(含此刻所在的小时)按小时分,「7 / 30 / 90 天」是含今天的本地日历日、「自定义」是本地起止日期(含两头),按天分,超过 45 天按周分(从第一天起每 7 天一格,`UsageStep`);一个整点桶按它开始的时刻落到本地那天(夏令时那天照样对)。
  每格带各服务商的 token,供叠起来画。
  每个服务商有固定的先后(`ProviderUsage.order`:连着的按连接先后,删掉的排在后面、按最早记账的时间),配色按它取主题里的分类色(`MikaColors.series` 三种,其余灰色、在趋势图里归「其他」),换范围、选服务商都不变色;文字一律用 ink 色。
  服务商删了历史还在,用记账时的名字加「（已删除）」。
  用途只作为存储的一个维度,界面上不分用途;用量页不显示价钱(任务的费用估算见下一条)。
  设置 › 模型 ›「Token 用量」进入独立页面(`Route.Usage`、`app/settings/ui/UsageScreen.kt`,没有下一层):时间(24 小时 / 7 天 / 30 天 / 90 天 / 自定义,下面一行写实际范围,自定义的带「改日期」)、总用量卡(始终是全部服务商:大数字、输入 / 输出 / 缓存命中 / 调用次数),然后三张图——「用量趋势」(按服务商叠起来的柱子,图例、两条虚线网格和右侧刻度,点一根看这一格的合计和各家用量)、「按服务商」横条排行(用量和占比,点一家选中、再点取消,选中时别家变淡、趋势图里别家淡到四分之一)、「按模型」横条排行(上面一排胶囊和服务商排行是同一个选择;选了只列这家的模型,横条是它服务商的颜色,占比按这一排算);页脚写没报用量的次数和「数字以服务商返回的为准」。
- **费用估算**(`core/model/usage/Pricing.kt`):每个任务都用 `RunCost`(没有开关) 按计价、模型和时段累计 token,收尾时按价目表估一个金额区间(`TaskCost`:最低、最高、币种、`partial`),记进运行记录的 `model_calls` 事件;任务详情「更多详情」里按 `ChatTokensCopy.cost` 写「费用」,算不出价格(没有价目表的服务商、价目表读不到)时不写这一行。每个任务不设 Token 预算,跑飞由 Mika 定的步数上限兜住。
  计价按服务商登记在 `Tariffs.all`(`Tariff`:只认官方接口地址、币种、计价时段、价目表来源),目前只有 DeepSeek(`DeepSeekTariff`,人民币,北京时间工作日高峰时段按两种价算区间);其他服务商的调用、没报用量的调用、价目表里没有的模型都记成没算进去(`partial`)。一次任务只按一种币种合计。

## 13. 运行记录

电脑任务台经 `RemoteHistory` 只读接口查看手机保存的对话与运行。
`PhoneHistory` 直接读 `ConversationStore`、`RunRecordStore` 和 `TraceStore`，按对话核对运行归属，活动任务读任务中心自己的状态。
历史读取一直开着，没有开关，USB、私有网络、Tailscale 和自建网关都能读；发现响应里的历史开关字段固定为 true，留给旧版电脑端。
新接口仍先过 `RemoteAccess`；模型请求与回复正文只在任务台显式展开时分页读取。
控制接口继续只认 `RemoteTaskHub` 登记的任务，历史读取不扩大任务控制范围。
任务状态附带实际 `"run_id"`，供前端将远程任务与同一历史轮次合并；任务台在原有可见页面的刷新调度中更新录制，保持所选轮次与草稿。

每次运行写一份记录(`app/record/RunRecordStore.kt`,由 `MikaApp.runRecords` 持有一份,和 core 的运行账本 `RunStore` 不是一回事):`files/runs/<时间>-<编号>/` 下的 `run.json`、`events.jsonl` 与画面截图,保留 7 天内的全部且至少最近 30 次,再按总字节上限从最旧的删起。
事件类型见 `core/run/record/RunEvent.kt`(模型回复与用量、工具结果、观察、活动、确认、接管、来源、压缩、结局判定等);写入前由 `Redactor` 遮掉密码框输入和像密钥的字符串。
界面上「查看过程」打开时间线(`app/task/ui/RunTimelineScreen.kt`):顶部是目标、标准、结局、用时,模型调用次数等细节收在「更多详情」里,下面用竖线步骤(`components/StepLine.kt`)逐步列出,点有画面的步骤看当时的画面。
任务在跑时对话页的步骤下面就有「运行过程」:编号按卡片所在的对话取(`TaskCenterState.run(对话).runId`,和结束时的 `endedRunIds` 同一个来处,不用服务对外那份显示中的编号);页面顶上结局写「进行中」,每秒重读一次记录、步骤往下长,不自动滚到底;有结束记录或任务已不在(`RunTimelineViewModel` 的 `alive`,进程被杀、记录没写完的那种)就停。

「查看过程」里的「导出本次记录」(`app/task/RunRecordZip.kt`):先用 `RunRecordStore.copyTo` 取一份快照(任务还在跑也不读到写了一半的目录),再按电脑拉取运行记录那一套(`RunRecordExport`)脱敏成 `run.jsonl`,和 Mika 自己的日志(`logs/`)、崩溃记录(`crash/`,按诊断信息那一套脱敏)一起打成 zip,交给系统分享面板(和任务报告分享同一个出口);不带截图。

崩溃记录与最近日志(`app/diag/`):
- `CrashGuard` 在进程一起来就装上:全局没接住的异常写进崩溃记录再交给原来的 handler;安卓 11 起读系统记下的上次退出原因,把 ANR、native 崩溃、低内存被杀补进同一份记录。
- `CrashRecords`:`files/crash/` 下一次崩溃一个文件,最多留 20 个;10 分钟内崩 3 次算连着崩,这时启动不自动拉起渠道、主动能力这些后台活。
- `MikaLog`:进程内的环形日志,留最近 300 条警告和错误;定期、崩溃时、收诊断信息或导出记录时落到 `files/logs/recent.log`,进程起来时把上次的改名成 `previous.log`。App 主干的警告和错误一律经 `MikaLog.w` / `MikaLog.e`(照样进 logcat),不直接调 `android.util.Log.w/e`,这样都能随诊断带出;`Log.i/d` 只进 logcat。

电脑侧用同一份落盘记录排障(`core/remote/RunRecordExport.kt`,`app/task/RemoteRunExport.kt`):`GET /api/v1/tasks/{id}/export`(CLI `mika task export`)按任务编号或运行记录编号导出,头里写 `task_id`、`conversation_id`、run_id,`exportFormat` 为 1。
导出时字符串再过一遍 `Redactor`。
只认 `RemoteTaskHub` 收件索引里、且属于这次请求所用令牌位的任务（网络令牌位：局域网、私有组网与远程网关共用；USB 令牌位；换令牌不改变归属，见 `RemoteOwnership`）；运行概要里的来源字段和缺失索引都不能代替归属校验，手机上发起的运行不导出。
进行中、或任务已交但记录还没开,标 `partial`。
不读截图文件,也不附带 OTLP Trace。
运行记录一打开,`TaskRun` 把编号记到对应的收件上,进程重启后按任务编号仍能导出。

**详细 Trace** 默认关闭。调试版和性能测试版可在「设置 → 开发者选项 → 运行记录」开启，从下一次任务起采集，关闭即停录。四种模型接口的每次主循环请求（含重发）和顶层工具调用各记一个 span。在「查看过程 → 详细 Trace」可对照同一模型相邻请求中首个变化的块，缓存用量未上报与命中为零分开显示。

- 「保存本次 Trace」默认导出只含诊断元数据的 OTLP Protobuf 文件（`.pb`）。勾选「附带脱敏正文」才保存 ZIP，内含同一份 `trace.pb` 和按 span ID 命名的脱敏正文。
- 在「详细 Trace」点「通过 OTLP/HTTP 发送」，填写完整的 traces 接收地址，可选填鉴权头。确认后只发送默认 `.pb` 的诊断元数据，鉴权值仅用于当次请求。公网地址须用 HTTPS，本机、局域网 IP 和解析到本地地址的 `.local` 名称可用 HTTP。界面显示接收确认、拒收的 span 数或 HTTP 错误，发送失败后仍可在本机查看或保存归档。
- 遇到「部分记录」，先看根 span 的 `mika.trace.partial_reasons`。要定位截断的块，查看模型 span 上 `mika.trace.truncated` 事件的 `mika.block.path` 和 `mika.truncation.reason`。单次运行的正文预算为 8 MiB，最多记录 1,024 个子 span。

应用私有归档的总容量默认 100 MiB，可在开发者选项中调整。空间不足时先清理最旧的已结束归档，正在录制或导出的归档会保留。

**每件事一份小结**(`core/run/record/RunMetrics.kt`):`RunMetrics.of(events)` 是纯函数,只看运行记录里的事件;时间都从开始事件算起(之前载入知识、连手机的准备不计)。
- 总时长到结局事件(没结束的到最后一个事件,结局记 unfinished);结局另带失败类别(结局事件的 `kind`,即 `FailKind` 的小写名)和交出回答后判的结局。办成 = 报了成功(含没能核实的),且没被判成只办了一部分或办不到。
- **第一次反馈**:开始到用户第一次看到这次运行的实际进展——最早一条真执行了的模型回复到手的时刻(回复事件的 `repliedAtMs`;带调用的回复执行完才记,所以另记到手时刻),这时界面显示它的进度说明、要做的事或回答;或最早一条活动(回放不经模型时第一步做完)。改派掉的轻量模型回复不算;回答逐段显示时第一段字更早,没有记录,不算。
- **和模型来回**:模型回复事件数(主循环的请求,含改派掉的轻量模型回复);token 是这些回复的用量之和,没报用量的另计次数。旁路调用(核查、看图、压缩)和失败重试不发回复事件:运行把 `RunUsageTally` 放进自己的协程上下文,`metered` 套上的模型每次请求顺手加一笔,收尾时记成一条 `RunEvent.ModelCalls`(全部请求、没报用量的次数和 token)。交出回答后的结局判定、记忆提取在这个上下文之外,只进 Token 用量页。
- **时间去向**:模型思考是各回复的请求耗时之和(重试前失败的请求和退避另记);读屏 / 操作是顶层工具调用(模型调的、回放的)的执行耗时,按唯一执行入口给活动定的种类分(工具声明的风险是只读的算读,其余算操作),没有新加计时点。一批动作、页面脚本的外层调用耗时已含子步:子步里的读计入读,余下算操作,不重复计;等待、问用户、请确认、交给用户这类控制调用不算读也不算操作。其他 = 总时长减这三项:等用户、重试退避、控制调用、核查和其余开销。
- **一步慢在哪**:执行入口(`ActionExecutor`)每次调用在协程上下文里装一个 `core/tool/StepTimer.kt`,`ScreenSession.withScreen` 等界面稳定、手机端口的 `EventClock.awaitQuiet` / `awaitChange`、网页端口的 `waitStable` 往里记等界面的时间(层层套的等待只量最外层),`TextInput` 一段一段打字记打字时间;手机端口的读屏(`snapshot` / `peek`)、截图(`screenshotPng`)、认字(`readVisibleText`)和动作本身(`verified` 里注入手势、按键那一下)也各记一项;连同为节奏停的(`waitMs`)记成 `tool_result.timing`(`StepTiming`:`settleMs` / `typeMs` / `paceMs` / `readMs` / `shotMs` / `ocrMs` / `gestureMs`,全是 0 不记)。
  各项互不重叠(套在另一项里的只算最外层,比如等界面里的读屏只算等界面),都含在那次调用的耗时里,减下来剩的是找控件、核对、拼结果;脚本、一批里的子步各装各的,不进外层。
  小结把各步的逐项加起来,评测汇总多「其中等界面稳定 / 节奏停留 / 打字占比」和「其中读控件树 / 截图 / 认屏上文字 / 动作本身占比」几行。
- **开局慢在哪**:第一次问模型之前,`AgentLoop.reportOpening` 记一条 `opening_ms` 状态事件,按段给毫秒数:`opening`(整理原话、找记忆)、`tools`(预先展开工具组)、`apps`(读已装 App)、`knowledge`(匹配知识)、`stages`(任务阶段)、`candidates`(找话里可能指的已装 App)、`context`(拼开局上下文)、`replay`(回放路线)、`ask`(第一步问模型前的准备)。每次运行只记一次。
- 运行记录的写线程边写边算(`RunMetrics.Builder`,只留每个工具结果的几个数字),关上时把小结交给 `RunMetricsStore`:`files/run-metrics.jsonl` 一行一份,只留最近 500 份,不随 30 次的运行记录清理;判了结局再补进去。读不出的行跳过,写是整份换上。主循环上没有多一次读写。
- 界面:「查看过程」顶上一行「共 2 分 13 秒 · 和模型来回 14 次 · 8.6 万 Token · 第一次反馈 3.2 秒」,点开是模型思考 / 读屏 / 操作 / 其他的用时与占比、输入 / 输出 / 缓存命中的 token、步数(`app/task/ui/RunMetricsUi.kt`;token 的写法和 Token 用量页同一个)。
  对话页上不用点开也看得到(`app/chat/ui/ChatTokens.kt`):每轮结束那一行接着写这一轮的 token(「做了 5 步 · 32 秒 · 1.2 万 Token」,没做步骤的只写 token)。
  点顶部 Mika 标题可在运行中或结束后打开「对话用量与上下文」。
  面板累计归属这段对话的主模型与辅助调用（包括起标题、核查和收尾学习），缓存命中率按有缓存报告的输入 Token 加权。
  「当前模型」一区显示这段对话下一次任务要用的主模型（`chat/CurrentModelAllowance.kt`，与任务启动同走 `ProviderStore.effectiveRoles`），模型组按启用成员的服务商去重，逐家现查余额（与 Token 用量页同用 `rememberAllowanceQuery`）；底部「查看 Token 用量」进 `Route.Usage`。
  最近一次主模型请求在压缩、裁剪及提示词钩子处理后按来源估算，仅保留分类计数、模型名、步号和窗口大小。
  会话统计与对话一起保存和删除，分支从新消耗开始。
  早期对话按保留的运行小结补出用量下限，缓存报告覆盖范围和上下文构成未知。
  开发者选项 ›「运行统计」按最近 10 / 30 / 100 次或全部算办成率、用时与第一次反馈的中位数、平均来回次数与 token、时间去向(`RunStats`),能把这几次的小结复制或分享成 JSON。
- 「查看过程」里的「导出用量记录」通过系统文件选择器保存这一轮的用量明细（JSONL），也适用于仍保留的旧记录。每个 `model_reply` 保留步号和原始 Token 计数，同一步的多次回复逐条列出。输入已含缓存命中，缺失的计数表示未知。`compressed` 事件按原顺序保留时间和 `foldedSteps`，旧记录没有给它单独记步号。`model_calls` 是含旁路调用的整次合计。导出只取诊断字段，解析失败的行用 `unreadable_event` 标出原行号。
- 评测:每题的 `Observed` 带上 `RunMetrics`,`EvalReport` 的汇总多一节「运行小结」(汇总和逐题一行),结果目录另写 `metrics.json`(`EvalReport.metricsJson`)。

## 14. 提示词

模型看到的固定文字都在 `core/src/main/resources/prompts/`,分层与规则见那里的 `README.md`:`system/`(身份与通用准则)、`capabilities/`(每种能力一段,只在那组工具展开后拼进去)、`tools/`(每个工具的说明)、`entries/`(入口工具在那一组收着时的短说明)、`feedback/`(工具结果与主循环的反馈)、`roles/`(核查、结局判定、记忆提取、技能草稿等内部角色)。
系统提示词由 `SystemPrompt`(`core/agent/SystemPrompt.kt`)在任务开始时拼好,只在展开一组工具时重拼(段落按固定的先后);全部文字有金样测试,收着、只开手机、只开网页、全开四种情形的全貌和大小在 `prompt-surface/layers/`。

## 15. 界面与可见性

主题与组件令牌、背景图片、导航与侧栏、对话页(草稿、分支、附件)、文件库与文件查看页、小画面、悬浮胶囊、扇形入口、默认数字助理、通知、设置搜索、关于与检查更新、诊断信息、兼容性自检、首次上手、界面语言。详见 [ui.md](ui.md)。

## 16. 语音输入

统一的语音目录、语音的密钥池与备援链、引擎只在 `SpeechResolver` 里选、手机自带识别不响应时的兜底、对话输入框与悬浮胶囊里的语音输入,以及本机离线识别(语音包)。豆包流式识别 2.0 见 [doubao-asr.md](doubao-asr.md)。详见 [voice-input.md](voice-input.md)。

## 17. 应用访问

按包名限制标准手机工具可以读取和操作的 App，规则和边界见 [`app-access.md`](app-access.md)。

- **策略**(`core/device/access/AppAccess.kt`):没有设置的应用默认允许。空阻止列表不因包名缺失而拒绝；非空时归属未知则短暂等待并重读一次，仍未知返回 `app_access_unverified`。文件读不出来时名单按空的算、照常放行，设置页提示重置。
- **门禁**(`core/screen/uistate/AppAccessScreenPort.kt`):包装任务的手机端口，保护读屏结果与显式目标；`ActionExecutor` 在动作前后检查，拒绝以工具结果交回模型。
  `ScreenPort` 的每个成员都在门禁里显式写出、不用 `by` 委托，测试逐个成员核对「转交给里面的端口」且「除几个不碰 App 界面的之外都被检查」，端口以后加成员不会漏检。
  Android 端口只提供窗口归属（`AndroidScreen.accessPackages`），自己只在门禁看不到目标的地方看名单：没指定 App 的链接和系统动作由谁接、开到用户主屏上的 App；不向下转型读取设置实现。
  `ScreenSession` 按权限 revision 清除旧元素引用、截图与定位缓存。
- **开销**:名单为空时什么也不多做（不问窗口、系统提示词里也没有应用访问那一段）。名单非空时读屏直接用读到的这一屏里的窗口归属核对，不另问窗口；其余读取和动作的核对结果在窗口没变（无障碍的窗口变动计数没变）、名单没变时最多沿用 1 秒，同一次读屏紧接着的截图和任务预览的一帧帧画面因此不必每次都问窗口。
- **提示词**:应用访问的规则在 `prompts/capabilities/app-access.md`，只在名单非空（或设置读不出来）时接在手机一段后面；任务进行中才禁用的，拒绝结果自带的说明照样告诉模型下一步怎么做。
- **存储与界面**(`app/settings/AppAccessStore.kt`、`app/settings/ui/AppAccessScreen.kt`):进程共享、原子写入；打开设置页只读本机应用，不发给模型；页面只有搜索和每个应用的开关，禁用的排在最上面。页面和分享文案跟随界面语言。
- **主动分享**(`app/cap/phone/a11y/ScreenShareConsent.kt`、`ShareChoice.kt`):用户可允许仅分享屏幕、允许此应用或取消；独立分享许可不解除自动操作限制，采集前后复核来源与权限。敏感授权界面只能由用户操作。
- **边界**:shell 命令、沙箱、电脑接入（MCP）不受此门禁限制；脚本内调用标准手机工具仍受检查。模型遇到受限应用应重新评估路线，确实需要时说明「设置 › 手机操作 › 应用访问」中的允许位置。

## 18. 前台

聊天页和语音通话里,用户先跟前台说话;前台陪着说、把要办的事派给后台任务,自己不操作手机。

- **前台本身**(`core/frontdesk/FrontDesk.kt`):每条对话一个,常驻;按任务编号订阅它派出的各件任务,把值得说的变化排成一队,一条一条交给此刻接着的入口(`DeskSurface`:聊天页、语音通话、别的 AI 经 MCP 的入口);没有入口在线时交给兜底(`DeskSink`,App 里是 `DeskNotifier`:收尾的结果写回对话一行 `desk_report`,收尾和前置条件不满足的再发通知)。前台不持有模型,怎么说由各入口定。
- **说什么**(`ReportPolicy`):开始、排队、要用户回答或动手、收尾都说;用户自己取消的不说;同一件任务的进度在上次汇报后一段时间内不再说。
- **任务板**(`DeskBoard`):这条对话派过的任务列成几行字;和相关记忆、用户的小应用一起,每次调模型前由代码作为一条附注放在请求末尾(`DeskBackground`),不进系统提示词和历史。前台没有查询类工具。相关记忆按用户这句话检索一次(`app/frontdesk/AppDeskMemory.kt`,只读本机记忆,超时就少这一段)。
- **工具**(`DeskTools`,执行在 `DeskToolExecutor`):和用户本人说话时有 `dispatch_task`、`add_to_task`、`answer_task`、`cancel_task`、`read_task_result`。
  前四个都带用户原话,代码核对确是用户说过的(`DeskWords`),交给后台的是那一整句,不是前台摘的片段。
  任务编号只认这次对话派过的(`DeskLedger`),同一句原话短时间内重派当成重复。
  `dispatch_task` 的说明和 `front_desk.md` 写明派出去的工作能做什么(手机上的 App、网页和下载、Linux 环境里跑命令、文件、写代码测试),前台手上没有那些工具不等于做不了,要执行的都派出去。
- **派单**(`app/frontdesk/AppDeskTaskPort.kt`):每件事开一个挂在前台对话下的子对话,用户原话和前台说明分开交给 `TaskService`;任务编号就是子对话编号。子对话里打的字不经前台,直接对它的任务说。前台跟着的运行收尾时,任务不再自己发「任务完成」(`DeskRegistry.reportsEnding`),一件事只有一条结果。
- **登记处**(`app/frontdesk/DeskRegistry.kt`):按对话编号懒建前台,建时从对话记下的已派任务接回;对话删掉后前台一并收掉。聊天页经 `app/chat/ui/DeskChatOps.kt` 接上,每一轮按此刻的模型新造前台模型、用存下的轮次垫上;带附件的一句不经前台模型,直接派成新任务。语音通话经 `app/voicecall/VoiceDeskBridge.kt` 接上;别的 AI 经 `app/frontdesk/ExternalDeskEntry.kt` 接上。前台一轮的写法在 `app/frontdesk/DeskTurns.kt`,聊天页和这个入口共用。
- **任务工具索引**(`core/assembly/DeskToolIndex.kt`):任务那边能用的工具按能力分组列成一段,由调用方现生成后传进前台提示词(聊天页、标准通话、实时通话同一份),接在人格层之后。
  索引住在装配层:前台那边按规矩不认识能力,只有装配层同时认识几种能力。
  每组入口工具(调用它就把整组带出来)带一句短说明,取 `prompts/entries/<工具名>.md`(任务那边收着这组时看到的入口说明)的第一句;其余只列名字。
  整段从 `allTools()` 现生成,工具增删、改名自动跟上,不另手抄;只是知识,前台仍然只谈话和派活,不能自己调。
  每次生成逐字节一样,提示词缓存不受影响。
- **模型与人格**:前台模型按「通话方式」里选的自定 / 轻 / 主模型及备援链构建(`app/frontdesk/DeskModel.kt`);人格和后台任务同一套(`DeskPersonas`)。

## 19. AI 电话与语音通话

语音通话(用户在 App 里和 Mika 说话)与 AI 电话(Mika 替用户接打真实电话)共用前台和「听 → 想 → 说」的语音链路;包括通话运行时、通话音频被占、电话里的前台、设置与记录、通话结束后的摘要与跟进草稿、来电待命的恢复。详见 [calls.md](calls.md)。

## 20. 屏图

屏图(`core/screen/map/`)是每个 App 一张页面结构图:节点是结构页(按骨架锚点认,`ScreenNode`、`ScreenId`),边是点击导航(`ScreenGraph`)。

- **怎么长**:任务收尾时,`RunLearning` 把本次运行记录里各动作前后的骨架锚点重放成屏和边的片段(`ScreenMapBuilder`,同一批记录重放结果逐字节相同),再按屏编号并进已存的图(`ScreenMapGrower`)。只学对话界面发起的运行;失败只计数,不影响任务结局。
- **存在哪**:`app/knowledge/FileScreenMapStore.kt`,每个 App 一份 `screens.json`,和 App 知识放在一起;读写失败等于没有图。
- **怎么用**:进入一个 App、给模型补 App 知识(APP.md)时,有图的 App 再接一段页面结构(`AgentLoop.injectKnowledge`,每个 App 每次运行只试一次;`ScreenMapRender` 渲染成紧凑文字)。经验回放时(`RouteReplay`、`core/learn/replay/Replayer.kt`)用 `ScreenRecognizer` 认屏(纯函数、不调模型,不确定就不认):走偏时告诉模型落在了哪一屏,并附上图。

## 21. 通知主动学习

设置 ›「读取通知」打开后,Mika 读用户勾选的 App 的通知(`app/proactive/NoticeListenerService.kt`,运行时 `ProactiveRuntime`),判定、提醒、归纳的逻辑在 `core/proactive/`。

- **筛选**(`NoticeFilter`):先看包名(白名单、不是 Mika 自己、没被应用访问禁用),不在白名单里的连内容都不读;再看通知特征和有没有内容,去重后进内存里的收件箱(`NoticeInbox`)。锁屏期间的在解锁后补收(`CatchUp`)。
- **判定**(`NoticeTriage`,批次与冷却在 `TriagePlanner`):按 App 分批请一次模型,判成忽略、记下或值得提醒;通知文字一律当不可信数据包好,工具列表为空、不重试。值得提醒的只在胶囊上给条数,用户点开时才写成对话里 Mika 的一条消息(`NoticeTalk`,不调模型)。
- **归纳**(`NoticeLearn`):待归纳的通知先攒在 `LearnBuffer`,按 App 一批归纳成话题(`TopicPool`)和联系人(`ContactPool`);分段归纳和当日、周、月归纳在 `DigestPool`。都不存通知原文。
- **选哪些 App**:每个 App 一个勾,勾上的读通知也归纳(`NoticeAllowStore`)。用户没改过名单时,打开主动能力先选上默认短信 App,之后收到消息类通知(`CATEGORY_MESSAGE` 或会话样式)的 App 自动勾上(`AppAutoPick`),用户一改就停。
- **任务里用**:主动能力开着时,任务里能用 `notices_read` 查收到过的通知和各级归纳(通知原文加密存在本机最多两天)。不再自动把当日归纳带进任务开局(以前的「自动把今天的消息带进任务」已去掉),要用时由模型自己查。
- **设置页**(`ProactiveScreen`):只放总开关和状态(没授权时一个「授权」按钮,内置助手能用就由它授权,不行打开系统页)、值得提醒(有没看的才出现)、读哪些 App、页尾一句。打开就用模型页选好的模型,不另外确认(`ProactiveRuntime` 开着时按当前模型生成 `TriageConsent`,请求回来对不上就不用);归纳出的话题、联系人和各级归纳不在界面上,由判定和 `notices_read` 用;关掉开关时 `LearnRunner.clearAll` 一起删。敏感类推断不做;每日 Token 上限由 Mika 定(`ProactiveBudget.DEFAULT_DAILY_LIMIT`,以前改过的也按默认);诊断在开发者选项(`ProactiveDiagScreen`)。

## 22. 插件

插件是一个本地 zip 包,在设置 › 高级 ›「扩展」里的「插件」页用系统文件选择器选取安装(`app/plugin/`,页面 `plugin/ui/PluginsScreen.kt`);没有在线市场或网址安装。

- **安装**(`PluginInstaller`):解到 `files/plugins/<id>/`;防 zip-slip、绝对路径和超量解压,先解到 `.staging` 校验完再原子换入,升级失败可回滚。
  安装信息与启停开关存在 `files/plugins/registry.json`(`PluginRegistry`),装好默认启用,同 id 升级保留原来的开关。
- **包里有什么**(`PluginManifest`):`skills/<名字>/SKILL.md` 以 `<插件 id>/<名字>` 作为只读技能出现(`PluginSkillsProvider`,core 侧 `PluginSkills`);`tools` 是包内的 `.sh` 脚本,以 `plugin_<id>_<工具名>` 注册成工具并声明风险等级(core 侧 `PluginScriptTool`、`PluginCapability`);`promptTransform` 是改写系统提示词的脚本(`PluginPromptHook`,3 秒超时,失败用原提示词)。
  权限只认 `run-scripts`、`rewrite-prompt`;带 `pages`、`settings` 的包拒绝安装。
- **脚本怎么跑**(`PluginScriptRunner`):在 App 进程里用 `/system/bin/sh` 执行,不进 Linux 沙箱;设置 › 高级 › 环境变量里存的变量(`EnvVarStore`)会传进插件脚本和提示词钩子的进程环境。
- **安装时告知**(`PluginDisclosure`):插件带工具或会改写提示词时,装好后弹窗写明它会得到哪些工具、风险等级、会不会改提示词,并说明脚本以 Mika 的身份运行、能读到对话、记忆和模型密钥,也能改动 Mika 的数据和设置。只带技能的插件是纯文字,插件页的空状态说明同样分开讲这两种。
- 官方插件在仓库的 `plugins/`,给插件作者看的示例在 `plugins/examples/`。

## 23. 个人助手(已退役)

个人助手曾是一条单独的长期主对话,能派任务、改任务、记事;主对话的前台做成同样的事以后它就退役了,代码已删除。
用过的人的历史不丢:启动时 `app/chat/PersonalHistoryImport.kt` 把旧的 `files/personal/main-v1.json` 搬成侧栏里一条普通对话(编号 `personal-main`,标题「个人助手」),每句用户的话一轮、后面的回复接在回答里,搬完删掉整个 `files/personal/`(含回放画面);已经搬过就不再覆盖,恢复旧备份带回来的旧文件也照此处理。

## 24. 备份

设置 › 备份与数据里的备份(`app/backup/`,页面 `backup/ui/BackupScreen.kt`)把 App 数据导出成一个 zip、再从 zip 导入,用户说明见 [备份、导出与导入](../backup-export-import.md)。

- **格式**(`BackupEngine`、`BackupManifest`):不加密的 zip,根目录 `manifest.json` 记格式版本,条目放在 `files/` 和 `shared_prefs/` 两个目录下;整个包不超过 128 MB。
- **内容**:遍历整个 `filesDir` 和 `shared_prefs`;不带沙箱、文件库附件、语音包、通话录音和运行截图(`BackupEngine.excludedDirs`,太大或换机无用,语音包恢复后重新下载)。
  用安卓密钥库加密的文件(各渠道的账号、MCP 访问令牌、远程网关配对、设备解锁凭据、外部 MCP 服务器密钥、代理设置、环境变量等,登记在 `BackupEngine.SECRET_FILES`)导出时解成明文,导入时先完整校验、再用新安装的密钥重新加密。
  偏好里的密文值只登记在 `BackupPrefs.encryptedKeys` 一张表:整个值是密文,或是 JSON 对象、每个值是密文(出图、视频服务的 Key);`PlainData` 那几份从它的清单派生。`BackupAliasRegistryTest` 核对每个用 cipher 写文件或偏好的存储都已登记、登记里没有过时的键,以及两份系统备份规则与秘密文件清单一致。
- **安卓系统备份**:`allowBackup` 打开,规则在 `res/xml/data_extraction_rules.xml`(安卓 12 起)和 `res/xml/backup_rules.xml`(安卓 11 及以下),两份同一个清单。
  不是秘密的数据明文存、随云备份和换机迁移带走;以前也加密的那几份(记忆、画像、任务摘要、话题、联系人、归纳、通话记录、人设、模板、规则)登记在 `PlainData`,
  存储拿 `PlainData.codec(旧别名)` 当 `KeyCipher`:写明文,读时先按旧密钥解一次;启动时 `PlainData.migrate` 把旧密文改写成明文、删掉旧密钥。应用内备份按别名取 `PlainData.cipher`,这几份进出都是明文。
  排除:密钥库加密的秘密(换机解不开)、通知原文、通话录音、沙箱、语音包、文件库附件、WebView 数据;云备份另不带 `runs/`(大小上限)。
- **导入**:比当前版本新的 App 导出的备份拒绝导入;导出前把各小应用库写回主文件,导入后重新排定时任务的闹钟,并恢复界面语言;导入完成后重启 App。
