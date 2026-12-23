# 无虚拟屏时降级到主屏直接操控 设计规格

日期:2026-12-17
状态:待处理(已定方向 B,暂不实现)

## 意图与为什么

手机操作目前强依赖「Mika 自己的隐藏虚拟屏」:App 开在虚拟屏上、无障碍读虚拟屏窗口、输入注入到虚拟屏。这套虚拟屏只在 Android 12(API 31)及以上、且 shell 能以非 root 身份建屏时可用(需要 `ADD_TRUSTED_DISPLAY`、`OWN_DISPLAY_GROUP` 等可信屏能力)。结果是:

- App 本身最低支持 Android 10(`minSdk 29`),但 **Android 10 / 11 完全做不了手机任务**——`connectPhone` 直接抛 `TOO_OLD`。
- 即便在 Android 12+,**Shizuku root 模式**下 UserService 是 uid 0,也建不了虚拟屏。

本特性把「手机操作必须有虚拟屏」这个前提拆掉:虚拟屏降级为「有就用、没有就上主屏硬干」,让这些设备也能跑手机任务。

## 目标

- F1(方案 B):**任何「建虚拟屏失败」都自动降级到主屏操控**,而非报错退出。触发场景包括但不限于:① SDK < 31;② `ShellService.createDisplay` 两次(trusted / 非 trusted)都返回 -1;③ root-Shizuku 建不了屏。
- 主屏模式下,把目标 App 开在**主屏(默认屏 `Display.DEFAULT_DISPLAY`)**,无障碍读主屏窗口、输入注入到主屏,像传统「自动点屏幕」那样把任务跑完。
- 有虚拟屏的设备行为不变(继续走隐藏虚拟屏),不回归。

## 非目标

- 不在这一版移除「锁屏时在虚拟屏上办 / 亮屏和解锁」两个开关(那是另一件事,见会话内分析)。
- 不改变虚拟屏模式的「隐藏、不打扰、息屏干活」体验——那是主推路径。
- 不追求主屏模式也能「息屏干活」:主屏熄屏/锁屏时注入会被系统丢弃,这条路的边界就是亮屏 + 解锁。
- 不做「同一台设备虚拟屏时好时坏」的运行时动态切换;降级判定在接手机/建屏那一刻定一次。

## 反目标

- 不在主屏模式静默接管用户正在用的界面:降级路径要么明确告知用户,要么沿用现有「挪回/接管」语义。
- 不把虚拟屏相关特性(PIP 预览、帧回显、隐藏虚拟屏的静音/回锁守卫)原样套到主屏上——这些语义在主屏上不成立,要单独定义。
- 不让主屏模式对用户可见性造成惊吓:开跑前要清楚这是「会占用你的屏幕」的模式。

## 约束

- 通用 AOSP,无品牌特例;保持隐藏 API 按能力探测、失败退化的既有风格。
- 无障碍读屏与输入注入都已经是「按 displayId 参数化」的(见下),尽量复用而不是另起一套。
- 新增字符串需覆盖现有 11 种语言(或至少 zh + en,其余交给翻译流水线)。

## 设计

### 现状关键触点

- `Prerequisites.kt:73` `MIN_SDK = 31`;`Prerequisites.kt:95` 低于此报 `SystemTooOld`。
- `RunPhoneStage.kt:131` `if (SDK_INT < MIN_SDK) throw PhoneUnavailable(TOO_OLD)`——这是版本闸门。
- `RunPhoneStage.kt:158-169` `LazyAgentDisplay` 懒建虚拟屏;建失败重试或等 `otherRunHasDisplay` 放屏。
- `ShellService.kt:97-114` `createDisplay`:先 `trusted = true`,失败去可信标志再试 `trusted = false`,都失败返回 -1。
- `ShellDisplayOps.kt:16` `createVirtualDisplay`;`ShellDisplayOps.kt:47` 注释「只往自己建的虚拟屏上启动,传错屏号(比如主屏)也不会打扰用户」——主屏启动目前是被**刻意挡掉**的。
- `BuiltinShellManager.kt:234` root-Shizuku(uid 0)建不了虚拟屏;`:416` `MIN_SDK = S`。
- `AndroidScreen.kt:64-72` 读「Agent 虚拟屏」的无障碍窗口、在这块屏上操作。
- `ShellInputOps.kt` `injectTo(event, displayId, targetUid)`——输入已按屏号参数化。
- `ScreenInspect.kt:126` 「Android 11 起有 `getWindowsOnAllDisplays`,更早只有默认屏」——读主屏窗口用普通 `getWindows()` 全版本可用。

### 两条路

1. **虚拟屏路径(现状)**:`AgentDisplay` / `LazyAgentDisplay` 建屏 → `AndroidScreen` 目标 = 虚拟屏 `displayId` → 启动 App 带 `ActivityOptions.setLaunchDisplayId(虚拟屏)` → 读屏/注入都指向虚拟屏。
2. **主屏路径(新增)**:不建虚拟屏 → `AndroidScreen` 目标 = `Display.DEFAULT_DISPLAY` → 启动 App 不带 `setLaunchDisplayId`(落到主屏)→ 读屏用 `getWindows()`、注入指向默认屏。

### 改造草图(待实施时细化)

- **判定点**:把 `connectPhone` 里的 `SDK < MIN_SDK` 闸门、以及 `LazyAgentDisplay` 建屏失败(返回 -1)统一成一个「屏幕目标」决策:走虚拟屏,还是走主屏。root-Shizuku 走同一判定(建屏必失败)。
- **屏幕目标抽象**:给 `AndroidScreen` / 启动 / 注入引入一个 `screenTarget: Int`(虚拟屏 id 或 `Display.DEFAULT_DISPLAY`),替换现在硬绑虚拟屏 id 的地方。`LazyAgentDisplay` 只在虚拟屏模式下建。
- **启动侧**:`ShellDisplayOps` 现在拒绝主屏启动,主屏模式要放开(允许 `startActivityAsUser` 不带 `setLaunchDisplayId`、或显式 `setLaunchDisplayId(0)`),同时保留「用户正在主屏用这个 App 时不打断」的检查。
- **读屏侧**:主屏模式改用默认屏窗口;`getWindowsOnAllDisplays` 不可用时退回 `getWindows()`。
- **主屏特有语义**:现有「被用户挪到主屏 / 接管 / PIP / 帧预览 / 静音与回锁守卫」都假设任务在虚拟屏上。主屏模式下这些要么关闭,要么按「任务本来就在主屏」重新定义——例如「挪走」判定不再成立(目标就在主屏),「静音」要避免把用户正在听的声音也静掉。
- **亮屏/解锁前提**:主屏模式进每个会动屏幕的步骤前,要保证主屏亮着且已解锁(否则注入被丢)。这可以复用 `TaskGate` 的锁屏闸门 + 物理解锁链路,即主屏模式天然退回「亮屏和解锁」的老路。

## 验证

- JVM:`:core:test :app:testDebugUnitTest` 全绿;新增判定/屏幕目标相关单测(SDK 判定、建屏失败降级、root 降级、启动/读屏目标选择)。
- 真机(需用户在场):① Android 11 或 10 设备端到端跑一个手机任务(开 App → 操作 → 收尾),全程亮屏;② Android 12+ root-Shizuku 设备降级到主屏;③ 有虚拟屏设备回归验证走虚拟屏、行为不变。真机结果回填本文档。

## 风险与缓解

| 风险 | 缓解 |
|---|---|
| 主屏模式占用用户屏幕、造成惊吓 | 降级模式开跑前明确提示「会占用你的屏幕」;不静默接管 |
| 主屏模式与「息屏干活」语义冲突 | 明确边界:主屏模式必须亮屏+解锁,不强求息屏;虚拟屏路径才支持息屏 |
| 改造面大、易回归虚拟屏路径 | 用「屏幕目标」抽象收口,虚拟屏 id 与 `Display.DEFAULT_DISPLAY` 二选一;有虚拟屏时走原逻辑,不碰主屏启动 |
| 「被挪到主屏 / 接管 / PIP / 帧」等语义在主屏不成立 | 单独定义或关闭;不在主屏模式复刻虚拟屏特有的隐藏/回显 |
| 老 Android(10/11)读屏/注入能力差异 | 读屏退回 `getWindows()`,注入沿用 Shizuku shell(Android 5+ 即可);逐项按能力探测 |
