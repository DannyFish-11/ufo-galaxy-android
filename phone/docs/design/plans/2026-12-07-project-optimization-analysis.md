# Mika 项目分析:优化方向与完善方案(2026-12-07)

范围:只看项目本身做得不完整、不到位、适配不够的地方,不含新功能和新方向。基于提交 `b5139e0e3`(0.1.56)。

方法:分六个方向读代码和 open issue(工程基建与测试、核心运行时、机型适配、界面与多语言、外围能力、存储与后台)。关键条目抽查过,与代码一致。没有上真机,没有跑构建;标「推测」的需要真机或数据确认。

路径缩写:`A/` = `app/src/main/java/com/wangzan101/mika/`,`C/` = `core/src/main/kotlin/com/wangzan101/mika/core/`。

工作量:小 = 半天内,中 = 一到三天,大 = 一周左右。

## 总体判断

底子扎实的部分,不用再投入:

- 单测量与主代码量接近 1:1(core 654 个源文件对 561 个测试文件,app 1040 对 627);CI 四路并行约 10 分钟。
- 13 种语言翻译全齐(5077 条,缺失 0),复数形态和 RTL 都对。
- 写入基本都走原子写(`C/workspace/AtomicFiles.kt`),读坏的文件会隔离。
- 平板、折叠屏、边到边、预测返回、深色模式都已处理;前台服务类型齐全;原生库按 16KB 对齐。
- 对话模型的四个适配器里基本没有按模型名的特判,能力走统一的 `Capabilities`。
- 主代码里没有 TODO、FIXME,界面里没有占位项。

短板集中在四处:对外发布的包和流程、模型调用的失败路径、锁屏与注入这两类机型适配、渠道和语音这些外围能力的不一致。

## 第一批:急、改动小

| # | 问题 | 位置 | 做法 | 工作量 |
|---|---|---|---|---|
| 1 | 实时语音通话里工具调用全被拒(#1192) | `A/calls/VolcRealtimeClient.kt:479,733,537` | 见 6.1 | 中 |
| 2 | OpenAI 朗读模型 2027-01-06 下线(#1097) | `A/voice/model/ProviderVoiceOffers.kt:74`、`VoiceVendors.kt:212` | 见 6.2 | 小到中 |
| 3 | 发版文档过期,照做会发出调试签名的包 | `.github/CONTRIBUTING.md:79`、`CONTRIBUTING.zh-CN.md:79` | 见 1.3 | 小 |
| 4 | Anthropic 协议不开思考时输出上限写死 4096 | `C/model/AnthropicModel.kt:64,384` | 见 2.1 | 中 |
| 5 | 流里一帧坏数据就结束整个任务 | `C/model/ModelError.kt:103` | 见 2.2 | 小 |
| 6 | 非微信渠道解锁失败提示「检查微信设置」 | `A/task/RunPhoneStage.kt:318` | 文案带渠道名参数 | 小 |
| 7 | 备份超 128MB 整份导不出 | `A/backup/BackupEngine.kt:122,126` | 先排除 `runs/*/screens` 和 `personal/replays` | 小 |
| 8 | 两个 APK workflow 指向已删除的分支;5 个 Python 测试没进 CI | `.github/workflows/test-apk.yml`、`mika-test-apk.yml`、`ci.yml:63-73` | 删一个、另一个只留手动触发;测试接进 cli job | 小 |

## 1. 发布包与工程基建

### 1.1 发布包没开 R8

- 证据:`app/build.gradle.kts` 里没有 `minify`、`shrink`、`proguard`。arm64 发布包 144,424,394 字节,其中 dex 58.7MB(未压缩存储),rootfs 60.7MB,sherpa 9.3MB,resources.arsc 7.3MB。dex 里 46,228 个类,Mika 自己 23,563 个。
- 影响:下载和应用内更新都是 144MB;Compose 也没有 R8 优化。
- 做法:`release` 开 `isMinifyEnabled` 和 `isShrinkResources`,新增 `app/proguard-rules.pro`(kotlinx.serialization、protobuf-lite、Shizuku、AIDL、sherpa JNI、ML Kit)。先在 `perf` 包上真机回归。CI 的 app job 加一次 `assemblePerf`,现在 CI 完全不编 release 变体。
- 工作量:中。能省多少是推测,dex 估计减半以上。

### 1.2 大文件直接进 git

- 证据:`app/src/main/assets/runtime/rootfs.tar.xz` 有 6 个历史版本(31MB 涨到 60.7MB);`.git` 470MB;`app/libs/sherpa-onnx-2.0.3-static.aar` 40MB;没有 LFS。`ci.yml:101` 的注释还写「31MB 的 rootfs」。
- 影响:每次重建运行环境再涨 60MB;`pipx install git+…#subdirectory=companions/mika` 装纯 Python CLI 也要拉这些。
- 做法:构建时按 `tools/sandbox/sources.lock` 或校验值从 GitHub Release 下载并缓存。离线语音包已有同样做法(`tools/voice-models/publish.py`)。
- 工作量:中。

### 1.3 发版流程

- `.github/CONTRIBUTING.md:79` 和中文版仍写「发布包用 `perf` 构建类型打」;实际已改为 `assembleRelease` 加发布密钥(`docs/dev/release.md`)。照旧文档做会发出调试签名的包,老用户无法覆盖升级。
- 发版用的 `release.py`、`test_release.py` 在 `.claude/skills/mika-release/`,而 `.gitignore` 忽略了 `.claude/`,只存在于一台机器,测试不进 CI。
- 做法:脚本和测试移到 `tools/release/`,skill 只留判断并调用它;`release.md` 的步骤指向脚本;CONTRIBUTING 那段删掉,改成一句指向 `release.md`。
- 工作量:小。

### 1.4 安装被拦(#1085、#1051)

- 证据:两个 issue 报告版本是 0.1.52、0.1.53,无标签无回复。0.1.54 及以前用调试证书签名,0.1.55 才换发布密钥。清单同时声明短信权限、无障碍、通知监听。FAQ 和 README 没有相关说明。
- 做法:请报告者用 0.1.55 以上重试,确认调试证书是不是主因;FAQ 中英文和 release notes 模板加「被拦时用电脑 `adb install`」;用发布密钥签名的包向 Play Protect 申诉(对外提交,由维护者本人做)。
- 工作量:小。拦截的具体原因是推测。

### 1.5 依赖偏旧,没有自动更新

- 证据(`gradle/libs.versions.toml`):AGP 8.7.3(官方支持的最高 compileSdk 是 35,项目用 36)、Compose BOM 2024.12.01、activity-compose 1.9.3、serialization-json 1.7.3、okhttp 4.12.0、Gradle 8.11.1。`app/build.gradle.kts` 里已有一处为旧 BOM 打的补丁。没有 dependabot 或 renovate。
- 做法:手工升一轮 AGP、Gradle、Compose BOM;加 `dependabot.yml`(gradle 和 github-actions,每周、按组合并)。okhttp 5 放后。
- 工作量:中。

### 1.6 设备测试只编译不执行

- 证据:`ci.yml:101-103` 只跑 `compileDebugAndroidTestKotlin`。androidTest 共 208 个文件、31,204 行,其中约 101 个是 `createComposeRule` 类的纯界面测试。近 30 天有 199 次提交动过 androidTest。
- 做法:加模拟器 job(API 34 或 35),只跑 `*/ui/*` 下的 Compose 测试,真机用例用注解排除。先放 nightly 或只在 main 上跑。
- 工作量:中。首次跑可能暴露一批已失效的用例(推测)。

### 1.7 CI 不跑 Lint

- 证据:四个 workflow 里没有 `lint`;`app/lint.xml` 只关了一条规则。
- 做法:app job 加 `:app:lintDebug`,先生成 `lint-baseline.xml` 冻结存量。detekt、ktlint 现在不加。
- 工作量:小。

### 1.8 其他

- **真实时间的测试**:`StepTimerTest.kt:16-34`、`LegacySseMcpClientTest.kt:219,251`(sleep 10 秒)、`NoticeFeedDispatcherTest.kt:300`、`RemoteConversationReaderTest.kt:28`。只改这四处,注入时钟。小。
- **测试偏少的包**:app 的 `teach`(8 个文件对 1 个测试)、`skills`、`telegram`、`slack`、`discord`、`assistant`(0 个);core 的 `general`、`export`、`assembly`。三个渠道包结构相同,写一套共用的渠道契约测试。中。
- **评测没有结果留痕**:`eval/README.md` 规定结果不进仓库,docs 里搜不到任何一次运行的汇总。在 `eval/` 下加一个只含数字的台账(日期、提交、模型、通过数、耗时、花费)。小。
- **配套程序版本**:`companions/mika` 版本固定 0.1.0,写在两处;CLI 只在 ubuntu 加 Python 3.12 上测,却声明支持 3.10 和 Windows;relay 没有版本和预构建镜像。版本改单一来源,CLI 测试并进 feishu 的矩阵。中。
- **Issue 模板**:只有 `device-report.yml`,没有 bug 模板和 `config.yml`。#1180、#293 这类空报告拦不住。小。
- **仓库卫生**:`docs/design/prototypes` 98MB;`openspec/` 109 个文件、6.7MB,11-25 后没动;`docs/dev/` 里有带日期的一次性文档(两份 triage、`flashphone-*`、`miniapps-acceptance-*`);`docs/backup-export-import.md`、`docs/granted-folders.md` 中英不成对。小。

## 2. 核心运行时

### 2.1 模型「最大输出」没有建模

- 证据:`C/model/AnthropicModel.kt:64,383-385`,不开思考时 `DEFAULT_MAX_TOKENS = 4096`。任务里 `maxOutputTokens` 是 null,只有连接测试传值。`OpenAiCompatModel` 和 Gemini 不发上限。`models/catalog.json` 每个模型只有 c、r、t、v 四个字段。`C/agent/AgentLoop.kt:622-628`:截断的工具调用连着 3 次就结束任务。
- 影响:走 Anthropic 协议且不开思考时,长回答和大参数工具调用(写文件、存小应用)被截断后任务失败。其他协议靠服务端默认值,行为因服务商而异。
- 做法:目录加「最大输出」字段,四个适配器从同一处取;`ContextLimits` 的输出预留用同一个数;旁路调用(判意图、判结局、摘要)一并覆盖。
- 工作量:中。

### 2.2 响应解析失败不重试、不换备援

- 证据:`C/model/ModelError.kt:103-108` 的 `transient` 只含限流、网络、断流、5xx、代理不可达。`BadResponse`(「流式响应不是合法 JSON」「流式响应没有内容」)不在其中。`AgentLoop.kt:559-565` 模型异常一律结束。
- 做法:流里的格式错和空流归进可重试,重试耗尽再换备援。非流式的确定性格式不符仍不重试。四个适配器一起改。
- 工作量:小。

### 2.3 压缩后读到的内容丢了

- 证据:`C/agent/ContextCompressor.kt:285-295` 每步只留一行动作和结局;`:212` 模型的文字不保留。`C/agent/HistoryPruner.kt:38,157` 写了 `obsIds`,但没有任何地方消费。`SpeedFlags.kt:11` 的 `structuredCompaction = false`,它的 `FACT_KEYS` 也只有 currentApp、url、path。
- 影响:逐页收集、比价、整理列表这类长任务,压缩后要么重读,要么凭印象编。
- 做法:折叠时按预算留下每步读到的要点,或给一个按 `obsIds` 取回原文的只读工具。`structuredCompaction` 补齐后默认开,或删掉。
- 工作量:中。

### 2.4 并行工具调用只执行第一个

- 证据:`C/agent/AgentLoop.kt:119-120`;`C/agent/ReplyCalls.kt:32-40` 其余回 `parallel_tool_call_skipped`。core 里搜不到 `parallel_tool_calls` 或 `disable_parallel_tool_use`。
- 影响:模型默认并行发只读调用时,每次白花一轮输出再重发。
- 做法:先在支持的协议上发关闭并行的参数(小);更好的是同一轮里只读、不占屏幕的调用并排执行(中)。

### 2.5 「内容被拒」处理不一致

- 证据:`GeminiModel.kt:338-343` 非流式抛 `ContentRefused`,`:412-416` 流式落到 `Other`。`OpenAiCompatModel` 的 `content_filter`、`AnthropicModel` 的 `refusal` 都落到 `Other`,变成空回复再重试一次。
- 做法:四个适配器的流式和非流式路径统一映射成 `ContentRefused`。
- 工作量:小。

### 2.6 备援有两套实现

- 证据:`C/agent/FallbackChatModel.kt:20-74` 给前台用,只换下一个,没有重试和限流等待;`A/frontdesk/DeskModel.kt:40-44` 只有一个模型时连这层也没有。
- 影响:前台对话遇到一次 429 就报错,任务里同样的错误会重试。
- 做法:把 `ModelCaller` 里「暂时性错误重试加换备援」抽成共用包装。
- 工作量:中。

### 2.7 主循环之外的模型调用偏多

- 证据:`AgentLoop.kt:577-592` 首次非查阅工具调用前多一次判意图,判为讨论时把主模型不带工具重问一遍;`A/task/RunTeardown.kt:114-117` 每个成功结局都判,纯问答也判。
- 做法:判结局只在任务动过手时做;讨论改判时沿用第一次回复里的文字。
- 工作量:小到中。费用占比未量化。

### 2.8 死代码和半接线

- `C/model/CircuitBreaker.kt`(约 141 行)在主代码里没有任何引用。
- `reviewFinalAnswer = false` 之后,`C/safety/verify/Verifier.kt`(317 行)、`C/agent/AnswerReview.kt` 以及 `AgentLoopFinish.conclude` 的后半段在产品里走不到,`Verifier(` 只在测试里构造。`Grounding`、`EvidenceLedger` 仍在用。
- 做法:删掉,或写进 roadmap 作为待恢复项并写明恢复条件。小。

### 2.9 其他

- **历史里非法的工具参数 JSON**:Anthropic、Gemini 换成 `{}`,OpenAI 兼容和 Responses 原样回传,在严格校验的服务商上可能让之后每次请求都 400(推测)。进适配器之前统一修一次。小。
- **任务费用只为 DeepSeek 实现**:`C/model/usage/DeepSeekPricing.kt`,`RunEvent.kt:271`、`RunMetrics.kt:67` 里的字段叫 `deepSeekCost`。改成通用的「价目表加用量」。中。
- **模型单步动作没有总时限**:`C/action/Origin.kt:75,80` 的 `actionCapMs = null`。给一个宽松的值,超时文案已有。小。
- **每次尝试重算整段上下文估算**:`ModelCaller.attemptMember`。系统提示和工具表按内容缓存。小,耗时未测。
- **轻量模型回复被拒时整次作废**:按运行内的拒绝率自适应。小,先从运行记录统计拒绝率。
- **结构**:`AgentLoop` 构造参数 40 多个;`A/task/TaskRun.kt:649` 已被 ART 校验器逼着拆函数。按职责把参数收成几组。中。

## 3. 机型与系统版本适配

open issue 按根因归类:

| 根因 | issue | 说明 |
|---|---|---|
| shell 身份被调试安全开关降权 | #1107,历史 #622、#789、#278、#430 | 返回键失败、恢复权限授不上、写安全设置失败是同一类 |
| 锁屏凭据页识别 | #1083,历史 #307、#453、#570、#337、#834、#881、#1055 | 每次按一个系统补一条规则 |
| 通话音频被系统占住 | #870 | 目前只有事后提示 |
| 报告信息不足 | #283、#291、#293、#80、#1180 | #1180、#293 实际不是兼容性问题 |

### 3.1 按键注入被系统拒绝时没有识别

- 证据:`A/cap/phone/shell/ShellInputOps.kt:36-45` 捕获所有异常只记日志,不区分「被拒」和「没窗口接」。#789 里有 `SecurityException … requires INJECT_EVENTS` 原文。`A/cap/phone/a11y/ScreenActions.kt:155-162` 返回键只有两级退路。`A/cap/phone/setup/ShellGrantHints.kt:17-22` 已知小米系和 OPPO 系的开关,但只用在恢复权限失败上。`docs/setup-guide.md` 没提这两个开关。
- 影响:返回键、`phone_press_key`、按节奏的滑动、自绘输入框的粘贴都走注入。点按和普通滑动有无障碍手势兜着,所以自检只看到 back 失败。
- 做法:助手把注入被拒归为单独一种结果带回;自检和 `phone_diagnose` 明说;助手起来后探一次,被拒就在设置页给一步「打开调试安全开关」。品牌适配复用 `ShellGrantHints` 的表并补上 vivo 系等,认不出的给通用提示。
- 工作量:中。根因是推测(证据较强),先在一台小米机上开关该选项对照。此前两轮按「按键路由」假设的修复都没解决。

### 3.2 锁屏不支持图案,识别写死资源名

- 证据:`A/device/KeyguardFields.kt:14` 只认 `com.android.systemui:id/` 前缀;`C/device/DeviceAccess.kt:13` 的 `CredentialKind` 只有 Pin、Password。
- 影响:用图案锁屏的手机,定时任务和远程任务在锁屏时一律 `unsupported_keyguard`。
- 做法:补图案(在 SystemUI 的图案区定向注入一笔)。识别从资源名前缀改成「锁屏焦点窗口的包、密码标志、数字键盘几何」这组通用特征,资源名只当加分项。生物识别优先页的切换按钮可按系统给已知入口。
- 工作量:中到大。#1083 用户还提到「更新后锁屏都不解锁了」,可能是近期回归,单独跟一下。

### 3.3 安卓 12 上锁屏运行不可用,界面没有说明

- 证据:`A/cap/phone/shell/ShellService.kt:740-752` 安卓 13 以下不带可信屏标志;`A/device/AndroidDeviceAccess.kt:55,92,186` 解锁返回 `api_below_33`;`A/device/ui/DeviceAccessSection.kt`、`A/task/ui/ScreenOffSetup.kt` 没有版本判断。
- 做法:按系统版本如实显示「这台手机锁屏时不能自动运行」,不让用户存用不上的凭据;FAQ 补上差异。
- 工作量:小。

### 3.4 厂商识别散落,没有设备档案层

- 证据:`DeveloperOptionsProfiles.kt`、`ShellGrantHints.kt:25`、`A/calls/CallAudioConflicts.kt:15,35`、`A/voice/SystemSpeech.kt:152` 各自维护一套 `xiaomi/redmi/poco` 之类的名单;core 里没有设备档案层。自检报告抬头只有厂商、型号、安卓版本,没有系统皮肤名称和版本,而 `DeveloperOptionsProfiles.kt:97-140` 已经能读出来。
- 做法:在 `C/device/` 下放一个纯逻辑的 `DeviceProfile`(厂商族、系统皮肤名、大版本),识别不到是 `Generic`。上面几处都改成查它,自检和诊断信息各加一行 ROM。
- 工作量:中。

### 3.5 厂商后台管控

- 证据:全仓库只有一句通用提示(`capsule_settings_background`);电池只查原版白名单。带自家后台管理的系统上自检「权限」项通过,进程、开机广播、闹钟仍可能被拦。
- 做法:用结果反推。开机后首次启动发现开机广播没跑过、闹钟触发比预定晚很多,就判「后台被系统限制」并给指引。按厂商给「自启动、后台运行」设置页的跳转,打不开退回应用信息页。
- 工作量:中。

### 3.6 自检

- 缺三项:注入通道、恢复能力(`WRITE_SECURE_SETTINGS` 是否生效)、锁屏方式是否在支持范围。
- 失败细节不够:actions 只报「back failed」,实际通道只在助手 logcat 里;虚拟屏失败只报异常类名;返回测试紧跟在中文输入之后,受输入法状态干扰。
- 没有可信屏时(退回普通虚拟屏)不告知:自检「虚拟屏」项直接写 `trusted yes/no`。
- 助手里约 130 处隐藏接口反射各自退路,没有汇总:维护一张能力表(可用、走备用、不可用),自检和诊断输出。
- 工作量:各项小到中。

### 3.7 其他

- **虚拟屏尺寸取开屏那一刻的主屏**:`A/task/PhoneRuntime.kt:278-281`。任务开始时手机横着,安卓 12、13 上竖屏 App 被拉成横屏;折叠屏展开时走大屏布局,和已学路径不一致。建屏尺寸规范成竖向,大屏设备默认用手机比例。中,对成功率的影响是推测。
- **华为、鸿蒙 4 没有无线调试入口**:`DeveloperOptionsProfiles.kt:139` 落到 aosp 档案,要等 45 秒才给电脑启动卡片。找不到开关就立刻给电脑启动和 Shizuku 两条路。小到中。
- **开发者选项辅助的版本范围写死**:`DeveloperOptionsProfiles.kt:108-134`,新大版本自动失去辅助,OxygenOS 直接没有。超出范围先按最近一版的档案试。小。
- **通话音频冲突只认小米**:`A/calls/CallAudioConflicts.kt:13-16`。失败时把「上行设备为空」和「被占住」分成两种结论,前者自动换重定向模式;「单向」判断前移到双向音频确认那一步。中。
- **非 arm64 设备下错包**:README 和发布说明把通用包放第一位。小。

各品牌专门适配现状:

| 品牌 / 系统 | 开发者选项引导 | 调试安全开关提示 | 通话音频提示 | 后台指引 |
|---|---|---|---|---|
| 原版安卓、Pixel | 有 | 通用 | 通用 | 无 |
| 小米、Redmi、POCO | 有 | 有 | 有 | 无 |
| OPPO、一加、realme | 有(OxygenOS 无) | 有 | 通用 | 无 |
| vivo、iQOO | 有 | 无 | 通用 | 无 |
| 荣耀 | 有 | 无 | 通用 | 无 |
| 三星 | 有 | 无 | 通用 | 无 |
| 华为、鸿蒙 4 | 无 | 无 | 通用 | 无 |
| 中兴、努比亚、魅族、摩托、传音等 | 无 | 无 | 通用 | 无 |

## 4. 可诊断性、存储与后台

### 4.1 没有崩溃记录

- 证据:全仓搜不到 `UncaughtExceptionHandler`、`ApplicationExitInfo`。自动拉起的入口有渠道保活、MCP、来电待机(都是 `START_STICKY`)、无障碍重绑、助手拉起,只有助手侧有限流。
- 做法:装全局 handler 把堆栈写到 `files/crash/`;启动时读 `getHistoricalProcessExitReasons` 补上 ANR、native、低内存;用同一份记录计数,短时间内连续崩就跳过 `channels.ensureRunning`、`proactive.start`、`mcp.ensureRunning`;并进 `DiagnosticsCollector`。这也补上了 roadmap 已知问题第 2 条的缺口。
- 工作量:小到中。

### 4.2 正式版用户导不出失败任务的记录

- 证据:`A/task/ui/RunTimelineScreen.kt:213` 只有「导出用量记录」;`mirrorToExternal` 只在 DEBUG 下;`tools/pull-logs.py` 只能读另装的 logs 包;诊断信息只带最近 3 次运行的概要。
- 做法:「查看过程」加「导出本次记录」,复用 `RunStore.copyTo` 和 `C/remote/RunRecordExport.kt` 的脱敏,打成 zip 走系统分享。
- 工作量:中。

### 4.3 失败被静默吞掉,日志只进 logcat

- 证据:`runCatching` 1548 处,其中 321 处不看结果;`Log.*` 399 处全部只进 logcat;没有文件日志。
- 做法:不逐个改。加进程内环形日志,最近几百条警告和错误定期落 `files/logs/`,随导出和诊断带出。
- 工作量:小。

### 4.4 备份

- **128MB 上限且全量进内存**:`A/backup/BackupEngine.kt:126,173,196,448`;导入也是整个 ZIP 读成字节数组。先排除可再生的大目录(第一批第 7 条),再改成逐文件流式。中。
- **导入不看 App 版本**:清单记了 `appVersionCode`,导入时没用。高于当前版本就拒绝并提示先升级。小。
- **范围缺口**:`app_webview`(内置浏览器登录态)、`databases/` 不进备份,文档没写。补一句说明。小。
- **加密文件靠两张手工表登记**(`BackupEngine.kt:96-119`、`BackupPrefs.kt:41-68`),新增加密存储漏登记会以密文进包。加一条单测核对 Keystore 别名集合。小。
- **恢复后后台写入方没停**,可能把旧数据写回(推测)。导入成功后直接结束进程。小。

### 4.5 数据量变大必然变慢

- **对话列表全量重扫**:`A/chat/ConversationStore.kt:174-198` 每次列目录,每个对话读约 8 个旁挂文件,全程持锁;`A/chat/ui/ChatWithDrawer.kt:255` 任何对话写入都触发。同一原因还有 `CapsuleThreadOps.kt:37`、`ChatConversationOps.kt:106,269`、`ProjectDeleter.kt:70`、`ConversationStore.kt:512,603,384,987`。做法:store 里维护一份进程内摘要表,写操作就地更新。中。
- **送达和子任务账本只增不减**:`A/task/FileOutboxStore.kt:86`、`FileChildRunStore.kt:23` 每次状态变化整份重写并 fsync;运行账本已用 `retainRecent`(`FileRunStateStore.kt:128`)修过同类问题。套用同一个函数。小。
- **单个对话每次改动整份读写**:`ConversationStore.kt:900-918,946`;读写两份手写字段表(约 30 个字段),无版本号。先用一个 `@Serializable` 的单一 codec 替掉两份手写表。中。
- **运行记录只按「最近 30 次」保留**:`A/record/RunStore.kt:51`。渠道消息多的用户一天内滚掉,手机任务多的用户又可能上百 MB。改成按天数与次数取宽加字节上限,和 Trace 用同一套配额。小。

### 4.6 其他

- **没有存储占用总览和统一清理入口**:沙箱每个工作区上限 4GiB,WebView 数据只能在内置浏览器里清。「备份与数据」页加按目录求和的列表,每项配现成的清理动作。中。
- **App 更新后附属服务不自动恢复**:清单里没有 `MY_PACKAGE_REPLACED`。同一个 receiver 加上,走和开机一样的路。小,实际影响需真机验证。
- **冷启动没有度量**:`A/MikaApp.kt:760-813` 主线程上有一串同步读盘和解密。先加度量,有数据再决定挪哪几项;`sharedDrafts.cleanup()` 可直接挪进已有的 IO 块。小。
- **息屏下渠道监听没有 CPU 锁**(推测):先加进真机验证清单。

数据存放简表:

| 数据 | 位置 | 格式 | 进备份 | 清理 |
|---|---|---|---|---|
| 对话 | `files/conversations/` | 明文 JSON 加约 12 种旁挂文件 | 是 | 用户删除 |
| 服务商与密钥 | `files/settings/` | JSON,密钥 AES-GCM | 是 | 无 |
| 其它设置 | `shared_prefs/` 约 40 个 | XML | 是 | 无 |
| 记忆、画像 | `files/memory/` | 整文件 AES-GCM | 是 | 设置里清除 |
| 运行记录 | `files/runs/<id>/` | JSON、JSONL、JPEG | 是 | 最近 30 次 |
| 运行、送达、子任务账本 | `files/*-v3.json` | JSON 整份重写 | 是 | runs 留 500 条;另两个无 |
| 详细 Trace | `no_backup/harness-traces` | protobuf | 否 | 100MiB 配额 |
| 小应用 | `files/miniapps/` | 文件加 SQLite | 是 | 用户删除 |
| 电脑任务收件 | `databases/` | SQLite | 否 | 按时间和条数 |
| 沙箱 | `files/sandbox/` | 文件 | 否 | 每工作区 4GiB 上限 |
| 离线语音包 | `files/voice-models/` | 模型文件 | 否 | 设置里管理 |
| WebView 数据 | `app_webview/` | Chromium | 否 | 内置浏览器里清 |

## 5. 界面与多语言

### 5.1 任务失败原因是 core 里写死的中文

- 证据:`C/agent/StopRules.kt` 多处 `TaskState.Failed("中文…")`;`C/model/ModelError.kt` 16 个中文 message。`A/chat/ui/ChatReduce.kt:111` 原样放进失败状态,`ChatCards.kt:178` 直接显示。`A/task/TaskFailureCopy.kt` 只认 `FailureCode.ModelRateLimited` 一个,其余 `null -> return state`。
- 影响:12 种非中文界面下,失败卡、悬浮胶囊、前台结果都是中文。
- 做法:把 StopRules、ModelError 的每种情况补成 `FailureCode` 枚举(带参数),`localizeTaskFailure` 里统一换。
- 工作量:中。

### 5.2 AI 电话的操作反馈和结束原因

- 证据:`A/calls/` 下约 208 行中文在 `ok()`、`fail()`、`report()`、`CallProblem()` 里;`A/calls/ui/CallSettingsScreen.kt:468,339` 直接显示。通话记录只有 10 个常量会换语言。`A/personal/PersonalRuntime.kt:44-83` 同类。
- 做法:结果带资源 id 或枚举码加参数;记录里存码不存文案,旧记录按现有常量兜底。
- 工作量:中到大,机械。

### 5.3 界面文字四套取法并存

- 证据:正路是 `stringResource`、`tr()`;另有 `A/ui/ToolLabels.kt:21`(约 120 条「中文 label 对应资源」)、`localizedCallResult`、`PersonalSystemText`。三套靠「中文原文当键」,core 改一个标点界面就退回中文。
- 做法:core 侧给稳定的键(工具名、枚举码),app 按键查资源,中文原文只作兜底。和 5.1、5.2 一起做。
- 工作量:中。

### 5.4 其他

- **开源许可页说明写死中文**:`A/about/ui/LicensesScreen.kt:36-42`。搬进 `strings_about.xml`。小。
- **技能阅读页按中文小标题配图标**:`A/skills/ui/SkillReadingView.kt:54-60`。技能草稿用固定结构键分段。小到中。
- **通话摘要的中文提示词把跟进草稿写死成「微信」**:`A/calls/CallSummaryGenerator.kt:97`,英文版是通用说法。小。
- **通话等页面没用全局组件**:全 app `MaterialTheme.` 67 处,60 处在 `calls/ui/`;原生 `AlertDialog` 25 处(文件库、插件、通话),`MikaDialog` 138 处;原生 `OutlinedTextField` 11 处。按类统一换。中。
- **页面不在 `ui/` 子包**:`proactive/` 三个页面、`export/` 两个、`teach/TeachChip.kt`、`capsule/` 根下 11 个;`ui/` 根下的 `DiagnosticsSheet.kt`、`ToolLabels.kt`、`ui/terminal/` 和 `ui/viewer/` 里的 Screen 文件。清单登记的 Activity 不动。纯移动,一个 PR。小。
- **`MikaRoot` 单函数 620 行**(`A/ui/MainActivity.kt:533-1155`):每个 Route 的装配搬到所属功能包。中。
- **设置首页直接读写存储,59 个回调参数**(`A/settings/ui/SettingsScreen.kt`):按分组抽状态持有类。中。
- **「Mika 知道了什么」页自带一套卡片和子页导航**(`A/proactive/ProactiveLearnScreen.kt`):把懒加载分组卡片提到 `ui/components/`。小到中。
- **导出弹窗单函数 445 行**(`A/export/ExportConversationDialog.kt:129-574`):流程抽成状态持有类。小到中。
- **编辑中的表单文字用 `remember`**:进程回收后丢(推测)。这一类统一成 `rememberSaveable`。小。
- **8 处时间显示写死 24 小时制**:把 `A/task/ui/PlanTimeFormat.kt` 的格式函数提成全局共用。小。
- **16 处可点击图标触摸区域小于 40dp**:统一用 `BarIconButton`、`FieldClearButton`。小。
- **扇形入口固定四格**(#1084 剩余部分):`A/capsule/CapsuleLauncher.kt:73,78`。放宽成 1 到 4 个。小到中。

## 6. 模型、语音、渠道等外围能力

### 6.1 实时语音工具调用总被拒(#1192)

- 根因 A:`unresolvedAnonymousTurn` 只在 `A/calls/VolcRealtimeClient.kt:479,733` 置 true,没有清零处;`:537` 并进 `hasUnresolvedPriorTurn`。触发一次后整通会话每一轮都不登记转写,`A/voicecall/VoiceCallRequest.kt:72` 直接拒。
- 根因 B:`VoiceCallRequest.kt:80` 要求模型给的 `words` 是服务商转写的子串。实时模型听的是音频,数字写法、省略词不同就拒。
- 同类路径:运营商电话的告别判定(`A/calls/CallPcmBridge.kt:152`);前台执行器同一闸(`C/frontdesk/DeskToolExecutor.kt:162,171,177`);非官方 OpenAI 兼容地址不下发转写模型(`A/calls/OpenAiCallProtocol.kt:22,46`)。
- 做法:标志按轮结算;`words` 核对改成容忍改写,或直接把当轮转写整句交给工具;三处闸用同一个实现。
- 工作量:中。

### 6.2 语音模型下线与清单分叉(#1097)

- 证据:`A/voice/model/RetiredVoiceModels.kt:9-11` 处理了转写和实时,朗读没进表。默认朗读仍是 `gpt-4o-mini-tts`(`ProviderVoiceOffers.kt:74`、`VoiceVendors.kt:212`、`A/voice/ui/VoiceServicesScreen.kt:583`)。Gemini 朗读在 `ProviderVoiceOffers.kt:77` 是 `gemini-2.5-flash-preview-tts`,在 `VoiceVendors.kt:220` 是 `gemini-3.8-flash-tts`。
- 做法:默认模型只留一处定义;下线表支持「无同接口替代,换到系统朗读并提示」。
- 工作量:小到中。

### 6.3 渠道

- **非图片消息静默丢弃**:入站四个渠道都丢(`C/cap/wechat/WechatApi.kt:134-141` 等);出站 `A/task/ResultDelivery.kt:14` 只认图片扩展名。先在 `ChannelInbox` 加统一的「不支持的消息类型,回一句」(小);收发文件是中到大。
- **只能「主人发起、回结果」**:定时任务不带 channelPeer(`A/task/TaskService.kt:192-200`);唯一的主动出口 `wechat_send_owner` 只有微信有;渠道任务不能建定时任务(`A/task/RunToolStage.kt:220-221`)。做法:泛化成「发给已绑定渠道的主人」,定时任务记下创建它的渠道,通话摘要、主动提醒走同一出口。中。
- **发送语义不一致**:Discord、Slack 所有异常算失败,微信、Telegram 把 IO 异常算不确定;微信不切长文本,另三家各写一个切分器;四家都不转 Markdown。共享层提供异常映射、带上限参数的切分器、格式转换。前两项小。
- **Discord、Slack 离线期间的消息会丢**:没有拉历史的接口。重连后按上次确认的消息 id 补拉。中。
- **四个渠道是两组复制**:微信没用共享层(私有网络监听、退避上限 30 秒,另三家 60 秒);Discord 和 Slack 逐行相同 80% 以上;共享层 `A/channel/` 只有约 400 行。图片上限、坏图处理、引用消息里的图各不相同。合并长连接基类,图片策略提到一处。中。
- **来源决定能力散成十几处判断**:`A/task/RunToolStage.kt` 里 8 处 `origin == RunOrigin.Ui`。收成一张「来源到能力」的表,哪些放开由维护者定。中。

渠道功能矩阵:

| 功能 | 微信 | Telegram | Discord | Slack | 飞书(电脑连接器) |
|---|---|---|---|---|---|
| 收发文字、图片 | 有 | 有 | 有 | 有 | 只有文字 |
| 收发文件、语音 | 无 | 无 | 无 | 无 | 无 |
| 离线消息补收 | 有 | 有 | 无 | 无 | 未核实 |
| 长消息分片 | 无 | 有 | 有 | 有 | 有 |
| 任务进度 | 无 | 无 | 无 | 无 | 部分 |
| 指令 | 只有停止 | 只有停止 | 只有停止 | 只有停止 | 5 个 |

### 6.4 外部 MCP 连接

- **中途失效没有恢复**:SSE、stdio 读循环结束后不记「已断」,之后每次调用等满超时(上限 600 秒、3600 秒);Streamable HTTP 回 404 后不重新握手;OAuth 令牌只在任务开头刷新一次。三种传输统一「连接状态加每次请求现取请求头」。中。
- **工具结果里的图片、音频、二进制只变成占位文字**:`C/cap/mcp/McpProtocol.kt:51-64`。统一写进工作区并返回路径。中。

### 6.5 电脑连接

- MCP 与 CLI 能力不对等:CLI 有附件上传、结果文件下载、记录导出,MCP 没有;MCP 有唤醒解锁、通话、小应用工具,CLI 没有。
- 取消的返回字段含义相反:MCP 返回 `cancelled`,HTTP 返回 `accepted`。
- 任务归属绑在令牌上:局域网换令牌后旧任务全部 404,USB 有迁移。
- 网关路径导出超过 1MiB 会 502。
- 做法:两个适配器对着 `RemoteTaskService` 逐项补齐,归属规则统一,导出分块。中。

### 6.6 模型与语音的登记

- **文本和语音两套登记**:同一把 Key 要配两次。唯一的桥 `ProviderVoiceOffers.kt:21-36` 按主机写死认三家。改成数据驱动:语音厂商声明对应哪个文本预设的主机。这是 #1118 的真实根因。中。
- **失败转移覆盖不一致**:备援链只在任务和前台接了;通话摘要、小应用、教 Mika、应用分类这些一次性调用点没有。让 `modelFor` 的返回值自带备援链。中。
- **实时语音抽象半成品**:火山和 OpenAI 两种方言共用 `VolcRealtimeClient`,靠 34 处 `openAi` 分支区分;协议枚举有两份。把 OpenAI 方言的事件解析拆成独立适配。中到大。
- **语音备援**:整段识别和朗读有备援链,流式识别和实时通话没有。
- **按模型名前缀的特判**(都在语音):`Transcriber.kt:159`(`gpt-transcribe`)、`BailianProtocol.kt:40`(`qwen-audio`)、`VendorStt.kt:141`(`qwen3-asr`)、`VoiceVoices.kt:35`(`seed-tts-1`)。
- **厂商属性分散四处**:预设、`AllowanceRoute`、`ProviderKeySites`、`tools/models/refresh-catalog.py`。

### 6.7 其他

- **流程只能从界面手动开始**:`TriggerDefinition` 有小应用字段、没有流程字段。复用小应用那条路。中。
- **插件**:manifest 的 `permissions` 只校验不联动,`annotations`、`maxCostUnits`、`author` 没有读取处;示例 `com.example.feishu/manifest.full.json` 按现行校验装不上;详情页写死文件名 `persona.conf`;升级整目录替换会丢用户改过的配置。小到中。
- **接口有了没接线**:`Delivery.Progress` 从未被构造;`ChannelInput.Confirm`、`Stop` 没有渠道产生;MCP 连接器的预算只扣非标准字段;`C/mcp/McpServer.kt` 只有测试在用;模型组的 `GroupLimits`、`raceReadOnly` 只存不执行。逐项接上或删掉。

## 7. 文档

- **`docs/dev/architecture.md`**:680 行、36 万字节,32 行超过 2000 字符,最长一行 13,142 字符;近 30 天 111 次提交改它。PR diff 看不出改了什么,并行改同一行必然冲突。超长条目拆成一条一行,第 6、15、16、19 节拆到专题文档。`DocsConsistencyTest` 读这个文件,拆的时候跟着调。中。
- **architecture 与代码不符**:`:363` 写两种连法(实际三种);`:374` 缺 `mika_steer_task`;`:77` 导出只写 Markdown、JSON;`:171` 写四个渠道共用网络层(微信没用);没有插件、个人助手、备份章节。
- **`docs/features.md`**:主动能力、个人助手、插件、Telegram、Discord、Slack、技能、模型组、环境变量、对话导出都没写。
- **`docs/dev/roadmap.md:47`** 还把「微信之外的聊天渠道」列为未来计划。四个内置渠道没有用户文档。
- **`docs/models.md`** 没有模型组的用户说明和语音厂商清单;`docs/cli.md` 缺 export 和翻页参数。

## 需要维护者定的事

- 预设里的 OpenDesign Go、OpenCode Go 是聚合或订阅平台,和「不接中转平台」的规则是否相符。
- 安卓 11 是否放行:门槛只来自无线配对,电脑、root、Shizuku 启动不需要安卓 12。
- 渠道、定时这些来源各能用哪些能力。
- 核查相关代码(`Verifier`、`AnswerReview`)删掉还是留着待恢复。
- `openspec/` 的去留。
- 主动能力是否走模型组的失败转移(现在只取排最前的成员)。

## 建议的顺序

1. 第一批 8 条。
2. 可诊断性三件(4.1、4.2、4.3):做完后其他问题才有现场可查。
3. 模型失败路径(2.1、2.2、2.5、2.4 的发开关):长任务的无谓失败会少一截。
4. 机型适配的两个根(3.1 注入、3.2 锁屏)加设备档案层(3.4)。
5. 发布包(1.1 R8、1.2 大文件出仓库、1.5 依赖)。
6. 多语言按码本地化(5.1 到 5.3)。
7. 渠道(6.3)和压缩保留内容(2.3)。
8. 其余结构性整理,随相关改动顺手做。
