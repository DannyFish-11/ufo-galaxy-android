# Mika 全面梳理：架构、清理与补丁式实现（2026-12-14）

基于提交 `6d5885c9a`（0.1.61）。这份文档是给后续动手的人和 Agent 用的工作底稿：每条有编号、位置、证据、改法、风险和把握，可以按编号单独领走。

## 0. 怎么用这份文档

### 范围和三条硬约束

这一轮只做优化，三条约束贯穿所有条目：

- **不加新功能。**
- **不改页面 UI**：Compose 页面的外观和交互不动。页面文件里混着的业务逻辑、重复状态、没人用的 Composable 可以动。
- **不改对外行为**：工具名与参数、CLI 命令、MCP 协议、中继协议、盘上数据格式的可读性、拦截与放行的范围都不变。

有些条目价值高但会碰第三条，已单独标「碰对外行为」，放在第四批，需要维护者先拍板，不能自行动手。

### 方法和可信度

全仓库约 30 万行生产代码，分 8 个区域只读审查（核心主循环、模型与服务商、能力层与设备适配、App 主干、语音与电话、渠道与 MCP、学习与小应用、全仓库横向扫描）。没有跑构建和测试，没有上真机。

「没人调用」的结论来自对 app、core 的 main / test / androidTest、清单、资源 xml、companions、tools 的整词检索，没有做编译验证。动手删之前请再 grep 一次，删完跑 `tools/check.sh` 对应的段。

每条的「把握」：高 = 证据确凿；中 = 现状确凿、改法或影响面有不确定；低 = 只是线索。标「已复核」的是汇总时又独立核对过一遍的。标「未核实」的部分动手前必须先查清。

### 路径缩写

- `A/` = `app/src/main/java/com/wangzan101/mika/`
- `C/` = `core/src/main/kotlin/com/wangzan101/mika/core/`

行号以 `6d5885c9a` 为准，之后会漂，按符号名找。

### 动手时遵守的项目规则

- 修一类问题，不为个案打补丁。每条的「同因」列出了同一原因的其他路径，要一并覆盖；测试钉住通用规则，不只测报告里那个案例。
- 汇报时写明：根本原因是什么，这次还覆盖了哪些路径。
- 不顺手加防御代码、校验和兜底。
- 品牌适配统一走设备档案 `C/device/DeviceProfile.kt`，认不出的机型退回 AOSP 通用做法。
- 清单里登记的组件全名不能改；`a11y/`、`assist/`、`sandbox/`、`shell/`、`setup/` 这几个小包是为此保留的入口，不算遗留。
- 不设文件行数上限，只有职责真的混杂才拆。

### 与 12-07 那份分析的关系

[`2026-12-07-project-optimization-analysis.md`](2026-12-07-project-optimization-analysis.md) 侧重功能缺口（发布包、模型失败路径、机型适配、可诊断性），这份侧重架构、清理和补丁式实现，两份互补。那份里点名而至今没处理的两项（`CircuitBreaker`、收尾核查路径）已并入本文的 CLEAN-2、CLEAN-6。

## 进度（2026-12-14 更新）

第一批和第二批（含 2-E、2-F）已做完，提交在 main。下面的条目正文保留原样作为记录；领活时以这一节为准，已完成的不要再做。

### 已完成

| 条目 | 提交 | 说明 |
|---|---|---|
| BUG-1、ARCH-10 | `0d1fd3b43` | 偏好密文登记支持「JSON 映射」形状，登记出图/视频 Key；`BackupPrefs.encryptedKeys` 成为唯一登记表，`PlainData`、`ENCRYPTED_FILES` 从它派生；测试改成核对「每个用 cipher 写偏好的键都已登记」和两份备份 xml 一致；删掉没有写入方的 web_fetch 登记。系统备份 xml 没有从登记表生成，只加了核对测试 |
| BUG-2、ARCH-11、CLEAN-8 | `a4c1e0d2c` | 守卫码收成 `GuardCode` 枚举（wire 值不变），`StopRules.guard` 穷尽匹配；`same_state`、`state_cycle` 新给一句「反复回到同样几个界面」；`repeating_action` 及周边（含永远为空的 `beforeAction` 和守卫提醒即停）删掉；插话协调用的三个 State 名收成常量 |
| CLEAN-3 | `a4c1e0d2c` | 任务级 Token 预算整条链删掉；`TaskStarted.tokenBudget` 留着读旧记录，主动能力的每日预算不动 |
| PATCH-1 | `a4c1e0d2c` | 数字键盘只按结构认，见下面「行为变化」 |
| PATCH-2 | `a4c1e0d2c` | 回放改由 `RunSpec.replay` 决定，评测强制网页渠道时经 `EvalHooks.skipReplay` 关掉；7 道只在目标里写了「用网页」的评测题补上 `channel` |
| PATCH-11 | `33a8e1887`、`9ffad9b93` | 三处改走 `DeviceProfiles`；`RepoRulesTest.vendorBuildFieldsOnlyReadThroughDeviceProfiles` 守住；启动时后台预读设备档案 |
| PATCH-12 | `ddc483130` | `core/run/ChannelPairing.kt`；顺带删了四个渠道 Runtime 的无用 import |
| CLEAN-4 | `5ee2db017` | `ShellTransport` 整个删掉，引擎收成实际在走的一条 |
| CLEAN-6 | `43b43b39d`、`a4c1e0d2c`、`9f5c17a69` | `ComponentLib.kt` 未动（待定） |
| CLEAN-7、ARCH-33 | `f0c77909a`、`9ffad9b93` | `persona` 未动（待定）；关动画只留「还原」一侧 |
| CLEAN-9 | `c34b3ab83` | |
| CLEAN-10 | `251f2cd0a` | `voice-input.md` 同步改成现状 |
| CLEAN-11 | `f1ea06113` | |
| CLEAN-12 | `9f5c17a69` | |
| CLEAN-13 | `43b43b39d`、`064160edf`、`5e2e07b0b` | 没删：`MemoryRuntime.wipeAll`（评测跑器在用）、`ToolDispatcher.execute` 的 `pass`（只有执行入口能调的凭证）、`MiniAppIndex.render` 的 `bound`（要连 ContextBuilder 一起改）、`CallAudioPreflight`（待定） |
| CLEAN-14 | `064160edf` | 删了 29 个 key（清单 23 个加删代码后变死的 6 个）和 39 个空文件 |
| CLEAN-15 | 最后一次提交 | lint 基线 379 条 → 333 条 |
| CLEAN-16 | `ea1aa5383` | GitHub noreply 地址保留 |
| CLEAN-18（失效引用、插件示例、署名） | `ea1aa5383` | 一次性文档和 plans 的去留未动（待定）；calls/ 下带上游版本号的注释是移植出处，保留 |
| CLEAN-19 | `ea1aa5383` | 14 个移到 `openspec/changes/archive/2026-12-14-*`；`feat-screen-map` 留在原处 |
| PATCH-13 | `153d0d920` | 客户端只认终态和要人处理两个集合，其余按进行中；`RemoteCliContractTest` 钉住 `RemoteStatus` 全集并核对 CLI、飞书；CLI 的 api_version 判断收成 `speaks_api`，`pyproject.toml` 版本号读 `mika_cli.VERSION` |
| PATCH-14 | `2018d878a`、`ee14c5e13` | `build_catalog.py --check` 进 CI；`build_logos.py --check` 要联网拉 unpkg，没放进 CI |
| ARCH-26 | `f47bf35b2` | HTTP 客户端走 `mcpHandshake`，版本常量在 `McpProtocol.kt`；手机工具挪进 `core/remote`（`DeviceTools` 等、`RemoteTool`、`RemoteToolError`），remote 经 `ProtocolEndpoint` 接口，`PackageDependencyTest.remoteDoesNotKnowMcp` 守着 |
| ARCH-31 | `6984eb60e` | 导出契约的无读者字段删掉，格式→后端就是 `ExportProcessor` 里一张表；`ExportWarning.Code` 枚举，`ExportLabels.line/time` 在 core 共用 |
| ARCH-9 | `f339b09a7` | `RunRecordStore`，MikaApp 持有一份，静态 `dirStates` 改成实例字段 |
| ARCH-13 | `ce1ae6c3f` | `media/ChatMedia`、`chat/ChatAssembly`、`StartupChores`（清单形式，各条仍各自 launch） |
| CLEAN-22 | `50b7c66aa`、`efb32047d` | 设备信息走 `DeviceIdentity` / `DeviceProfiles.identity`；按对话找任务改用 `TaskCenterState.run`；pocket 三个 Java 改 Kotlin；下载文件名只留 `WebDownloads.cleanName`；`SystemPackages.SYSTEM_UI`。`ON_PHONE_NOTE` 合并碰对外文案，没做 |
| PATCH-17 | `e4636e499` | 收尾改等运行流（口径仍是 `hasActiveRuns`）；`AutomaticUpdates` 的下载器没有状态流，保留轮询 |
| ARCH-29 | `1c6fbdf3d` | 文案挪进 cap、按组件名开主界面、无障碍事件订阅分发、沙箱不再认 chat 类型；`PackageDependencyTest.appCapabilitiesDoNotKnowFeatures` 守着 |
| ARCH-32 | `525c535a1` | `core/model/Pcm16.kt`：WAV 头、解码、音量（刻度作参数）；重采样和分句算法不同，只搬到一处不合并 |
| CLEAN-20 | `dccfb881a` | `Log.w/e` 全换 `MikaLog`，`diag/LogRuleTest` 守着 |

### 行为变化（需要维护者知道）

- **PATCH-1 数字键盘**：豁免条件是「完整十键盘 + 上方有正在编辑的数 + 不在付款页 + 屏上没有别的不可逆控件」。「正在编辑的数」除了获得焦点或可编辑的输入框，还算「自己画的框里显示着数字」，因为原 PR #256 的真机数据里价格字段既不可编辑也没焦点。要收紧就删 `NumericKeypadEditing.editingNumber` 里的 `name.any(isDigit)`。
- **PATCH-2 回放**：真实用户说「用网页……」现在也会先匹配学过的路线。
- **BUG-2 新文案**：`task_fail_guard_circling`「反复回到同样几个界面，一直没有新进展」，13 种语言都有；`GuardWhy.Other` 和它的文案删掉。

- **下载文件名**（CLEAN-22）：浏览器下载名上限由 100 字变 80 字并去掉不可见字符；Agent 下载名里的 `:*?"<>|` 换成下划线。
- **WAV 解码**（ARCH-32）：块长度极大的坏文件现在返回 null，不再抛越界异常。
- **启动清理**（ARCH-13）：原来 onCreate 后段才 launch 的清理现在和第一块一起 launch，开始得早一点。

### 做的过程中新发现的（没动手）

- `ActionOutcome.before`（及 `Refused`、`Ran`、`Cancelled` 的同名字段、`Refusals.content` 的 `before` 参数、`BatchRunner` 和 `AgentLoop` 对它的判断）在去掉 `beforeAction` 后永远为空，`ActionExecutor.aimed` 里留着 `val before = emptyList<GuardVerdict>()`。
- `ConfirmDecision`、`ActionExecutor`、`AgentLoop` 的 `autonomous` 参数生产里没人传 true。
- 只剩测试在用：`ProactiveBudget.limitOf`、`RealtimeSelectionController.callFollows`、`WebLogin.logout(host)`（只剩 androidTest）。
- 生产里只走默认值：`TaskTools(sandboxBudgetMs)`、`DeviceWorkspaceImports` / `AndroidDeviceFiles` 的 `limits`、`AndroidSandbox` 的 `workspaceMax`、`VoiceCatalogStore.markVerification` 的 `scope`（关系到存盘格式）。
- `AnimationHold` 的还原一侧和 `releaseAnimations` 只对上一版本关过动画的手机有用，过一个版本可以删。
- `feature_flags.xml` 和 `web_search.xml` 里有 Keystore 密文，但没被系统备份排除，会以解不开的密文随云备份和换机迁移带走；这两个文件里还有普通设置，不能整份排除。
- `CallSettings` 的 `volc_credentials_v1` 只剩读旧数据的路径，按 CLEAN-23 保留了备份登记。
- 关于页的 `licenses_note_calls`（13 种语言）还写着「实时语音经火山引擎」，是界面文字，这轮没改。
- `app/.../chat/ConversationStore.kt` 的 `persona` / `setPersona` 在 `docs/dev/persona.md` 里注明「已不再使用」，没核查。
- `docs/dev/roadmap.md:58` 的「网页任务不进经验回放」与 PATCH-2 之后的现状不符。

- 同类「有状态却轮询」还有 `task/RunPhoneStage.kt` 的 `while (otherRunHasDisplay) delay(...)`、`selfcheck/AndroidSelfCheck.kt` 的 `taskBusy()`。
- 还各有一套文件名清洗：`cap/sandbox/Attachments.safeName`、`channel/ChannelImages.safeName`。
- `AndroidSandbox.workspaceEnv`、`NotificationData`、`ScreenAccessibility` 的访问名单过滤经 `(applicationContext as MikaApp)` 取业务对象，包级规则拦不住，要在装配层改成注入。
- `CallRecorder` 里第三个重采样器、`TtsModel.finalizeStreamingWavHeader` 自己的找块循环没并进 `Pcm16`（算法或停止条件不同）。
- 网关控制台把 `statusClass` 也用在对话轮次上，轮次状态（succeeded、unverified）不在映射里，一直没颜色。
- `ExportLabels` 的 `answer`、`screens` 没人读，删要连带 13 种语言的字符串。
- `cap/phonedata/DeviceData.kt` 的机型拼法和 `DeviceIdentity.modelName` 不一致，是工具输出，没动。

### 真机回归（2026-12-15，荣耀 Android 14，Mika Dev）

- 挑了和这三批改动相关的 34 个真机测试类（任务、静音、确认、接管、报告与时间线、导出、开关、自检、无障碍、沙箱、朗读、对话页、小窗、浏览器、备份对话框、配对页、渠道收图），187 条里 12 条失败；在改动前的 `70e20870f` 上跑同样几组，失败的就是这 12 条、原因一样，都是原来就有的：`TaskServiceTest` 的 `scheduledPartialOutcomeKeepsOneShotPlan`、`stopLeavesASummaryAsTheAnswer`，`CancelLeakDeviceTest.quickCancelLeavesNoDisplay`，`TakeoverTest.handOverMovesToMainAndBack`，`TaskReportScreenTest` 三条，`RunTimelineDeviceTest.opensFromTaskCard`，`ChatScreenDeviceTest` 四条。
- 手动跑了一个真实任务：冷启动、手机助手交接、在副屏打开设置、停下来问问题、停止、运行过程页都正常。
- 看到的体验问题（不是这轮改的）：任务在「要你回答」时，从对话框发的话被前台当成新任务派出去，原任务还停在等回答。

### 还没做的

第三、四批（第 6 节）和第 7 节的待定事项都没动。

## 1. 总体判断

底子比 2300 多次提交的体量干净，以下几块不用投入：

- 唯一执行入口成立：`ActionPass()` 全仓库只在 `C/action/ActionExecutor.kt:69` 构造。
- 主干（agent、run、tool、action、safety 等）没有品牌名、包名、模型名硬编码；按工具名判断的只有 `C/eval/RunFacts.kt:86` 一处。
- 对话协议适配器（`OpenAiCompatModel`、`AnthropicModel`、`GeminiModel`、`ResponsesModel`）没有按模型名或服务商名写的特例，差异都走 `Capabilities`、`ListedModel` 和预设。
- 远程这半边收口得好：局域网、USB、中继都进同一个 `RemoteEndpoints.handle`，HTTP 与 MCP 共用 `RemoteTaskService` 和 `PhoneTools`。
- 语音识别和朗读都走 `VoiceAdapterRegistry`，各家适配器没有复制粘贴；WebSocket 只有 3 处。
- 用户浏览器复用 `cap/web` 的 `WebTab`、`WebSites`、`PageScript`，没有重复的 WebView 封装。
- 读屏和手机动作里没有针对个别 App 包名的特例。
- 原子写已统一到 `C/workspace/AtomicFiles.kt`。
- 5058 个字符串 key 只有 23 个没人用；drawable、assets、xml 没有孤儿；生产代码里 TODO、FIXME、注释掉的代码块都是 0；35 个依赖全部有 import。
- 没有真密钥；`*.jks`、`local.properties`、`.env`、根目录 `build/` 都没被跟踪。
- 内置知识（App、站点）没有品牌专属内容或写死坐标。

债集中在三类：

1. **大改之后没收尾的双路径**：服务商表盖在旧登记上、语音旧配置与语音目录并行、单任务模型与并行任务并行、渠道两代实现。
2. **功能下线后留下的逻辑和测试**：主动学习的管理操作、收尾核查、任务 Token 预算、通道选择、写死的开关。
3. **按语言或个案叠起来的词表和特例**：不可逆判定、记忆意图、敏感词、通知拆分、设置页文字、按模型名猜能力。

## 2. 现在就错的缺陷（BUG）

这两条不是清理，建议最先修。

### BUG-1 出图、视频服务的 Key 备份后换机解不开

- **位置**：`A/backup/BackupPrefs.kt:42-80`；`A/settings/MediaServiceKeys.kt:15-39`；`A/settings/ImageModelSettings.kt:174`；`A/settings/VideoSettings.kt:129`。
- **证据**（已复核）：`image_service_keys`、`video_service_keys` 存在 `feature_flags.xml`，值是「服务 id → Keystore 密文」的 JSON。`BackupPrefs.encryptedKeys` 里 `feature_flags.xml` 只登记了两项语音键，所以这两项以密文原样进备份包，换机后解不开。`BackupAliasRegistryTest` 只核对别名是否登记，这两项用的别名 `mika-provider-keys` 因 provider-keys.json 已登记，测试照过。
- **根本原因**：加密的 prefs 键靠手工登记，测试只核对别名不核对键。
- **改法**：让存储自己声明「哪个 prefs 键是密文、什么形状（整值，或 JSON 映射里每个值）」，备份从声明汇总；测试改成核对「每个用 cipher 写 prefs 的键都已登记」。现有登记只支持整值（`Exact`、`Prefix`），要加一种「JSON 映射」形状。
- **同因**：`BackupPrefs.kt:51-53` 的 `web_fetch.xml` / `mika-web-fetch-key` 在主代码里已没有任何写入方，是过时登记，一并删。与 ARCH-10 是同一件事的两半，可以合做。
- **风险**：中，会改恢复后的结果（修正方向）。**把握**：高。

### BUG-2 两种守卫叫停落到「其他」，没有对应文案

- **位置**：`C/agent/StopRules.kt:48-58`；`C/safety/guard/OperationGuards.kt:203,211`。
- **证据**（已复核）：守卫实际发 `no_progress`、`same_state`、`state_cycle`、`no_new_state`、`read_loop`、`too_many_failures`、`sandbox_loop`。`StopRules.guard` 的 `when` 没有 `same_state`、`state_cycle` 分支（也没有 `no_new_state`），落到 `GuardWhy.Other`。
- **根本原因**：守卫码是裸字符串，发出方和映射方各写各的，见 ARCH-11。
- **改法**：随 ARCH-11 把守卫码改成带 wire 名的枚举，`when` 变成穷尽匹配。
- **风险**：小，会改这几种失败的文案。**把握**：高。

## 3. 架构与设计（ARCH）

### ARCH-1 服务商表不是唯一来源：「这个地址是哪一家」有 6 套匹配

- **位置**：`A/settings/ProviderPresets.kt:38`、`A/settings/ProviderKeySites.kt:10`、`C/model/VendorVideos.kt:44,105,172,222`、`A/voice/model/VoiceVendors.kt:232-282`、`C/model/ModelFacts.kt:36`、`A/settings/AllowanceRoute.kt:23`、`C/model/usage/DeepSeekPricing.kt:26`。
- **证据**：
  - MiniMax 主机名单在视频里是 4 个（`VendorVideos.kt:105`），在语音里是 3 个（`VoiceVendors.kt:265`）。
  - 申请 Key 的网址有两份且内容不同：`Vendor.keyUrl` 和 `ProviderKeySites.byHost`（百炼、智谱、火山、Gemini 都对不上），`A/settings/ui/models/ModelsVendorForm.kt:128` 两个都读。
  - DeepSeek 的 `/v1` 别名只在 `AllowanceRoute.kt:23` 特判。
  - `host == "api.openai.com"` 的「是不是 OpenAI 官方」在 5 处各写一遍：`C/model/ResponsesModel.kt:155`、`A/settings/ProviderTypes.kt:139`、`C/model/OpenAiVideos.kt:49`、`C/model/OpenAiSpeechModel.kt:110,157`。
- **根本原因**：提交 `7e2a24a35` 加的服务商表是盖在旧的几套登记上面的「认亲层」，数据没搬家。
- **改法**：服务商表每家声明一次官方地址（含别名和套餐地址），其余全部经 `Vendors.of(provider)` 取属性（keyUrl、余额、计价、视频、语音）。`ProviderKeySites` 并进表里。「是不是这家的官方地址」收成一个函数。
- **风险**：中，不改行为。**把握**：高。

### ARCH-2 服务商「能做什么」有两个真相来源

- **位置**：`A/settings/ui/models/ModelsVendors.kt:78`（`keyAbilities`）、`A/settings/Vendors.kt:47,53`、`A/settings/VideoSelection.kt:46`、`C/model/ArkSeedance.kt:32`、`C/model/VendorVideos.kt:44`。
- **证据**：服务商行文案用 `v.abilities.filter(v::sharesKey)`，不看 `imageFor(p)`，也不看 `VideoBackend.serves(baseUrl)`。图片页用 `Vendors.imageFor`，视频页用 `VideoBackends.forBaseUrl`。按代码推，「火山方舟 Coding Plan」「百炼 Token Plan」这类套餐地址的行会写「出图 · 视频」，但两页都不列它。**未在真机验证。**
- **改法**：加一个 `Vendors.abilitiesOf(provider)`，行文案、图片页、视频页都走它。`Vendor.video` 的字符串 id 和 core 的 host 名单留一处。
- **风险**：中，会改正一处错误文案。**把握**：中。

### ARCH-3 预设拿中文显示名当主键

- **位置**：`A/settings/Vendors.kt:80-118`、`A/settings/AllowanceRoute.kt:24-28`、`A/settings/ui/models/ModelSetupUiState.kt:122`、`A/settings/ui/models/ModelsCopy.kt:211`。
- **证据**：`presets = listOf("通义千问", …)`、`when (label) { "硅基流动" -> … }`、`preset == "Cloudflare Workers AI"`。`ProviderPreset` 没有 id，改显示名就断关联。
- **改法**：给 `ProviderPreset` 加稳定 id，表和各处判断引用 id；label 只管显示。先看 `RepoRulesTest` 的「服务商预设」规则守了什么。
- **风险**：小到中。**把握**：高。

ARCH-1、2、3 和 PATCH-4 是同一件事，建议合成一个任务：服务商表成为「这家是谁、能做什么」的唯一来源。

### ARCH-4 语音保留「旧配置 / 语音目录」两条完整运行路径

- **位置**：按 `.migrated` 分叉 27 处（已复核计数）。`A/MikaApp.kt:509-524`、`A/voice/VoiceInput.kt:55,103`、`A/task/TaskRun.kt:100,631`、`A/media/AndroidTranscribePort.kt:44`、`A/calls/CallVoiceOps.kt:22-166`、`A/calls/CallWorkRun.kt:96`、`A/voicecall/ui/VoiceCallController.kt:138-148,339`、`A/voice/ui/VoiceModelScreen.kt:61`、`A/voice/ui/SpeechModelScreen.kt:223`、`A/settings/ProviderServices.kt:207`、`A/settings/VoiceSettings.kt:22-48`。
- **证据**：`LegacyVoiceMigration`（11-22 加入）启动时一次性迁移，失败就一直走旧路。旧路整套还在：`A/voice/SpeechChoice.kt` 与 `SpeechSettings`（334 行）、`VoiceChoice` 与旧版 `readAloud`（`A/media/ReadAloud.kt:13`）、`ProviderStore.ttsModel`、`CallVoiceProfiles` 和它的页面、`VoiceModelContent`、`LiveSpeechSetup`。`VoiceSettingsState` 里 `choice.voice/speed` 和 `voice/speed` 各存一份。有两个同名的 `TtsProtocol` 枚举（settings 包和 voice.model 包）。新路还借旧形状：`CallRealtimeProvider.connect(profile, credentials…)` 的参数在目录路径里被忽略，`CallVoiceOps.kt:177` 直接传空的 `CallVoiceProfile()`。
- **改法**：旧存储只当迁移的输入，运行期只认目录。迁移失败改成「目录为空，提示重试」，然后删掉旧分支、旧页面和旧存储的读写。
- **风险**：中到大。只影响迁移失败的旧安装，正常用户行为不变。**把握**：现状高，能否一次删净中。**需维护者拍板**（见第 7 节）。

### ARCH-5 四个渠道分成两代实现

- **位置**：
  - 存档：`A/wechat/WechatStore.kt:81-126`、`A/telegram/TelegramStore.kt:87-132` 对比 `A/discord/DiscordStore.kt:107-123`、`A/slack/SlackStore.kt:116-132`。
  - 图片：`A/telegram/TelegramImageFiles.kt:61-184`、`A/wechat/WechatImageFiles.kt:58-129` 对比 `A/channel/ChannelImages.kt:69`（`StoredRemoteImages`）；`A/discord/DiscordImageFiles.kt` 对比 `A/slack/SlackImageFiles.kt`（替换名字后只差约 20 行）。
  - 发送与收件：`A/discord/DiscordChannel.kt:54-99,139-167` 对比 `A/slack/SlackChannel.kt:58-100,164-193`。
- **证据**：微信与 Telegram 的 `setEnabled` / `setUnlockAllowed` / `canUnlock` / `writeAtomic` 几乎逐行相同；Discord 和 Slack 是另一种写法，彼此又是复制品。四个 Store 各有一份 `MAX_ACKNOWLEDGED_MESSAGES = 512` 和待处理 / 已确认账本。「unsupported → 纯文字 → 带图 → 收图失败」四段在四家各写一遍。
- **改法**：抽 `ChannelJournal`（pending + acknowledged + 去重）和 `ChannelUnlockGrant` 四家共用；微信、Telegram 的图片落盘迁到 `StoredRemoteImages`；把「一条归一化消息 → `PendingChannelMessage`」收进 `ChannelInbox`，渠道只做协议到归一化消息的映射；`send` 抽成共用骨架加 `sendText` / `sendImage` 两个钩子。预计删 600–800 行。
- **约束**：存档文件格式保持兼容。
- **风险**：中。**把握**：高。

### ARCH-6 渠道设置页把绑定流程状态机写在 Composable 里，三家各一份

- **位置**：`A/discord/ui/DiscordSettings.kt`（527 行）、`A/slack/ui/SlackSettings.kt`（574 行）、`A/telegram/ui/TelegramSettings.kt`（523 行）。
- **证据**：Discord 与 Slack 替换名字后 diff 只有 189 行不同。验证 token → 生成配对码 → `awaitPairing` → 开关 / 测试消息 / 解绑，全是页面内的 `remember` 加 `scope.launch`。
- **改法**：抽一个 `ChannelBindingController`（纯逻辑）加共用的「已绑定」区块，页面外观不变。
- **风险**：中，不改 UI。**把握**：高。

### ARCH-7 取依赖有四种写法，同名 `get(context)` 的实例语义不一致

- **位置**：`A/MikaApp.kt:85-91`（类注释称「其余代码经构造参数拿到」）、`A/chat/ConversationStore.kt:1068`、`A/settings/FeatureFlags.kt:418`、`A/voice/SpeechChoice.kt:330`、`A/settings/VideoSettings.kt:131`、`A/settings/ImageModelSettings.kt:176`、`A/settings/NetProxyStore.kt:81`、`A/settings/ProviderStore.kt:255`。
- **证据**：
  - Owner 接口：ProviderStore、SandboxState、VoiceSettings。
  - 静态 `instance`：NetProxyStore、DecisionSettings、EnvVarStore、MiniApps。
  - 每次 new 一份：FeatureFlags、SpeechSettings、VideoSettings、ImageModelSettings、DeviceImportStore。后三个设置类内部有 `MutableStateFlow`，`MikaApp.kt:249` 的注释已记下「两份实例互相看不到对方的 set」。
  - 直接强转：`as MikaApp` 全 app 137 处；`ConversationStore.shared()` 38 处，与 `app.conversations` 14 处并存。
  - MikaApp 自己也绕路：`:118` 用 `PhoneServices.of(this)`，`:521` 用 `ProviderStore.get(this)`。
- **改法**：定一条规则。有内存状态的一律由 MikaApp 持有一份，`get()` 只做查找；纯 prefs 读写的才允许随手 new。先收掉「每次 new 且带 StateFlow」这一类。
- **同因**：ARCH-8、ARCH-9 是同一规则下的两个具体实例。
- **风险**：中，不碰对外行为。**把握**：高。

### ARCH-8 定时计划存储是唯一不由 MikaApp 持有的账本

- **位置**：`A/task/TriggerRuntime.kt:44-45,205-212,276-277`；`A/task/FileTriggerStore.kt:23-123`。
- **证据**：`store(context)` 每次调用都 new `FileTriggerStore`（重读两个文件、算 sha256），靠 `object` 级 `@Synchronized` 和静态 `recovered` 标记维持。`runStore` / `outbox` / `followUpQueue` 都是 MikaApp 一份（`MikaApp.kt:268` 注明「同一个文件不能有两份实例」）。`TriggerDefinition` 拆成主文件加 `.conditions` sidecar，用 hash 和 `previous` 对账，每加一个字段要改四处，现已 14 个字段。
- **改法**：MikaApp 持有一份 store 和 engine。sidecar 合回单文件是第二步（需一次性迁移）。
- **未核实**：sidecar 是为「旧版本能读主文件」留的，是否仍有备份恢复到旧版的场景。
- **风险**：中，第二步改盘上格式。**把握**：实例问题高，sidecar 可合并中。

### ARCH-9 两个 `RunStore` 同名，运行记录那个到处 new

- **位置**：`A/record/RunStore.kt:44`（运行记录）与 `C/run/RunStore`（运行账本，`MikaApp.kt:269`）；`RunStore(context)` 共 13 处：`MikaApp.kt:171,294`、`A/ui/MainActivity.kt:965,972,981`、`A/task/RunPrepStages.kt:75`、`A/task/RunToolStage.kt:230`、`A/capsule/CapsuleController.kt:169` 等。
- **证据**：靠 companion 里的 `dirStates` 静态表让多份实例共享状态；MikaApp 里只能用全限定名区分两个类。
- **改法**：记录那个改名（如 `RunRecordStore`），MikaApp 持有一份。
- **风险**：小。**把握**：高。

### ARCH-10 备份和迁移清单分散在五处手工维护

- **位置**：`A/backup/BackupEngine.kt:145-165`（`ENCRYPTED_FILES`）、`A/backup/BackupPrefs.kt:42`、`A/backup/PlainData.kt:25-41`、`app/src/main/res/xml/data_extraction_rules.xml`（云备份和设备迁移两段内容相同）、`backup_rules.xml`。
- **证据**：普通文件靠遍历 filesDir，新增存储不会漏；但每加一个加密或明文迁移的存储要同步改 3 到 5 处，两份 xml 没有测试核对。
- **改法**：一张存储登记表（路径、别名、是否秘密、是否进系统备份），代码各表从它派生，加一条测试核对 xml。与 BUG-1 合做。
- **同因**：`docs/dev/architecture.md` §24 写「不带个人助手的回放」，`excludedDirs` 里并没有这一项，文档已脱节。
- **风险**：中，不碰对外行为。**把握**：高。

### ARCH-11 守卫码和运行状态名是裸字符串，映射已经漂移

- **位置**：`C/agent/StopRules.kt:49-57`、`C/agent/StuckAdvice.kt:26`、`C/action/ActionExecutor.kt:282,290`、`C/safety/guard/OperationGuards.kt:156-292`、`C/cap/sandbox/SandboxGuard.kt:64`、`A/task/ui/RunTimelineViewModel.kt:344-346`、`A/task/TaskRun.kt:493-495`。
- **证据**：见 BUG-2。另外 `RunEvent.State` 有 25 种名字，全是字面量，`TaskRun` 靠 `e.name == "reply_interrupted"` 等三个字符串驱动插话协调。
- **改法**：守卫码改成带 wire 名的枚举，`GuardVerdict.code` 用它；用作控制流的 State 名收成常量或子类型。wire 值不变。
- **风险**：中。**把握**：高。

### ARCH-12 单任务时代的「显示中的任务」模型与按对话取任务并存

- **位置**：`A/task/TaskCenterState.kt:70-145`、`A/task/TaskRunState.kt:20-45,97`、`A/chat/ui/ChatActions.kt:20-45`、`A/MikaApp.kt:580-603,616`。
- **证据**：14 个 `Mirrored` 流加 `shownLock` 把每个 Run 的状态再抄到全局。全局那份里，`state` / `takeoverStage` / `sharedFiles` / `audios` / `photos` / `videos` / `miniapps` / `endedRunId` / `activities` / `steers` / `shownTask` 各只有 MikaApp 装配 ChatViewModel 一处在读，`frames` / `pipInput` / `pipSoundOn` 只有 MainActivity 在读。同一个 ChatViewModel 又收 `runState` / `runStage` / `runActivities` 这组按对话取的入口。`TaskCenterState` 的 `_runs` / `_state` 等可变流是 public。
- **改法**：分两步。第一步见 CLEAN-9（删无参动作，小）。第二步让 ChatViewModel 只按屏上对话从 `runs` 派生，去掉镜像和 `shownLock`。
- **风险**：第二步大，单独排期。**把握**：中。

### ARCH-13 MikaApp 除了容器还装着业务和装配

- **位置**：`A/MikaApp.kt:486-557`（工作区音频、视频播放、朗读、封面）；`:565-724`（ChatViewModel 约 60 个参数、160 行装配，含前台 brain 和标题逻辑）；`:757-855`（约 15 条启动清理各 launch 一次）。
- **改法**：媒体播放挪到 chat 或 media 的一个类；聊天装配挪到 `chat/` 下的装配函数；启动清理收成一张列表。纯移动。
- **风险**：小。**把握**：高。

### ARCH-14 AgentLoop 不止调度

- **位置**：`C/agent/AgentLoop.kt:594-665`（`handleAnswer`）、`:783-822`（`handleTool`）。
- **证据**：`emptyNudged` / `leakNudged` / `followUpNudged` / `resultReadNudged` / `languageNudged` / `gapsNudged` / `endQuestioned` / `changeWentThrough` / `paymentHandedOver` / `progressOnlyTurns>=3` 这些「提醒过没有」的状态和先后顺序都在循环里，`TurnPolicy` 只负责拼文案。另有两条英文提醒直接写在循环里（`:545`、`:644`），没走 `Feedback`。
- **改法**：收成一条「交回答前的关卡」链，每关自带一次性状态，循环只遍历；两条内联提醒挪进 `feedback/loop.md`。
- **风险**：中，顺序敏感，靠现有快照测试兜住。**把握**：中。

### ARCH-15 工具调用漏成文字有两套实现、两份标记表

- **位置**：`C/model/LeakedToolMarkup.kt`（只有 `OpenAiCompatModel.kt:377,470,492` 调用）和 `C/agent/LeakedToolCall.kt:12-18`（`AgentLoop.kt:621` 调用）。
- **证据**：前者按 DeepSeek DSML、Qwen `<tool_call>` 还原或剥离；后者另列一份 `<|python_tag|>`、`[TOOL_CALLS]` 等标记做退回。只有兼容接口走还原。
- **改法**：在 model 层合成一张「漏出格式」表（标记加可选解析器），适配器统一处理，还原不了就在 `ModelReply` 上打标记，循环只读标记。
- **风险**：中。别的接口也会开始还原，属于行为增强，**碰对外行为**，放第四批。**把握**：中。

### ARCH-16 给用户看的文案有两套多语言机制

- **位置**：`C/agent/StopSummary.kt:43-55,81-97,112-125,303 起`（`StopPhrases`），对照 `C/agent/FailureCode.kt` + `FailureTexts`；`C/agent/AgentLoop.kt:851,854`。
- **证据**：架构文档写「core 不替界面选语言」，失败文案由 App 注入。但 `StopSummary` 在 core 里自带多语言短语表和 `isZh` 分支，用 `rolePrompt.replace("例:\n已经停下…")` 按中文字面量替换提示词里的例子（提示词文件一改就静默失效）。`VERIFYING_NOTE = "正在核实结果"`、`UNCONFIRMED_NOTE = "未确认:"` 同类。
- **改法**：停止小结的短语走和 `FailureTexts` 一样的注入口；例子做成提示词里的 `{{example}}` 占位。文案保持不变。
- **风险**：中。**把握**：高。

### ARCH-17 实时语音的通用接口沿用火山命名，OpenAI 方言塞在同一个类里

- **位置**：`A/calls/VolcRealtimeClient.kt`（869 行，`openAi` 出现 44 次）；`CallVoiceProtocol`（`A/calls/CallVoiceProfiles.kt:18`）对 `RealtimeProtocol`（`A/voice/model/VoiceCatalog.kt:112`）。
- **证据**：`VolcRealtimeEvent`、`VolcRealtimeCredentials`、`VolcRealtimeException` 被 cascade、voicecall、briefing 等 23 个文件当通用类型用；协议枚举有两份。
- **改法**：事件、凭证、异常改成中性名字，并入一份协议枚举；把 OpenAI 的帧解析和发送拆成同接口的独立会话实现。
- **风险**：中，纯重构，测试多。**把握**：高。

### ARCH-18 「语音交代任务」绕过了统一的实时入口

- **位置**：`A/calls/briefing/VoiceBriefingController.kt:93,279`、`A/calls/ui/CallVoiceBriefingHost.kt:43`、`A/calls/briefing/AndroidVoiceBriefingAudio.kt:58-90`，对照 `A/voicecall/VoiceCallAudio.kt:95-150`。
- **证据**：briefing 直接 `VolcRealtimeClient(endpoint).connect`，不走 `CallRealtimeProvider` / `RealtimeSelectionController`，所以用不上标准引擎（cascade）和目录的凭证解析。它还自带一套 `AudioRecord`、焦点和 AEC，和 `VoiceCallAudio`（走 `PcmRecorder`）是两套。
- **改法**：briefing 改拿 `CallRealtimeSession`，音频复用 `VoiceCallAudio`。
- **风险**：中，碰交代任务的音频行为，需真机验证。**把握**：现状高。

### ARCH-19 三处各写一遍「实时事件 → 播放队列 / 转写 / 工具」循环

- **位置**：`A/calls/CallPcmBridge.kt:140-260`、`A/voicecall/VoiceCallSession.kt:381-465`、`A/calls/briefing/VoiceBriefingController.kt:165-200`。
- **证据**：都有助手文字缓冲加上限、打断时 `queue.invalidate()`、`UserTranscript` 的 final / currentTurn 判定。「OpenAI 的 function_call 可能先于转写到，扣住 3 秒」只在 `VoiceCallSession.kt:382-400,590` 有，电话侧同一个时序问题走另一条逻辑。
- **改法**：抽一个共用的回合状态机，三处只接各自的副作用（道别、前台闸、授权）；`HELD_CALL_MS` 这类按服务商时序的等待下沉到会话层。
- **风险**：中。**把握**：中。

### ARCH-20 视频「提交 → 轮询 → 取结果」有三套；出图和视频是两种登记模式

- **位置**：`C/model/AsyncVideoModel.kt:27`（新基类，5 家在用）、`C/model/OpenAiVideos.kt:170-254`、`C/model/ArkSeedanceModel.kt`（约 :230）；`A/settings/ImageModelSettings.kt:24-52,109-123`、`C/model/VendorImages.kt:32-45`、`C/model/VideoBackend.kt:28`。
- **证据**：三处各有一份 `transient()`、`MAX_POLL_ERRORS = 5` 和轮询循环。视频是 core 里的 `VideoBackend` 注册表；出图是 app 的 `ImageProtocol` 枚举和 core 的 `ImageDialect` 枚举一一对应，再在 4 处 `when(dialect)`，OpenAI / Gemini 的出图能力还单独写在 app 的 `ImageModelSettings.capabilities()` 里。
- **改法**：基类加可选的「取消任务」「下载要带鉴权」钩子，OpenAI 和方舟迁上去。出图照 `VideoBackend` 做成 `ImageBackend` 注册表，把两个枚举合成一个。
- **风险**：中，纯重构。**把握**：轮询高，出图注册表中。

### ARCH-21 账号登录有三种表示法

- **位置**：`A/settings/ProviderConnections.kt:87`、`A/settings/ProviderTypes.kt:150`、`A/settings/ProviderServices.kt:330-335`、`A/settings/ui/models/ModelsAccounts.kt:62`、`A/settings/ui/models/ModelSetupSignInOps.kt:179`。
- **证据**：ChatGPT 是 `Kind.ChatGpt`，xAI 是 `Kind.Xai`，OpenRouter 是 `OpenAiCompat` 加 `signIn="openrouter"`。`Kind` 把协议和登录方式混在一起，全 app 有 56 处引用这两个 Kind。`tokensFor` / `accountTokensFor`、`signOutAccount` / `signOutOpenRouter` 各成对并行。
- **改法**：`Provider` 上放一个 `auth`（ApiKey / 某种账号登录），`Kind` 只表示协议，谓词收成 `provider.isAccountLogin`。
- **风险**：大，要动存储读写。**把握**：中。放第四批。

### ARCH-22 四套 HTTP 错误映射骨架相同、细节分叉

- **位置**：`C/model/ModelHttp.kt:31,125`、`C/model/AnthropicModel.kt:186`、`C/model/ResponsesModel.kt:249`。
- **证据**：Gemini 的「上下文超长」另写了一套较弱的判断（`ModelHttp.kt:138`），没用共享的 `saysContextTooLong`。
- **改法**：公共骨架加各协议的前置钩子，超长统一走 `saysContextTooLong`。
- **同因**：语音侧 `A/voice/vendors/VendorTts.kt:123,146` 与 `VendorStt.kt:117,182` 的服务商错误码映射重复，可收到 `VendorHttp` 里按厂商一处映射。
- **风险**：小。**把握**：中。

### ARCH-23 七份单文件 JSON 存储各写一遍，坏文件处理有三种口径

- **位置**：`A/memory/EncryptedMemoryFile.kt`、`TaskMemoryFile.kt`、`FileProfileBackend.kt`；`A/proactive/TopicPoolFile.kt`、`ContactPoolFile.kt`、`DigestFile.kt`、`NoticeJournalFile.kt`；`A/knowledge/FileScreenMapStore.kt:26-29`（自己手写 tmp + `Files.move`，没用 `AtomicFiles`）。
- **证据**：TopicPoolFile 和 ContactPoolFile 去掉名字后只差版本号；memory 两份逐行相同。坏文件口径：memory 按异常黑名单另存，proactive 按 `StoreCodec` 白名单，Digest 直接删，Profile 不处理直接抛。`EncryptedMemoryFile` 现在写的是明文，名字已过时。
- **改法**：抽一个 `JsonFileStore<T>(file, cipher, serializer, version, onBroken)`，以 `StoreCodec` 口径为准，七处变成声明。
- **风险**：中，memory / profile 的坏文件行为会统一。**把握**：高。

### ARCH-24 一个通知监听，两条各自实现的摄入路径

- **位置**：`A/proactive/NoticeListenerService.kt:46-50`、`A/proactive/NoticeMapper.kt:66-106`、`A/miniapp/NoticeFeedDispatcher.kt:100-108,258-279`。
- **证据**：小应用数据来源自己从 extras 取标题和正文、自己去重（`SEEN_MAX`）、自己截断，认「自己的包」用 `== packageName`；主动能力用 `NoticeMapper` + `NoticeFilter.sanitize`，认自己用 `startsWith("com.wangzan101.mika")`（.dev 等变体两边结论不同）。绑定 / 解绑的协调散在 `ProactiveRuntime.kt:440-461`、`NoticeFeedListener`、`ListenerReconnect` 三处。
- **改法**：监听服务只做一次「sbn → 清洗好的 NoticeRecord」，两个消费方订阅同一份；「要不要连着」收成一个判断。
- **风险**：中。小应用拿到的正文会经过清洗，**略碰对外行为**。**把握**：中。

### ARCH-25 手机对话的只读投影有两套接口

- **位置**：`A/task/PhoneHistory.kt`（`/api/v1/history/conversations…`，CLI 桌面页用）对比 `A/chat/RemoteConversationReader.kt` + `C/remote/CompanionApi.kt`（`/api/v1/conversations`、`/running`，中继网页用）。
- **证据**：两套各自分页、截断、定字段名，授权也各走各的：前者看「允许查看历史」开关，后者只看是否注入了 companion。`C/remote/RemoteEndpoints.kt:35` 注释写中继「never local history」，但中继恰好通过 companion 读对话。`CompanionApi.kt:102-126` 还重抄了 `RemoteTaskApi` 的 `query` / `method` / `invalid` / Accept 校验。
- **改法**：两条路由都保留（对外协议不变），底下合成一个 reader 和一套截断规则；HTTP 小工具提到共用处；改正那句注释。
- **未核实**：两套授权差异是否有意。
- **风险**：中。**把握**：中。

### ARCH-26 MCP 客户端握手有两份；`core/remote` 与 `core/mcp` 互相依赖

- **位置**：`C/cap/mcp/McpHandshake.kt:25` 对比 `C/cap/mcp/HttpMcpClient.kt:181-330`；`PROTOCOL_VERSION = "2025-03-26"` 在 `HttpMcpClient.kt:165` 和 `StdioMcpClient.kt:111` 各写一次。`C/remote/RemoteTaskApi.kt:28,39,93` 依赖 `mcp.PhoneTools` 和 `McpTaskTools.ToolError`；`C/mcp/McpTaskTools.kt` 依赖 `remote.RemoteTaskService`。
- **改法**：`HttpMcpClient` 也走 `mcpHandshake(request, notify)`，协议版本常量放到 `McpProtocol.kt`。`PhoneTools`、`Tool`、`ToolError` 是协议无关的，挪进 `remote`，`mcp` 只留 JSON-RPC 适配。
- **风险**：小到中。**把握**：中高。

### ARCH-27 写日程有两套实现，语义不一致

- **位置**：`A/cap/phonedata/CalendarData.kt:75-126`（`save`）；`A/cap/phone/a11y/CalendarBulkWriter.kt:19-78`（`insert`，`AndroidScreen.kt:319` 调用）。
- **证据**：两处各写一遍「挑可写日历 + 组 Events 字段」。全天事件一处存 `utcMidnight`，另一处直接存 `beginMs`。挑日历一处会退到不可见日历，另一处只认可见的。
- **改法**：抽一个写日程的小模块（挑日历、全天规则、默认时长），两边共用。cap 目录互不引用，要放到公共位置。
- **风险**：中，统一后其中一条路的行为会变，**略碰对外行为**（修正方向）。**把握**：高。

### ARCH-28 设置页自动点按：两个 Navigator 各带一套同样的工具函数

- **位置**：`A/cap/phone/setup/DeveloperOptionsNavigator.kt:210-307`；`WirelessPairingNavigator.kt:156-277`。
- **证据**：找设置包、`Resources?.strings`、`findOffSwitch`、`findRow`、`matchesHeading`、`matches`、`runAction`、弹窗 id 表、`systemPromptPackages` / `consentPackages` 各写一份。「开发者选项」标题表有三份（`DeveloperOptionsNavigator.kt:36`、`WirelessPairingNavigator.kt:35`、`DeveloperOptionsProfiles.kt:67`）。
- **改法**：抽一个 `SettingsPageDriver`（找包、读资源串、找行 / 开关、判弹窗、滚动），两个 Navigator 只留各自流程；标签表收成一份。与 PATCH-8 合做。
- **风险**：小。**把握**：高。

### ARCH-29 能力层反向依赖界面和别的业务域

- **位置**：`A/cap/phone/setup/PairingNotifier.kt:18-19`、`PairingCoordinator.kt:16-17`（依赖 `settings.ui.PhoneSetupCopy`、`ui.MainActivity`）；`A/cap/phone/a11y/ScreenAccessibility.kt:15,107`（直接调 `calls.onCallerLabelEvent`）；`A/cap/sandbox/SandboxUsage.kt:3-4`、`WorkspaceKey.kt:3`（依赖 `chat.*`）。
- **证据**：`PackageDependencyTest` 只管 core，App 侧 cap 对 UI、calls、chat 的引用没有约束。
- **改法**：文案对象挪出 `settings/ui`；无障碍事件改成订阅分发，calls 自己注册。
- **风险**：小。**把握**：高。

### ARCH-30 触摸与输入的通道回退顺序各处自定

- **位置**：`A/cap/phone/a11y/TouchInjector.kt:73-93`；`TextInput.kt:52-260`。
- **证据**：`touch` 是无障碍手势 → 助手逐点注入（仅有节奏时）→ `injectTap`。`drag` 有节奏时反过来先助手后无障碍，无节奏时只有无障碍。文本输入有五条通道，换道条件分散在 `typeField` / `typeAt` / `typeUnseen` 的 if 里。
- **改法**：把「通道 + 是否确定未发出才可换道」做成一张有序策略表。只做结构整理，不改行为。
- **风险**：中，容易动到真机行为。**把握**：中（文本输入部分没逐行读完）。

### ARCH-31 导出契约里一批没人读的抽象；Markdown 和 HTML 后端的重复

- **位置**：`C/export/ExportContracts.kt:26-65`、`C/export/ExportBackend.kt:42-61`；`C/export/markdown/MarkdownExportBackend.kt:61-71,170`、`A/export/html/HtmlExportBackend.kt:191-199`。
- **证据**：`ExportCapability` 11 个值由三个后端声明，没有任何地方读 `descriptor.capabilities`。`ExportPresentation`（theme / pageSize / imageQuality）三处调用都传默认值，后端不读。`presentationKeys`、`maxBlocksPerVolume`、`nameKey`、`defaultKind`、`includeSystemPrompt` 全仓库只有声明。警告码 → 文案的 `when`（5 个字符串码）和时间格式各抄一份。
- **改法**：删掉没读者的字段，Registry 退成「格式 → 后端」映射；`ExportWarning.code` 改枚举，`ExportLabels.line(warning)` 和时间格式放 core 共用。
- **风险**：小。**把握**：高。

### ARCH-32 PCM 小工具散落

- **位置**：WAV 头 4 处（`A/voice/Pcm16.kt:55`、`C/model/TtsModel.kt:116`、`A/calls/CallRecorder.kt:276`、`A/cap/phone/shell/ShellSystemAudio.kt:111`）；WAV 解码 2 处（`Wav.decode`、`Pcm16.parseWav`）；RMS 4 处且满刻度不同（`Pcm16.kt:47` 除 32768、`PcmRecorder.kt:104` 除 8000、`VoiceCallSession.kt:551,558`）；重采样 2 处（`Pcm16.resample`、`A/calls/OpenAiCallProtocol.kt:163`）；分句 2 处（`A/media/ReadAloud.kt:81`、`A/calls/cascade/SentenceSplitter.kt`）。
- **改法**：统一到 `Pcm16`（可下沉 core）。音量刻度先不统一，统一会影响波形观感。
- **风险**：小。**把握**：高。

### ARCH-33 `FeatureFlags` 名不副实

- **位置**：`A/settings/FeatureFlags.kt:125-129,138-304`。
- **证据**：同一段 `callbackFlow { OnSharedPreferenceChangeListener… }` 写了 9 遍，而 `booleanChanges` 助手已存在。`setAppPaceOverrides` 手拼 JSON，读取却用 kotlinx。类里混着主题、皮肤、logo、胶囊位置；`feature_flags` 这个 prefs 文件另被 VoiceSettings、SpeechSettings、ImageModelSettings、VideoSettings 共用。
- **改法**：抽一个泛型 `changes(keys, read)`；外观和胶囊各拆一个类，prefs 文件名不动。与 CLEAN-7 合做。
- **风险**：小。**把握**：高。

### ARCH-34 `assistant/` 与 `assist/` 是同一功能拆成两个包

- **位置**：`A/assist/`（4 个系统组件，87 行）；`A/assistant/`（会话、面板、角色）。
- **证据**：两个包都属于「默认数字助理」，和已退役的个人助手无关。
- **改法**：可以不动。要合就合进一个包并保留 `assist/` 的组件类名。优先级低。
- **风险**：小。**把握**：高。

## 4. 代码清理（CLEAN）

### CLEAN-1 主动学习里界面撤掉后留下的整套管理操作

- **位置**：
  - `A/proactive/LearnTopicOps.kt:21`（`deleteTopic`）、`:50`（`mergeTopic`）、`:129`（`deleteSensitive`）、`:132`（`clearApp`）、`:135`（`deleteContact`）、`:148-158`（`setContactRelation`、`allowDeletedTopics`、`allowDeletedContacts`）
  - `A/proactive/LearnDigestOps.kt:126`（`deleteNote`）、`:189`（`digestToday`）、`:198`（`deleteDay`）、`:282,294`（`digestWeek`、`digestMonth`）、`:307`（`deleteSpan`）
  - `A/proactive/LearnJournalOps.kt:127`（`rawFor`）
  - `A/proactive/LearnRunner.kt:120-144`（`digestDays` / `Weeks` / `Months` / `Removed` / `RemovedDays` / `topicsBlocked` / `digestNotes` 七个 StateFlow）
  - `C/proactive/TopicPool.kt:363`（`mergeCandidates`）、`C/proactive/ContactIdentity.kt` 的 `ContactIdStrategy.Key`
- **证据**：main 里没有调用方，只有 `LearnRunnerTest.kt`（3384 行，约 80–130 处引用）在用。「Mika 知道了什么」页在 `29109aac4` 下线，架构文档 §21 写明话题、联系人、归纳不在界面上。
- **同因**：`A/proactive/ProactiveRuntime.kt:133` 的 `sensitive = { false }` 和 `:136` 的 `digest = { true }` 是写死的，所以 `allowSensitive` / `includeSensitive` / `PURGE_SENSITIVE` 整条分支永远走不到。
- **改法**：删掉无调用方的操作和对应测试；敏感开关去掉参数，按「不做」写死。
- **未核实**：删除后 `purge` / `LearnPurges` 还剩哪些 mark 真有来源。
- **风险**：中（量大），不碰行为。**把握**：高。**需维护者确认不再做这个界面**。

### CLEAN-2 收尾核查整条路径在产品里不可达

- **位置**：`C/safety/verify/Verifier.kt`（317 行）、`C/agent/AnswerReview.kt:59-85`、`C/agent/AgentLoopFinish.kt:105-119`、`TurnPolicy.unconfirmed`、`core/src/main/resources/prompts/roles/verifier.md`、`RunEvent.Verifier` / `AnswerCheck` / `Unconfirmed`。
- **证据**（已复核）：`A/task/RunAgentStage.kt:113` 和 `A/task/RunToolStage.kt:127` 都写死 `reviewFinalAnswer = false`；`Verifier(` 在主代码里没有任何构造处；`C/agent/AgentLoop.kt:177` 的默认值却是 true，测试默认走一条产品没有的路。
- **保留**：`Grounding.check` 还被 `C/eval/Checks.kt` 用；`EvidenceLedger` 仍在用；旧记录里的事件类型要保留反序列化。
- **改法**：二选一。不打算再开就删 Verifier、review 分支和相关提醒，只留 `sourcesOnly` 和 Grounding；要留就把 core 默认值改成 false。
- **风险**：中，删的量大但产品行为不变。**把握**：高。**需维护者拍板**。

### CLEAN-3 任务级 Token 预算整条链在生产里走不到

- **位置**：`C/run/RunContracts.kt:26`、`C/model/usage/RunUsageTally.kt:17,48`、`C/model/ModelError.kt:15`、`C/agent/StopRules.kt:42`、`C/agent/ModelCaller.kt:153,245`、`C/agent/AgentLoop.kt:271`、`C/model/usage/TokenBudgetLimits.kt`。
- **证据**（已复核）：主代码里没有任何地方给 `RunSpec.tokenBudget` 赋非空值；`docs/dev/ui.md:198` 写明「任务不设预算」。`A/settings/FeatureFlags.kt:82` 的 `proactiveDailyTokenBudget()` 是常量，`FeatureFlagsTokenBudgetTest` 只测这个常量。
- **保留**：`TaskStarted.tokenBudget` 读旧记录的字段；主动能力的每日预算（`ProactiveBudget`）仍在用，不要误删。
- **改法**：删到 `RunUsageTally` 只管费用。
- **风险**：中，要动 agent 包，不改行为。**把握**：高。

### CLEAN-4 内置手机助手的通道选择已退役，分支还在

- **位置**：`A/cap/phone/setup/BuiltinShellManager.kt:81-89,134,235-242,429`；`C/device/shell/BuiltinShellEngine.kt:145-418` 约 15 处 `ShellTransport.Shizuku` / `WirelessDebugging` 分支及 `selectTransport`（:282）；`C/device/shell/BuiltinShell.kt:136-139`；`A/cap/phone/setup/BuiltinShellRecovery.kt:181`；`A/settings/Prerequisites.kt:47`。
- **证据**：生产里 `transport()` 恒返回 `Auto`（注释「设置里不再选」）；`selectTransport` 只有测试调用；`_transport` 流永远是 Auto；`KEY_TRANSPORT` 只写不读。选择界面在 `954babb5d` 去掉。
- **改法**：删掉枚举的选择语义，引擎只留 Auto 一条逻辑（Shizuku 就绪优先 → root → 无线调试），连同 prefs 键和对应测试。
- **风险**：中（引擎分支多），不碰对外行为。**把握**：高。

### CLEAN-5 「解除配对」无生产入口

- **位置**：`C/device/shell/BuiltinShellEngine.kt:680`（`unpair`）；`C/device/shell/BuiltinShell.kt:152`；`C/device/shell/RecoveryPermissions.kt:201`（`revokeAll`）；`docs/dev/capabilities.md:79,96,107`。
- **证据**：`unpair` 在主代码里只有定义；`revokeAll` 只有测试调用，调用点在 `94a0e1cc8` 移除。文档仍写「解除配对收回已生效的几项」。
- **改法**：确认是有意下线就删这两个方法、测试和文档段落。如果是入口丢了，那是功能回归，另行处理，不在这一轮。
- **风险**：小。**把握**：高。**需维护者确认**。

### CLEAN-6 core 里只有测试在用的整块

| 位置 | 说明 |
|---|---|
| `C/model/CircuitBreaker.kt`（约 145 行） | `CircuitBreaker.shared` 没人取，只有 `KeyPoolManagerTest:225-263` 在测（已复核） |
| `C/model/KeyPoolManager.kt:207,217,229` | `hasAvailableKey`、`allKeys`、`activeKeyCount` |
| `C/learn/replay/RouteShare.kt`（115 行）、`RouteImport.kt`（85 行） | 路线导出导入，app 侧没有入口，对应的 `strings_routes_share.xml` 已空 |
| `C/mcp/McpServer.kt:81` `class McpServer` | 注释自称「本机传输桩」，只有 `McpServerTest` |
| `C/mcp/McpTaskTools.kt:270-280` | `DEFAULT_WAIT_S` 等六个别名、`newConversation` / `isConversation`、`(tasks, pollMs, device)` 次构造函数 |
| `C/run/ChildRuns.kt:28` `MemoryChildRunStore` | 测试替身放在 main，可挪到 testFixtures |
| `C/screen/map/ScreenNode.kt:54` `ScreenNodeCodec` | |
| `C/screen/uistate/Interfaces.kt:346` `actionAfter` | |
| `C/cap/sandbox/Sha256.kt` | 整个文件只有 `Sha256Test` 用 |
| `C/agent/StopRules.kt:63` `userReason` | |
| `C/trigger/ExecutionWindow.kt:71` `isWithinExecutionWindow` | |
| `C/run/Outbox.kt:67` `pendingRecovery` | |
| `C/agent/ContextBuilder.kt:27` `clipKnowledge` | |
| `C/learn/knowledge/KnowledgeStore.kt:64` `packageFor` | |
| `C/miniapp/ComponentLib.kt` | 只被测试拿来核对技能例子，留不留看是否有意 |

删前逐个确认不是给即将做的功能预留的。`C/eval/` 整包（1278 行）主代码没有 import，但 androidTest 的评测跑器在用，属正常，不动。

- **风险**：小。**把握**：高。

### CLEAN-7 写死的开关和死分支

`A/settings/FeatureFlags.kt:51-99` 里 11 个函数是常量（已复核）：

| 开关 | 值 | 调用点与连带 |
|---|---|---|
| `animationsOffInTasks()` | 恒 false | `A/task/RunPhoneStage.kt:150` 永不执行；连带 `A/task/AnimationHold.kt`（77 行）的「关动画」一侧和 `TaskRecovery.holdAnimations`（`A/task/TaskRecovery.kt:211`）。「恢复」一侧先留一个版本，防止上一版关了动画的手机没被还原 |
| `triggerRunMinutes()` | 恒 null | `A/task/TaskLaunchOps.kt:251-256` 的 `withTimeout` 分支和文案 `task_trigger_time_limit` 是死的 |
| `taskStepLimit()` | 恒 null | `A/task/RunPrepStages.kt:215` |
| `keepScreenOn()` | 恒 true | `A/task/TaskRun.kt:791` 的 else 分支 |
| `muteTarget()` | 恒 true | `A/task/PhoneRuntime.kt:286` |
| `pipOperate()` | 恒 true | `A/ui/MainActivity.kt:789` |
| `parallelMax()`、`sandboxBudgetMinutes()`、`attachmentMaxMb()`、`workspaceMaxGb()`、`proactiveDailyTokenBudget()` | 常量 | 挪到各自模块当常量；`workspaceMaxGb()` 只被同文件的 `workspaceMaxBytes()` 用，并掉 |

- **同因**：
  - `persona()`（`FeatureFlags.kt:222-227`）：`setPersona` 只有测试调用，生产里没有任何地方能关。只有以前手动关过的旧安装会读到 false，删之前要先决定这类用户怎么办。
  - `SPEED_UPGRADES` v2 到 v5（`FeatureFlags.kt:375-383`）已被 v6 完全覆盖（v6 把六项全部置 true，待做的升级是 fold 一次做完），只留 v6 一条。
  - `openspec/changes/feat-774-sandbox-budget-setting`、`feat-774-sandbox-storage-settings` 描述的设置项现在已写死，内容与现状不符。
  - `FeatureFlagsFixedDefaultsTest`、`FeatureFlagsTokenBudgetTest` 专门钉着这些常量，同步处理。
- **不算死开关**：`SpeedFlags` 的 6 项是评测跑器做对比用的；`deepLinks` 默认关、仅调试版可开，与「深链延后」的决定一致。
- **改法**：删访问器和死分支。
- **风险**：小。**把握**：高。

### CLEAN-8 `repeating_action` 守卫没有发出方，周边一圈还留着

- **位置**：`C/safety/guard/OperationGuards.kt:290,302-303`（`GuardScope.loop` / `loopWarnedAt`）、`C/safety/guard/GuardRules.kt:35`（`repeatLadder`）、`C/agent/StopRules.kt:51`、`C/agent/FailureCode.kt:99,184`、`core/src/main/resources/prompts/feedback/tools.md:42`、`A/task/TaskFailureCopy.kt:77`、`A/task/ui/RunTimelineViewModel.kt:344`。
- **证据**（已复核）：全仓库没有 `verdict("repeating_action"…)`。`repeatLadder` 只有 `GuardRulesTest` 在用，`loopWarnedAt` 没有读写。架构文档 §3 还写着「重复同一动作」会叫停。
- **改法**：整条删掉并改文档；旧运行记录里若有这个码，详情页的翻译可以保留。如果是误删了发出方，那是另一件事，先看 git log 确认。与 ARCH-11 合做。
- **风险**：小。**把握**：高。

### CLEAN-9 `TaskActions` 的十个无参方法

- **位置**：`A/chat/ui/ChatActions.kt:20-45`；`A/MikaApp.kt:580-603` 的实现。
- **证据**：`cancel()` / `resume()` / `takeOver()` / `handBack()` / `finishedMyself()` / `skip()` / `answer()` / `approve()` / `approveForTask()` / `decline()` 是接口的抽象方法，`xxxIn(conversationId)` 版本默认回退到它们。`A/chat/ui/ChatSendOps.kt:556-584` 全走 `xxxIn`，无参版只剩接口默认回退、MikaApp 的实现和测试假对象。
- **改法**：把 `xxxIn` 改成抽象方法，删无参版；测试假对象跟着改。这是 ARCH-12 的第一步。
- **风险**：小。**把握**：高。

### CLEAN-10 语音包「从文件导入 / 复制下载地址」的残留

- **位置**：`A/voice/ondevice/VoicePackInstaller.kt:67-80,111,172-199,221-309`（`ImportInput`、`ImportResult`、`import`、`importInto`、`isZip`、`downloadUrls`）；`docs/dev/voice-input.md:104,113`。
- **证据**：界面和 `VoicePackOps` 在 `72ca48545` 已删，现在只有 `VoicePackInstallerTest` 在调。
- **改法**：连同测试和文档段落一起删；`packFileName` 若只被导入用也一并删。
- **未核实**：core 的 `AudioCapability(saveEnabled, askBeforeSave)` 参数还在，现在传的是不是常量需要确认。
- **风险**：小。**把握**：高。

### CLEAN-11 图片页「自己添加的服务」只剩读和删

- **位置**：`A/settings/ImageModelSettings.kt:96`、`A/settings/ui/models/ImageModelScreen.kt:73,75`。
- **证据**：`ImageModelSettings.addService` 在主代码里没有调用，只有 `ImageModelSettingsTest` 和 `MediaServiceScreenTest:90` 在用。视频的 `addService` 还给可灵用（`VideoModelScreen.kt:193`），不要误删。
- **改法**：删 `addService` 和对应测试，保留老数据的读和删。
- **风险**：小。**把握**：高。

### CLEAN-12 `files/personal/` 用户笔记是死路径

- **位置**：`A/task/RunPrepStages.kt:56-57`；`C/learn/knowledge/KnowledgeStore.kt:139`；`A/chat/PersonalHistoryImport.kt:23-32`。
- **证据**：每次任务开局都读 `files/personal/{apps,sites}`，但全仓库没有写入方；`PersonalHistoryImport` 每次启动还会把整个 `files/personal/` 递归删掉。
- **改法**：删掉 `loadNotes` 和 `KnowledgeStore` 的 `userNotes` 这一路。`PersonalHistoryImport` 本身是 12-11 才加的迁移，保留。
- **风险**：小。**把握**：高。

### CLEAN-13 零散死代码

**生产和测试都没人用：**

| 位置 | 声明 |
|---|---|
| `A/calls/ui/CallVoiceSetup.kt:294` | `callAudioSummary` |
| `A/calls/CallRuntime.kt:305` | `callVoiceFollows` |
| `A/voice/ui/VoiceSetup.kt:338` | `voiceServiceCount` |
| `A/ui/components/Rows.kt:583` | `PickRow`（只剩 `LiveSpeechSetup.kt:149` 的 KDoc 提到） |
| `A/memory/ui/MemoryScreen.kt:214` | `private SwitchRow` |
| `A/capsule/region/RegionRedaction.kt:112` | `mosaicBlock`（旧矩形马赛克，已被笔画版取代） |
| `A/capsule/region/RegionGeometry.kt:24,53-54` | `intersects`、`contentW`、`contentH` |
| `A/capsule/region/RegionCaptureOverlay.kt:108` | `textPlace` |
| `A/assistant/AssistantRole.kt:28` | `shellReady` |
| `A/settings/ui/StatusCopy.kt:74` | `accessibilityValue` |
| `A/cap/phone/a11y/OverlayHost.kt:478` | `hiddenWhile`（两处 KDoc 还在引用） |
| `A/terminal/TerminalSession.kt:91` | `echoInput = false` |
| `C/action/Origin.kt:111` | `typealias Invoker = Origin` |
| `C/learn/skills/SkillFetch.kt:52` | `latestCommit` |
| `C/cap/discord/DiscordApi.kt:167` | `createDm` |

**只剩测试在用（app）：**

| 位置 | 声明 |
|---|---|
| `A/settings/ProviderRoleOps.kt:107` | `setMainFallback`（注释写「保持旧方法签名完全兼容」，测试里 27 处引用，改调通用函数） |
| `A/settings/ProviderModelFactory.kt:227` | `modelForConfig` |
| `A/settings/ProviderTypes.kt:163` | `MAX_MAIN_FALLBACKS` |
| `A/settings/ModelOptions.kt:28` | `canSee` |
| `A/capsule/region/RegionRedaction.kt:122,370` | `mosaicPixels`、`cropPixels` |
| `A/voice/model/LegacyVoiceMigration.kt:253` | `toLegacySelection` |
| `A/calls/RealtimeSelectionController.kt:123-127` | `isAudioVerified`、`markAudioVerified` |
| `A/voice/ui/VoiceCatalogViewModel.kt:181,214` | `updateEndpoint`、`probeAsync` |
| `A/task/ui/TaskReportScreen.kt:35` | `TaskReportEntries` |
| `A/chat/ui/ChatEvidence.kt:24` | `evidenceSource` |
| `A/memory/MemoryRuntime.kt:117` | `wipeAll` |
| `A/cap/phone/setup/ShizukuController.kt:223` | `stopHelperAsync` |
| `A/cap/sandbox/RootfsInstaller.kt:168` | `clearWorkspaces` |
| `A/cap/web/WebTabPool.kt:266` | `clearSiteData`（只有 androidTest 用） |

**没人引用的文案常量：** `A/settings/ui/models/ModelsCopy.kt:62,63,66,326,363`（`KEY_SAVED`、`KEY_NONE`、`NEW_KEY_HINT`、`SPEECH_LABEL`、`IMAGE_LABEL`）、`A/settings/ui/models/ModelSetupScreen.kt:683`（`KEY_HINT`）、`A/capsule/CapsuleContent.kt:105`（`CapsuleCopy.TALK`）、`A/capsule/ui/CapsuleSettingsScreen.kt:50-56`（`SUBTITLE`、`IDLE_OPACITY_DETAIL`、`CARD_SIZE_DETAIL`）。这些常量引用的字符串 key 删掉后也会变成没人用，一并查。

**小毛病：**

- `A/settings/ui/models/ModelSetupForm.kt:107`：`if (!f.urlEditable) 0.dp else 0.dp`。
- 悬空 KDoc（下面没有声明）：`A/MikaApp.kt:412,444,451`（`:451` 是个人助手残留的「长期个人主会话」）、`A/settings/ProviderServices.kt:225`。
- `A/MikaApp.kt:822` 的「微信渠道」注释对应的已是通用 `channels`。
- 6 处 `@Suppress("UNUSED_PARAMETER")`：`A/settings/ProviderServices.kt:116,123`（`source`）、`VoiceCallFeed.kt:62`、`Surfaces.kt:282`（`icon`）、`MiniAppIndex.kt:36`（`bound`）、`ToolDispatcher.kt:234`。
- `C/proactive/ContactIdentity.kt:12`：注释标「不再用」的字段。
- 四个渠道 Runtime 留着抽基类前的无用 import：`channelTaskGateway`、`startChannelService`、`MemoryOwnerIdentity`、`MutableStateFlow` 四家都只出现在 import 行；`ChannelNetworkWatch` 三家、`kotlin.math.min` 两家同样。位置：`A/telegram/TelegramRuntime.kt:3-40`、`A/discord/DiscordRuntime.kt`、`A/slack/SlackRuntime.kt`、`A/wechat/WechatRuntime.kt`。
- 四家都写 `remoteUnlock = true`，`A/channel/RemoteChannels.kt:20,66` 的这个开关没有区分作用。
- `A/plugin/PluginManifest.kt:71` 一带的 `ERR_PERMISSIONS` 没有任何地方产生，只在 `A/plugin/ui/PluginsScreen.kt:248` 被匹配。
- `A/cap/sandbox/SkillsSync.kt:62-63`：清旧版 `skills.sha256` 标记的迁移行。

**由维护者定：** `A/cap/phone/shell/CallAudioPreflight.kt:14` 是 `@Keep` 的 app_process 手动诊断入口，全仓库（含文档、CLI）没有任何地方调用。

**不是死代码，别删：** `A/shell/ScreenInspectMain.kt` 由 `companions/mika/scripts/mika_cli.py` 按类名字符串启动；`NioFdSys` 注释写明只给 JVM 测试；`SANDBOX_PACKAGES` 被 `tools/sandbox/build-runtime.py` 读。

- **风险**：小。**把握**：高。

### CLEAN-14 没人引用的字符串和空文件

- **23 个没人引用的 key**（连同 12 种译文约 300 行）：
  - `personal_replay_close / empty / live / live_screen / loading / pause / play / recorded_screen / return_live / title`（`strings.xml:151` 起，个人助手在 `292839981` 下线时漏删）
  - `appaccess_allowed`、`desk_card_steps`、`device_access_save`、`mcp_request_received`、`memory_fact`、`model_reasoning_inherit`、`no_thanks`、`notice_hint_open`、`settings_saved_data`、`settings_status`、`skin_pick`、`vendor_signin_sub`、`voice_hub_services_sub`
- **39 个空的字符串文件**：`strings_phonedata.xml`、`strings_routes_share.xml`、`strings_workflows.xml` 一个条目都没有，13 个语言目录各 3 个。
- **说明**：`tools/i18n/translations.py check` 只保证各语言与默认语言对齐，不查「默认语言里有、代码没人用」。生产代码里没有 `getIdentifier`、没有拼 key，可以放心按名字判断。
- **改法**：删 key 和空文件，删完跑 `python3 tools/i18n/translations.py check`。可以考虑给这个脚本加一条「没人引用的 key」检查，防止再积累。
- **风险**：无。**把握**：高。

### CLEAN-15 `lint-baseline.xml` 过期

- **位置**：`app/lint-baseline.xml`，共 381 条。
- **证据**：4 条指向已删除的文件（`proactive/ProactiveLearnScreen.kt` ×2、`strings_checklists.xml`、`strings_pause.xml`）；16 条带个人 worktree 路径（`:1189` 起，`$HOME/coding-projects/Mika/.claude/worktrees/agent-a3702b…`）；`:139,150` 留着已删代码的条目；3 条 UnusedResources 里 `mcp_servers_help` 现在已有引用。
- **改法**：做完 CLEAN-14 后重新生成一次基线。
- **风险**：无。**把握**：高。

### CLEAN-16 文档里的私有痕迹

代码里没有，都在文档和测试里：

| 位置 | 内容 |
|---|---|
| `docs/design/plans/2026-11-22-voice-model-integration.md:15` | 个人主目录下的 `.claude/worktrees/…` 路径 |
| 同上 `:561` | 测试机 adb 序列号（出现两次） |
| `docs/design/plans/2026-11-23-front-desk-handoff.md:7,36,77,79` | 个人主目录、`.claude` 插件缓存路径、记忆目录路径；整份是给代理的交接单 |
| `docs/design/plans/2026-11-25-*.md` 共 6 份 | `Co-authored-by` 行里有 4 个外部贡献者的邮箱（约 13 行） |
| `app/src/test/java/com/wangzan101/mika/settings/ui/models/ModelSetupViewModelTest.kt:320,418` | `192.168.2.231:8091`，像真实局域网机器，换成示例地址 |
| `app/lint-baseline.xml:1189` 起 | 见 CLEAN-15 |

不算问题：`C/model/oauth/XaiAuth.kt:173` 的 xAI OAuth client id 是公开客户端 id；`res/drawable-nodpi/wechat_qr.jpg` 是关于页的二维码；`app/signing/mika.lineage` 是有意跟踪的签名沿袭证明，不含私钥。

- **风险**：无。**把握**：高。

### CLEAN-17 大文件和没人引用的媒体

- `docs/media`：108 个文件 23.6MB，其中 12 个没被任何 .md / .html / .kt 引用，共 13.8MB：`wechat-group.gif`、`xhs-summary.gif`、`amazon-cart.gif`、`boss-greet.gif`、`google-flights.gif`、`hacker-news.gif`、`wechat-send-side.gif`、`conversation-usage.png`、`food-order.jpg`、`job-greet.jpg`、`music-vip.jpg`、`star-banner-v2.png`。**只查了仓库内引用**，外部 issue 或发布说明若用 raw 链接引用，删了会断。
- `docs/design/prototypes`：111 个文件 18.4MB。`2026-11-25-empty-chat-greeting.html` 一个就 11MB（内嵌了图片）；`2026-11-25-empty-chat-ideas.html` 1.4MB、`2026-12-12-visual-pass.html` 1.1MB、`readme-draft/hero/hero.mp4` 1.7MB。除 readme-draft 外的 107 个里有 100 个没被任何地方引用。
- `openspec/changes/fix-workspace-ref-percent-decode/evidence/*.png` 两张共 1.2MB。
- `app/src/main/jniLibs` 下的 `libmikarun.so` 源码在 `app/src/main/cpp/mikarun/mikarun.c`，但 gradle 里没有 NDK 构建，是手工编好提交的。只登记，不建议这轮动。
- `.git` 打包后 372MB，主要来自 `rootfs.tar.xz`（57.8MB，6 个历史版本）和 `sherpa-onnx-2.0.3-static.aar`（38.1MB）。瘦身要改写历史，不建议这轮动。
- **需维护者定**：删哪些、原型留多少。

### CLEAN-18 过时文档

- **`docs/dev` 下的一次性文档**（都还挂在 `docs/dev/README.md` 和 `.en.md` 的索引里）：
  - `triage-2026-11-18.md`（222 行，当时 95 个 open issue 的分诊快照）
  - `triage-2026-11-29.md`（72 行，基于 v0.1.51）
  - `miniapps-acceptance-2026-12-01.md`（241 行）
  - `remote-device-access-check.md`（55 行，10-31、0.1.16 时的一次验证记录）
  - `flashphone-v1.1.6-v1.1.12.md`（97 行，PR #670 的一次性移植记录；文件名写到 v1.1.12，内容到 v1.1.13，v1.1.14–16 的移植只记在 `licenses/THIRD_PARTY_NOTICES.md:16-38`）
  - **不过时，别动**：`chatgpt-signin-check.md` 是 `core/src/chatgptCheck` 的使用说明，`core/build.gradle.kts` 引用它。
- **`docs/design/plans`**：29 份里 27 份没被任何地方链接，且都是已经做完的功能；合计 1000 多个没勾的 `- [ ]`。`docs/design/acceptance` 3 份、`specs` 17 份同理。
- **失效引用**：
  - `docs/dev/architecture.md:648`：`ModelSetupViewModel.PROBE_CANDIDATES`、`ModelSetupUi.probeBeforePick`，代码里都没有了。
  - `docs/dev/architecture.md:675`：`ChatTokens.cost`，对象现在叫 `ChatTokensCopy`。
  - `docs/dev/persona.md:111`：`RunSpec.disabledCapabilities`，已不存在。
  - `docs/dev/architecture.md` §3 还写「重复同一动作」会叫停（见 CLEAN-8）；§24 写「不带个人助手的回放」（见 ARCH-10）。
  - `docs/dev/voice-input.md:22` 还按「流式朗读开关」的旧模型描述；`:104,113` 见 CLEAN-10。
  - `docs/dev/capabilities.md:79,96,107` 见 CLEAN-5。
- **插件示例停在「P1a 只收技能」**：`plugins/examples/README.md:8,35,39`、`plugins/examples/com.example.feishu/README.md:5`、`A/plugin/PluginManifest.kt:8,27`（注释）。官方 `plugins/mika.translate/manifest.json` 已带 `tools` 和 `run-scripts`；README 还写「等 PR #160 合入」，而 `companions/mika-feishu` 早已在仓库；示例 `manifest.full.json` 的脚本是 `send.py`，会被现行 `script_not_sh` 规则拒收。
- **署名**：`licenses/THIRD_PARTY_NOTICES.md:39` 写「实时语音经火山引擎」，现在还有 OpenAI 和 cascade。代码里 3 处带上游版本号的注释：`A/calls/CallStandbyRecoveryJob.kt:17`、`CallStandbyService.kt:153`、`CallStateOps.kt:155`。
- **风险**：无。**把握**：高。**一次性文档和 plans 是删还是归档，需维护者定**。

### CLEAN-19 openspec 没归档

`openspec/changes/` 下 15 个目录，没有 `archive/`，都由同一次提交 `7ff1703f6`（11-25）带入。

| 变更 | 状态 | 依据 |
|---|---|---|
| computer-link-port | 已合入 | `A/mcp/McpRuntime.kt:132` `setPort` |
| feat-574-per-app-pace | 已合入 | `493fa7967` (#673) |
| feat-774-sandbox-budget-setting | 已合入，现已写死 | `6789ff59c` (#780)；见 CLEAN-7 |
| feat-774-sandbox-storage-settings | 已合入，现已写死 | `148078c90` (#797)；见 CLEAN-7 |
| feat-do-each-loop | 已合入 | `f82f3fd82`、`40f8aa832` |
| fix-314-cli-version-mismatch-errors | 已合入 | `eea52de1e` (#707) |
| fix-323-capsule-open-stall | 已合入 | `594856a98` (#621)；两条真机断言任务仍标「受阻」 |
| fix-361-user-ca-trust | 已合入 | `0745d7afd`；`network_security_config.xml` 已含 `src="user"` |
| fix-589-pip-sound-toggle | 已合入 | `143e65765` |
| fix-638-locked-pause-stuck | 已合入 | `8c07c5540` |
| fix-ja-step-reason-hidden | 已合入 | `d34b9f702` (#771) |
| fix-keypool-auth-exhaustion | 已合入 | `C/model/KeyPoolManager.kt`，后续有 `952db7f0f` 等 |
| fix-voicecall-feed-step-loss | 已合入 | `adf9c5a9e` |
| fix-workspace-ref-percent-decode | 已合入 | `55849966b` |
| feat-screen-map | 部分合入，**未核实** | Task 1–6、8、9 有代码和提交；Task 7 回放接图、Task 10 merge gate 没逐项核实 |

- **改法**：前 14 个归档；feat-screen-map 的 Task 7 和 Task 10 单独确认。
- **把握**：高（screen-map 中）。

### CLEAN-20 日志两条路

- **证据**：App 主干裸 `Log.*` 41 处、`MikaLog.*` 41 处；裸的集中在任务核心：`A/task/TriggerRuntime.kt` 8 处、`RemoteTaskHub.kt` 4 处、`PhoneRuntime.kt` 4 处、`TaskRun.kt` 3 处。这些警告进不了诊断包。
- **改法**：w 和 e 统一换成 `MikaLog`。
- **风险**：小。**把握**：高。

### CLEAN-21 测试留在旧包位置

- **证据**：`app/src/test/.../ui/` 22 个里有 20 个、`androidTest/.../ui/` 33 个里约 10 个不引用 `ui` 包的任何东西，测的是 settings、chat、skills、teach、selfcheck、about 的代码。例如 `JevSettingsTest`、`OpenRouterSignInTest`、`WebSearchCopyTest`、`SkillPreviewTest`、`TeachEntryTest`、`LicensesTest`、`SavedTasksDeviceTest`、`ProjectDrawerUiTest`。
- **改法**：搬回各自功能包。纯位置，可选，优先级低。

### CLEAN-22 零散重复

- `"com.android.systemui"` 字面量写了 8 处（`DeviceUnlockInput.kt:168`、`ScreenAccessibility.kt:302`、`AndroidDeviceAccess.kt:310`、`ScreenSpill.kt:78`、`MainSplashSkip.kt:38`、`UserAppHandoff.kt:31`、两个 Navigator），收成一个常量。
- 设备信息拼了三遍：`A/ui/MainActivity.kt:907`、`A/about/DiagnosticsCollector.kt:76`、`A/selfcheck/AndroidSelfCheck.kt:109`。
- 同一查找散写：`A/MikaApp.kt:363,398`、`A/ui/MainActivity.kt` 的 `liveRun` 和 `frames` 两处都手写 `taskState.runs.value.firstOrNull { it.conversationId == id }`，而 `TaskCenterState.run(id)` 已存在。
- `A/pocket/` 下的 `PocketDetector.java`、`GuardLifecycle.java`、`CompletionLockGate.java` 是全仓库主代码仅有的三个 Java 文件（贡献者 PR #679 带入，每个约 20 行纯逻辑，不是外部拷入的库）。改成 Kotlin，时长 500 / 2000 毫秒提成具名常量。
- `C/mcp/McpTaskTools.kt:276` 私有的 `ON_PHONE_NOTE` 与 `C/remote/RemoteTasks.kt:83` 是同一句话的两份文案。合并会改 MCP 返回的提示文字，**碰对外文案**，由维护者定。
- 下载文件名清洗两套规则串联：`A/browser/BrowserDownloads.kt:203-232`（`DownloadNames`，100 字符上限）、`A/cap/web/WebDownloads.kt:406-438`（80 字、按字节截）、`A/browser/PageDownloads.kt:42-43`（先后各过一遍）。留一套。**未核实**：`A/browser/*Downloads*`（约 500 行）与 `cap/web/WebDownloads.kt` 在带 Cookie 下载上是否还有可合并的重复。

### CLEAN-23 迁移和兼容代码：只登记，这轮不删

项目首个提交是 2026-10-29，至今约 6 周，这些代码都很新，删了会影响老版本升级：

- `A/voice/model/LegacyVoiceMigration.kt`（371 行）+ `LegacyVoiceSnapshot.kt`（11-22）
- `A/backup/PlainData.migrate`、`A/chat/PersonalHistoryImport.kt`、`dropOldCutTitles`（12-11）
- `A/settings/ProviderPersistence.kt:88,105,154`（`migrateRoles`、`migrate`、`repairStaleContextDefaults`）
- `A/settings/WebSearchSettings.kt:68-80,131`
- `A/settings/VoiceSettings.kt:74`（`reconcileTtsChoice`，每次服务商变动都调）
- `C/tool/LegacyNames.kt`（115 行）、`C/assembly/TaskTools.kt:300-334`（三代工具改名）
- `C/run/record/LegacyEvents.kt`、`C/run/trace/TraceFiles.kt:130-182`
- `C/eval/RunFacts.kt:75-89`（`LEGACY_FINISH`）、`C/eval/RecordedEvidence.kt:44`
- `C/agent/SpeedFlags.kt:28` 的 `RETIRED` 名单
- `C/cap/mcp/LegacySseMcpClient.kt`（280 行）是 MCP 旧传输协议，属于功能，不是遗留

建议定一条「低于某版本不再直升」的线再一起删，不要零敲碎打。

## 5. 补丁式实现（PATCH）

### PATCH-1 数字键盘豁免只认一个 App 的一张面板

- **位置**：`C/safety/gate/NumericKeypadEditing.kt:14,51-53`。
- **证据**（已复核）：`priceFieldNames = listOf("价格设置", "原价设置", "库存设置")`，要求三个标签同时出现在键盘上方才豁免「确定 / 删除」。另有一组 30 / 60 / 200 / 500 的坐标魔法数。
- **改法**：只按结构判（完整的十键盘，加上方有获得焦点的数值输入，且不在付款页），去掉标签名单。
- **风险**：小到中。别的 App 的数字键盘也不再误拦，属于放宽，**碰对外行为**。**把握**：高。

### PATCH-2 主循环按评测用的中文前缀跳过回放

- **位置**：`C/agent/AgentLoop.kt:516,909`（`WEB_CHANNEL_PREFIX = "用网页"`），前缀来自 `C/eval/EvalTask.kt:181`。
- **证据**（已复核）：产品代码用 `task.trimStart().startsWith("用网页")` 决定不回放。真实用户说「用浏览器……」或用英文说都不命中。
- **改法**：渠道约束走 `RunSpec` 或评测钩子的字段，或者由路线匹配器按「路线只有手机做法」自己判。
- **风险**：小。**把握**：高。

### PATCH-3 定时执行窗口写死 DeepSeek 一家

- **位置**：`C/trigger/ExecutionWindow.kt:28-39`、`C/general/ScheduleTask.kt:67-70,260,286`、`C/trigger/Triggers.kt`、`C/trigger/PlanEditor.kt`、`A/task/ui/PlanEditorDialog.kt`。
- **证据**：枚举值是 `DeepSeekOffPeak`，工具参数是 `deepseek_off_peak`，不管任务实际用哪家模型。
- **改法**：错峰时段登记到服务商表上，窗口类型叫 `off_peak`，按任务的服务商解析；旧值读取时映射。
- **同因**：任务费用只为 DeepSeek 实现（`C/model/usage/DeepSeekPricing.kt`，字段叫 `deepSeekCost`），12-07 分析的 2.9 已点名。
- **风险**：中，碰工具参数和已存的计划，**碰对外行为**。**把握**：中。

### PATCH-4 Cloudflare 特例穿了 7 处

- **位置**：`C/model/ModelCatalog.kt:161,326-348`、`A/settings/ProviderTypes.kt:127`、`A/settings/ui/models/ModelSetupFormOps.kt:58-70`、`A/settings/ui/models/ModelSetupUiState.kt:85,122-135,169,183`、`A/settings/ui/models/ModelsVendorForm.kt:93`、`A/settings/ui/models/ModelsCopy.kt:211`、`A/settings/ProviderPresets.kt:49`。
- **证据**：`isCloudflareWorkersAi` 的条件是「含 `/accounts/` 且（含 `api.cloudflare.com` 或含 `/ai`）」，任何路径里带 `/accounts/…/ai` 的中转地址都会被当成 Cloudflare 去列模型。
- **改法**：预设声明「地址模板参数」（参数名、输入框文案、从粘贴内容里提取的规则）和「列模型方式」，表单、校验、显示名都按声明走。随 ARCH-1 一起做。
- **风险**：中。**把握**：高。

### PATCH-5 不可逆判定是中英文关键词名单叠例外

- **位置**：`C/safety/gate/IrreversibleDetector.kt:43-133,356-377`。
- **证据**：十几张词表（STRONG / EXACT_PAY / CONTACT_WORDS / APPLY_WORDS / CONTACT_ENGLISH…），再叠「例外的例外」：`FINANCIAL_JOB` 加 `JOB_ACTION_CUES` 加 `JOB_PAYMENT_DETAILS` 专为「支付产品经理」这类职位标题，`PAYMENT_ADS` 专为「支持花呗付款」，`ORDER_CONTEXT`、`STATUS_SUFFIXES` 同理。只有中文（含繁体折叠）和英文；界面有 13 种语言，日韩俄西等界面上的「发送 / 支付」完全不认。
- **改法**：词表按语言拆成数据（一语言一块），例外改成结构规则（是否可点、是否在列表行里、同屏有没有应付金额），不再加按词的反例名单。至少把职位标题那组并进「列表行或标题文本不是动作按钮」这条通用判定。
- **同因**：PATCH-9 的 `ClickFallback` 自带一份并行的确认词表。
- **风险**：大。它管审批和对外节奏，**碰对外行为**，要分步做。**把握**：中。

### PATCH-6 同一判断两份词表，结论不一致

- **敏感信息**：`C/learn/memory/SensitiveFilter.kt:11-13`（简体 + 英文，11 处调用：记忆、技能、示教、App 知识）对 `C/proactive/LearnText.kt:55-87`（繁、日、韩、西、俄、印尼、阿、波斯词表，加 40 词的 `NOT_AUTH` 排除表，只用在通知）。同一句「認証コード 482913」在通知里被拦，在记忆和技能里放行。
  - **改法**：词表并进 `SensitiveFilter` 一处，`LearnText` 只留通知特有的处理。
  - **风险**：中，记忆 / 技能会多拦其他语言的验证码，**碰对外行为**。**把握**：高。
- **记忆删除意图**：`C/learn/memory/MemoryExtractor.kt:107-108`（`FORGET = 忘|别记|删|不用记|forget`、`ONE_OFF`）对 `C/general/MemoryRequests.kt`（684 行，含日、韩、俄、西、葡的删改与否定说法）。用日语或韩语说「忘掉」，在 `MemoryEdit` 里认，在自动抽取里一律被拒。
  - **改法**：抽取改用 `MemoryRequests.requested("delete", …)`；`ONE_OFF` 并入同一词表或让模型在 op 里输出「一次性」字段。
  - **风险**：小到中，行为向一致的方向变，**碰对外行为**。**把握**：高。

### PATCH-7 记忆的「用户有没有明说」靠 13 种语言的正则；中文地名启发式叠例外

- **位置**：`C/general/MemoryRequests.kt` 全文 684 行（调用在 `C/general/MemoryTools.kt:134,196` 和 `C/learn/memory/MemoryExtractor.kt:70`）；`C/learn/memory/UserUtterances.kt:154-174`。
- **证据**：每种语言一组 save / update / delete / 否定 / 假设 / 反问的正则，里面有大量「改天、改变不算」「存款、存货不算」式的反例。`PLACE` 正则是 24 个中文后缀字，后面叠了约 60 个 `ORDINARY_ENDINGS` 和 15 个 `ORDINARY_STARTS` 例外，注释自己列出还会误判的例子，只对中文有效。
- **改法**：只保留结构性的那一条（引文必须出自用户本轮原话，已有），意图判断交给模型，靠已有的结果提示和撤销兜住；地名交给模型在 quote 里逐字引用后做子串核对，去掉后缀表。
- **风险**：中，会放宽拦截，**碰对外行为**，要维护者拍板。**把握**：中。

### PATCH-8 设置引导的页面文字只写了中、英、繁；认得的品牌新版本反而不走通用

- **位置**：`A/cap/phone/setup/DeveloperOptionsProfiles.kt:32-70,82-113`；`DeveloperOptionsNavigator.kt:32-37`；`WirelessPairingNavigator.kt:35-38`。
- **证据**：通用做法（按资源名读系统设置自己的字符串）已有，但 HyperOS / MIUI 的「OS version」、One UI 的「Software information」、ColorOS 的「Version」没有资源名回退，其余 10 种界面语言下必然点不到。`forProfile` 对认得的品牌、未核对的大版本返回 null（直接手动），认不出的品牌反而按 AOSP 试。
- **改法**：每个 profile 以资源名或控件 id 为主，写死文字只作补充；未核对版本退到 AOSP 试一次，失败再手动（已有 `MAX_IDLE_CHECKS` 兜着）。与 ARCH-28 合做。
- **风险**：中。后一半会改变部分机型的引导行为，**碰对外行为**，需维护者拍板，且需真机验证。**把握**：高。

### PATCH-9 读屏和点击里的中英词表各处自备

- **位置**：`A/cap/phone/a11y/ClickFallback.kt:18-35`（自带确认词、对外 id 词、开关词，与 `IrreversibleDetector` 并行）；`A/cap/phone/a11y/AndroidScreen.kt:745`（`SEARCH_WORDS`）；`C/screen/uistate/BackAffordance.kt:16`；`C/screen/uistate/LimitNotice.kt:18`；开屏广告见下。
- **开屏广告**：`C/cap/phone/SplashAd.kt:37-42`（判定用的 `SKIP_WORD`、`SKIP_ID` 正则）对 `A/cap/phone/a11y/SplashScan.kt:104-107`（查找用的 `TEXTS`、`MORE_TEXTS`、`IDS`）。查找词和判定词各一份，要手工对齐。`IDS` 里有 `tt_splash_skip_btn`、`ksad_splash_skip_view` 两家广告 SDK 的专用 id，而项目已有按 App 记住 id 的通用机制（`SplashMemory` / `SplashButtons`）。
- **证据**：同类「按界面文字认意图」的词表至少五处，只有中英（部分带繁体）。`ContextEditMenu.kt` 用系统资源 `android.R.string.paste` 认「粘贴」，是现成的通用写法。
- **改法**：词表集中到 core 一处，能用系统资源、控件 id、控件角色的先用；`ClickFallback` 的对外词并入 `IrreversibleDetector` 同一份；开屏广告的查找词和 id 模式由 `SplashAd` 单点导出，SDK 专用 id 留作 `SplashMemory` 的初始种子。
- **风险**：中。**把握**：中。

### PATCH-10 按模型名子串或主机名猜能力

- **语音（5 处）**：`A/voice/Transcriber.kt:159`（`gpt-transcribe`）、`A/voice/BailianProtocol.kt:40`（`qwen-audio`）、`A/voice/vendors/VendorStt.kt:141`（`qwen3-asr`）、`A/voice/model/VoiceVoices.kt:38`（`seed-tts-1`）、`A/calls/OpenAiCallProtocol.kt:68`（`host == "api.openai.com"` 才下发转写模型，连带 `A/calls/VolcRealtimeClient.kt:125` 对非官方地址把连接超时放到 60 秒）。
  - **改法**：写成 `SttBinding` / `TtsBinding` / `RealtimeBinding` 上的字段（语言字段名、是否要中间结果、音色表 id、转写模型、连接超时），由 `VoiceVendors` 登记时填，协议层只读字段。
- **媒体模型**：`C/model/VendorImages.kt:38,42`、`C/model/VendorVideos.kt:49-52,68,121,225,271`、`C/model/OpenAiVideos.kt:55`、`C/model/ArkSeedance.kt:39-45`。`startsWith("wan2.7")`、`"edit" in m`、`"i2v" in model`、`"pro" in model`、`"flash" in model`、`startsWith("T2V-01")`，而 `models` 列表本来就是写死的官方清单。
  - **改法**：每个 backend 给一张「模型 → 能力」表，和 `models` 同一处；认不出的退回共同能力（这个退路已经有了）。
- **风险**：小到中，不改对外行为。**把握**：语音高，媒体中。

### PATCH-11 品牌判断有 4 处没走设备档案入口

- **位置**（已复核）：
  - `A/voice/SystemSpeech.kt:151-155`：只传 manufacturer，并用 `INCREMENTAL` 正则 `^OS\d+\.` 自己认 HyperOS，而 `SystemSkin.HyperOS` 已有。
  - `A/calls/CallAudioConflicts.kt:15-18`：自带 `Vendor{GENERIC, XIAOMI}` 枚举，且不传 `Build.PRODUCT`。
  - `A/cap/phone/setup/ShellGrantHints.kt:17`：不传 `product`。
  - `A/cap/phone/shell/ShellCallAudio.kt:911` 与 `A/calls/TelecomMuteLease.kt:63`：同一判断两种取法。前者在 shell 进程，直读有理由，补上 product 并写进注释。
- **证据**：后三处不传 `product`，官方模拟器的判定和 `DeviceProfiles.family` 不同。`RepoRulesTest.kt:148-155` 只查带引号的品牌字符串，不查 `Build.MANUFACTURER|BRAND` 的直接读取。
- **改法**：App 进程内统一用 `DeviceProfiles.family` / `current.skin`；通话冲突提示改成 `VendorFamily` 上的一个属性；规则测试加一条「`Build.MANUFACTURER` / `Build.BRAND` 只在 `DeviceProfiles.kt` 和诊断信息里出现」。
- **风险**：小。**把握**：高。

### PATCH-12 配对指令的字符串匹配写了四处

- **位置**：`A/discord/DiscordChannel.kt:203-206`、`A/slack/SlackChannel.kt:204-208`（`isPairingCommand`）；`C/cap/discord/DiscordApi.kt:414-419`、`C/cap/slack/SlackApi.kt:370-375`（`extractPairCode`）；UI 里 `"!pair ${code}"` 字面量十余处（`A/discord/ui/DiscordSettings.kt:267-318`、`A/slack/ui/SlackSettings.kt:323-359`）。
- **同因**：`A/telegram/TelegramChannel.kt:265` 特判 `/start`；配对码生成三份（`TelegramRuntime.kt:118`、`DiscordRuntime.kt:125`、`SlackRuntime.kt:140`），字母表相同，Telegram 的生成算法和码长与另两家不同。
- **改法**：一个 `ChannelPairing`，包含生成、指令前缀常量、`parse`、`isPairingCommand`，四处共用。各家的码长和指令文字保持不变。
- **风险**：小。**把握**：高。

### PATCH-13 状态枚举在各客户端手抄成封闭集合，已漂移出过 bug

- **位置**：`companions/mika/scripts/mika_cli.py:44-46`、`companions/mika-feishu/src/mika_feishu/bridge.py:15-16`、`companions/relay/web/console.js:34,86`、`companions/mika/scripts/mika_desk/desk.js:72,223`；源头在 `C/remote/RemoteTasks.kt:73-81`。
- **证据**：`0781855f8`「飞书伴侣漏认 queued 状态导致…锁死会话」。`api_version != 1` 的判断也抄了三处（`mika_cli.py:158,329`、`mika_feishu/api.py:111`）。CLI 版本号 `mika_cli.py:27` 与 `pyproject.toml:7` 各写一份。
- **改法**：客户端只硬编码「终态」和「要人处理」两个集合，其余未知状态一律按进行中处理；`RemoteStatus` 加一条契约测试钉住全集（`cliContractTest` 已有位置）。
- **风险**：小，不改协议。**把握**：中高。

### PATCH-14 MCP 服务目录的生成校验没进 CI

- **位置**：`tools/check.sh:15-24` 只跑 `tools/mcp/tests`，没跑 `tools/mcp/build_catalog.py --check` 和 `build_logos.py --check`（i18n 有对应的 `translations.py check`）。
- **证据**：手动跑了两条，当前都通过，没有漂移，只是没人守着。
- **改法**：在 `cli()` 段加两行。
- **风险**：小。**把握**：高。

### PATCH-15 通知按 App 写死的拆分

- **位置**：`C/proactive/NoticeShapes.kt:25-33`（4 个 QQ 包名 + 微信，「[3条]」「某人: 」）；`C/proactive/ContactIdentity.kt:37-39,59`（「(N条新消息)」和括号数字的正则，另有 `LEGACY_UNREAD_COUNT`）。
- **证据**：注释写明四种写法里两种「没在真机上看到过、是猜的」，以及「见到一种补一种」；未读数只认中文写法。
- **改法**：按结构不按包名。对所有非会话样式通知统一做「标题尾部计数剥离」和「正文 `名字: 话` 且同一 key 多次出现」的判断；或把这一步交给已有的归纳模型输出 sender / group。
- **风险**：中，改联系人归并结果，**碰对外行为**。**把握**：中。

### PATCH-16 基础提示词里有领域个案句

- **位置**：`core/src/main/resources/prompts/system/principles.md`。
- **证据**：「助力, 砍价, 拼团 invites」一条；「买, 下单, 购买, 付款 or 拍下 means the whole purchase」和前文「buying includes payment」重复，且只列中文词；外卖地址、客服口头承诺、券后价等购物规则每个任务都带。
- **改法**：购物和配送类规则挪进一个技能或按需知识；重复的那条并掉。
- **风险**：小到中，会改模型行为，**碰对外行为**，要过评测。**把握**：中。

### PATCH-17 有状态流却轮询

- **位置**：`A/task/RunTeardown.kt:150`（`while (service.hasActiveRuns()) delay(500)`）；`A/about/AutomaticUpdates.kt:56-63`（每秒查一次下载阶段）。
- **改法**：前者改等 `taskState.runs` 变空；后者若下载器有状态流就改订阅（**未核实**它有没有）。
- **风险**：小。**把握**：中。

### PATCH-18 Telegram 相册靠「等 500ms 再取、最多 3 轮」凑齐

- **位置**：`A/telegram/TelegramChannel.kt:104-110,142-171,347-350`（`ALBUM_SETTLE_MS` / `ALBUM_SETTLE_ROUNDS`）。
- **说明**：Bot API 不告诉相册有几张，属于协议限制，不是随手补丁；但同一件事叠了延时重取和满页暂存两层。
- **改法**：统一成「相册一律进暂存，下一次轮询没有新成员才出仓」这一条规则，去掉定时重取。
- **风险**：中，会碰收图时序，需真机回归。**把握**：中。

### PATCH-19 通话音频的自愈判据叠了 5 层：只登记，这轮不动

- **位置**：`A/cap/phone/shell/ShellCallAudio.kt:908-934`；`A/calls/CallMediaOps.kt:152,287`。
- **证据**：写入为零 600ms 重建（`ZERO_REBUILD_MS`，注释写明「旧的 1.5s 直接交还系统仍作兜底」）、播放头冻结 1s、track 积压 2s、采集 2s / 5s 只有底噪重建（最多 4 次）、被系统静音 2s。应用侧还有 1.5s / 350ms 看门狗和 1s / 3.5s 道别尾巴。
- **评价**：路径是 AOSP 通用的（DIRECT / REDIRECT 两种后端按能力依次试），没有按机型写死。问题在阈值各自为政、新旧判据并存。
- **改法**：收成一张「症状 → 动作」的策略表，去掉被新判据覆盖的旧兜底。必须先用真机诊断数据确认哪些从未触发。
- **风险**：大，直接影响通话可靠性。**把握**：中。

## 6. 建议的批次

每批内的任务互不依赖，可以分给不同的人或 Agent；同一批里标「合做」的条目动同一批文件，要放在一个任务里。

### 第一批：纯删除，零行为风险

| 任务 | 条目 | 检查段 |
|---|---|---|
| 1-A 资源和基线 | CLEAN-14、CLEAN-15 | `cli`、`app` |
| 1-B 文档和私有痕迹 | CLEAN-16、CLEAN-18（失效引用、插件示例、署名）、CLEAN-19 | `cli` |
| 1-C 假开关 | CLEAN-7（`persona` 除外）、ARCH-33 | `app` |
| 1-D core 死代码 | CLEAN-6、CLEAN-8、CLEAN-13 的 core 部分 | `core` |
| 1-E app 死代码 | CLEAN-9、CLEAN-10、CLEAN-11、CLEAN-12、CLEAN-13 的 app 部分 | `app` |
| 1-F 任务预算链 | CLEAN-3 | `core`、`app` |
| 1-G 通道选择 | CLEAN-4 | `core`、`app` |

1-C 和 1-E 都会碰 `FeatureFlags.kt` 和 `task/` 下的文件，排先后或合成一个任务。

### 第二批：两个缺陷和小改动的个案补丁

| 任务 | 条目 |
|---|---|
| 2-A 备份登记 | BUG-1、ARCH-10 |
| 2-B 守卫码枚举 | BUG-2、ARCH-11 |
| 2-C 品牌入口 | PATCH-11 |
| 2-D 评测前缀 | PATCH-2 |
| 2-E 渠道配对与状态 | PATCH-12、PATCH-13、PATCH-14 |
| 2-F 小重构 | ARCH-9、ARCH-13、ARCH-26、ARCH-29、ARCH-31、ARCH-32、CLEAN-20、CLEAN-22、PATCH-17 |

### 第三批：结构收口

| 任务 | 条目 |
|---|---|
| 3-A 服务商表成为唯一来源 | ARCH-1、ARCH-2、ARCH-3、PATCH-4、PATCH-10（媒体模型部分） |
| 3-B 渠道共用层 | ARCH-5、ARCH-6 |
| 3-C 取依赖规则 | ARCH-7、ARCH-8（第一步） |
| 3-D 存储合一 | ARCH-23 |
| 3-E 媒体适配 | ARCH-20、ARCH-22 |
| 3-F 设置页驱动 | ARCH-28（PATCH-8 的后一半等维护者定） |
| 3-G 实时语音 | ARCH-17、ARCH-18、ARCH-19、PATCH-10（语音部分） |
| 3-H 主循环 | ARCH-14、ARCH-16 |
| 3-I 其他 | ARCH-25、ARCH-30 |

### 第四批：需维护者拍板或单独立项

- **等拍板后才能做**：ARCH-4（语音旧路径）、CLEAN-1（主动学习操作）、CLEAN-2（收尾核查）、CLEAN-5（解除配对）、CLEAN-7 的 `persona`、CLEAN-17（媒体和原型）、CLEAN-18 的一次性文档和 plans。
- **碰对外行为，单独立项**：PATCH-1、PATCH-3、PATCH-5、PATCH-6、PATCH-7、PATCH-8（后一半）、PATCH-9、PATCH-15、PATCH-16、PATCH-18、ARCH-15、ARCH-24、ARCH-27。
- **风险大，单独排期**：ARCH-12（镜像流）、ARCH-21（账号登录表示法）、ARCH-8 第二步（sidecar 合并）。
- **这轮不动**：PATCH-19（通话音频阈值）、CLEAN-23（迁移代码）、CLEAN-21（测试搬家，可选）、ARCH-34。

## 7. 需要维护者定的事

1. **收尾核查**（CLEAN-2）：删掉，还是留着等恢复？留的话写进 roadmap 并写明恢复条件。
2. **语音旧路径**（ARCH-4）：迁移失败的旧安装改成「目录为空，提示重试」，可以吗？这是删掉 27 处分叉的前提。
3. **主动学习的管理操作**（CLEAN-1）：确认不再做「Mika 知道了什么」这类界面就删。
4. **「解除配对」**（CLEAN-5）：生产里已没有入口，是有意下线还是入口丢了？
5. **`persona` 开关**（CLEAN-7）：以前手动关过的旧安装怎么办？直接按开处理，还是在开发者选项里接上？
6. **拦截范围会变的几项**：PATCH-1（数字键盘放宽）、PATCH-5（不可逆判定）、PATCH-6（敏感词和记忆意图合并）、PATCH-7（记忆意图交给模型）。这几项超出「不改后端功能」，做不做、做到哪一步需要拍板。
7. **设置引导**（PATCH-8）：认得的品牌遇到未核对版本，改成先按 AOSP 试一次再退手动，可以吗？
8. **`docs/design/plans`、原型和 `docs/dev` 的一次性文档**（CLEAN-17、CLEAN-18）：删、归档还是留？
9. **`docs/media` 的 12 个文件**（CLEAN-17）：外部 issue 或发布说明有没有用 raw 链接引用它们？
10. **迁移代码的截止线**（CLEAN-23）：定一个「低于某版本不再直升」的版本号，之后再统一清。
11. **`CallAudioPreflight`**（CLEAN-13）：手动诊断入口留不留？
