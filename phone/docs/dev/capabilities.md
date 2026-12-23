# 能力模块

从 [architecture.md](architecture.md) 第 6 节拆出,按代码现状写,带类名和文件路径。

能力由 `CapabilityProvider` 按 `RunSpec` 装配(`core/assembly/RunAssembler.kt`、`TaskTools.kt`),每个 Run 开局装一次:

- 按 `spec.capabilities` 选能力;无人在场的运行去掉追问、确认、接管、建定时、改画像这几个工具;只读运行只留只读工具(外加网页打开地址)。
- 通用工具(`core/general/`)一直都在:`ask_user`、`hand_to_user`、`handle_obstacle`、`end_not_done`、`wait`、`view_past_screens`、`web_fetch`(不开浏览器直接取一页的文字;网页搜索选了 Ollama 时先经 Ollama 取,没取到再直接取;取不到正文时让模型改用浏览器)等。
  条件满足才提供的:`request_confirmation`(花钱前请用户同意;有确认关卡才有:询问模式、有人在场时)、记忆工具(访客模式和评测关掉记忆时没有)、知识与技能查阅(有知识目录才有,`LookupTools`)、`schedule_task`、`spawn_agent`、`history_read`(有运行记录、之前有记过运行的轮次才有)、`notices_read`(读这两天的通知原文,和存着的各天、各周、各月的归纳;主动能力开着、任务是机主自己的(手机上、渠道私聊、定时)才有)、`web_search`(用户在设置里配好网页搜索服务才有;没配时走浏览器)。

除下面几节的 phone、web、sandbox 外,`core/cap/` 下还有:`audio/`(文字合成成音频、存进音乐库;没配声音模型不装)、`image/`(生成、改图、存相册;没配图片模型不装)、`video/`(见「视频」)、`transcribe/`(把工作区里的音频文件转成文字)、`phonedata/`(不经界面直接读写短信、通话记录、联系人、日历、媒体、剪贴板、系统设置等,权限由内置助手一次授好)、`devicefiles/`(列出手机上的文件、记目录用途)、`root/`(已 root 且用户打开时的 root 命令)、`channel/`(把结果发到机主绑定的消息渠道,微信、Telegram、Discord、Slack;工具 `channel_send_owner`)、`wechat/`、`telegram/`、`discord/`、`slack/`(各渠道的 API 客户端)、`mcp/`(MCP 客户端,接用户在「MCP 服务器」里加的服务)。
AI 电话能力在 `core/calls/`(§19([calls.md](calls.md)))。

## phone:手机 App

- **虚拟屏**:任务在一块单独的虚拟屏上操作 App,用户照常用手机。
  虚拟屏由内置手机助手建(`app/cap/phone/display/AgentDisplay.kt`、`app/cap/phone/shell/ShellService.kt`),尺寸与主屏相同;安卓 14 起有自己的焦点,不影响主屏输入(安卓 12、13 上主屏焦点可能短暂丢失,设置里会提示;安卓 12 以下不能操作手机 App,聊天、网页和沙箱照常可用)。
  第一次需要打开 App、链接,或用到系统命令、事件监听时才连接和建屏;只用网页、沙箱的任务不碰它。
  目标 App 在虚拟屏上静音,接管时恢复声音。
  静音靠把该 App 的 `PLAY_AUDIO` 设为 ignore,规则在 `app/task/AppMuter.kt`:Mika 发出启动之前就静上(打开 App、打开另一份、分享、打开指定了 App 或只有一个 App 接的链接、开界面的系统动作;悄悄设好的闹钟、计时器不静),开头几秒也没声;启动被拒就把提前静的还原;之后 Mika 屏上冒出来的每个新 App(从目标 App 里点开的、另一份顶上来的,按无障碍的窗口变化重读 Mika 屏最上面的任务,`AndroidScreen.foregroundApps`)第一次看到就静。
  静音按「包 + 用户」作用(`AppAudioKey`:本来那份是包名,另一份是「包名@用户编号」,内置助手的 `*InUser` 几个接口带 `--user`),分身、工作资料里的那份单独静,不连带用户手上本来那份。
  不静的:Mika 自己;没有桌面入口的系统包(系统界面、选择框、权限框);用户此刻在主屏看得见的(助手 `visibleOnMainScreen`,看不清主屏时按在用算)——静音按包作用,静了用户手上的也没声,这种照实在进度通知上提示「该 App 可能会出声」,静音命令失败时也一样。
  静音命令成功不等于没声(#1211):任务中每 3 秒核对一次系统报告的「此刻真在出声」(助手 `audibleApps`,规则在 `app/cap/phone/shell/AudiblePlayback.kt`:播放器在播,且安卓 14 起记的静音原因 `getMutedBy` / `dumpsys audio` 的 `mutedState` 为空;被 PLAY_AUDIO、App 自己的音量、音量曲线静掉的都不算)。静上了却连着两次在出声,就是这台手机的 PLAY_AUDIO 没拦住:先走第二条路,给它此刻在播的播放器套一条音量恒为 0 的 VolumeShaper(助手 `silencePlayers`,和系统压低别的 App 声音同一条路;恢复 PLAY_AUDIO 时一并撤掉),还在出声才提示「该 App 可能会出声」;Mika 屏上在出声、还没静过的别的 App 照常静。小窗的声音按钮按 `AppMuter.silenced`(真静着的)显示。系统不报静音原因(安卓 14 以前)时不核对,照命令结果算。
  静音一直开着(Mika 内部定的,不给调)。
  任务收尾时 `AudioMute.restoreAll` 把这次静过的全部还原,包括中途静上的;静音前的原模式记在内置助手的记录文件里(`app/cap/phone/shell/AudioMuteLedger.kt`),助手启动时先恢复上次没来得及恢复的。
  静上的 App 之后出现在用户主屏上(被挪过去、用户自己打开、任务停着时切过去),窗口一变就检查(间隔不短于 0.5 秒),当场还回声音(`AppMuter.releaseShownOnMain`),回到 Mika 屏上再照常静;用户在接管里明确要再静的(`muteAgain`)不还。
  几个进行中的任务(主任务、子任务、条件检查)静同一个 App 时,原值只认最早那份(别的任务记录里有就沿用,不把已静的值当原值),收尾时还有别的进行中任务占着就只删自己的记录、不写系统设置,最后一个收尾的写回;崩溃后 `TaskRecovery` 恢复遗留记录时同样跳过仍被进行中任务占着的,三处都在同一把锁下。
  恢复规则:原来明确是 allow/ignore/deny 等的照原样写回,没设置过的写 allow、不写 default(安卓只认 allow 才放声音),只动记录里的包。
- **虚拟屏的方向**:虚拟屏建好后先设成全屏窗口模式(`setFullscreenWindowingMode`,有的系统默认给新屏 freeform),拿不到接口退回 `wm set-display-windowing-mode`。
  Android 16 起主屏熄灭时顶层焦点窗口可能为空,导致系统暂停更新所有屏的无障碍窗口。内置助手为还在使用的可信任务屏共用一块临时小屏,只在主屏熄灭时打开空白的 `ScreenOffFocusActivity` 提供焦点。它不接收触摸,不计入 Mika 前台界面,主屏亮起或最后一个任务屏释放时一同销毁。不支持额外建屏的设备保留原来的任务屏和读屏结果。
  为了不抢主屏焦点,虚拟屏带 STEAL_TOP_FOCUS_DISABLED,有的系统因此不采纳后台屏上 Activity 的转屏请求,横屏 App 被缩在竖屏里加黑边。
  安卓 14 起,有 Mika 的屏时内置助手开一个方向监听(`app/cap/phone/shell/DisplayOrientationWatch.kt`):向任务管理器登记任务栈监听(ITaskStackListener),任务一变就合并成一次扫描(`CoalescedScan`,50 毫秒内的事件只扫一次);登记不上时退回每 500 毫秒扫一次,只在还有 Mika 的屏时扫,屏都放掉后停下。
  每次扫描(`ShellService.syncDisplayOrientations`)在锁里只拍一份 Mika 屏的快照,查任务、读字段、改方向都在锁外,不挡建屏、放屏;对每块 Mika 屏读最上面任务的 letterbox 字段(`appCompatTaskInfo`:15 起有 `topActivityBoundsLetterboxed`,14 直接读任务里的应用窗口宽高,但部分 letterbox 模式不填宽高);尺寸有效时按应用窗口的横竖计算,否则用监听保存的 Activity/Task requestedOrientation 判断固定横竖请求(静态 `topActivityInfo` 不反映运行时 `setRequestedOrientation`,不能替代回调),再和屏此刻的方向算出该转到哪(纯逻辑 `DisplayOrientation.rotation`,一致就不动),用隐藏接口 `IWindowManager.freezeDisplayRotation` 只锁这块屏,接口不可用时退回 `wm user-rotation -d <屏> lock <方向>`;主屏不碰。
  安卓 14 以下不开监听,照原样显示。
  画面这边(`AgentDisplay`、`DisplayFrame`):物理缓冲不变,按屏此刻的方向把每帧转正(`DisplayFrameGeometry`),预览按短边限到 360 像素,横屏不会只剩一条低分辨率画面。
- **任务结束时的 App**:默认留下,不随屏销毁。
  收尾时(`TaskRun` 的 finally,在 `AudioMute.restoreAll` 还原静音之前)`AppsAfterTaskEnd` 把模型标下的去留(`phone_app_after_task`,存在手机端口的 `AfterTaskMarks` 里)交给内置助手的 `finishDisplay`;助手按 `app/cap/phone/shell/AppsAfterTask.kt` 定每个任务的去留:标过的照标的;没标的此刻正在出声就关(先问 `AudioManager.getActivePlaybackConfigurations`,播放器状态为 started 的 uid → 包 + 用户;uid 被隐去时读 `dumpsys audio`;被 Mika 静音的也算在播;都读不到时,正被 Mika 静着的按在播算),否则留下;Mika 自己的页面、不是普通 App 页面的一律关。
  留下的挪到主屏、排在最后面:`WindowContainerTransaction.setHidden(true)` → `moveRootTaskToDisplay(…, 0)`(系统总放在最上面,藏着就不显示、不拿焦点)→ 同一个事务里 `reorder(…, false)` + 取消隐藏;挪完再看一眼出声的(没标 keep 又出声的挪回 Mika 屏随屏关掉),再等 TO_BACK 过渡结束(这期间 `TaskInfo.isVisible` 仍是 true,不能拿某一次读到的看得见当失败):每 100 毫秒看一次,还看得见的每 750 毫秒再 `reorder` 一次,最多等 2 秒,规则是纯函数 `app/cap/phone/shell/SettleBehind.kt`。
  等的时候不占着启动锁(挪和收尾在锁里,中间放开),别的任务照常能打开 App;留下的任务收尾时才记进「留下的」,等的时候下次打开不会拿它,被别的任务拿到它屏上的就不再算留下。
  到 2 秒还看得见的不能留在用户眼前:回到锁里再看一次,仍看得见就挪回 Mika 的屏随屏关掉(挪不回才 `removeTask`,和挪过去又出声的同一条路),结果里记成没留下(原因 `still_in_front`,诊断信息记「still visible on main, closed」);此刻已退到后面的照留。
  挪过去以后取消隐藏没做成的(一直藏着,最近任务里看不见)照留,诊断信息里记「N left hidden on main」,下次打开同一份时挪回 Mika 的屏并取消隐藏;冷启动照常先关掉它。
  屏仍带 `FLAG_DESTROY_CONTENT_ON_REMOVAL`,没挪走的随屏关掉。
  这台系统隐藏或移动本身用不了(接口不在、被拒)时不再挪,照旧随屏关掉,诊断信息里记一行「apps after task: … move not supported」(运行记录里有 `apps_after_task` 的明细)。
  助手记着留下的任务编号和留下的时刻(只在内存里);下次 `startApp`(含另一份)打开同一份 App 时,那个任务若还在主屏后面、用户没在看,就整个挪回 Mika 的屏接着做,不另开;冷启动先关掉它再从头开。
  留下之后用户自己把它拉到过前台(系统记的 `TaskInfo.lastActiveTime` 晚于留下的时刻)的就是用户的了,不再记着,之后既不挪走也不关掉(`KeptTask.userTookOver`,#1049);读不到这个时刻的照旧。
  只释放屏(`releaseDisplay`、助手解绑的 `releaseAll`)时照旧全部销毁。
- **内置手机助手**:一个以 shell 身份运行的辅助进程,经手机自己的「无线调试」启动(`app/cap/phone/setup/BuiltinShellManager.kt`、`app/cap/phone/shell/HelperProcess.kt`;ADB 协议是自己实现的,在 `core/device/adb/`)。
  配对一次即可。
  在系统设置中打开 Mika 的无障碍服务后，手动回到 Mika 并点「我已经打开了，下一步」。
  `DeveloperOptionsProfiles` 能识别到手机的 ROM 时，`DeveloperOptionsNavigator` 会按对应的系统页面开启开发者选项，读取系统开关确认成功后接入无线配对。
  USB 调试还关着时，Mika 会尝试打开对应开关，并等待用户确认系统提示。
  无法识别系统或找不到对应控件时，用户可以回到向导手动完成。
  `WirelessPairingNavigator` 在系统设置的前台窗口定位无线调试和配对码入口。
  Mika 会尝试打开无线调试开关。
  用户确认系统的 Wi-Fi 提示后，Mika 打开配对窗口并读码。
  配对成功且助手连上后，如果系统设置仍在前台，Mika 等配对弹窗收起再带回向导。
  系统页面识别失败时可以自己打开配对窗口，也可从通知或设置向导里输入配对码。
  填码通知(`app/cap/phone/setup/PairingNotifier.kt`,由 `PairingCoordinator` 按助手状态和找配对窗口的进度发)不加屏幕录制、悬浮窗权限,只靠通知本身:「配对」频道是高优先级、带声音和振动,能弹在系统配对窗口上方;频道的重要程度建好后 App 改不了,`PairingChannel.plan` 看已有频道——没有就新建,旧版本建得不够高、用户又没改过(`hasUserSetImportance`)就换新 id 重建,用户自己关掉或调成不弹出的不改回去,由 `SystemStatus.pairingChannel` 交给引导页(`SetupView.notifyIssue`):没允许通知或频道被关时,配对一步的主按钮先是去允许通知 / 打开这个频道的设置页,调成不弹出只提醒一句并给入口。
  `PairingCoordinator.begin` 开始看着配对(找配对窗口、无障碍读码、发填码通知),时限 10 分钟,从最后一次 `begin` 起算(`SlidingDeadline`):点「打开无线配对」或「去无线调试」、引导页停在配对一步时离开(`ON_STOP`,多半是自己切去系统设置)都会再调一次,已经在看就只把时限往后推,不从头再弹通知;找配对窗口的 mDNS(`BuiltinShellEngine.startDiscovery`)也一样,还在找时再调就重新计时。
  引导页开着放久了、从最近任务切去系统设置,照样读得到码、弹得出通知。
  找到配对窗口就发「输入配对码」(无障碍在读码时才晚 5 秒),动作「填配对码」带 RemoteInput(不要求解锁、不给生成的回复);没人填就隔 8、20、40 秒再弹,最多三次,每次都重新响铃弹出,已换成别的内容就不再弹。
  填的码先在本地规范(空格、各种横线、全角数字)并校验 6 位,不对当场在同一条通知里提示、不去试;对的马上换成「正在配对…」(配对开始前一直是它,不按填码前的状态再算一条),成功变「配对成功」后自己消失;码不对、过期或窗口关了,在同一条通知里说去拿新码再填,输入框留着。
  无障碍没开时引导页用三行编号小图示讲这三步,页面里直接填码的兜底照旧。
  设置向导(`app/settings/ui/PhoneSetupScreen.kt`)的状态机是纯函数 `PhoneSetupFlow`(`core/device/shell/PhoneSetupFlow.kt`),打开无障碍设置后，引导会等服务连上并由用户点「开始自动设置」。能自动协助时(`AssistedDeveloperSetup.kt`)系统里没有无线调试的手机,开完开发者选项和 USB 调试就停(`AssistOutcome.NeedsComputer`),把 Mika 叫回前台,引导页换成「用电脑启动一次」;不管自动还是手动,没有无线调试的手机前几步做完就是这一屏(`SetupScreens.pick`)。
  开发者选项、USB 调试、无线调试读到开启时会自动打勾，读到关闭时会停在对应步骤。
  需要手动确认时，向导将确认记进 `SetupInputs.confirmed`。
  用户可以跳过无障碍并手动配对，也可以从通知或向导页输入配对码。
  做完的步骤可以点回去重做（`SetupInputs.revisit`）。
  重开无障碍设置后仍需手动确认，其他步骤检测到开关从关变开后会回到原处。
  成功只看助手是否在运行,不管前面读到什么。
  配对或连接失败(配对窗口关掉、连不上、原因不明)时,按读到的开发者选项和无线调试指出最可能出问题的那一步(`SetupView.suspect`:读到关着,或这台手机读不到),给回到那一步的按钮;用户确认开了无线调试、助手却读到关着不去连时也这样,不一直转圈。
  断开后自动重试(指数退避)。
  找无线调试的连接端口(`core/device/adb/AdbConnectPort.kt`)按顺序试,哪个连上就停:上次连上的端口(存在 App 私有设置里,失效时被拒得很快)、系统属性 `service.adb.tls.port`(读得到才用)、mDNS 查 `_adb-tls-connect._tcp` 得到的每一个本机端口(`NsdAdbServiceFinder`)、扫本机端口(`core/device/adb/LocalPortScan.kt`)、用户在引导页填的端口。
  TLS 上被拒不一定是钥匙不对(有的系统让另一个服务先接住同一端口的第一次 TLS 握手,对谁的证书都拒,紧接着再连才落到 adbd):同一端口隔一会儿再试一次,还不行就接着试其余候选;有端口这样拒了也照样扫本机(跳过试过的端口),因为缓存、属性、mDNS 给的可能是旧端口,上面还有服务回话却不认当前钥匙,adbd 已经换了端口;试遍都连不上、又有端口拒了我们,才报 `BuiltinShellFailure.AuthorizationRevoked`(要重新配对,看门狗不自动重试)。
  扫描是前面几样都不行时的兜底(有的网络拦着组播、有的系统不让 App 读属性):无线调试的 adbd 监听系统随手分配的端口,所以只扫临时端口范围(读得到 `/proc/sys/net/ipv4/ip_local_port_range` 就用它,否则 30000–65535),只扫本机自己的地址——先 127.0.0.1,一个像 adbd 的都没有再扫 Wi-Fi 上的 IPv4 地址,不碰别的设备;`NioPortScanner` 用 java.nio 非阻塞连接,同时最多 200 个在连、每个最多等 150 毫秒,跳过前面试过的端口和 Mika 自己开着的监听(`OwnListeningPorts`,如登录回调);每次扫 1024 个端口、扫完这一段马上核对其中开着的,核对出像 adbd 的就停(不扫后面的段和下一个地址),否则再扫下一段,扫得慢时早就开着的 adbd 也不会因为预算全花在扫描上而来不及核对;开着的端口发 CNXN、回 STLS 才算像 adbd(自己连上自己、别的服务都不会回 STLS),再照常用已配对的钥匙做完 TLS 握手,第一个连上的胜出、记作缓存;扫描和核对合计不超过 10 秒,在 IO 线程上跑,扫的时候 `BuiltinShellManager.scanningPorts` 为真,引导页显示「正在本机查找无线调试端口…」。
  连不上时引导页连接一步有「填无线调试的端口」(数字键盘,1–65535,整段粘了「IP 地址和端口」也取冒号后面),填了就带着它重试一次(`BuiltinShellManager.connectWithPort`,只用这一次;这次不再扫,连上了记作缓存)。
  引导页除了成功,哪个阶段(等用户、正在连、失败)底部都有「稍后再说」,返回也总能离开,不把用户困在这一页。
  几项能力「替我打开无障碍」「不受省电限制」「重启后自动恢复」「自动打开无线调试」默认打开:都要靠已配对的连接才能生效,所以助手每次变成运行中(配对完、掉线重起、App 启动时已配对、开机自动恢复连上)由 `BuiltinShellRecovery.start`(`app/cap/phone/setup/BuiltinShellRecovery.kt`)看着状态,经 `RecoveryPermissions.applyPending`(`core/device/shell/RecoveryPermissions.kt`)补上用户没亲手关掉、还没生效的几项,不弹框,失败只记下给设置页说一句。
  记录(`app/settings/RecoverySettings.kt`)每项分两样:「已生效」和「用户亲手关掉」;旧版本只有前一样,没关掉过的一律按默认打开。
  解除配对收回已生效的几项,不动用户的选择,再配对时照样自动打开,亲手关掉的仍关着;开机自动恢复看「重启后自动恢复」是否已生效。
  无障碍只加 Mika 自己的服务,别的服务不动。
  Mika 的无障碍服务可能因为两种原因停掉:进程被系统杀掉后,系统把它当成崩溃了,设置里还开着却不再绑定;被强行停止时,系统直接把它从无障碍列表里拿掉。
  `BuiltinShellRecovery.start` 同时看着系统列表里有没有 Mika 的服务、服务实例连没连上和助手的状态(都有回调,不轮询);服务没在运行超过 3 秒、又有办法写系统设置时(App 自己有修改系统设置的授权就直接写,不用等助手,无线调试关着也能修;没有授权才等助手在运行),由 `AccessibilityRepair`(`core/device/shell/AccessibilityRepair.kt`)经 `RecoveryPermissions.restartAccessibility` 把它打开:列表里没有就直接加上,有却没绑定就去掉、停一下再加回去,系统就会重新绑定;等服务连上才算修好;加回失败时把原来的列表(连同总开关)写回,仍按失败算。
  开机后用户还没解锁过一次时(`UserManager.isUserUnlocked` 为假)服务本来就绑不上,这时不修,状态卡片也只说解锁后会恢复;收到 `ACTION_USER_UNLOCKED` 后再判断一次,还没连上就照常修。
  用户在系统设置里亲手关掉的不写回:Mika 开着时看到它从列表里没了、过了 3 秒还没回来(没了和断开分两次到、或在等的时候才没了都算),就当用户关掉的,记在 `RecoverySettings.accessibilityUserOff`(跨进程、跨重启记着),之后不再自动打开,直到用户自己再打开(系统设置里,或 Mika 状态卡的修复按钮)才清掉。这是给检测无障碍的银行、支付 App 留的出口(#1485)。强行停止时进程先被杀,看不到它出列表,下次启动时不在列表里照旧当被拿掉来修;自己去掉再加回只停一两秒,不会被当成亲手关掉。别的情况(崩溃后在列表里却没绑定、进程被杀后被拿掉)照旧自动打开;每次卡住最多试两次,还不行就停下,留给界面上手动处理的提示。
  修好了只在设置页那一项下面说一句时间。
  任务接上手机时照常等无障碍服务 5 秒;正要修或正在修(`AccessibilityRepair.phase`)就接着等到修完(最长约半分钟),放弃了才报手机不可用。
  只在安卓 12 及以上启用。
  助手起来后就不再需要无线调试,但重新启动它(重启手机、Mika 更新、助手没了)要靠无线调试,而安卓原版在 Wi-Fi 断开时、重启后都会把它关掉。
  「自动打开无线调试」:看门狗要起助手、无线调试却关着,且连着 Wi-Fi 时,由 `WirelessDebuggingAutoOn`(`core/device/shell/WirelessDebuggingAutoOn.kt`)把 `adb_wifi_enabled` 写成 1 再照常连接;Wi-Fi 连上时(网络回调)助手不在也会这样做。
  只开不关,不碰 USB 调试和开发者选项。
  只由 App 自己写(要有修改系统设置的授权,和「重启后自动恢复」共用,两项都关掉才收回;要起助手时没有别的连接可用),没授权、用户关掉这一项、或这台手机没有无线调试(见 `WirelessDebuggingAvailability`)就不写,界面照旧给手动打开的办法。
  原版在不允许的 Wi-Fi 上会马上把开关拨回 0 并弹框问用户:写完 3 秒内读到拨回就停下,状态报「这个 Wi-Fi 还没允许无线调试」(`BuiltinShellFailure.WifiNotAllowed`),请用户亲手打开一次并勾选「始终允许」,直到换了 Wi-Fi、用户亲手打开、点了重试或助手起来了才再写,不会反复弹框;写入被拒、或连着写了 3 次助手都没起来也停下;两次写之间按 10 秒起翻倍的间隔拉开。
- **Root 启动与 Root 命令**:手机本来就有 `su` 时,设置 › 高级才显示独立 Root 页(`app/settings/ui/RootSection.kt`),能力检测只看通用 `su` 路径,不执行授权请求、不识别具体 root 实现。
  助手启动没有可见开关:用户首次亲手点授权后,`RootControl` 才请求 `su 2000`,并持久化明确的 shell UID 授权结果;`RootStart.of` 在没有历史答复时始终为 Off,所以打开 App、看门狗重启或能力刷新都不会突然弹授权。
  授权后 `BuiltinShellEngine` 优先经 root 以同一个受限 shell 身份起助手,握手、口令和签名核对与无线调试相同;拒绝、无回应、身份不对或 `su` 消失后停止自动请求,只有用户再次点授权才重试。
  无线调试配对仍存在时 root 失败可回退,USB 启动路径不变;解除配对会清掉自动启动请求,并作废尚未完成的授权回调。
  Root 命令是另一项默认关闭的高风险设置,单独请求 UID 0 授权;只有开关与授权都有效时,主任务 `TaskRun` 才装配 `RootCapability`,子任务和条件检查不给。
  `RootCommandClass` 只让确定的只读命令直接执行,修改、删除或无法判定的命令仍走 `ActionExecutor` 的统一审批,输出统一截断。
- **adb 身份(配对钥匙)**:Mika 自己的一把 RSA-2048 钥匙(公开指数 F4)加自签名证书(`core/device/adb/AdbIdentity.kt`),配对时把公钥交给设备,之后每次 TLS 连接出示证书,设备只认配对时那一把。
  钥匙以 PKCS#8 存在 App 私有目录,用 Android Keystore 里的 AES 密钥包一层(`WrappedKeyFile`;`AndroidAdb.keyStore` 清除时连包装密钥一起删)。
  读回不依赖平台给出带 CRT 参数的私钥:只要是 RSA 私钥就取模数,公开指数先用 CRT 形式里的,没有就从 PKCS#8 的 RSAPrivateKey 结构里读,结构里也是 0 才按 F4 补,补之前签名验一次,对不上就当读不出,不拿错的公钥去连;同一份存下的字节读出的公钥和以前一样,升级不用重新配对。
  「没存过」和「存着却读不出」严格分开:`AdbKeyStore.read` 前者返回 null,后者(解不开、文件空或截断、解析不了)抛 `AdbKeyUnreadableException`。
  一个进程里只有一份 `AdbIdentitySource`(`AndroidAdb.identities`),配对(`forPairing`)和连接(`forConnect`)拿到的是缓存里的同一把;没存过就新建并存下;存着却读不出时,连接抛出、记日志(标签 MikaAdbKey)、不动文件,引擎报 `BuiltinShellFailure.KeyUnreadable`(「配对用的密钥读不出来了」,一键修复是重新配对,不自动重试),只有配对这一步会删掉读不出的那把、换新的存下(配对随即把新钥匙交给设备);解除配对(`forget`)删钥匙也清缓存。
  诊断信息里 `adb key status` 一行是这个进程里钥匙的状况(NotLoaded / Loaded / Created / Unreadable 及原因),只看状况、不为诊断去读钥匙。
- **用电脑启动内置助手(USB)**:无线调试配对不成功、或由电脑上的 Agent 来设置时,电脑经 USB 调试跑 `adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.ufo.galaxy.phone/files/usb-start.sh`(`HelperHandoff.usbCommand`:先打开本机 adb 端口 5555,到下次重启前一直开着;`adb tcpip` 返回时 adbd 往往还没重启,所以先停 3 秒;`adb tcpip` 不成也照旧起助手),起的是同一个助手(同样的 `app_process` 命令和参数),交接也走同一个 `HelperHub.offer`,shell 身份、APK、Binder 所在进程、口令和签名指纹的核对一样不少。
  脚本由 `UsbStartScript`(`app/cap/phone/setup/UsbStartScript.kt`)写在 `Context.getExternalFilesDir(null)` 里(App 自己写不用权限,shell 读得到,别的 App 读不到),文字是纯函数 `HelperHandoff.usbScript` / `usbStub`。
  跟着 `HelperHub.shell` 重写,口令被整体作废(`HandoffNonces.resets`,如解除配对)时也重写(`HelperHandoff.usbScriptWrites`;不然助手一直不在时脚本里留的是作废的口令,交接被拒 BadNonce):助手不在时(App 启动、有人要用助手却没有、打开引导页)写带一次性口令的脚本,口令是 `HandoffNonces.usbNonce`——和启动口令、续接口令放在一起,任何一枚被用掉几枚都作废;按墙上时钟 24 小时过期(要跨过重启),还剩一半以上时效就沿用,免得电脑正在跑时被换掉;助手连着时换成不带口令的说明(「已经在运行」,进程不在就请用户先打开 Mika),磁盘上不留能用的口令。
  脚本只在 `id -u` 是 2000 时起;助手用 setsid 另起会话、放进后台子 shell(子 shell 退出后归 init),口令经内建 echo 走管道进标准输入,输出丢掉,所以 adb 会话结束、拔线后 adbd 杀掉它那一组进程也碰不到助手;脚本等 2 秒再用 `pidof` 看助手进程还在不在,说一句「正在启动,打开 Mika 确认」或「没起来,先打开 Mika 再跑一次」。
  没配对时收下助手,引擎记下「是电脑起的」(`BuiltinShellPlatform.usbStarted`),状态照常是运行中,后续(补上那几项能力、打开无障碍)和配对后一样:`commandRunner` 助手在时经助手的 `runCommand` 跑命令,不在才连已配对的 adbd。
  助手起来后,若本机端口开着,Mika 趁用户在手机旁让这个端口认下自己的钥匙(`BuiltinShellEngine.askLocalPort`,系统弹「允许 USB 调试」);认下后重新启动方式是 `HelperRestart.LocalPort`:到下次重启前,助手停了、Mika 更新了,Mika 都经 `127.0.0.1:5555` 自己再起助手,不用电脑和配对;端口不再认 Mika 的钥匙时清掉这个记录。
  手机重启后端口关了,这样起的助手也没了;没配对过时 Mika 自己起不来,新进程先等一会儿(还活着的助手会自己来交接),等不到就报 `BuiltinShellFailure.UsbHelperStopped`(「手机助手已停止」:再在电脑上跑一次命令,或配对无线调试让它自动恢复),开机自动恢复也不去动无线调试;解除配对把这个记录一并清掉。
  系统里没有无线调试时,开发者选项和 USB 调试做完,引导页整屏就是「用电脑启动一次」(命令、复制、等电脑运行)。有无线调试的手机平时不给这条路,只在需要时(`SetupView.usbFallback`,由 `PhoneSetupFlow` 算)在手动清单的当前这一步里放一张卡片「这台手机打不开无线调试?改用电脑启动」,是一句说明、命令和复制按钮。
  需要的情况:系统里没有无线调试(`SetupInputs.wirelessMissing`;原版安卓 11 起开机时总会把 `adb_wifi_enabled` 写成 0 或 1,开着关着都读得到,读不到说明系统没带无线调试,读出错不下结论;华为 EMUI/HarmonyOS 保留这个键却把入口和网络确认框一起删掉,关着时也按没有算,见 `WirelessDebuggingAvailability`);用户在无线调试一步点了「找不到无线调试?」(这一步平时唯一的一行提示);配对窗口一直找不到、连不上、电脑起的助手停了,或用户说开了无线调试、助手却读到关着;停在无线调试一步、配对一步(还没找到配对窗口)或自动连接(`PhoneSetupFlow.stallPoint`)45 秒没有进展(`SetupInputs.stalledMs`,换了地方从头算)。
  前两项要走到无线调试一步才给(电脑启动也要先做完开发者选项和 USB 调试)。
  卡片出现过就留着(记进 `SetupInputs.usbAsked`),到成功为止。
  不拿「写了 1 又被拨回 0」当信号:原版在没被允许的 Wi-Fi 上也会这样(会弹框问用户),正常手机上会误报;华为这类把入口裁掉的机型按厂商判断(`DeveloperSettings.wirelessDebuggingMissing`),不看写入结果;无线调试页面也没有单独的公开跳转入口能拿来判断。
- **Mika 被杀后由助手拉起来**:系统或清理工具结束 Mika 的进程(强行停止时系统还会把 Mika 的无障碍服务从 `enabled_accessibility_services` 里拿掉),悬浮胶囊跟着没了。
  内置助手不跟着死:它从交接时拿到的 Mika 令牌的死亡通知得知(`HelperProcess.onAppDied`),先等 `HelperRestorePolicy.GRACE_MS`(8 秒),这段时间里 Mika 自己回来(uid 重要性监听报它起来、重新交接)就不动手;没回来,就按 Mika 最后交来的心愿(`RestoreWish`,经 `IMikaShell.setRestoreWish`)决定:胶囊设成一直显示、或者死时有任务在跑才拉,否则(比如用户亲手强行停止、胶囊只在任务时显示)让它停着。
  拉的时候先把 Mika 的无障碍服务追加回列表、打开 `accessibility_enabled`(`RestoreCommands.accessibility`,别的服务一个不动;只在用户没在 Mika 里关掉「替我打开无障碍」、并且 Mika 活着时列表里确实有它时才写,用户趁 Mika 活着在系统设置里关掉的不替他打开——列表里没了要过 3 秒才算数,免得强行停止那一下把心愿改掉),再照常重新交接:拿 Mika 交接用的 provider 时系统把它的进程起来(shell 能拿任意 App 的 provider,`content` 命令用的就是这条路;provider 不受后台启动服务的限制,也不显示界面),`MikaApp.onCreate` 照常跑,胶囊、看门狗、无障碍自动打开都跟着起来。
  10 分钟里至多拉 3 次,一拉起来就又死的就停手,等窗口过去;每一步都记在助手的日志里(logcat 标签 MikaHelper)。
  心愿由 `RestoreWishSync`(`app/cap/phone/setup/`)在胶囊模式、任务在跑、「替我打开无障碍」、无障碍列表任一变化或换了助手时交出(`RestoreWishSender` 只在变了或换了 Binder 时交)。
  助手在每次交接时把「上次拉起来的时间、最近几次、上次因为太勤而作罢的时间」报给 Mika(`HelperRestoreReport`);Mika 每次启动时看一眼无障碍服务是不是被拿掉了、或在列表里却 5 秒还没绑定(`A11yStartCheck`,只在服务连上过之后才算),记在 `RecoverySettings`;两样都写进「复制诊断信息」的 Recovery 一段(`restored by helper`、`accessibility on start`)。
  配过对时 Mika 一启动看门狗就起助手(`BuiltinShellEngine.start`:没人来交接就在 3 秒后经已配对的连接起一个,不必等任务要用),这样它才在场;没配对就不去连。
  有的系统会另外关掉后台的 App,设置 › 悬浮胶囊下面一句话请用户在系统设置里允许 Mika 后台运行、自启动。
- **读与操作**:无障碍服务(`app/a11y/MikaAccessibilityService.kt` → `app/cap/phone/a11y/ScreenAccessibility.kt`)按屏读控件树、在指定屏上做手势。
  每次读屏先按控件树判它够不够用(`core/screen/uistate/TreeQuality.kt`):有名字的元素够多、控件大多有名字、App 窗口里没有一大块一个字也没有的区域,才算明显够用,不识别文字;拿不准时用随 APK 自带的文字识别(`app/cap/phone/a11y/PhoneOcr.kt`:ML Kit 的中文和拉丁文两套,界面语言是维吾尔语时再加一套认阿拉伯维文的 Tesseract `ArabicScriptOcr`)读一次,树里没有的字补出三行以上就算缺了一块(partial);树缺了一块或读不到(unusable)时一定识别文字(看不到图的主模型、回答来源和核查、`phone_collect` 都靠它);防截屏页面不识别。
  补上的字(`core/screen/uistate/VisibleText.kt`)先去掉认错的行(置信度低、全是符号、以中文为主的屏上零碎的西文数字串),每行带 0–999 的位置和点击中心;树不够用时读屏结果写上 `treeQuality` 和一句提示:按屏上文字的中心点,没有字的控件(图标、图片、输入框)用看图定位,要往框里打字就给输入它的点或在 element 里说是哪个框,看整屏描述只在看不懂是什么页面时用(它慢好几倍,不拿来找一个控件)。
  主模型能看图、读不清时(「先读元素,必要时看图」已转正)还附上画面。
  识别文字前先等画面停稳(自绘界面几乎不发无障碍事件,事件安静了画面可能还在过渡),认的过程中换了整页就按新的一页再认一次,局部在动(动图头像、光标)照用(`app/cap/phone/a11y/StillFrameRead.kt`);树在读的过程中变了也照样识别。
  树不够用而一行字也没读到时,读屏结果写 `ocr`(empty、illegible、timeout、unavailable、failed),提示改为用看图定位找输入框和按钮。
  输入一般直接写进输入框,网页类编辑区用剪贴板粘贴,用完把用户原来的剪贴板还回去。
  树里没有拿着焦点的输入框时(App 自己画界面),先全选再经剪贴板粘贴,Ctrl+A / Ctrl+V 由内置助手只发到 Mika 的屏(`injectCtrlKey`),之后比打字前后屏上识别到的文字核对(`core/screen/uistate/UnseenField.kt`:多出现一次为一致,前后完全没变为没打进去,其余为核实不了;弹着输入法时键盘上的字不算)。
  不要求弹着输入法:按键发到这块屏拿着焦点的窗口,框不经输入法也收得到;没弹输入法而前后完全没变,多半是焦点不在框上,报 `no_focus` 请模型先点输入框,不再盲目重粘。
  屏上什么都没拿着输入焦点(各窗口里找不到输入焦点)、也没弹输入法时根本不粘,直接报 `no_focus`:没有框接得住,粘了界面别处一动反而会被当成「可能打进去了」(清空同理)。
  清空同样用全选加删除键,没弹输入法而界面没变时同样报 `no_focus`。
  输入、清空也接受一个点(坐标,或看图找到的 `@vN`,和点击一样先核对画面没变):先点那一点、等界面安静,点出了树里看得到的输入框就照常对着它打,否则按上面的办法粘贴,粘贴前的屏上文字在点完之后读;粘贴后前后完全没变报 `point_not_typed`(那一点多半不是输入框),不自动重试,核实不了不按回车(`ScreenPort.typeAt` / `clearAt`、`AndroidScreen.typeAt`)。
  树读不出输入框的屏上不必先点再打:点一下只让框拿到焦点时树和画面都不动,打字的核对才是点中的凭据。
  往一点上打字时那一下点击也过不可逆判定(点到的是发送一类的按钮按点击判)。
  按描述指输入框(`element`)而树里没有对得上的、这一屏的树又缺了一块或不能用时,在执行入口换编号那一步看图找这个框(`Interfaces.bySight`,配了看图模型时;和 `find_visually` 同一套核对,没佐证的标出来),参数换成找到的 `@vN`,之后和模型自己传 `@vN` 一样核对画面、判不可逆、粘贴后核对;结果写 `foundBySight` 和看到的字,省掉先找点再打字的那一轮。
- **等系统回话有时限**(`app/cap/phone/a11y/SystemCallback.kt`):下发无障碍手势后等系统的完成通知(ScreenAccessibility 的 dispatch)、截主屏后等系统的结果(takeMainScreenshot),都是系统不保证一定回话的等待(手势下发后服务被重新绑定、目标虚拟屏没了)。
  手势最多等过整段手势(各笔里最晚结束的一笔)再加 5 秒,到了没回音按已下发处理,成没成由动作后核对看画面——不按失败,失败会让 `touch` 换通道再注入一次;主屏截图最多等 5 秒,到了没回音按截不到(MainShot.Failed,码 -1),迟到的画面马上回收。
  两处各记一行 MikaA11y 的警告日志。
  协程取消照常立即结束。
- **手势的节奏**(`core/cap/phone/GesturePacing.kt`,随机取值、弧线、缓动和网页鼠标的 `InputPacing` 共用 `core/screen/uistate/Pace.kt`):每次落指前停 30–120 毫秒;点按按住 50–120 毫秒(带 `holdMs` 的 `phone_tap` 改成按给定的 500–5000 毫秒原地按住,用于长按菜单),双击每下 40–90、两下之间 80–140(在系统认双击的时限里);点元素时落点在中心附近偏一点(不超过宽高的五分之一、至多 12 像素,窄于 24 像素的方向不偏,总在元素里),按坐标点至多偏 3 像素。
  滑动(`phone_swipe`、`phone_scroll` 退回的手势、单指 `phone_gesture`)起终点不变,两点之间走一小段弧线(偏离不超过距离的 6%、至多 30 像素,多点路径照画好的走),时长在给定值上下浮动 8%,起步慢:短于 800 毫秒的快滑松手时的速度和以前匀速滑动相当(甩出去的远近不变),不短于 800 毫秒的慢拖收尾停稳再抬手、不甩;起终点几乎重合(原地按住)只加长不缩短。
  快慢要每个点有自己的时刻,无障碍手势做不到(系统按路径匀速走),所以有节奏的一笔由内置助手按时刻逐点注入(`injectStroke`,只发到 Mika 的屏),助手注不了时退回无障碍手势沿同一条弧线走;点按仍走无障碍手势,不行再由助手注入。
  双指手势只让时长浮动。
  控件自己的点击、滚动动作(`ACTION_CLICK`、`ACTION_SCROLL_*`)和输入不受影响。
  `GesturePacing.Instant` 和以前完全一样(测试用)。
- **操作节奏**(设置 › 手机操作 › 做事时 › 操作节奏,`core/cap/phone/OperatingPace.kt`,存在 `FeatureFlags.operatingPace`):手势三种都像人,另外三样按它来——「快」(`FAST`,默认:动作之间不另停、打字一次写入、不设屏数上限;限制浏览快慢的 App 由按应用覆盖预置的「像人」照旧放慢)、「标准」(`STANDARD`:打字一段一段、动作之间稍停)、「像人」(`HUMAN`:所有 App 都按慢的那一套停留和打字)。
  每个任务开头读一次(`TaskRun`),评测和真机验收经 `EvalHooks.operatingPace` 覆盖,缺省用「快」(`-e evalPace` / `-e livePace` 换成 `standard`、`human`),不改设置里的;核心的 `toolDispatcher` 默认 `AppPacing.Off`,`AndroidScreen` 默认 `TypingPacing.Instant`,测试照旧跑得快。
  - **打字**(`core/cap/phone/TypingPacing.kt` 纯逻辑):`AndroidScreen.typeText` 找到输入框后先按节奏一段一段写进越来越长的前缀(`ACTION_SET_TEXT`,对任何原生输入框都管用,中日韩文字照样),最后一段全文照旧交给 `typeAndVerify` 整段写入、读回核对、重试。
    拉丁字母每个字 60–170 毫秒,中日韩文字每个字 160–380 毫秒、连着的 1–3 个一起上屏(像输入法选词),标点、空格之后偶尔多停 0.3–0.9 秒;字多时几个字一段、至多 40 段,总时长至多 6 秒(限制操作快慢的 App 和「像人」:90–230 / 220–520 毫秒,停顿 0.5–1.4 秒,至多 60 段、12 秒)。
    一个字不拆开(代理对、附加符号、变体选择符、零宽连接的表情序列)。
    写第一段后读回:框不接受半截字(读回对不上、读不出)或写不进就停下,照旧整段写入。
    密码框、要粘贴才收得到的网页框(`TypingPacing.forField`)和树里看不到的框(粘贴)照旧一次写入。
  - **动作之间的停留**(`core/cap/phone/AppPacing.kt` 纯逻辑,`AppDwell.kt` 接到手机能力上):每个改动屏幕的动作都经唯一的执行入口 `ActionExecutor`,它在执行前问这块屏的能力(`Capability.beforeWrite`,手机能力按 `AppDwell` 停),执行后告诉它结果(`afterWrite`);单步、`do_steps` 一批里的每一步、回放都一样,组合动作(`phone_run` 一类)本身不停、里面的每一步各自停;网页仍按它自己的一页一页的停留(`PageDwell`),不经这里。
    上一个动作的结果里效果是 `done` 或 `place_changed` 算换到了新的一屏,否则是同一屏:标准时同一屏停 0.5–1.2 秒、新的一屏 0.9–2 秒,5% 的机会多停 0.6–1.5 秒,一次至多 3.5 秒;限制操作快慢的 App(App 知识 `pace: careful`,按包名 `GuideCatalog.appPace` 查)和「像人」时同一屏 0.9–2.2 秒、新的一屏 2.5–5 秒,另按模型最近读到的那一屏的字数每字加 15 毫秒读的时间(至多 8 秒),10% 的机会多停 2–5 秒,一次至多 15 秒。
    停留从上一个动作做完算起,模型想、读屏花掉的时间都算在内,只补不够的部分;停了多久和对外动作的间隔一起记成这次调用的等待(运行记录 `tool_result.waitMs`),不告诉模型;停留中用户插了话就不做这个动作,报 `skipped_for_new_message`。
    慢的那一套的新的一屏上停得够久、接下来的动作不按屏上的位置做(返回、按键、按方向滚)时,停留里按 `IdleScroll` 的安排在占了大半屏的可滚动内容正中慢慢划一小段(`AndroidScreen.idleScroll`,慢拖、停稳再抬手;弹着输入法、输入框拿着焦点、上面盖着别的应用窗口、没有够大的可滚动内容时不划),划了几下只进运行记录(`idleScrolls`),模型手里那一屏标成过时(`ScreenSession.movedByMika`)。
  - **屏数上限**(默认不设:`AppPacing.screenCap` 为 null。
    硬停下来问人会让读、汇总一类的任务和定时、主动这类没人在旁边的任务做不完,被拦的风险靠更久的停留去压):给了 `screenCap` 时,限制操作快慢的 App 一个任务里换到新的一屏至多这么多次(往下滚读同一页不算),到了之后在 App 里换屏的动作(点、滑、返回、按键、手势)不做,报和网页同一个 `page_limit`(`core/screen/uistate/DwellStop.kt`,说明里让模型先拿已读到的回答、要接着看就用 `ask_user` 问);打字、清空、滚动、拨滚轮、打开别的 App 照常。
    用户答过话(`Capability.onUserAnswered`)后重新计数;对外动作本身不拦,在这个 App 里做成过一次之后本任务不再设上限(经 `Capability.onOutwardEnd`)。
    普通 App 不设上限。
- **工具**(`core/cap/phone/`、`core/screen/uistate/tools/`):
  - 基本:`phone_observe`、`phone_list_elements`、`phone_tap`、`phone_type_text`、`phone_clear_text`、`phone_scroll`、`phone_swipe`、`phone_back`、`phone_press_key`、`phone_launch_app`、`phone_share_text`、`phone_open_link`、`phone_list_apps`、`phone_screenshot`、`phone_diagnose`。
    默认的纵向 `phone_scroll` 优先用可滚动控件,找不到才退回手势。
    `phone_press_key` 除了导航、编辑键,还能按音量(加、减、静音)和媒体键(播放/暂停、上一首、下一首、停止):这些键整机生效,交给系统音频服务(`app/cap/phone/DeviceKeys.kt`,安卓通用的 `AudioManager.adjustSuggestedStreamVolume` / `dispatchMediaKeyEvent`),不用先打开 App、也不要内置助手的注入权限;电源、Home、最近任务、搜索/助手、相机键不收。
    `phone_open_link` 的设置页认任何 `android.settings.*` 动作,可带 `package:<包名>` 指定某个 App 的页面(应用详情页必须带),这台手机没有的页面报 `link_unresolved`(`core/tool/LinkPolicy.kt`);打开 Mika 自己的页面照旧由确认关卡按「作用在 Mika 自己身上」拦。
    `phone_tap` / `web_tap` 带 `holdMs`(500–5000 毫秒)时长按:手机端控件声明了原生长按动作就发 `ACTION_LONG_CLICK`(不看时长),动作返回成功但画面没动时再原地按住一次(有的 App 自己认按住手势),没有原生长按动作就在控件中心原地按住 `holdMs` 再抬手;只能长按的控件(按住才出菜单的列表行)读屏时也给编号;网页端在落点按下不动到点抬起。
    网页长按等待期间被取消时补发一笔取消触摸,不把页面留在按下态。
  - 查询与复合:`phone_query`(在完整控件树里按文字、资源 ID、控件类型查找,只读文字)、`phone_run`(一串有序命令,每步在当前页面重新定位,可按文字条件决定是否继续;目标缺失、无法区分、切到别的 App 时停下交回模型)、`phone_collect`(逐屏读长列表或聊天并按重叠合并)、`phone_find`(滚动找目标)、`phone_extract`(可见文字、列表行、表单字段;密码不返回值)、`phone_dialog`(读弹窗,只有给出唯一按钮文字时才点)、`phone_wait`、`phone_event`(等待或收集窗口、内容、通知事件)、`phone_gesture`(单指路径或双指)、`phone_set_wheel`(把滚轮转到一个值,见下)。
  - 系统动作:`phone_set_alarm`、`phone_set_timer`、`phone_show_alarms`、`phone_add_calendar_event`(见下)。
  - 其他:`phone_system_command`(经内置助手执行一条系统命令,与 Linux 沙箱分开;10 秒超时;命令在做点、滑、打字、按键、打开 App 这些专门工具做的事,或连着失败两次时,结果里提醒换回专门工具;本任务提醒过之后,再做那几类事的命令不执行(`use_phone_tool`,只回该用哪个工具),用 shell 分享文字(`am start` 带 SEND、不带文件)一律不执行、指向 `phone_share_text`,查状态、读设置的命令不受影响,`core/cap/phone/CommandSteer.kt`)、看图类工具见下。
- **分享文字到 App**:`phone_share_text` 把一段文字按安卓的文字分享(ACTION_SEND text/plain、EXTRA_TEXT,只交给指定的包)启动到 Mika 的屏(内置助手 `startShare`,和打开 App 同样查用户是不是正在主屏用它、别的任务占没占着),之后和 `phone_launch_app` 一样等它到前台、认系统问打开哪一个(装了两份;这个 App 有几个收分享的页面时系统问用哪一个,最上面换成系统包的窗口也算),记下任务。
  它只打开分享页、不发出:收件人和发送键由模型在那一页上点,发送照旧过不可逆操作的确认。
  这个 App 不收文字分享时报 `cannot_share`。
  读不到、打不进字的 App 里发消息、记笔记,先走它(`core/cap/phone/AppTools.kt`、`AndroidScreen.shareText`)。
- **系统动作(闹钟、计时器、日程)**:`phone_set_alarm`(时、分、标签、每周重复的日子、振动)、`phone_set_timer`(秒数、标签)、`phone_show_alarms`、`phone_add_calendar_event`(标题、起止、全天、地点、备注)按安卓的标准接口交给手机上的时钟、日历 App(`AlarmClock.ACTION_SET_ALARM` / `ACTION_SET_TIMER` 带 `EXTRA_SKIP_UI`、`ACTION_SHOW_ALARMS`、日程的 `ACTION_INSERT`,类型直接写明 `vnd.android.cursor.dir/event`;不要日历权限,设闹钟要的 `SET_ALARM` 是普通权限),不用一格一格操作它们的界面(`core/cap/phone/SystemActionTools.kt`,intent 由 `app/cap/phone/shell/SystemIntents.kt` 先写成与安卓无关的 Spec 再换成 Intent)。
  先在 Mika 这边按包管理器查谁接(清单里的 `<queries>` 列了这几种):没有 App 接时报 `not_supported`,模型退回去操作时钟、日历的界面;有几个时用户设过默认的用默认的,否则先挑系统自带的,直接指定到那个页面,屏上不留「用哪一个」的选择框。
  之后交给内置助手启动到 Mika 的屏(`startSystemAction`,只放行这几种 intent,和打开链接一样查接手的 App 是不是正在主屏用着、别的任务占没占着;动作前后照常盯着主屏,开到主屏上的挪回来)。
  接手的页面要求 shell 没有的权限(时钟的设闹钟页要求 `SET_ALARM`)时,助手改为发出 Mika 做好的 PendingIntent:以 Mika 的身份启动、权限按 Mika 查,屏和后台启动按发出的助手查,仍落在 Mika 的屏上(安卓 14 起发出方明说允许后台启动)。
  闹钟、计时器本该悄悄设好:设闹钟前后读系统报的下一个闹钟(`AlarmManager.getNextAlarmClock`,最多等 3 秒),结果的 `check` 为 verified(下一个就是它)、earlier_alarm_first(更早的闹钟挡在前面,看不到它)、not_seen、unknown,后两种和挡住的那种提示用户要确定时 `phone_show_alarms` 看一次;App 却开了自己的界面时报 `screenOpened`,请模型在那一页上确认。
  闹钟列表、新日程等那个 App 到最上面、记下任务;新日程不替用户保存,保存键由模型在那一页上点。
  设闹钟、计时器是收着的手机一组里单用就够的入口(`Entry.Alone`,不展开整组),新日程是展开整组的入口,闹钟列表在组里;风险同打开 App(只改手机上的东西、不花钱,不要确认)。
- **滚轮选择器**:时间、日期、地区这类一格一格转的滚轮,`phone_set_wheel`(滚轮或它此刻显示的那一项的编号、要显示的值)一次调用在端口里转到位,不用模型看一眼滑一格(`core/cap/phone/SetWheel.kt`、`app/cap/phone/a11y/WheelDriver.kt`)。
  给的编号可以是滚轮,也可以是它显示的某一项(自己画的滚轮常是选中的那一项):这时滚轮是往上找到的、和这一项横向对齐的那一列(不少于三项、间距差不多,`WheelMath.column`),同一块里并排的别的滚轮(时旁边的分)不读、不拖;往上找到的能滚的容器要横向罩着这一项的正中才拿来无障碍滚(整页的滚动区不算)。
  量中线之前先等控件停下来(页面打开的动画里量会差一格),之后跟着页面平移走。
  按控件能做什么依次试:滚轮里有输入框(原版的数字滚轮有)就把值写进去、让它失去焦点确认(因此弹出的输入法收起来),读回来,上下的邻居也跟着换了才算数(`WheelMath.adopted`;拿不到焦点、又能滚的不写,直接滚);能无障碍「往前 / 往后滚」(原版数字滚轮一下一格)就读出当前值,按 `WheelSteps` 一批至多 5 下(每下隔 60ms,滚轮吞掉了就改成一下一下)地滚、每批读回重算,数字按数差定方向、看得出循环(…58 59 00 01…)就走近的一边,第一次读回时校正「往前」是变大还是变小,值不动了:看不出循环是这一边到头、目标不在范围里(`at_end`),看得出循环(没有头)是这一下没起作用、交给拖动(`not_moving`),一下转过不止一格、来回越过目标几次就交给拖动,至多 80 下;文字列表目标在眼前按位置差,不在就往一边扫、到头反过来;都不行(App 自己画的滚轮)就读这一列看得到的几项(无障碍读不到就认屏上的字)估一格多高和当前值,手指落在这一列横向正中、往上拖从靠下的一项起(往下拖从靠上的起,可以拖出这一列),按格数慢拖(不短于 1 秒,按节奏走时末尾停稳再抬手、不甩,免得转过头),读回后按实际转过的格数校准一格多高再补拖,至多 5 轮(`WheelDrags`);拖了值不动不算到头,只有看不出循环、往要去的那边已经没有项才是 `at_end`,否则换快划(0.4 秒)再试、只差一格的拖远一点,连着 3 次不动报 `not_moving`,提示模型自己用 phone_swipe 在这一列上划。
  认值、方向、循环、格数、一格多高这些纯算法在 `core/cap/phone/WheelMath.kt`(`"09"` 就是 `"9"`、`"40分"` 就是 `"40"`;选中项的无障碍名字常带状态词,`"已选中，21"`、`"Selected, 21"` 就是 `"21"`,整段只有一个数时取它;文字值也按标点切开的段比;系统单独报的 stateDescription 被拼进名字时先拿掉;只有一项标着 isSelected 时它就是选中的,否则是自己的上下范围盖住中线的那一项,都没盖住(有的滚轮只报上下两格)就按上下紧挨着的两个数推出中间那一格(39、41 中间是 40,59、01 中间是 00,11、1 中间是 12,`WheelMath.between`),推不出才退回离中线最近的;每次滚动、拖动、输入之后都等停稳(隔 0.35 秒连读两次值相同)再读,读到目标后停稳了再核对一次,不对就接着转,停稳的值对上才报到了;报给模型的 `value`、`from` 只留值那一段)。
  结果给 `value`(此刻显示的)、`from`、`attempts`、`method`(text、actions、drag),没转到时报 `wheel_at_end`、`wheel_unreadable`、`wheel_not_moving`、`wheel_not_reached` 并照实给此刻显示的值。
  读屏树里像滚轮的节点标 `wheel: true`(原版数字滚轮控件,或能滚、里面三到九项短值在正中竖着等距排开的,宁可漏认,`WheelMath.looksLikeWheel`、`ScreenReader.isWheel`)。
  能放进一次多步,几个滚轮(时、分)一批设好。
- **装了两份的 App**:同一 App 装在两份用户里(分身、工作资料)时,有的系统打开时先问打开哪一个。`phone_launch_app` 打开后最上面换成了系统包的窗口、窗口里可点的选项提到这个 App 的名字,就算打开了,结果带 `chooser`(选项和哪个是另一份)和提示:按用户说的选,没说就选本来那份,别再打开一次;那个窗口在前台不算被切走,选完 App 到了前台再记下它的任务(`core/screen/uistate/LaunchChooser.kt`、`AndroidScreen.openApp`)。选项旁标的另一份用户的名字仍按 `pm list users` 读。
- **打开另一份 App**:很多系统只在桌面图标上问打开哪一个,程序启动时不问,另一份就永远打不开。
  所以 `phone_list_apps` 给每一份另一份单列一项(同一个包名,名字写成「App 名 (another copy: 那份用户的名字)」,带 `user`),`phone_launch_app` 带上这个 `user` 就打开那一份;不带照旧打开本来那份。
  哪几份用户能用由内置助手按安卓多用户概念判(`core/screen/uistate/AppCopies.kt`,读 UserManager 的 UserInfo、UserProperties,标记用系统自己起的名字:反射 `UserInfo.flagsToString`,不行读 `dumpsys user` 括号里的名字和 parentId,不写死标记位):类型带 private、标记名带 HIDDEN 或 PRIVATE、系统标明对别的 App 隐藏的(私密空间一类),以及访客/演示/临时/停用的,一律不列也不打开;其余的要正在运行且已解锁、不在安静模式、和当前用户连在一起(资料组相同或上级用户就是当前用户),而且看得出是分身(类型带 clone、标记名带 CLONE、或和上级共用媒体)或原版工作资料。
  任何一项读不到都按不满足算。
  有的系统把分身做成带分身标记的完整用户(类型不是原版的分身类型),靠标记名认。
  内置助手的 `appCopyUsers` 给出能用的用户编号和给诊断信息的一行判定(只有编号、标记和标记名、类型、资料组、上级),`startAppInUser` 启动前再核一次,不在之列返回 8(`copy_not_found`)。
  在另一份用户里先查那份用户的启动页(`queryIntentActivitiesAsUser`,不行改问 `cmd package query-activities --user N`),先走桌面打开图标的那条路:ILauncherApps.startActivityAsUser(`LauncherApps.startMainActivity` 背后的接口;系统按调用方查跨用户权限,shell 有 INTERACT_ACROSS_USERS_FULL,包名也和 uid 对得上),带启动到 Mika 屏的 ActivityOptions——有的系统对程序启动的另一份一律先弹「用哪一个打开」,桌面这条路不弹;不行再以那份用户 `startActivityAsUser`,最后退回 `am start --user N --display D -n 组件`。
  系统还是在 Mika 屏上问了(选项名字可能一模一样)时,`phone_launch_app` 自己逐个点选项,读最上面任务所属的用户:是要的那份就算打开;不是就按一次返回让它退到后台(不结束,那可能是用户手上那份)、再打开一次点下一个;都不是就失败 `copy_not_opened`,说开出来的是哪一份,不把错的那份当成功。
  目标 App 装了两份时,每个结果都带 `inProfile`、`profileUser`(此刻屏上那份所属的用户),要的是另一份时再带 `requestedCopy`;开出的是本来那份时明说不是要的那份。
  占用按「包名 + 用户」算(`ShellService.sameCopy`):用户在主屏用着本来那份时不挡 Mika 用另一份,反过来也一样;任务属于哪个用户读不到时算占用。
  冷启动只 `am force-stop --user N` 那一份。
  目标 App 记下任务所属的用户(`TargetApp.userId`),Mika 屏上换成了同一个 App 的另一份也算被切走;并行任务两份分开占;静音按「包 + 用户」作用,目标是另一份时只静那一份,不碰用户手上那份。
  读屏、点按、打字按屏走,不用改。
- **开到用户主屏上的 App**:Mika 屏上的 App 不从自己在这块屏上的页面、而是从后台(服务、跳转、系统的选择器、跨用户的转交)打开另一个 App 时,安卓按默认把它放到主屏(装了两份时还先在主屏问打开哪一个),Mika 的屏上看不出变化。
  每个点、滑、按键之类的动作(`AndroidScreen.verified`)前请内置助手盯着主屏 6 秒(`watchMainScreen`):助手向系统登记任务栈监听(ITaskStackListener,只当「变了」的信号,收到就重看任务列表;登记不上时在盯着的那段时间里每 100 毫秒看一次),记下主屏最上面换上来的任务、它之前在哪块屏、属于哪个用户(`app/cap/phone/shell/MainScreenWatch.kt`、`MainScreenLog.kt`),查询(`mainArrivals`)时再当场看一次。
  动作之后按纯逻辑 `MainScreenSpill` 判:这段时间里冒出来的普通 App 页面(不是桌面、最近任务一类,不是 Mika 自己和桌面 App),不是从别的屏挪过来的(接管),此刻还在主屏,这期间用户没在主屏的桌面或系统界面上点过东西(无障碍的点按事件,只认能处理 HOME 的应用和 `com.android.systemui`;用户在别的 App 里点来点去不算,任务自己正在打开的那个 App 也不算用户开的),也不是原来最上面的那个又露出来,就挪回 Mika 的屏(和接管同一个挪任务的调用 `moveTask`)。
  挪之前再看系统记的最后一次启动(经助手读 `dumpsys activity starter` 的 mLastStarter,`MainScreenSpill.lastStart`):最后启动的正是它、由桌面或 `com.android.systemui` 启动的,是用户自己打开的,不挪也不报(`MainScreenSpill.userLaunched`)。
  这是正面证据,有的桌面点图标不发无障碍点按事件,只看点按会把用户刚开的 App 拉走、显得一开就退回桌面(#1049);新开和把已有任务拉到前面,系统都记在这里。
  这次冒到主屏上的如果是登录验证、账号确认、付款确认一类要用户亲手处理的弹窗,不挪:系统账号登录服务的页面(登记了账号认证器、自己没有桌面图标的包,`AccountManager.authenticatorTypes` 每次现读、查不到 LAUNCHER 入口才算;这种包冒到主屏上的只会是加账号、登录、验证一类页面;有桌面图标的认证器包,比如为同步联系人登记了账号的聊天 App、邮箱 App,不算,照常按别的判据走,`MainScreenSpill.authenticatorUi`;清单里查了认证器服务,让这类包对 Mika 看得见),顶层窗口不是整屏的对话框、底部弹层,窗口里有密码框,或页面本身不进最近任务(`excludeFromRecents`)(`AndroidScreen.needsUserWindow`;窗口的宽或高不到主屏的八成才算不是整屏,隔 300 毫秒再看一次,免得把还在开场动画里的普通 App 当成弹窗),都留在用户屏上、报成 `onUserScreen`、`needsUser` 并提示请用户经 `hand_to_user` 在那边处理;弹窗出现之后用户已经点在上面(无障碍点按事件的包是它)也不再挪(`MainScreenSpill.Tap`)。
  **Mika 从不替别的 App 打开或重新打开 App、系统页面**:打开的一方得一直是原来那个 App(比如购物 App 打开付款 App,付款那边要认是谁打开的),挪任务不换打开的一方,重开就换了,所以只挪不重开。
  动作之前主屏最上面的任务里换了页面,是用户正用着的那个 App 被打开了,不动它;接管中不挪。
  系统在主屏上问打开哪一个的(系统包的窗口,是系统的选择器、或窗口里的选项对得上装了两份的 App 名;各系统的选择框不一定是原版那个,`MainScreenSpill.handling`)**不挪**:挪了屏它要按新屏重建,有的重建时自己关掉。
  它留在用户屏上,动作结果带 `opened`(picker、onUserScreen)、认得出的选项 `chooser` 和提示:系统在用户屏上问,别再点、别替用户选,下一个动作会等用户选完。
  任务在下一个改动屏幕的动作前停住(`TaskRun.awaitUserPick` 接在 `TaskGate` 前面,`AndroidScreen.awaitUserPick`),状态是要你处理的等待(`GateReason.needsYou`,胶囊上是 `CapsuleKind.NeedStep`,「需要你:「<App>」在问用哪个,请在屏幕上选一下」),这期间一直盯着主屏;用户选完(选择框不在了)后看选出来的(`MainScreenSpill.picked`):开到主屏上的普通页面挪回 Mika 的屏接着做,报 inProfile;开在了 Mika 屏上的一并算进来;要用户亲手处理的(窗口里有密码框,或树里读不出东西而截主屏时系统报防截屏窗口,像付款、输密码;只是树读不出的 App 照常挪回,`MainScreenSpill.needsUser`)留在主屏,改成要你处理、可点继续的暂停(「「<App>」要你在屏幕上处理,处理好了点继续」),用户点继续后它还在主屏就挪回来,已经关了就照实说(`byUser`);用户把问题关了(`closed`)就照实说,由模型决定下一步。
  这些结果在下一次读屏里带 `opened`,下一个动作不做、报 `opened_elsewhere`。
  结果里的 `opened`(package、app、pulledBack、onUserScreen、needsUser、inProfile、picker、closed、byUser)配着提示:挪回来了别再点、接着在那里做;挪回来的算目标 App 打开的,不算被切走,效果是换了地方而不是没效果;留在用户屏上(用户正用着)的说别再来、请用户处理;要用户亲手处理的弹窗说别挪回来、请用户在那里点(`needsUser`)。
  装了两份的 App 在问过打开哪一个之后报开的是哪一份(`inProfile` main/other,按任务所属的用户),另一份时提示用户没要就回去选另一个。
  动作过了一会儿才开出来的,下一次读屏前挪回来、读屏里带 `opened`,下一个动作不做、报 `opened_elsewhere`。
  一批动作、手机脚本遇到它就停。
- **接管**:需要用户亲手处理(登录、验证码等)时,`hand_to_user` 发通知;用户点「我来处理」,虚拟屏上的 App 挪到主屏;处理完点「处理好了」或「我自己做完了」挪回去,Agent 先重新读界面核实再继续;「跳过」不算办成(`app/takeover/Takeover.kt`)。多个任务的接管排队。
- **用户打开了任务正在用的 App**:用户在主屏上打开它时,安卓把它的任务挪到主屏,任务暂停在「你打开了这个 App,用完点继续」,点「继续」之后再挪回虚拟屏;Mika 不自己判断用户用完没有,免得当着用户把 App 抽走(`app/task/TaskGate.kt`,发现挪走的是 `DeviceStateWatcher` 每半秒看一眼任务在哪块屏)。定时任务这类无人在场的运行没有人在等「继续」:最多等 10 分钟,到点没人点就以「你打开了这个 App,等了 10 分钟没人点继续」失败收尾(和无人值守时解不开锁屏同一条路),不再占着手机座位;用户在场、只联系得上的运行照旧一直等。

### ChatGPT Skydive

用户自己的 ChatGPT 账号(Mika 不预先按套餐拦,以 ChatGPT 回的为准;被拒 403 时可能是账号没有 Skydive,也可能是请求头里的客户端版本 `SkydiveProtocol.CLIENT_VERSION` 太旧——Plus 开放后旧版本号仍一律 403,换成新的才放行——两者应答相同,页面两种都提示;被拒时 `SkydiveClientVersions` 会去读仓库 main 上的 `docs/skydive-client.json`,有更新的版本号就记下并重试一次,所以官方客户端升级后改这个文件就行,不用发版,并给「重新连接」和「换一个账号」)接 OpenAI 的实时操作模型 Skydive:画面经 WebRTC 推过去,它回桌面鼠标键盘指令,Mika 换成触屏执行。Skydive 没有开放给第三方的接口,登录借用 Codex CLI 的公开 OAuth client(回调固定 `http://localhost:1455/auth/callback`),请求头按 OpenAI 自己的 macOS 客户端写,随时可能失效;默认没有,用户登录了才有。

- 协议、指令换算、会话:`core/cap/phone/skydive/`(`SkydiveProtocol` 消息格式,`SkydiveDriver` 鼠标语义换触屏,`SkydiveConnection` 握手、收消息、执行并回执,下面两种会话共用,`SkydiveSession` 任务里的一次性会话,`SkydiveLive` 实时操控页的常驻会话,`SkydiveSignIn` 登录与刷新)。
- 安卓一侧:`app/cap/phone/skydive/`。`SkydiveWebRtc` 用 libwebrtc 推 H.264(编码器按 `org.webrtc.AnyH264EncoderFactory` 挑手机上有的 AVC 编码器,硬件优先;原生库只带 arm64-v8a,别的架构不提供 Skydive);`SkydiveStage` 是实时操控页自己的虚拟屏,指令和用户触摸都由内置助手直接注入,不走任务那套核实;令牌加密存在 `settings/SkydiveAccountStore`。
- 任务里:登录了就有 `skydive_operate`(能力 id `skydive`),模型把手机屏上的一段操作整段交给它;用不了(套餐、登录失效)时回到普通手机工具。
- 实时操控页(页面 `Route.Skydive`,`skydive/ui/SkydiveScreen.kt`,聊天页右上角 ⋯ 进入,设计稿 `docs/design/prototypes/2026-12-21-skydive-voice-v7.html`):独立一页、不进聊天记录;白底,虚拟屏上除了 Skydive 的手指(小黑箭头)什么都不放,状态写在屏下面两行。
  - 虚拟屏上先放 Mika 的桌面页 `SkydiveHomeActivity`:顶上搜索框(中文名、英文名、包名都认;Skydive 按 Cmd+空格 直接进搜索)、一行「最近用过」(`SkydiveRecents`)、下面三列全部 App,整格可点。搜索后按回车打开排在最前面的那个。打字时话里提到了装着的 App,就把准确名字附给 Skydive(`NamedApp.kt`),开不开由它按意思决定。
  - 底部:左边打字,中间一颗主按钮管会话(在听点了暂停、干活点了停下、暂停点了继续),右边全屏(虚拟屏铺满,顶部一条半透明胶囊显示状态)。「点中间暂停」只教前 3 次(`SkydiveTeach`)。
  - 暂停是真正断开 Skydive(不推画面、不耗额度),虚拟屏留着;2 分钟没动静、Mika 退到后台也自动暂停,后者回来自动续上(`SkydiveController`)。
  - 每次连上先发一条只给它看的说明(`SkydiveProtocol.phonePrimer`):这是安卓手机;点了输入框直接打字(虚拟屏上不弹键盘、不显示光标,它看不到就不敢打字);发消息点发送按钮;返回用左上角箭头。任务里的 `skydive_operate` 同样带上;怎么开 App 那句按这块屏有没有自己的桌面(`SkydivePort.launcher`)给,任务的屏没有。
  - 执行:滑动按距离定时长、终点停一下再抬手(不甩,`SkydiveDriver.settledStroke`);点在空白时靠到 24dp 内最近的可点控件(`TapSnap`);打字先用无障碍对焦点输入框粘贴、再直接写、最后才 Ctrl+V。快捷键它分三条发(`computer.hold` cmd、`computer.press` character=a、`computer.release`,release 和松开鼠标是同一条;系统快捷键按名字发,如 `computer.hotkey` name=spotlight),走 `ScreenPort.pressChord`(Cmd 当 Ctrl;内置助手目前只会按住 Ctrl),按不了就回失败,不把字符打进输入框。
  - Skydive 在这个模式下不开口说话(实测没有声音),声音开关只在右上角 ⋯ 里。

## web:内置浏览器

- WebView 渲染在 App 自建的私有虚拟显示上(`app/cap/web/WebHost.kt`),不占手机屏幕,也不需要内置助手;默认用桌面版页面(`app/cap/web/cdp/DesktopProfile.kt`),可按网站记住桌面版或手机版(`web_site_mode`)。
  用户在 Mika 里选定了界面语言(不是跟随系统)时,网页按这种语言请求(`app/cap/web/cdp/PageLanguage.kt`):经 `Emulation.setUserAgentOverride` 的 acceptLanguage 换 Accept-Language 和 navigator.language(s)(如 English → `en-US,en`),桌面版加在桌面身份上,手机版照搬 WebView 默认的 UA 与 UA-CH、只换语言;第一页在会话设好之前就发出去了的,设好后重新加载一次,中途换了语言的标签在下一次主文档加载前换过来;跟随系统时不覆盖,发系统给的那串。
- 通过 WebView 的 DevTools 协议操作页面(`app/cap/web/cdp/WebDevtools.kt`),点击和输入是真实输入事件;连不上时退回注入的页面脚本。从不打开 Runtime 这一组(`Runtime.enable`):开着它时页面察觉得到挂着调试器,真机上有的网站因此一直重载;读脚本和页面脚本只用隔离世界和求值(页面脚本的 mika 调用经世界里的发件箱、由一直挂着的取件求值交回,不用要开 Runtime 的绑定),世界没了靠主框架换了文档(`Page.frameNavigated`)和求值报上下文不在来认。
- 读屏交给模型的网页元素带状态(`ScreenJson`:手机的状态位在窗口树里,没有窗口树的快照写在元素上):`states`(checked、selected、expanded、pressed、disabled,页面脚本按原生属性和 aria 读,融合时并上无障碍树的)、`editable`、`scrollable`、`focused`、`secret`;链接带 `href`(只收 http(s),和当前页同一来源的只写路径)。
- 读屏脚本(`app/src/main/assets/web/page.js`)的元素树里,密码框,以及 autocomplete 标着银行卡号、安全码、有效期的文字输入框和 textarea,只报填了几位,不带值(验证码框 `one-time-code` 照常读值,读脚本 `web_script` 同一条规则;手机读屏同样只遮密码框);这种 textarea 里的字也不进读页和摘要的正文。打字后的核对照旧在 App 里读值比对,不交给模型。
- 标签页池:每个任务最多 4 个,全局最多 8 个(`app/cap/web/WebTabPool.kt`、`TabBudget.kt`)。页面要跳到外部 App 的链接不跳。
- 下载落到当前对话工作区的 `downloads/`,不打开不安装;上传只交工作区里的文件(`WebDownloads.kt`、`UploadStaging.kt`)。
- 只读脚本:`web_evaluate_js` 在页面的隔离环境里运行,页面对象是只读包装,写、点、跳转一律拦下,也不能联网(fetch、XMLHttpRequest、sendBeacon、WebSocket、EventSource、new Image() 一类报 blocked_network,DevTools 上见到它发出的任何请求也让这次以错误结束;页面背后的数据用 `web_capture` 读页面自己收到的响应),密码框一类的秘密输入框读出来是 `***`(同源 iframe、shadow root、template 里的也一样),它们自己接口上只有类型、名字这类页面定好的属性照读,innerHTML 一类、含秘密 textarea 的外层元素的 textContent 一类在一份不属于任何窗口的副本上打码(不构造页面的自定义元素),秘密 textarea 的子文本节点、秘密输入框的 value 属性节点读出来也是 `***`,拿到以后脱离了页面也是;按 value 属性选元素报 invalid_selector,选择器先照 CSS 的规矩还原(转义、注释、命名空间)再判断,带 `url(` 的一律拦,`web_script` 的 `mika.query` 用同一套(`core/cap/web/ReadScript.kt`、`SelectorPolicy.kt`)。
  站点命令(网站知识里带 `/* mika-command` 头的脚本,`core/learn/knowledge/SiteCommands.kt`)经 `web_run_site_command` 同样只读运行;目前内置知识里没有站点命令,这个工具不出现。
  `web_script` 跑的脚本拿不到页面,只能经 Mika 的动作入口操作。
- 登录状态:网站登记表 `SiteRegistry` 记访问过的站点、是否登录过、是否被验证拦过;设置里不再列网站、也不给退出(`app/cap/web/WebLogin.kt` 留给标签池清理用)。网页接管把同一个 WebView 挪到主屏的全屏页面(`app/web/WebTakeoverActivity.kt`),表单与登录流程原样保留。
- 用户自己用的浏览器(侧栏「浏览器」,界面在 `app/browser/ui/BrowserScreen.kt`、`BrowserStart.kt`、`BrowserPageParts.kt`,标签在 `app/browser/UserBrowser.kt`):一个看得见的 `WebTab`,和 Agent 的标签同一个网页配置(Cookie、网页存储),在这里登录了 Mika 办事时也是登录的。
  平时它不进任何任务的标签池、不占标签上限,也不走网页接管那一次会话(`WebHandover`),任务的标签和接管照常进行;用户在页面上问 Mika 时借给那个任务(见下一条)。
  **身份**(`BrowserIdentity`):自己浏览默认手机版;在「更多」里换成电脑版的网站记在 `UserSiteModes`(`browser_site_modes.json`,子域名跟着上级走),下次也用电脑版,和 Agent 的那份(`SiteModes`)分开存;从常用网站打开还没登录的网站是「给 Mika 登录」:整个标签照 Mika 办事时那一版走(`WebDevtools.agentWantsMobile`,默认电脑版),登录留下的 Cookie 和 Mika 办事时看到的网站是同一版,顶上一条横幅「给 Mika 登录 · …」带「登录好了」(用 `LoginProbe` 看一眼:看出没登录就提示,看出已登录或看不出来就信用户、记成已登录、回起始页),页面加载完也照常自己看,看出登录好了横幅收起。
  规则只装在这个标签上(`WebDevtools.setModePolicy`,每个标签一份,null 时按 `SiteModes`),Agent 标签的身份不变。
  这个标签是用户亲手看、亲手点的(`WebDevtools.setHandOperated`):电脑版时 UA、UA-CH、身份补丁照旧,但不加视口仿真(Agent 标签用它把整页缩进视图、定死缩放),交给 WebView 自己的宽视口与总览模式,打开时整页缩进屏幕、双指能放大(`DesktopProfile.viewportCall`);换版本时经 `beforeLoad` 把 UA、宽视口和仿真换好再重新打开当前页,中途点到别的网站时由 `onPageStarted` 照规则换过来并重载。
  **起始页**:顶栏只有返回和「浏览器」;一个大搜索框(下面一行「用必应搜索」,点开可在内置引擎之间换,也可以加、删自定义引擎),输入时下面是联想(`StartPageModel.suggestions`:第一条搜这句话,像网址的是打开它;后面是最近打开里标题或网址对得上的);「常用网站」一行四格(`BrowserFavorites.combine`):用户自己加的在前,后面是站点登记表里的网站,同一网站(可注册域名)一格、打开最短的主机名,这个网站任一主机名登录着就带小绿点(下面一句「已登录，Mika 办事时也能直接用」),最后一格「＋」提示去「更多」里加;「整理」或长按进整理,图标轻轻抖(关了动画不抖),× 移除,「完成」退出。
  常用里只记用户的改动(`browser_favorites.json`:自己加的、移除的),移除只是不显示,登记表、登录状态和 Cookie 都不动。
  「书签」是用户存的具体网页(`PageBookmarks`,`browser_bookmarks.json`):网页「更多」里加入或移除,起始页列最近 5 条、「全部」打开书签面板,整理时可改标题、删除。
  「最近打开」是起始页列出的最近 10 页(`RecentPages`,历史最多留 500 条,同一网址不计 # 只留最近的),标题右边「全部」打开历史面板(整理时删单条、清除全部);搜索写成「搜索：<词>」,网页是网站图标、标题和网站名,右边是相对时间(「10 分钟前」「今天 11:20」「昨天」「10 月 21 日」),标题右边「清除」。
  网站的名字和图标(`SiteLooks`):页面加载完读页面声明的网站名(og:site_name、application-name),没有就取标题里的一段(首页取开头、别的页取结尾),来历更可靠的才换;图标是 WebView 收到的网站图标(`WebTab.Listener.onIcon`),缩到至多 128 像素存成 PNG;都记在主机名上,可注册域名上还没有(或更差)时也记一份,同一网站别的子域名也认得。
  都没有时名字取可注册域名去掉后缀(shop.example.com → example),方块是按主机名固定选的底色加第一个字。
  **网页**:顶上是关闭(回起始页)、地址栏(平时是锁和网站名,搜索页是搜的词,电脑版时带「电脑版」小标签;点了展开成完整网址可改,「取消」收回)、刷新 / 停止和 2dp 进度条;下面是后退 / 前进 / 起始页 / 分享(系统分享面板,网址加标题)/ 更多。
  「更多」面板:网站(图标、名字、主机名)、刷新、复制链接、在其他浏览器里打开、加入常用网站 / 从常用移除、换成电脑版 / 换回手机版(这个网站下次也这样)。
  系统返回键先在网页里后退,退不了时这一页是页面弹出的窗口、打开它的那一页还开着,就关掉它回到那一页,否则离开浏览器页、标签留着(起始页上的空标签、从 App 里别处的链接打开的那一页先关掉再离开);起始页上整理、输入中先退出它们。起始页顶栏的返回箭头和系统返回键同一走法。
  **多标签**:`openTabs` 保存打开的标签,页面弹出的窗口也在里面,标签面板可切换、关闭、新建(新标签先显示起始页);切换离开借给任务的标签时交给任务接着用。
  起始页顶栏和网页「更多」里都能打开标签页、历史记录、清除浏览数据;网页「更多」里还有页内查找(用 `findAllAsync/findNext`,显示第几处/共几处)。
  清除浏览数据可分别清历史、Cookie 和网站数据(会退出所有网站,包括 Mika 办事时用的)与缓存。
  视频全屏(`onShowCustomView`)用全屏对话框盖住整屏,隐藏系统栏,退出时恢复。
  地址栏和搜索框的输入由 `AddressInput` 判断:带 `://` 的原样打开,localhost、IP 补 http://,像域名的补 https://,其余用当前选的搜索引擎(内置 `SearchEngine`:必应、Google、DuckDuckGo、百度;也可加自定义的 `CustomSearchEngine`,网址模板里用 %s 代表搜索词;选择和自定义引擎都记在 `browser_search_engines.json`);打开前过 `WebUrlPolicy.checkNavigable`,打不开的给一句提示。
  页面加载完停一会儿用 `LoginProbe` 看登录状态:登记表里有的网站按看到的记上或去掉,没有的看出已登录才记上。
  页面弹框(alert / confirm / prompt / 离开确认)在这里弹给用户回答;开新窗口(`target=_blank`、`window.open`,只认用户点出来的)是标签列表里紧挨着当前页的一个新标签、切过去,弹窗里还能再开;打开它的那一页留着(`openers` 记着谁开的谁):「用第三方账号登录」这类弹窗登录完要把结果交回打开它的页面;弹窗关掉自己、或关掉弹窗这个标签时回到打开它的那一页,先关掉的是打开它的那一页时弹窗留下、成了普通标签;跳 App 的链接(`intent:`、`weixin://` 这类自定义协议、`tel:`、`mailto:`、应用商店链接;页面上点的和地址栏里输的同一条路)按安卓通用的 Intent 解析(`AppLinks`):有 App 能接就问「要在「X」中打开吗?」(不止一个 App 能接时问「在其他应用中打开」,由系统让用户选),点「打开」才交给系统;没有 App 接时,`intent:` 里网站给了 `S.browser_fallback_url`(只认 http(s))就在这个标签里打开它,链接写明了包名就问要不要去应用商店,都没有就提示打不开;借给 Mika 的那一页照 Agent 的规矩不跳。`tel:10086` 这类号码协议冒号后全是数字,不当成「主机:端口」(`WebUrlPolicy`);下载交给系统下载(`DownloadManager`,文件存系统「下载」目录,带上标签的 UA 和 Cookie),起始页顶栏和「更多」里的「下载」打开下载面板,问系统要列表,可取消、打开、分享、删除(`blob:`、`data:` 这类网页自己生成的链接系统下载服务取不到:`data:` 由应用直接解,`blob:` 由页面读出——每个标签建好时就在文档开始注入一份只装下载部分的页面脚本(`PageScript(downloadsOnly = true)`,和 Agent 下载同一套 `readBlob` / `downloadName`,不挂读屏用的 DOM 监听);页面脚本包住 `URL.createObjectURL` 记下网址对应的 Blob,网页点完下载马上 revoke 的网址也读得到(revoke 后再留 30 秒,至多记 32 个)。
  内容由应用写进同一个下载目录,超过 20 MB 的给一句提示);网页要选文件、摄像头、麦克风、定位时,用户自己看的标签弹系统选择器或问用户(同意后把对应的 Android 权限授给网页),Agent 的标签照旧拒绝。
  网页视图放在进程里:转屏、离开浏览器页再回来都接着用(离开时视图摘下、等界面回话的选文件和权限请求作废),只在用户关掉标签时关;借给任务的那一页离开时交给任务(见下)。离开时留着的标签里在播的视频、音频暂停,回来后要自己再点播放。
  从常用网站打开、Mika 叫用户去登录(`openFavorite`)时,此刻看着网页就开在新标签里,不换掉用户正在看的页。
  清缓存(这里和设置 › 备份与数据 › 存储占用)经 `WebSites.clearCache`:缓存整个网页配置共用,有开着的标签用它清,没有就临时开一个看不见的标签清。
- **在浏览器页上问 Mika**(`app/browser/ui/BrowserPageAsk.kt` 的界面和 `PageChat`,`app/browser/PageLoans.kt`、`PageConversations.kt`、`PageAskModel.kt`):网页(不是起始页)底下多一条「✦ 问问 Mika，或让它在这页做点什么…」(PageAskBar);选中网页上的文字时,文字选择菜单里多一项「问 Mika」(`PageFrame` 包一层网页内核的选择菜单回调,点了先读出选中的字再收起菜单),选中的字挂在输入框上面,随这句话带上。
  - **这句话怎么写**:最前面一段英文说明是哪一页(`core/agent/AttachedPage.kt`:`[Web page I'm viewing in Mika's browser. It is attached to this task as your current web tab.]`、Title、URL、选中的字每行以「| 」开头、`[End of page]`),空一行后是用户的原话。
    原样存进对话、交给任务,模型看到的就是这样;只有从浏览器页开始的任务带它(插话里带着新选中的字时也写成同样一段)。
    对话页在气泡上面画「网页 · 网站」和选中的字(SentPage),标题、列表、通知、起标题的模型都不带这一段(`ChatCopy.plainTitle`、`ScreenCopy.plain`、`ConversationTitler`),语言提示、回答的语言检查和记忆引文也不带(`WebCapability.userWords`)。
    带着它的任务开局就展开网页一组(`WebCapability.preload`);网页能力说明里有一段「The user's page」:「这一页」就是借来的标签,直接读、直接做,不再打开它的网址;用户看着它,只按需要改动;打开别的网页另开新标签。
  - **接着哪个对话**(`PageConversations.pick`):同一页(网址相同,不计 `#` 和结尾的 `/`)上问过的接着最近那个,不论隔多久;否则同一个网站(主机名相同)2 小时内问过的接着最近那个(一路点下去还是同一件事);都没有开新对话。
    输入条上面一行「接着「…」 · 新对话」可以换成新对话。
    对话从哪一页开始记在对话文件旁边的 `.page` 文件里(`ConversationStore.pageOrigin`,JSON:url、host、title;旧对话没有它,删对话一起删),在同一页上再问时换成最新那一页;侧栏里这种对话标题后面一个「网页」小标签,下面一行是网站(`DrawerConversation.site`)。
  - **借标签**(`PageLoans`,只在主线程):一问先「答应借」给那个对话(`UserBrowser.lend`),任务开跑时来取(`TaskRun.execute` 里 `UserBrowser.claim`,只有界面发起的任务;这时页面还开着才借得到),同一时间只借出一份。
    借到了就当场建好网页这一套(`LazyWebPort.prepare`)、把这个标签借进任务的标签池(`WebStack.borrow` → `WebTabPool.attachExternal`):它成为任务的当前标签,网页工具读它、在它上面操作,和池里的标签一样;但不挂到任务的网页显示上(它在浏览器页里)、不算每任务和全局上限、不被腾位置或内存回收关掉,池也不接它的监听(下载、弹窗、登录探查仍归浏览器页)。
    任务里打开网址(`web_navigate`)不换走用户的这一页,另开新标签(`WebScreen.navigate`);用户的页面开、关弹出的窗口时,借的跟着换成看得见的那个(`PageLoans.swapped` → `WebStack.swapBorrowed`)。
    任务结束时还回去(`PageLoans.end`,在关掉网页这一套之前),页面留在用户眼前;池关它(`web_tabs` 关、任务结束)也只是还回去(事件 `returned`),不销毁。
    用户关掉浏览器页(包括「在聊天中打开」离开浏览器页)时页面交给任务接着用(`PageLoans.closing` → `WebStack.adopt` → `WebTabPool.adopt`):同一个 WebView 成为任务的普通标签,挂到网页显示上,滚动、表单、单页应用的状态不丢,任务结束时随别的标签一起关;任务不收(已崩)才由浏览器页关掉。
    浏览器页的标签编号各不相同(`browser1`、`browser2`…),页面和它弹出的窗口可以先后借给同一个任务。
  - **借来的标签和 Agent 自己的标签的不同**:它是用户亲手看的(`setHandOperated`,电脑版也不加视口仿真),页面坐标按它在界面上的真实大小算(`WebScreen.viewSize`),DevTools 的点击按视觉视口换算;用户双指放大过时,读屏之前先缩回整页(`WebScreen.unzoom`:视觉视口比排版视口窄或挪开了就 `zoomOut`,至多 12 下),编号的坐标才和屏幕对得上。
    截图不从网页显示取,直接把这个视图画进一张图(`WebScreen.viewFrame`,和视图像素一一对应,不含盖在上面的对话面板)。
    停留时不轻滚它(`idleScroll`)。
    画中画、胶囊此刻不放网页画面(`WebPreview` 按接管中算)。
    要交给用户处理(人机验证、登录)时不挪到接管界面:它本来就在用户眼前,只锁住、等用户在浏览器页的面板上点「处理好了」(`WebStack.showForTakeover`、`returnFromTakeover`)。
  - **用户一摸就暂停**:网页视图的容器(`PageFrame.dispatchTouchEvent`)只收经窗口送来的真实触摸;Mika 自己的输入不经过它(DevTools 的鼠标键盘直接进页面,`WebInput` 的原生触摸直接发给网页视图),所以不会把自己的动作当成用户在操作。
    手指按下 → `UserBrowser.userTouched` → 借着它的任务(`TaskRun.userOnPage`):此刻正在干活、借来的页面是当前标签、又不是正在手机屏上操作时,`TaskGate.onUserOnPage` 记下,当场显示暂停(`publish` 把在跑显示成 `Held(paused, 你在操作，Mika 已暂停)`),下一个会改动屏幕的工具之前停在关卡(不论哪种屏);用户点「继续」(`TaskService.resume`)当场解除,循环还没走到关卡时按它此刻的状态重新显示。
    等用户回答、接管中等别的状态下摸页面不暂停。
  - **界面**(PageAskOverlay,纯逻辑在 `PageAskModel`):用户一问,网页下半截盖上半屏对话面板(PagePanel,网页区域高度的 58%),上面露出来的网页就是 Mika 正在操作的那一页;Mika 在干活时页面四周一圈淡紫光边(PageGlow,不挡触摸)。
    面板顶上是网站名、「从这一页开始 · 页面标题」、「在聊天中打开」(和点通知同一个入口 `TaskService.openAppIntent`)和收起;中间是这个对话的来回(和悬浮胶囊的对话卡片同一套:`CapsuleThreads` 排、ThreadList 画,任务的样子按 `ChatViewModel.reduce`、`CapsuleModel.cardRunOf` 推);干活中下面是步骤(`Steps`),每步前面标「网页」或「App」(那一步的活动对象是「网站 …」还是包名);要你点的按钮(回答选项、同意、我来处理、继续)和胶囊卡片同一套(`Pinned`);最下面是输入框:在跑时是插话(和对话页同一条路,`TaskService.start` 带这句话的编号),右边是停止键;Mika 问你时是回答;结束后是在这一页上接着问。
    页面在你手上(接手中)时是「处理好了」。
    面板收起、那件事还没结束时底部是一张小卡片(PageCard),点了展开;你一摸页面而暂停时面板收成这张卡片(写「已暂停」和「继续」),顶上一条「你在操作，Mika 已暂停 · 继续」(PausedBanner);Mika 新要你回话(回答、同意、接手、动一下手)时面板自己打开。
    任务是完整的 Mika 任务:别的网页在任务自己的后台标签里开,别的 App 在 Mika 的后台虚拟屏上操作,用户留在浏览器里;每次都是聊天列表里的一个普通对话,结果和别的任务一样进对话、发通知。
    关掉浏览器页不停任务。
    元素高亮没有做(只有光边)。
- **任务结束后留下一页**(`web_keep_open`,`core/cap/web/KeepOpen.kt`;`app/cap/web/PageKeeper.kt`,纯逻辑在 `KeptPageSlot.kt`):默认任务结束时关掉这个任务的全部标签和它那块网页显示(`WebStack.close`)。
  用户要页面在回答之后接着运行(接着播放、挂着别关)时,模型对那一页调 `web_keep_open`(带理由;`keep=false` 撤销),此刻只在 `WebScreen.keepMark` 记下是哪个标签;网页能力说明里写明「任务结束就关,要留先标,回答里如实说留着还是关了」。
  借来的(用户自己的)那一页本来就不随任务关,报 `users_page`。
  - **交出**:任务收尾时 `WebTabPool.closeKeeping` 先把那一页从池里拿出来(`release`:不销毁、不从显示上摘下、也不把别的标签挂上去顶掉它),再关这个任务别的标签;那一页连同它挂着的那块私有显示(`WebHost`)一起交给进程里那一份 `PageKeeper`(`WebOwner.pageKeeper`,由 `MikaApp` 给),显示就不关了——页面照旧挂在任务期间那块显示上,和任务期间一样看得见、计时器和播放照常走,不另做别的手脚。
    之后它不在任何任务的标签池里,别的任务列不到、关不到它;它算进全局标签上限(`TabBudget` 的一员,但不给腾位置关掉)。
  - **一页、两小时**:全局至多一页,留新的关掉旧的(原因 replaced);`KEEP_OPEN_HOURS`(2 小时)后自动关(按墙上时钟每分钟核一次,系统深睡醒来过了点也关);系统要求释放内存(`TRIM_MEMORY_RUNNING_CRITICAL` 及以上)、渲染进程崩了或被系统收回(`WebTab.reclaimed`)、用户关掉时也关。
    关的时候 Cookie 写盘、销毁标签、放掉显示,并在来源对话那一轮记下原因(`Turn.keptPageClosed`,`KeptPageClose`);那一轮写进对话时就记下留了哪个站点(`Turn.keptPage`,`TaskService.recordTurn` 经 `PageKeeper.recordFor`,关得比写对话还早也补得上)。
    不开新的一轮、不请模型。
    下一轮的上文里写明那一页还开着还是已经关了(`Conversation.context`;记着留着、而 Mika 中途退出过的按已关算)。
  - **进程**:页面留着时任务服务不退,没有任务在跑时前台通知换成它的常驻通知(「后台网页在运行」· 站点 · 倒计时到自动关,按钮「关闭网页」「打开对话」,进度频道);有任务在跑时它是另一条普通的常驻通知。页面关掉而没有任务时退出前台、停掉服务;服务被销毁时如实关掉那一页(Mika 退出了)。
  - **界面**:对话页在留页的那一轮下面一行绿色「这一页保持在后台运行 · 站点 · 还剩多久后自动关 · 关闭」,关了换成一句灰字「后台网页已关闭（原因）」;没有任务在跑时顶栏写「后台保持着 1 个网页」(`app/chat/ui/KeptPageRow.kt`、`KeptPageCopy.kt`)。悬浮胶囊:没有任务、结果也停完了时展开成「后台网页运行中」(绿点);开关是「从不显示」时照样不显示,只靠通知。点开是它的卡片(`CardView.Kept`):实时画面(它那块显示的最新一帧,和画中画同一个来源)、还剩多久、来自哪个对话,「打开对话」「关闭网页」。
- 任务结束时虚拟屏上的 App:手机这一侧的虚拟屏(`AgentDisplay`)在任务收尾时随 `ResourceScope` 放掉(`AgentDisplay.release` → 内置助手 `releaseDisplay` → `VirtualDisplay.release`);这块屏建的时候带着「移除时销毁内容」的标志,上面的 App 窗口随屏一起结束(进程留不留由系统定),静音照原样恢复。留页只管网页,不管这块屏上的 App。
- 一页一页看的节奏(`core/cap/web/PagePacing.kt` 纯逻辑,`PageDwell.kt` 接到任务上):操作节奏(见上)选了比「快」慢的档位时,每个动作本身的鼠标键盘节奏之外,同一网站(按可注册域名)连着换页也不秒开;默认「快」只等页面加载完,不另停留(`AppPacePlan.pagePacing` 给 `PagePacing.Off`)。
  读屏或打开网页时地址变了(不计 `#` 后面)、往下滚时页面自己又收到成批的 JSON 或文本响应(加载更多),都算来了一页;这个网站在最近 10 分钟里的第一页不停留,第二页起停留 4–7 秒,之后每多一页上下限各加 0.6 / 1 秒,最长 12 秒。
  可能换页的动作(打开同站网址、点击、后退、按键、往下滚、滑动,`web_interact` 的按键)之前补足这一页还没停够的部分,模型思考、读页面花掉的时间都算在内;打字、清空、往上滚、读不等,去别的网站不等。
  停了多久记进这次调用(`ToolExecution.waitMs` → 运行记录 `tool_result.waitMs`,小结里算等待,`do_steps` 子步的也算进那一批),不另告诉模型;只由 App 的任务装上(`toolDispatcher(webPacing = …)`),核心测试默认不等。
  - 站点知识的 `pace: careful`(这个网站限制浏览快慢,见 `docs/dev/knowledge-format.md`)让这个网站的页停得更久:第二页起 10–16 秒,之后每多一页上下限各加 0.6 / 1 秒,最长 30 秒。按当前主机名查站点知识(`GuideCatalog.sitePace`,认站点的规则和注入站点知识同一个 `SiteMatch`),经 `toolDispatcher(webSitePace = …)` 交给 `PageDwell`。
  - 页数上限默认不设(`PagePacing.Limits.pageCap` 为 null,理由同 App 的屏数上限)。
    给了 `pageCap` 时,一个任务里同一个网站来的页至多这么多(过了 10 分钟的时间窗也照算),到了之后,换页的动作(打开同站网址、点击、后退、按键)不做,报 `page_limit`,说明里让模型先拿已读到的回答、用户要接着看就用 `ask_user` 问;往下滚、读页面照常。
    用户答过话(回答了追问、交回了接管,经 `Capability.onUserAnswered`)后各网站重新计数——不另给模型提高上限的参数,要多看只能经用户点头。
    被拒的那次调用照常记成运行记录里的 `tool_result`(`error: page_limit`)。
    上限只管浏览,不打断成批联系、投递:不可逆判定认出的对外动作(发送、提交)本身不受上限拦(`ActionExecutor` 做之前经 `Capability.onOutwardStart` 告诉网页能力,做完经 `onOutwardEnd`),做成过一次之后这个网站(按可注册域名)在本任务余下的时间里不再设上限、用户答话也不恢复,批量做到网站自己报上限(`limitReached`)、风控或用户叫停为止;停留和对外动作之间的间隔照旧。
    不设节奏(`PagePacing.Off`)时也不设上限。
  - 停留里的小动作(`core/screen/uistate/IdleScroll.kt` 纯逻辑,App 里的停留也用它):停留至少 3 秒、且动作不按屏幕坐标做(按编号点、后退、按键、往下滚、打开网址)时,停留里轻轻滚 1–3 下整页,每下 0.06–0.16 个视口,大多往下、偶尔往回拨一点(不超过之前往下滚的),几下加起来不超过 0.45 个视口、净移动不超过 0.3 个视口;总停留时长不变。
    按坐标点、滑动的停留里不滚(坐标会对不上)。
    走端口的 `WebPort.idleScroll`:桌面版用滚轮且指针不动,否则一下慢慢的原生滑动;不移动鼠标、不悬停、不点;有页面弹框、输入法开着、输入框拿着焦点、标签不在显示时不滚。
    滚了几下只记进运行记录(`tool_result` 结果里的 `idleScrolls`),不告诉模型;滚完、动作之前重看一眼当作「动作前」(`ScreenSession.reprobe`),这点滚动不算成动作的效果,模型手里那一屏标成过时(`interfaceStale`);下一次读屏照实看到滚动后的位置。
    只由 App 的任务装上(`toolDispatcher(webIdleScroll = …)`),核心默认不滚。
- 缓存:Mika 自己打开网址(`web_navigate`、按网址读的 `web_read_page`、切换站点版本后重开,都经 `WebTab.load`)时主文档带 `Cache-Control: max-age=0`,像浏览器「刷新」一样先问服务器,没改过回 304 照用缓存,不把没写明有效期的旧副本当这一刻的页面;图片、脚本照常走缓存。按网址读的临时后台标签整页不走缓存(`LOAD_NO_CACHE`,页面脚本另拉的价格、库存也是现取的),读完就关。用户自己在浏览器里看的页照常。
- 风控:网页障碍判定(`WebBarrier`)除了限流状态码、人机验证框架,也认字不多的风控拦截页(访问异常、环境异常、操作过于频繁、unusual traffic,或「安全提示」「Security check」这类标题加上异常、验证一类的字),判成要用户处理(access_blocked),`web_diagnose` 提示交给用户、别马上重试;`web_capture` 取回的响应顶层报信息的字段(message、msg、error…)在说被风控拦下时,结果带上 `riskControl` 和同样的提示。
- 页面弹出的新窗口(用户手势里的 `target=_blank`、`window.open`)在任务的标签池里开新标签并切过去,和普通标签一样能去任何网站(第三方登录、支付、搜索结果的中转跳转都要跨站);页面 `window.close()` 关掉自己时关掉那个标签。网页动作前后比较本任务的标签(`TabChanges`):开了新标签、当前标签换了、页面关掉了自己、为腾位置关掉了旧标签(原因记在 `WebTabPool.closedReason`)都写进动作结果的提示,当前标签换到别的网站时 `app_switched` 按新的当前标签算。还没连过 DevTools 的标签(弹出的窗口、内存回收后重新加载的、从浏览器页借来或收下的)在读屏、切换和动作交回结果前先连上、等页面安静(`WebScreen.attachFirst`):第一次连上会为换成桌面版重新加载一次页面,不先等完,读到的编号和发出的点击就落在正在重新加载的页面上。
- `web_upload` 真实点一下、接住页面弹出的文件选择框,所以给文件输入框本身或页面自己的「选择文件」按钮都行(常见写法把输入框藏起来,读屏里没有它);点了没弹出报 `upload_not_opened`。
- `web_wait_for` 的 text_present / text_absent 在分页之前匹配整页可见的字(页面脚本的 `PageScript.containsText`,不滚动、不动页面),不只主内容区:「请稍候」遮罩、提示条常在 `main` 外面。
- `web_scroll` 不给坐标、默认幅度的上下滚动和手机一样交给端口自己滚(`ScrollTools`,不分手机网页):网页桌面版且标签在显示时用滚轮,否则原生滑动;给了坐标、横滑或改了幅度才按手势滑。
- 工具:`web_navigate`、`web_observe`、`web_read_page`、`web_list_elements`、`web_tap`、`web_type_text`、`web_clear_text`、`web_scroll`、`web_swipe`、`web_press_key`、`web_back`、`web_tabs`、`web_wait_for`、`web_interact`、`web_downloads`、`web_upload`、`web_capture`、`web_screenshot`、`web_diagnose`、`web_evaluate_js`、`web_script`、`web_site_mode`、`web_keep_open`,以及看图类工具。

## sandbox:Linux 沙箱

- 基于 PRoot 和 Alpine 3.22 的运行环境,随 APK 自带,App 启动时在后台离线解包(`app/cap/sandbox/RuntimePreparer.kt`、`RootfsInstaller.kt`);Mika 升级后自动重新解包。沙箱程序只有 arm64 版本,其他设备显示「此设备不支持(需要 arm64)」,模型也被告知不用这组工具。来源与构建见 `tools/sandbox/README.md`。
- 每个对话一个工作区,沙箱里是 `/workspace`,跨消息保留;聊天里附加的文件放进 `/workspace/inbox/`;`share_file` 把文件交给用户:默认放进这段对话(复制到 Mika 私有的 `files/conversation-files/<对话>/`,`app/chat/KeptFiles.kt`,经 `AttachFilesProvider` 的只读地址打开),对话里显示为文件卡片、侧栏「文件」也列着,对话删掉时一起删(分支和原对话共用同一份文件,别的对话还在引用的那份留着,删到最后一段引用它的对话才删);用户要存到手机时(`download: true`,或查看页顶栏的「存到手机」)才存进「下载/Mika」;没有对话的沙箱(终端)和 `mika share` 照旧存进「下载/Mika」;点卡片时网页、Markdown、PDF、图片和文本类文件在 App 里的查看页打开(`FileViewerActivity`,见第 15 节([ui.md](ui.md))),其余交给系统里能打开它的 App。
- 默认联网,设置 → 高级 → 运行环境里关闭「允许脚本联网」后才断网;设备无法隔离网络时,只有打开「允许脚本联网」才能运行(`AndroidSandbox`、`AdvancedSection` 的提示)。每个任务有累计运行时间预算,同一条命令反复失败会被叫停(`core/cap/sandbox/SandboxGuard.kt`)。
- **网络代理**:用的是设置 › 高级的「网络代理」(见architecture.md 第 12 节「网络代理」),这一页不再重复显示。只在允许联网的命令里给(`AndroidSandbox` 不联网时传空),经 `ProcRunner.env` 放进 `http_proxy`/`https_proxy`/`all_proxy`(大小写各一份)和 `no_proxy`(`LocalHosts.NO_PROXY`:本机、局域网网段和后缀直连);`https://` 代理只有这里的命令用得上。
- **已用空间**:同一页下面一组(`SandboxUsageReader`,`app/cap/sandbox/SandboxUsage.kt`):合计、运行环境、技能、对话的工作区各占多少,再按对话列出工作区(按对话标题,对话已删掉的写「已删除的对话」,大的在前)。
  大小按目录树里的普通文件算,不跟进链接(`AndroidSandbox.treeBytes`)。
  点一行先确认再清掉那个工作区,最后一行清空所有;和删对话一样经文件闸门按句柄删、不跟进链接,拿着树锁的独占许可(`SandboxDirs.exclusiveWrite`,删、换整棵目录都走它)、和命令、导入、重置互斥,拿到许可后才查对话忙不忙(清空所有时每删一个前都再查);删大目录的这段时间里所有对话的沙箱命令都要等;有任务在跑或排队的对话写明「暂时不能清理」,清空所有时跳过它们。
  运行环境和技能随 App 自带,不在这里清(要从头准备用「重置运行环境」)。
  容器里不挂手机存储。
- 工具:`run_command`、`run_bundled_script`(运行知识、技能自带的脚本,见 `docs/dev/skill-scripts.md`)、`read_file`、`write_file`、`search_files`、`share_file`。
- **用户终端**:用户可以从对话长按菜单或设置里的工作区行打开一个自己的终端,在同一个对话工作区里执行命令。
  走 `SandboxPort.openShell` / `AndroidSandbox.openShell`:启动器用 `--pty` 给 `/bin/sh` 一块伪终端,不设时限,拿 `SandboxTree.lease`(重置、清工作区时收回并停掉整棵进程树);不接手机桥,所以终端里的 `mika` 命令不可用。
  会话由 `app/terminal/TerminalHub.kt` 按对话管理(全局最多两个),`TerminalSession` 保留最近 1 MiB 输出给重新附着的界面;界面是 `app/ui/terminal/TerminalWebView.kt` 里的 WebView + xterm.js(MIT,资源在 `app/src/main/assets/terminal/`):输出按 64 KiB 块用 base64 写进 xterm,输入经 `Bridge` 回到 `TerminalSession`;xterm 的 `onResize` 调 `SandboxShell.resize`,通过 `--pty-size` 的文件让 mikarun 用 `TIOCSWINSZ` 改 pty(内核发 SIGWINCH),所以转屏、输入法弹起都能重新排。
  OSC 52/8 被吞掉,页面导航一律拦下。
  终端不经过 `ActionExecutor`、不写运行记录、证据账本和对话,也不提供任何工具给模型;联网状态在会话启动时冻结,和 `run_command` 同一套设置。
- 沙箱里的命令可以用 `mika phone <操作> '<json 参数>'` 调当前任务的手机工具(`app/cap/sandbox/SandboxBridge.kt`、`BridgeProtocol.kt`):每次命令运行一个随机名字的本地套接字和一次性令牌,开放哪些由工具自己声明(`ToolInfo.sandboxCallable`:手机能力的工具默认开放,看图类不开放;新增手机工具不用改名单),`<操作>` 是工具名去掉 `phone_`(`type`、`clear`、`key`、`launch`、`dump` 是 `phone_type_text`、`phone_clear_text`、`phone_press_key`、`phone_launch_app`、`phone_list_elements` 的简写)。
  每次操作仍经 `SubActions` 回到唯一入口并写进运行记录,超时与上限和直接调用相同(`phone_wait` / `phone_event` 最长 30 秒,`phone_system_command` 10 秒)。
  另有 `mika share`、`mika progress`。

## 看图

有能看图的模型时(architecture.md §12),提供 `phone_describe`/`web_describe`(描述界面)和 `phone_find_visually`/`web_find_visually`(看图定位,`core/screen/vision/Locator.kt`:先在控件树里精确找,找不到才让模型框,再核对名字;定位准度没验证过的模型要有佐证,但这一屏的树不能用、或缺了一块而要找的不在树里时没东西可对照,框照样交出去,标 `unverified`,点完由效果说话)。
佐证按便宜到贵取第一个拿得到的:框中心那个元素的名字就是要找的字;框和树里一个能点、能填的控件互相咬住(控件树不是看图模型说的,算得上佐证,图标在树里只是没名字时走这条);都没有才再让模型框一次,两次的框互相咬住、看到的字一致就算过。
所以一次定位通常是两次看图调用(框选 + 红框复看),只有树里那一点上什么都没有时才到三次——第一个框已经复看确认过,第二个框又和它互相咬住,不再为它复看一次。
描述界面一次要读整屏、写一大段,比定位慢好几倍:提示词里只让它在看不懂是什么页面时用,描述的要求(`roles/describe.md`)也只要简短的四段——可交互元素至多 15 行、每个几个字,不列不是控件的字,长列表只给前几项,线索至多两行。
截图工具只在主模型能看图时提供。
图形验证码不自己解,交给用户。

## 视频

视频能力(`core/cap/video/`,App 侧 `app/media/AndroidVideoPort.kt`)只在手机上发起的任务里装:`video_info` 读时长、尺寸、有没有音轨;`video_frames` 均匀抽 1–12 帧(长边 1280 的 JPEG),主模型能看图时作为图片交给它,不能看图时只给元数据。
抽帧只是样本,提示词要求不说「看完了」「听到了」。
解码直接在工作区闸门核实过的那个句柄上做(`app/media/VideoProbe.kt` 把 `GatedFile` 包成 `MediaDataSource`),不先复制到缓存,也不整段读进内存。
`video_save` 存进「影片/Mika」(`VideoExporter`,MediaStore,默认先出确认卡片)。
`phone_share_video` 和分享图片走同一条路:`ShareFileExporter` 边读边写复制到「下载/Mika/share」,再用 `ACTION_SEND` 打开对方 App 的分享页,不替用户点发送。
聊天卡片的封面同样在句柄上取一帧;点开播放时经闸门复制一份到 `cache/videoplay/`(只留最近一份,启动时清空),用 FileProvider 只读交给系统播放器。

`video_generate`(用户在「模型 › 视频模型」里选了服务商和模型并打开才提供,每任务默认至多 1 个)提交异步任务、轮询、把结果边下边写进 `cache/video-gen/` 再写进 `/workspace/out/video/`,生成的视频随这一轮存进对话、画成卡片。进度(已提交、排队、生成中)按用户语言显示在任务卡片上。首帧图过大时先缩到长边 2048 的 JPEG 再发。

视频生成是服务商声明出来的一项能力,不是每家都有。
`core/model/VideoBackend.kt` 里一个 `VideoBackend` 声明一种协议:`serves(baseUrl)` 认哪些服务商地址(只认官方文档写明的地址,中转、自定义地址不认),`capabilities(model)` 给每个模型能做什么(时长范围、宽高比、清晰度、能否带首帧、带首帧时比例是否跟图走、能否要声音;认不出的模型给各模型都支持的那部分),`create(VideoEndpoint)` 建 `VideoModel` 适配器;`VideoBackends.all` 是登记表,现有七家:火山方舟 Seedance(声明在 `ArkSeedance.kt`、适配器在 `ArkSeedanceModel.kt`)、OpenAI 的 `/videos`(Sora 2;声明和适配器都在 `OpenAiVideos.kt`,只认官方的 `api.openai.com`),以及百炼万相、MiniMax 海螺、智谱、硅基流动、可灵五家(声明和适配器都在 `VendorVideos.kt`,提交、轮询、下载共用 `AsyncVideoModel`),每家的细节只在它自己的文件里。
App 侧 `settings/VideoSelection.kt` 的 `VideoProviders` 按登记表筛服务商、核对存着的选择:设置页只列能生成视频的服务商,时长、宽高比、清晰度的选项来自所填模型的能力;存着的选择(`VideoChoice`:服务商、模型、协议 ID)在服务商被删、或地址改得不再说那种协议时为 `Stale`,不清掉(地址改回来还能用),设置页说明原因,`ProviderStore.videoModel` 不建模型,任务里也就没有这个工具,请求不会发到不说这种协议的地址。
再接一家只要写一个适配器加一个声明、登记进 `VideoBackends.all`,工具、`AndroidVideoGenerationPort`、`TaskRun` 都不用改(服务商须先过「只接主流、可信的」审查)。服务商配了密钥池时,把 `VideoEndpoint` 的 `nextKey` / `keyLedger` 交给适配器,提交那一步走 `withKeyRotationOnFailure`(被上游拒绝就记账、换下一把,成功时把这把记回可用;各家都这么接),之后的查询、下载、取消固定用提交那把。

计费安全:提交请求不自动重发(关掉 OkHttp 的连接失败重试),请求发出后连接断了报 `VideoModelError.Unconfirmed`(不知道建没建成);轮询有总时限(默认 30 分钟),偶发的网络 / 5xx / 限流容忍几次,不因一次抖动丢下已在计费的任务;提交时带服务商允许的最短过期时间(方舟 `execution_expires_after` 为 1 小时),本地放弃的任务不会排很久之后才跑。
提交之后因取消、本地超时或出错不再等时,尽力发一次取消(方舟 DELETE:只有排队中的能取消、不再计费;生成中的取消不了,会跑完并计费)。
每任务额度只在确定没花钱时退回(服务商还没收下任务,或明确报告任务失败);收下之后的超时、断网、下载失败和提交未确认都不退,提示词也要求模型不自动重试。
下载结果用服务商给的临时链接,不带服务商的 Key 和请求头;取消时立即断开连接,缓存文件和写了一半的工作区文件都删掉。

## 子任务

`spawn_agent`(`core/general/SpawnAgent.kt`、`core/run/ChildRuns.kt`)派一个子任务去做一件有边界的事:和主任务一样能操作(点、滑、填、跑命令),每一步过同一套确认和每步关卡(锁屏、暂停、不碰 Mika 自己的界面);一次只派一个(`goal`)时主任务在等它,手机屏借给它用;几个并排派(`tasks`)时各开一个网页标签页,手机屏只有一块,不给。无人在场、默认 15 步(模型可传 `maxSteps`,1–40),不能追问、不能写记忆、不能建定时、不能再派子任务,也没有知识与技能查阅工具。
结果有长度上限(默认 4,000 字,模型可传 `maxResultChars`,500–8,000;超出范围的拉回范围内,不是整数的按参数错退回;截掉时结果里写 `truncated` 和原始长度 `fullLength`;执行器交回全文,落盘记录另存最多 4,000 字的预览),作为不可信的观察交回父任务;一次只派一个,父任务等它做完;子任务做完不等于用户的目标完成。
只在对话界面发起、有网页能力的运行里提供。

## 之前几轮的记录

对话的上文只带最近几轮的结局(`Conversation.context`:最多 5 轮、2,500 token),之前几轮读到的原文不带。
`history_read`(`core/general/HistoryRead.kt`)让模型自己查:不带 `turn` 列出之前的轮次(新的在前,最多 20 轮:第几轮、用户原话、结局、开始时刻、还有没有详细记录);带 `turn`(1 = 刚过去的那一轮)读那一轮的完整结局、用户中途插的话、Mika 的进度说明(带了调用的回复里的字)和读到的原文(运行记录里的 `observed`,同样的原文只给一次),按条分页(`offset` / `nextOffset`,一页约 8,000 字,一条最多 2,000 字),不带截图。
只认这次运行开局带来的、同一个对话的轮次(`RunSpec.priorTurns` 里的 `Turn.runId`),别的对话、别的运行查不到;只读。
原文取自运行记录(`core/run/record/RunRecords.kt`,app 一侧是 `RunRecordStore.reader()`,在 IO 线程上读),落盘时已脱敏、截短,读出来原样给;网页一类不可信的照样包进 `<untrusted>`。
读到的原文作为观察交给核查(来源记为 `history`),回答里用到之前读到的值时有据可查。
运行记录只留最近 30 次,更早的那一轮只剩结局(`recorded=false`)。
有运行记录、之前有记过运行的轮次时才提供,这时上文末尾多一句提示(`feedback/loop.md` 里的 history_hint 一条)。
子任务没有之前的轮次,不提供。
讨论历史时(意图判为讨论)也能调它。

## 电脑连接:CLI 与 MCP

两个方向。
**Mika 作为 MCP 服务器**(电脑连接)已经接上,三种连法:经 USB(电脑用 adb 打开,只听回环)、经局域网 / 私有组网(用户在设置里打开,默认关),和经自托管远程网关(手机主动出站 WSS 连 `companions/relay/`,见下文 `RelayGateway` 与 [remote-mcp.md](remote-mcp.md));三种通道都能走 CLI(`/api/v1`)或 MCP(`/mcp`),设置页 `McpScreen` 按远近分组、不让用户选协议;**Mika 作为 MCP 客户端**去连外部服务器(设置 › MCP 服务器):`core/cap/mcp/HttpMcpClient.kt` 走 Streamable HTTP(2025-03-26),`LegacySseMcpClient.kt` 走旧版 HTTP+SSE(2024-11-05),`StdioMcpClient.kt` 走沙箱里的本地进程;三种传输的握手(initialize → 工具、资源、提示词目录)共用 `McpHandshake.kt`,请求的协议版本写在 `McpProtocol.kt` 一处;`McpOAuth.kt` 支持 OAuth 2.1 发现、动态注册、PKCE 与刷新,也可手动填 Bearer;工具按注解定风险、开局冻结,resources/prompts 合成只读工具。
连接恢复在 `core/cap/mcp/McpLink.kt`:`McpLinkState` 是三种传输共用的「已断」标记(读循环结束、stdio 进程退出、HTTP 会话失效 404);`ResilientMcpEndpoint` 在连接已断时先重连握手再发,请求发出前就发现已断(`McpSessionLostException`)的重连后重发一次,已发出、等回复时断开的直接失败、不重发(结果未知,避免重复副作用),目录沿用第一次连接时的。
外部 MCP 工具的长结果和结果里的二进制(图片、音频、文件)由 `ConversationMcpResultStore`(`app/mcp/`)写进当前任务工作区的 `mcp-results/`,模型再用 `read_file` 等工具读。
对外工具名统一为 `mcp_<服务编号>__<工具名>`，非法字符替换为下划线；超过 64 字符或清洗后撞名的工具使用带 SHA-256 摘要的短名。
`mcpToolNames` 先保留无需改名的声明，再按原工具名排序分配短名；短名若与任何最终名字再次冲突，就增加摘要长度并重算，所以注册前已经全局去重，服务端换序也不会改变映射。
服务端重复列出同一个原名时只保留第一项并记录降级原因，调用仍使用未清洗的原名。
设置在 `app/settings/McpServerStore.kt`,令牌加密保存。
任务开头 `McpServerStore.connectionsFor` 并行连接所有启用项,整段最多等 15 秒(`CONNECT_BUDGET_MS`,和单个 server 自己给工具调用的超时分开),到点没连上的这次不接、关掉,记进健康状态(写明超时跳过),任务卡片上提示一句,不算任务失败;连上的当场归任务的 `ResourceScope`,收尾(结束、取消、失败、连到一半被停)时一起关。
交给 `toolDispatcher` 的外部端点只有 `mcpServers` 一份列表,由 `TaskRun.mcpEndpoints()` 在一处拼好,以后别的来源也提供这类端点时拼在那里。
stdio server 的进程活着时拿的是沙箱树的租约(`SandboxTree.lease`),不是普通的共享许可:要独占的(换根文件系统、重置、清工作区)一来先停掉这些进程、收回许可再动手,不等任务结束,也不怕漏关;之后这个 server 的调用照实报连接已断。
用户文档见 [mcp.md](../mcp.md) 与 [cli.md](../cli.md)。
电脑 CLI 使用普通 HTTP 任务 API,与 MCP 适配器并列,共用一份任务服务。
The MCP client passes each connected server's `instructions` to the model as bounded, untrusted guidance. The same interface covers Streamable HTTP, legacy SSE and stdio; guidance does not change tool risk or grant user approval.


**服务器**的分层都在 `:core`,可以在电脑上整套测:

- `MiniHttpServer`(`core/remote/HttpServer.kt`):共用的极简 HTTP/1.1 监听。每个连接一个线程,连接数、请求头、正文都有上限,认 Content-Length 和 chunked,连接可以复用。保留路径和查询参数供入口校验;不做 TLS,靠只收私有地址和访问令牌把关。
- `RemoteAccess`(`core/remote/RemoteAccess.kt`):本机监听的 USB、局域网两个入口共用的门口,顺序固定:带 `Origin` 头的 403;同一地址一分钟内认证失败 5 次封一分钟(429,带 `Retry-After`);`Authorization: Bearer` 令牌按常量时间比较,不对 401。路由与错误格式由适配器决定,未知路径也先过认证。`privateAddress` 判定回环、局域网、私有组网和链路本地地址;连接两端有一端不是私有地址就当场断开。局域网令牌认所有允许的连接,USB 令牌只认回环,两个都比、不短路。认证失败计数跨 API 和 MCP 共用。
- `RemoteTaskService`(`core/remote/RemoteTaskService.kt`):协议无关的启动、查询、列表、等待、回答与取消用例,集中校验输入和任务状态,返回类型化结果与业务错误;不包含 HTTP、MCP 工具名或 JSON-RPC 信封。
  `RemoteTasks` / `RemoteTask` / `RemoteStatus` 在 `core/remote/RemoteTasks.kt`;状态只从已有的 `TaskState` 映射,两种入口共用字段和同一个任务索引。
  等待按状态变化返回(进度说明变了不算),最多 50 秒;索引中的任务消失就报不存在。
  保留 mcp- 前缀以兼容已有远程对话 ID,与手机本地对话隔离。
- `RemoteTaskApi`(`core/remote/RemoteTaskApi.kt`):普通 HTTP/JSON 入口 `/api/v1`,提供版本、任务生命周期、只读设备状态、附件上传与结果文件下载、亮屏/解锁、通话和小应用(`PhoneTools.HTTP_ROUTES`,和 MCP 同一份工具),以及按任务编号或运行记录编号导出脱敏运行记录(`GET /tasks/{id}/export`,有记录出口时能力里才有 run_export;带 `offset` 按 512 KiB 分块,能力 run_export_chunks,`RemoteTaskService.exportChunk` 与 MCP 共用,保证每次回复低于中继 1 MiB 上限)。无需 MCP 握手或工具发现。业务错误映射为 HTTP 状态和 code/message;未知字段会被拒绝。详细契约见 [CLI 文档](../cli.md#http-契约)。
- `McpRpc`(`core/mcp/McpRpc.kt`):Streamable HTTP 上的 JSON-RPC,只回单个 JSON、不开 SSE 流(规范允许),GET / DELETE 回 405,不发会话编号,服务端不发请求。
  两代协议都认:新一代(2026-07-28)每个请求在 `_meta` 里带版本和客户端能力,HTTP 头里的 `MCP-Protocol-Version`、`Mcp-Method`、`Mcp-Name` 要和正文一致(不一致 -32020),不认的版本回 -32022 并列出认的版本,支持 `server/discover`;老一代(2025-03-26 到 2025-11-25)先 `initialize` 握手,选双方都认的版本。
  工具参数不对、任务找不到是工具执行出错(`isError`),交回给对面的模型看;工具名不认得是协议错误。
- `McpDeskTools`(`core/mcp/McpDeskTools.kt`):MCP 对外只有三件工具,别的 AI 像用户一样跟 Mika 说话:`mika_send` 把用户原话交给一段对话的前台(等这一轮回完,或到手机定的时长先回 `replying`;时长不由对方填,`ClientHolds` 按每个客户端实际放弃的时刻学,请求的连接被对方关掉时 `ConnectionWatch` 看得到)、`mika_read` 按游标看新内容(要紧的立刻返回,普通进展攒着随下一次给;不带对话时列出最近的对话)、`mika_file` 分块上传(和任务接口同一份 `PendingUploads`)和取对话里的文件(图片按 MCP 图片内容返回)。
  话进的是 `ExternalDesk`(`core/remote/ExternalDesk.kt`,app 实现在 `frontdesk/ExternalDeskEntry.kt`):和聊天页同一份 `DeskTurns`(同一段对话一个回话队列),前台带入口标记(`DeskPrompt.user(via = …)`,`roles/front_desk_via.md`:用户看不到卡片和进度条、回话要说全),这一轮记 `Turn.via`;返回的文字和前台自己看的历史是同一套写法(`DeskTranscript`、`DeskFeed`)。
  认是哪个 AI 先看 OAuth 授权的客户端(`RemoteOAuth.ClientRef`,经 `HttpRequest.accessClient` 带过来),再看 MCP 报的客户端名;没带对话时接它最近说过话的那段(`files/external-desk/latest.json`),删了就开新的并在 `note` 里说明。它在 `mika_read` 里跟着时接上前台的入口,收尾的汇报写进对话、不发通知;要用户在手机上动手的交回兜底照常通知。
  连接说明(`INSTRUCTIONS`)只说 Mika 是什么、怎么用:交给 Mika 的是用户的原话、不扩写(只加 Mika 看不到的材料),用户没说的一概不加(要求、限制、汇报格式、失败预案、步骤、重试、等待、解锁、什么时候停下问,都由 Mika 按手机上的设置自己处理,连理由和一个例子一起写明);Mika 的话原样给用户看。不给后台工具清单,也不列 Mika 的内部规矩:给了对方就按工具写步骤、把规矩当成要转达的话附在每句里。授权过的来源就是机主:前台派出的任务和手机上打字一样是机主的任务。
- HTTP 接口(CLI、电脑端)这次冻结,照旧经 `RemoteTaskService` 直开任务;MCP 不再走这条路。手机工具由 `PhoneTools`(`core/remote/PhoneTools.kt`,和工具描述 `RemoteTool`、参数错误 `RemoteToolError` 一起)汇总,只给 HTTP 接口用(MCP 上亮屏解锁、打电话、小应用都是跟 Mika 说一句),按构造时是否传入对应能力才注册(HTTP 发现响应对应 `device_control`、`calls`、`miniapps`、`miniapp_import`):`DeviceTools`(`mika_device_state`、`mika_wake_device`、`mika_unlock_device`)、`CallTools`(`mika_call_state`、`mika_call_dial`、`mika_call_answer`、`mika_call_hangup`、`mika_call_takeover`)、`MiniAppTools`(`mika_miniapp_list`、`mika_miniapp_query`、`mika_miniapp_run`、`mika_miniapp_authoring`、`mika_miniapp_open`、`mika_miniapp_save`、`mika_miniapp_import`)。
- `RemoteEndpoints`(`core/remote/RemoteEndpoints.kt`):完成传输认证后的共用协议路由,持有 `RemoteTaskService`,把 `/api/v1` 交给普通 API、`/mcp` 交给 MCP,并记录近期活动。它不认证连接,由调用者先完成对应入口的认证。
  MCP 经 `ProtocolEndpoint` 挂进来(实现是 core/mcp 的 `McpEndpoint`,装配时传给 `RemoteHost` / `RemoteEndpoints` / `RemoteAccess`),门口拒绝 `/mcp` 上的请求时也由它按 JSON-RPC 格式回错误。依赖只有一个方向:core/mcp 依赖 core/remote,core/remote 不引用 core/mcp(`PackageDependencyTest` 守着)。
- `RemoteTaskLog`(`core/remote/RemoteTaskLog.kt`):经 HTTP 接口开的任务的记录(只在本机文件里,手机上不再单独列;别的 AI 来过的对话列在 让 AI 用 Mika 主页的「和 Mika 的对话」)。
  `RemoteEndpoints` 把每次请求的任务入口包一层 `LoggedRemoteTasks`,开任务成功时记一条:时间、经哪条路(USB / 局域网与私有组网 / 远程网关)、来源地址、过 `Redactor` 后截短的目标和任务编号(同一任务重发只记一次),存在 `files/remote_task_log.json`,只留最近 100 条。
  只是记录,不拦请求。
- `CompanionApi`(`core/remote/CompanionApi.kt`):只读 Web 控制台的三个端点——对话列表、对话轮次(分页、截断)、正在运行的任务;数据由 `RemoteCompanion` 从 App 的对话存储与任务中心现读,不另存状态,也不进入执行路径。网关侧的 `/app` 页面和登录会话在 `companions/relay/console.go`(说明见 `companions/relay/CONSOLE.md`),另见 [anywhere.md](anywhere.md)。
- `RemoteHost`(`core/remote/RemoteHost.kt`):局域网/USB 入口,持有 `RemoteAccess` 与 HTTP 监听,认证后交给共用路由。`bindAddress` 选择所有网卡或 IPv4 回环 127.0.0.1,与 ADB 转发一致。私有地址检查不因远程网关而放宽。
- `RelayGateway` / `RelayClient`(`core/remote/`):HTTPS 配对与主动 WSS 通道,不跟随重定向,仅转发固定的 MCP POST。请求有独立编号、有界并发与正文,重复编号不执行,取消和断线中断等待;连接退避重建但操作不重放。网关已校验的用户授权不作为 USB 令牌透传,不伪造回环来源。隧道与本地入口共用协议路由,任务仍按现有远程来源处理。
- `McpUsb`(`core/mcp/McpUsb.kt`):和电脑之间经 USB 的约定。
  连接信息 `mcp-usb.json` 新增普通 API 的 api_url / api_version,并保留原内容(Streamable HTTP 的地址、`Authorization` 头、令牌、端口、`adb forward` 命令、这次开机的编号 `boot`);电脑上跑的 「connect-computer.sh」:不是 shell(uid 2000)就不跑,先跑一次 「usb-start.sh」 起手机助手,再 `am start-foreground-service` 起 `McpService`(动作 `USB_ON`,带 `off` 参数时是 `USB_OFF`),等到 `boot` 和 `settings get global boot_count` 对得上的连接信息写好(认出不是上次开机留下的),把它打出来;关掉时等文件被删。
  脚本不带秘密。

**App 一侧**:

- 自托管远程方式:`RelaySettings`(`settings/RelaySettings.kt`)整份加密原子保存配对及开关,独立 Keystore 密钥;状态流只含非秘密字段。`McpRuntime` 将这一路与原有监听独立管理,远程开着时沿用 `McpService` 前台服务。常驻通知只写一句「Mika 正在运行」,不带端口、远程访问说明,也没有关闭动作;要关在设置页里关。配对本身不启用访问,关闭后保留配对,解除配对先关闭再到网关撤销。`RelaySection.kt` 是「其他连接方式 › 自建网关」页(Tailscale 的步骤和「远程连接」页在 `mcp/ui/ConnectAiPages.kt`),使用现有组件和各语言资源,不显示保存的令牌。

- 局域网那种:开关、端口存在 `files/settings/mcp.json`,访问令牌(32 字节随机数)和服务商的 Key 一样经 `KeyCipher` 加密存在 `mcp-token.bin`(`settings/McpSettings.kt`),默认关。
- USB 那种(`settings/McpUsbSettings.kt`):另一个开关、另一个令牌,存在 `files/settings/mcp-usb.json`(连同打开时的开机编号 `Settings.Global.BOOT_COUNT`)。打开时生成令牌,已开着再打开沿用;监听起来后把连接信息写到外部文件目录的 `mcp-usb.json`(安卓 11 起别的 App 读不到,shell 读得到;令牌本来就要明文交给电脑,所以私有目录里也存明文);没开起来就删掉。关掉时忘掉令牌(下次换新的)、删掉两个文件。不跨重启:开机编号变了就按关着算,顺手清掉上次的文件。
- 任务归属(`RemoteOwnership`):按令牌位认,不按令牌值——网络令牌位(局域网、私有组网、远程网关共用的那个令牌)记 `network`,USB 记 `usb`。换令牌(局域网手动换、USB 每次开机换)只撤销旧令牌的访问,原来的任务、附件上传、结果文件和导出照样归这个令牌位。旧版按令牌摘要记的归属,由 `McpSettings` / `McpUsbSettings` 启动时把当前令牌的摘要交给 `RemoteTaskHub.migrateOwner` 迁过来。
- `McpModes`(`app/mcp/McpModes.kt`):两个开关怎么合起来。端口只开一个:局域网开着绑所有网卡(回环在内,USB 照样能连),只有 USB 开着只绑回环,都关就不听;服务收到的动作 `USB_ON` / `USB_OFF` / `TURN_OFF`(通知上的「关闭」,两种都关)改哪个开关。
- `McpRuntime`(`app/mcp/McpRuntime.kt`)整个进程一份:有一种开着就起 `McpService`(`app/mcp/McpService.kt`,specialUse 前台服务,常驻一条低优先级通知,只写「Mika 正在运行」),服务在才监听;服务每次收到启动都 `sync` 一遍:监听方式变了(局域网开了、关了)就换一个监听,USB 开着就写连接信息;都关了就停服务、关端口。App 启动时写一次 「connect-computer.sh」。
- `McpService` 对外开放、要求调用方持有 `INTERACT_ACROSS_USERS_FULL`:shell 有,普通 App 拿不到、adb 也授不了(和助手交接的 provider 用的同一道门),所以 `adb shell am start-foreground-service -n <包名>/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_ON` 只有电脑经 USB 调试才发得出。
  用前台服务而不用广播:安卓 12 起后台 App 一般不能自己开前台服务,而 shell 发起的前台服务启动按系统 uid 一类放行;进前台被拒时服务退出,不崩。
  清单测试(`ManifestProvidersTest`)守着这道权限。
  任务服务没任务时会自己退出,所以监听不放在 `TaskService` 里。
  服务被系统回收会重建(START_STICKY);开机时、打开 Mika 的界面时,开关开着却没在跑就补起来。
- `RemoteTaskHub`(`app/task/RemoteTaskHub.kt`)实现 `RemoteTasks`:`TaskService.startMcp` 开始任务,和对话界面同一条路,CLI 与 MCP 均沿用现有外部任务来源 `RunOrigin.Mcp` 的权限策略(此处是历史名称,不表示 CLI 经过 MCP 协议)、在场情况 `Reachable`(追问照常等,到时限当作没回答;交给用户的一步也有同样的时限,过时没人处理任务就停下)。同一对话里还有任务时排在后面。
  - 收件记录(`app/task/RemoteTaskReceipts.kt`):App 私有 SQLite 库 `remote-tasks.db` 的 `receipts` 表,一行一个远程任务:编号、对话、原话、收件时间、是否新开对话、是否已被任务服务领取、终态、插话去向。
    终态和插话去向按 `RemoteTaskRecord`(`app/task/RemoteTaskRecord.kt`)自己的格式存成 JSON,不直接序列化 `TaskState` / `FailKind`:失败类别在盘上有固定的名字(`gave_up`、`interrupted` 等);读不懂的(坏数据、更新版本写的类别)不抛错,类别认不出按 `environment`,整份读不出按一个失败终态返回。
    回答的证据账本不存。
  - request_id 去重:电脑可先选一个小写 UUID 作为请求字段 request_id,它就是任务编号。Hub 在同一临界区核对原请求(原话和对话参数都要一样,不一样回 409)、写入收件记录、再发启动 Intent;任务服务只领取还没领取的编号(`claimStart`),所以并发重试、进程重建后才投递的旧 Intent 都只开跑一次。运行进度读 TaskRun,终态先落盘再向电脑返回;写盘失败时先记在内存里,查询时重写,写不上就回 503 让电脑稍后再查。
  - 中断:打开库时(新进程)把还没终态的收件标成失败、类别 `FailKind.Interrupted`;任务服务被销毁时正在跑的远程任务也这样记。`Interrupted` 和 `Environment` 一样:打分算运行环境的事,技能试用记 unreviewed,学东西不当成做不成;给人看的原因用 `task_interrupted`(各语言都有)。
  - 删对话:清掉这个对话的远程内容,留下已用过的编号做占位(保留收件时间),迟到的重试回 410,不会重新执行。
  - 保留:收件时和打开库时各清一次,只清已收尾的和占位——收件超过 30 天的,以及按收件先后排在最近 1000 条之外的;没收尾的不清。清掉后同一编号再来按新请求处理,所以去重只在这个窗口里成立。升级前只在内存里的编号无法恢复。
  - 回答直接交给 `TaskRun.answer`，停止经 `TaskService` 的 `ACTION_CANCEL_MCP` 处理，排队中的任务直接移出。只有在这里登记过的远程任务可以从电脑查询和控制。新对话照常请模型起标题。
- 安全上的几道保证:付款和确认永远不能从电脑放行——HTTP 的回答接口只把回答交给等着追问的任务,经 MCP 来的话由前台按 `answer_task` 交过去,同样放行不了确认;`request_confirmation` 在非手机发起的运行里直接拒绝(`declined_remote`),`ApprovalPolicy` 对非手机发起的付款一律 Deny。
  手机上照常弹出提问、接管的通知。
  运行记录的开始事件写明来源(`RunEvent.TaskStarted.origin` = `mcp`,手机上发起的不写),概要里也有。
- 设置页「让 AI 用 Mika」(`mcp/ui/McpScreen.kt` 读状态、接动作,各页在 `mcp/ui/ConnectAiPages.kt`):别的 AI 都经 MCP 连,路默认是远程连接(Tailscale),一层一页。
  主页顶上一行是远程连接(`ConnectAiUi.hero`):就绪时只有「远程连接 · 已就绪」一行(点进去是账号、地址、退出 Tailscale,地址只显示,复制在「接一个新的 AI」里);Tailscale 登录和开公网的步骤就在卡里;远程没开、只开了 USB / Wi-Fi 时写「只在身边能连」和一个「去打开」;本机监听起不来时「换个端口」;都没开时一个「登录 Tailscale」(远程用自建网关时去网关页),这时又没有 AI 就只有这张卡。页面不显示「电脑是否连上」,监听或开关打开不表示有人连着。
  下面依次是「接一个新的 AI」、「和 Mika 的对话」(进 `ExternalConversationsScreen`)、「已接入的 AI」和「其他连接方式」。「已接入的 AI」把经授权码的(`RemoteOAuth`)和凭令牌的(`TokenClients`,存在 `token-clients.json`)放一个列表(`ConnectAiUi.ais`),最近用过的在前,名字后面的小标签是经远程 / Wi-Fi / USB,点一个进单个 AI 的页:接入方式、怎么接的、第一次接入、最近用过、它交来的对话(按它报的名字对对话的 via,命令行对 `mcp-` 对话),最下面红字移除,没有「全部撤销」。凭令牌的:每次复制连接说明、请求头的值、MCP 配置、命令行令牌,`McpRuntime.issueToken` 发一个新令牌(只存摘要,记着从哪复制的),`RemoteAccess` 的 `grants` 认它并在请求上带 `accessGrant`,`RemoteEndpoints` 每个请求记一笔(自己的令牌按令牌记,名字没报也记;以前共用的令牌、USB 的按名字记,名字还不知道的不记),移除就删掉那个令牌;复制了没人用的 7 天失效。以前共用的访问令牌照样认,移除用它的 AI 会换掉它、用它的一起断开,先弹窗说清;经 USB 的拔线就断,不给移除。设置行的数两种一起算。「接一个新的 AI」(顶上一段话列出能接的 AI,不按产品分块,同一个 AI 往往几种接法都行;下面三种接法三选一,按用得多少排,块与块之间写「或」,标题前是图标不是序号,读起来不是三步:填地址和令牌给服务器网址、请求头名称和值,分隔线下面是整段 MCP 配置;只填网址加授权码给网址和授权码;发一段话给连接说明(带令牌,远程就绪时写明就连这台的公网地址、不走数据线)。每样右边「复制」或「换一个」,不再有说明文字;网址要远程就绪,没开时那一块只有「去打开」,请求头和配置开了 Wi-Fi 时也可用本机地址)。整个区只有三种样子:进下一页的整行带 ›,做一件事的是行右边的灰胶囊,会断开连接的(移除、退出 Tailscale)是红字;说明只在卡片底下(「接一个新的 AI」没有说明)。「其他连接方式」(经 USB、经 Wi-Fi 两个开关和本机地址;「自建网关」一页,远程正用 Tailscale 时要先退出才能改用;「命令行和 Skill」一页给令牌和 `docs/cli.md`)。
  没有查看历史和唤醒解锁的开关:历史一直可读,亮屏和解锁只看 设置 › 手机操作 的「亮屏和解锁」。常驻通知由系统通知设置管。地址沿用页面内两秒刷新。
  `ConnectAiUiTest` 验证顶上那张卡和配置地址怎么选,`ConnectAiScreenTest` 验证各页内容和按钮回调。

`POST /api/v1/tasks/ID/steer`(CLI `task steer`)经 `RemoteTaskService.steer` 追加要求。
只收 `running` 远程任务;`TaskRun.steerRemote` 再核对运行、暂停/等待与取消状态,`RunInbox.steerCurrent` 和关闭/取消互斥。
消息只归当前任务,未消费就结束时标为未用上,不沿用 UI 插话的下一任务兜底。
返回消息编号和收件箱接收确认;任务状态的 `steers` 只列远程消息的 `received`/`joined`/`not_applied`,不带手机插话或消息正文,终态保留快照。

普通 API 的 `/device` 提供只读设备状态供 CLI doctor 使用,`PhoneTools.HTTP_ROUTES` 另有主屏准备(状态、亮屏、解锁);MCP 上是跟 Mika 说一句,由任务去做。
它们属于宿主设备管理(同配对与恢复),不注册为模型的 `AgentTool`,不进入模型上下文、动作历史或凭据日志。
HTTP 认证之后由 `DeviceTools` 调 `core/device/DeviceAccess.kt`:主屏状态 → 唤醒 → 请求显示凭据页 → 必要时输入本机凭据 → 核实系统状态。
核心只依赖 `DeviceAccessPort`、`DeviceAccessStore`;安卓适配在 `app/device/`,主屏输入的 shell 实现在 `cap/phone/shell/DeviceUnlockInput.kt`,AIDL 有单独方法,普通虚拟屏按键白名单保持不变。

`DeviceAccess` 每进程一份、Mutex 串行化;许可是 设置 › 手机操作 的「亮屏和解锁」一个开关(默认开,所有来源共用,本机和远程的失败占位各记各的),凭据只能手机端设置。
`unlock(authorized)` 在取得锁后及唤醒、显示凭据页、提交凭据前复核来源授权,它只能收窄本机总开关。
`DeviceAccessSettings` 用独立 Keystore 密钥加密原子写整个配置,仅缓存非秘密状态。
输入前持久化失败占位,只有系统已解锁才清掉;失败/中断后必须本机重新保存凭据。例外:输入失败后助手报告按键被系统以缺权限拒绝(`KeyInjection.DENIED`,一个键都没进锁屏;有的系统关着开发者选项里的调试安全开关时会这样),凭据没被试过,撤掉这次的占位、返回 `key_inject_denied`,给用户的文案按厂商点名要开的开关(`ShellGrantHints`)。
Android 适配只在主屏 SystemUI 的唯一、类型匹配密码框上输入,不处理 SIM PIN 或无法辨认的厂商页;输入框没声明输入类型时,同一窗口里 0–9 数字键齐全就按 PIN 页认,否则按密码页;输入框拿不到焦点时先请求聚焦、再点一下,都不行但它所在的 SystemUI 窗口是输入焦点窗口也算可以输入;凭据按键经 `ShellService.injectTo` 定向注入,只投给 SystemUI 拥有的焦点窗口(安卓 13 起的 `injectInputEvent(event, mode, targetUid)`),锁屏上方另有窗口或已解锁回到 App 时系统拒绝,按键不会落到别处,修饰键也只在发过按键后向 SystemUI 释放;安卓 13 以前不输入凭据(`unsupported_keyguard`)。
`TaskGate` 的锁屏关只挡手机步骤:网页(私有虚拟屏)、沙箱步骤熄屏锁屏时照常开始和继续,不去解锁;开了「锁屏时在虚拟屏上办」(设置 › 手机操作 的「熄屏和锁屏时」一组,`DeviceAccessSettings` 的 virtualDisplayWhileLocked,默认开、所有来源共用)时这一关整个跳过:手机步骤不唤醒也不解锁,只在 Mika 的隐藏虚拟屏上照常读写;开关关着时手机步骤只在系统实际亮屏解锁后继续,自动解锁返回后仍锁屏则用对应来源的文案结束任务(已做过步骤的本机授权任务改为提醒用户手动解锁后继续)。
这次流程刚唤醒屏幕时 `dismiss` 在同一个有界等待(`waitMs`)里重试、每次前复核授权;解锁前等无障碍服务和接手机时共用 `AccessibilityRepair.awaitService`。
设置 UI 是电脑连接页的分组卡片,使用已有行/输入/按钮组件及中英文资源,凭据不进可恢复 UI 状态、编辑时禁止截图。
此功能不改变任务来源和付款策略。

**经 ADB 只读读屏**(CLI `mika screen`):电脑经已授权的 ADB 以 shell 身份跑 `CLASSPATH=<base.apk> app_process /system/bin com.wangzan101.mika.shell.ScreenInspectMain`(稳定入口,只转给 `app/cap/phone/shell/ScreenInspect.kt`,内部改名不影响 CLI),标准输出一行 JSON,不经手机上的任务服务。
只在 shell UID 下运行;`UiAutomation` 一律带 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES` 连接,Mika 的无障碍服务照常运行。
shell 进程建 `UiAutomation` 要用隐藏的构造方法和 `connect(int)`,逐个反射探测,缺了报 `unsupported`,绝不退回会压制无障碍服务的默认连接(系统自带的 `uiautomator dump` 就是那种)。
安卓 11 起经 `getWindowsOnAllDisplays` 读各显示屏(含 Mika 的虚拟屏),每个窗口带 `display_id`,更早只读默认屏;窗口按获得焦点的、活动的在前排,预算先给它们。
遍历在 `ScreenInspectTree`(纯 Kotlin,JVM 可测):密码框及其子控件不输出文字和描述;控件总数、深度、每段文字和整次输出的字符数都有上限,超出就不再取子节点,`truncated` 为真并在 `truncated_by` 里写明是哪一项。
15 秒看门狗,异常只报类别,不写日志。
CLI 只认这个入口的 JSON:找不到包、旧 APK(`app_process` 报找不到类)、ADB 出错或输出不是 JSON 都报 `screen_unavailable`,不重试、不回落。
电脑上另有程序占着默认 ADB 服务器端口时,CLI 的 `--adb-server-port` 给所有 adb 调用加 `-P`。
