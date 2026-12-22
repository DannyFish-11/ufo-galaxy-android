# UFO Galaxy Android — 变更日志

本文件记录 Android 客户端所有版本的重要变更，遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/) 格式。

---

## [未发布]

### 手机自己是一整套
- **本地推理进程随 APK 发**:`app/llama-server.gradle` 从钉死版本的 llama.cpp 编两份 arm64 `llama-server`,装机后按处理器挑。此前这个文件没人提供,本地模型从来起不来。
- **闭环**:模型看一眼屏幕、做一步、再看一眼(`LocalPlannerService.nextStep`),由它看着屏幕宣布做完或承认做不了;此前一次排完整份计划,`finish` 还会多点一下屏幕。
- **本地对话**:`dialogue/` —— 跨设备关着或连不上时,手机的模型听懂这句话,聊天直接回,要动手交给本地循环。
- **一份上下文**:`PhoneDialogue` 记着对话,主界面、悬浮窗、桥接 Agent 用同一个。断网时说的几句,连回去之后先交给中心;关跨设备时中心把主线上最近几句交还,手机接着说。
- **断网不报错了事**:连不上中心时手机自己来,并说一声。
- 设备自述如实说「整段目标现在做不了」和原因(本地模型没就绪、没给无障碍授权)。

### 简单了
- **删掉 80 个只声明、没人调用的类**(约 3.2 万行,连同只测它们的 3,200 多条测试):`runtime/` 里的契约、审计、验收、收口判定,以及没有任何入口能走到的编队 / 分阶段网格原型。`runtime/` 从 227 个文件减到 154 个,只减不增的基线跟着改小。
- `GalaxyConnectionService` 不再为「双仓回归证据」在每条消息上多写一遍日志。
- **CI**:去掉「双仓端到端验证」「双仓证据状态」「受保护发布」三道闸 —— 它们测的是被删掉的验证框架和它自己申报的状态。构建、协议契约、运行时回归、跨仓兼容、全部单测、lint 照旧是合并的门槛。
- 删掉的:`AndroidAuthoritativePathAlignmentAudit` · `AndroidAuthorityBoundaryClosure` · `AndroidAutonomyBoundary` · `AndroidBoundedSubjectPlatformBoundaryContract` · `AndroidBoundedSubjectRuntimeContract` · `AndroidCanonicalExecutionEventOwner` · `AndroidCanonicalTransportPathBoundaryContract` · `AndroidCompatLegacyBlockingParticipant` · `AndroidCrossRepoRegressionRuntimeHooks` · `AndroidDelegatedFlowBridge` · `AndroidDelegatedRuntimeAudit` · `AndroidDelegatedRuntimeAuditDimension` · `AndroidDelegatedRuntimeAuditEvidence` · `AndroidDelegatedRuntimeAuditSnapshot` · `AndroidDistributedGateAlignment` · `AndroidFinalSurfaceConvergenceContract` · `AndroidFormalBoundarySummaryOutputContract` · `AndroidLifecycleRecoveryContract` · `AndroidLocalTruthOwnershipCoordinator` · `AndroidMainchainEntryContract` · `AndroidMeshParticipationContract` · `AndroidMinimalOperabilityContract` · `AndroidR8CanonicalPathClosureContract` · `AndroidReadinessEvidenceSurface` · `AndroidV2ContractVersionGate` · `AndroidV2DistributedActivationCompatibilityContract` · `AppLifecycleParticipantBoundary` · `CanonicalCapabilityProviderModel` · `CanonicalExecutionEvent` · `CanonicalExecutionEventEmitDecision` · `CanonicalExecutionEventType` · `CapabilityReadvertiseContract` · `CompatLegacyBlockingDecision` · `CompatLegacyInfluenceClass` · `CompatibilityRetirementFence` · `CompatibilitySurfaceRetirementRegistry` · `ContinuityRecoveryDurabilityContract` · `CrossRepoConsistencyGate` · `CrossRepoIntegrationValidator` · `DelegatedFlowContinuityStore` · `DelegatedFlowEntryKind` · `DelegatedTakeoverRecoveryContract` · `DualRepoE2EVerificationArtifact` · `DualRepoE2EVerificationHarness` · `DualRepoE2EVerificationReport` · `DualRepoE2EVerificationStage` · `FormationCoordinationSurface` · `HostFacingProjectionContract` · `HybridParticipantCapability` · `HybridRuntimeContinuityContract` · `LocalIntelligenceActivationPolicy` · `LocalIntelligenceActivationPolicySurface` · `LocalTruthEmitDecision` · `LongTailCompatibilityRegistry` · `MultiDeviceCoordinator` · `OfflineQueueReplayPolicy` · `ParticipantAttachmentTransitionSemantics` · `ParticipantLifecycleTruthReport` · `ParticipantLifecycleTruthReportBuilder` · `ParticipantLiveExecutionSurface` · `ParticipantPostureLifecycleBoundary` · `ParticipantProgressFeedbackSurface` · `ParticipantRecoveryReadinessSnapshot` · `ParticipantRuntimeSemanticsBoundary` · `ProtocolConvergenceBoundary` · `RealDeviceParticipantVerificationArtifact` · `RealDeviceParticipantVerificationBridge` · `RealDeviceParticipantVerificationReport` · `RealDeviceVerificationKind` · `RealDeviceVerificationScenario` · `ReconciliationSignalIngestionGuard` · `RecoveryCapabilityAlignmentGuard` · `RuntimeTruthPatch` · `SchedulingEligibility` · `StabilizationBaseline` · `StagedMeshExecutionTarget` · `TransportContinuityAnchor` · `TruthReconciliationReducer` · `UgcpProtocolConsistencyRules` · `UnifiedTruthReconciliationSurface`

### 快了
- 手机自己操作屏幕时可以喊停:通知栏和聊天界面都有「停止」,手头这一步做完就停。
- 换了网络(Wi-Fi 切到流量、断网又回来)立刻重连,不再等心跳超时才发现。
- 模型文件核对过一次就记着,文件没变不重算;此前每次启动(在主线程上)和每句本地指令之前都要把一两个 GB 重算一遍摘要。
- 说一句话时不再等模型下载;下载只在后台做,同一时间只有一个在写。
- 模型从元素清单里直接选要点的东西,省掉第二次「定位」调用。

---

## [3.1.0] — 2026-05-11

> PR-87：Android 操作状态面对称性（unified operational/readiness surface symmetry）

### 新增
- **合约**：`AndroidOperationalStateSurfaceContract` — Android 侧统一操作/就绪状态面合约，覆盖 11 个轴：`registration_discoverability`、`capability_visibility`、`operational_readiness`、`active_usable_path`、`degraded_mode`、`recovery_repair`、`cross_device_participation`、`session_continuity`、`task_initiation_eligibility`、`result_closure`、`minimum_access_admission`。
- **合约**：`AuthorityScope` 枚举明确区分 Android 本地权威、V2 协调信号、V2 准入前提、本地完成 V2 关闭、V2 权威五种边界场景。
- **协议**：`DeviceStateSnapshotPayload` 新增四个字段：`operational_surface_schema_version`、`operational_surface_states`、`operational_surface_authority`、`operational_surface_limitations`，由 `GalaxyConnectionService.sendDeviceStateSnapshot()` 填充。
- **基线**：`StabilizationBaseline` 新增 `android-operational-state-surface` 条目（`introducedPr = 87`，`CANONICAL_STABLE`，`EXTEND` 指引）。
- **文档**：`docs/ANDROID_OPERATIONAL_STATE_SURFACE.md` — 描述面轴、权威语义及已知限制。
- **测试**：`AndroidOperationalStateSurfaceContractTest` — 覆盖全轴全权威映射、跨设备就绪路径、降级/恢复/compat 路径、本地专属路径、设备 ID 缺失路径、失败观测修复需要路径，以及 `SCHEMA_VERSION`/`ALL_WIRE_KEYS` 不变量。

### 设计约束
- Android 不声明最终准入权威；V2 保留跨仓聚合、最终准入和最终关闭权威。
- `minimum_access_admission` 始终为 `v2_authoritative`，不被 Android 本地化。
- `operational_surface_limitations` 始终包含三条基线限制，视运行时状态追加额外限制。

---

## [3.0.0] — 2026-03-16

> PR-C5：文档/示例 & 自动化测试收尾

### 新增
- **文档**：`README.md` 版本升至 v3.0.0，新增从 v2 升级指南和全部 6 种核心消息类型示例载荷。
- **文档**：`docs/CHANGELOG.md`（本文件）——记录 C1–C5 全系列变更。
- **文档**：`docs/AIP_V3_EXAMPLES.md`——完整 AIP v3 示例载荷文档，含 Microsoft 兼容映射示例。
- **测试**：`ExamplePayloadsTest`——针对 6 种核心消息类型（`device_register`、`heartbeat`、`capability_report`、`task_assign`、`command_result`、`task_submit`）的可运行示例测试，兼作活文档。
- **测试**：`MicrosoftMappingExampleTest`——`EnhancedAIPClient` Microsoft 映射开关（开/关）示例测试。

### 变更
- 文档统一升版至 v3.0.0，全面反映 PR-C1 至 PR-C4 所有行为变更。

---

## [2.9.0] — 2026-03-15

> PR-C4：TaskSubmitPayload & MsgType 对齐（AIP v3）

### 新增
- `TaskSubmitPayload` 新增 `task_id` 字段（与 `AipMessage.correlation_id` 对应）。
- `TaskSubmitPayload.validate()` / `validationError()` — 发送前强制字段校验。
- `AipMessage.protocol` 字段（默认 `"AIP/1.0"`）。
- `MsgType.LEGACY_TYPE_MAP` 与 `MsgType.toV3Type()` — v2→v3 类型字符串规范化工具。
- 测试：`TaskSubmitV3Test`（v3 shape、信封、类型常量、负向测试）。

### 变更
- `InputRouter.sendViaWebSocket` 传入 `task_id`，发送前调用 `validate()`。
- `MessageRouter.sendViaWebSocket` 同步传入 `task_id`。

---

## [2.8.0] — 2026-03-14

> PR-C3：EnhancedAIPClient 兼容封装（v3 信封 → Microsoft 映射）

### 新增
- `EnhancedAIPClient.microsoftMappingEnabled` 开关（默认 `true`）。
- `EnhancedAIPClient.applyMicrosoftMapping()` — 在 v3 信封基础上追加 `ms_message_type`、`ms_agent_id`、`ms_session_id` 三个补充字段，v3 字段本身始终不变。
- `EnhancedAIPClient.microsoftTypeMapping` — v3 类型名 → Microsoft wire-type 字符串映射表。
- `EnhancedAIPClient.sendWire()` — 统一发送出口，按开关决定是否应用映射。
- 测试：`EnhancedAIPClientMappingTest`（映射开/关、遗留类型规范化、所有 5 种 v3 类型映射）。

---

## [2.7.0] — 2026-03-13

> PR-C2：AIPClient / EnhancedAIPClient 发包改为 v3-only

### 变更
- `EnhancedAIPClient.sendMessage()` 在构建信封前通过 `AIPMessageBuilder.toV3Type()` 规范化消息类型。
- 所有出站消息（注册、心跳、能力上报、命令结果）均经由 `AIPMessageBuilder.build()` 构建，强制携带 `version="3.0"`、`protocol="AIP/1.0"`。
- `sendCapabilityReport()` 在注册成功后自动调用。

---

## [2.6.0] — 2026-03-12

> PR-C1：AIPMessageBuilder 强制 v3

### 新增
- `AIPMessageBuilder` 对象：
  - `PROTOCOL_AIP1` = `"AIP/1.0"`、`PROTOCOL_V3` = `"3.0"` 常量。
  - `MessageType` 内嵌对象：`DEVICE_REGISTER`、`HEARTBEAT`、`CAPABILITY_REPORT`、`TASK_ASSIGN`、`COMMAND_RESULT` 常量。
  - `LEGACY_TYPE_MAP` / `toV3Type()` — 遗留类型规范化。
  - `build()` — 强制生成含 v3 字段的出站信封。
  - `parse()` / `normalise()` — 三格式（AIP/1.0、Microsoft、v3）入站规范化。
  - `detectProtocol()` — 检测入站消息所用协议格式。
- 测试：`AIPMessageBuilderTest`（build、parse/normalise、detectProtocol、LEGACY_TYPE_MAP 全覆盖）。

---

## [2.5.x 及更早版本]

早于 PR-C1 的历史变更请参阅 `master-snapshot/` 目录下的归档文件及对应 Git 提交记录。
