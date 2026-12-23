# 悬浮胶囊扇形入口 实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 点一下胶囊沿边展开一圈扇形入口（状态 / 问这一屏 / 说话 / 打字 / 常用任务 / 隐藏），有急事时点胶囊直接去处理；入口可在设置里换、排序。

**Architecture:** 新增纯逻辑 `CapsuleLauncher`（入口怎么拼、发给谁、存成什么字符串）和 `ArcLayout`（按钮摆在哪），都有单测。`CapsuleController` 多一块浮层窗口 `arcWindow` 画扇形（`CapsuleArc.kt`），点按改走 `CapsuleArcOps.kt`；入口打开的聊天卡片用新字段 `pinned` 指定（有任务在进行时是新对话），不经过 `CapsuleCards.of` 的挑选。双击（`DoubleTap`）拿掉。设置里加一页「点开胶囊后的入口」。

**Tech Stack:** Kotlin、Jetpack Compose、无障碍浮层（`cap/phone/a11y/OverlayHost`）、SharedPreferences（`FeatureFlags`）、JUnit4（`app/src/test` 本地单测）、`app/src/androidTest` 设备用例。

**Spec:** `docs/design/specs/2026-11-29-capsule-arc-launcher-design.md`（原型：`docs/design/prototypes/2026-11-29-capsule-launcher.html`，看 A 扇形）

## Global Constraints

- 不新增权限，不用 `SYSTEM_ALERT_WINDOW`；扇形只用**一块**浮层窗口（`OverlayHost.open`），不是每个按钮一块。
- 双击拿掉：单击马上展开扇形，不等 `ViewConfiguration.getDoubleTapTimeout()`。
- 有急事（`CapsuleKind.needsYou`）或 `HandedOver` 时，点胶囊照现在 `expand()`，不出扇形；扇形开着时变成急事，扇形收起。
- 固定四个默认顺序：问这一屏、说话、打字、常用任务。候选：新对话、语音通话、教 Mika、打开 Mika、某一条常用任务。状态入口和隐藏不能换、不能删。
- 「长按胶囊直接说话」默认开。
- 固定四个发给谁：没有任务在进行（`CapsuleKind.active` 的都不算）时是空闲卡片接着的那个对话（`loadIdle()`）；有任务在进行时开新对话（`CardView.Chat(null, fresh = true)`），不插进那个任务。长按说话不受这条影响，照现在走。
- 扇形几何（dp）：按钮直径 46；入口 ≤5 个时半径 124、跨 150°；6 个时半径 165、跨 160°。第 i 个按钮（0 起，从上到下）角度 `θ = -span/2 + i·span/(n-1)`，圆心是胶囊中心，按钮中心 `x = cx ∓ cos θ·R`（停右边减、停左边加），`y = cy + sin θ·R`。标签在按钮靠屏幕内侧，间距 8。
- 状态入口文案（zh / en）：
  - `看进度 · %1$s` / `See progress · %1$s`（`Running`、`Held`）
  - `看结果 · %1$s · %2$s` / `See result · %1$s · %2$s`（`Done`、`Failed`、`Cancelled`，%2$s 用现有 `capsule_done` / `capsule_failed` / `capsule_stopped`）
  - `看后台网页` / `See background page`（`KeptPage`）
  - `看提醒 · %1$d 条` / `See reminders · %1$d`（`Notice`，用 plurals）
- 入口文案：问这一屏 / Ask about this screen、说话 / Talk、打字 / Type、常用任务（沿用 `recommendations_title`）、隐藏 / Hide、新对话 / New chat、语音通话 / Voice call、教 Mika / Teach Mika、打开 Mika / Open Mika。设置页标题「点开胶囊后的入口」/ `Capsule shortcuts`，开关「长按胶囊直接说话」/ `Hold capsule to talk`，「自动出现」/ `Shows up on its own`。
- 新增字符串放进 `res/values*/strings_capsule_launcher.xml`，13 个语言都要有（照 `strings_capsule.xml` 的做法）；`python3 tools/i18n/translations.py check` 要过。
- 代码注释、提交信息用中文；提交信息格式 `feat(capsule): 问题 → 改法`。分支 `feat/floating-capsule`（已建好）；设计文档、原型和本计划随第一个提交进去。
- 新代码放进 `capsule/`、`capsule/ui/`，不新开顶层包。

## Review Focus

1. 扇形开着时任务变成要你处理（比如要你确认付款）→ 扇形马上收起，胶囊变成橙色提醒，点它直接到那张卡片。（Task 4 测试 `urgentClosesTheArc`）
2. 设置里换上的「某一条常用任务」后来被删了 → 那一格回到这个位置的默认入口，扇形不少一个、不崩。（Task 1 测试 `deletedSavedTaskFallsBackToDefault`）
3. 胶囊停在屏幕最顶或最底，6 个入口 → 每个按钮整个在可摆范围里，不压状态栏、导航栏，相邻两个不重叠。（Task 2 测试 `sixButtonsStayInsideNearTopAndBottom`、`adjacentButtonsDoNotOverlap`）
4. 有任务在跑时点「打字」发出一句，再点胶囊 → 新对话的任务和原来的任务都在；卡片接着刚发的那个对话看回答，原来的任务没被插话。（Task 5 测试 `typingDuringARunStartsANewConversation`）
5. 语音输入设成不用 → 扇形里没有「说话」，换进设置里的入口也不显示，其余入口照常排开、不留空位。（Task 1 测试 `talkIsDroppedWhenVoiceIsOff`）

---

### Task 1: `CapsuleLauncher` 入口列表与存法

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleLauncher.kt`
- Test: `app/src/test/java/com/wangzan101/mika/capsule/CapsuleLauncherTest.kt`

**Interfaces:**
- Produces:
  - `enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenMika, Saved }`
  - `data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)`：`Saved` 时 `taskId` 是常用任务的 id。
  - `sealed interface ArcItem`：`data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem`、`data class Slot(val slot: LaunchSlot, val label: String) : ArcItem`、`data object Hide : ArcItem`。
  - `object CapsuleLauncher`：
    - `val DEFAULT: List<LaunchSlot>`：四个，顺序见 Global Constraints。
    - `fun parse(raw: String?): List<LaunchSlot>`、`fun format(slots: List<LaunchSlot>): String`：存成 `AskScreen,Talk,Type,Saved:<id>`；读不出、不是 4 个、有重复时整份回 `DEFAULT`。
    - `fun opensArc(kind: CapsuleKind): Boolean`：`needsYou` 和 `HandedOver` 为 false，其余 true。
    - `fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean): List<ArcItem>`：状态入口（`Idle` 时没有；`Notice` 时 `count` 取 `view.count`）+ 四格 + `Hide`。某格是 `Saved` 而 `saved` 里没有这个 id → 换成这个位置的 `DEFAULT` 那一格；`Talk`（包括换来的）在 `canTalk` 为 false 时去掉。`Slot.label` 是给人看的字（`Saved` 用任务标题）。
    - `fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat`：有一件 `kind.active` 就是 `CardView.Chat(null, fresh = true)`，否则 `idle`。

- [ ] **Step 1: 写失败的测试**

```kotlin
@Test fun defaultsAreTheFixedFour()          // parse(null) == DEFAULT == [AskScreen, Talk, Type, Favorites]
@Test fun formatRoundTrips()                 // parse(format(listOf(NewChat, Talk, Saved("t1"), OpenMika))) 原样回来
@Test fun brokenStringFallsBackToDefault()   // parse("AskScreen,Talk") / parse("Talk,Talk,Type,Favorites") / parse("x,y,z,w") 都 == DEFAULT
@Test fun urgentDoesNotOpenTheArc()          // opensArc(NeedConfirm/NeedTakeover/NeedAnswer/NeedStep/HandedOver) == false;Running/Done/Notice/KeptPage/Idle == true
@Test fun idleHasNoStatusItem()              // view.kind=Idle → items 是 4 个 Slot + Hide,共 5 个
@Test fun runningAddsStatusOnTop()           // kind=Running, statusTitle="订周六的票" → items[0] == Status(Running, "订周六的票"),共 6 个,最后是 Hide
@Test fun noticeStatusCarriesCount()         // view.kind=Notice, view.count=3 → items[0] == Status(Notice, null, 3)
@Test fun deletedSavedTaskFallsBackToDefault() // slots[2]=Saved("gone"),saved 里没有 → 第 3 格是 Type
@Test fun talkIsDroppedWhenVoiceIsOff()      // canTalk=false → 没有 entry==Talk 的格,Idle 时共 4 个
@Test fun targetIsFreshWhileATaskIsActive()  // runs 有一件 Running → Chat(null, fresh=true);只有 Done → idle 原样
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: 编译失败，`CapsuleLauncher` 未定义。

- [ ] **Step 3: 按上面的 Interfaces 写 `CapsuleLauncher.kt`**

- [ ] **Step 4: 跑测试确认通过**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: PASS

- [ ] **Step 5: 提交**（第一个提交，带上设计文档、原型、本计划）

```bash
git add app/src/main/java/com/wangzan101/mika/capsule/CapsuleLauncher.kt app/src/test/java/com/wangzan101/mika/capsule/CapsuleLauncherTest.kt docs/design/specs/2026-11-29-capsule-arc-launcher-design.md docs/design/plans/2026-11-29-capsule-arc-launcher.md docs/design/prototypes/2026-11-29-capsule-launcher.html
git commit -m "feat(capsule): 点胶囊只能展开一张卡片 → 先定扇形入口怎么拼、发给谁"
```

### Task 2: `ArcLayout` 扇形几何

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/ArcLayout.kt`
- Test: `app/src/test/java/com/wangzan101/mika/capsule/ArcLayoutTest.kt`

**Interfaces:**
- Consumes: `DockSide`（`CapsuleDock.kt`）。
- Produces:
  - `data class ArcSpot(val x: Int, val y: Int)`：按钮中心，像素，屏幕坐标。
  - `object ArcLayout`：
    - `const val BUTTON_DP = 46`
    - `fun radiusDp(n: Int): Int`（≤5 → 124，6 → 165）、`fun spanDeg(n: Int): Int`（≤5 → 150，6 → 160）
    - `fun spots(n: Int, side: DockSide, cx: Int, cy: Int, top: Int, bottom: Int, density: Float): List<ArcSpot>`：按 Global Constraints 的公式算；然后整体上下平移，使最上面按钮的上沿 ≥ `top`、最下面按钮的下沿 ≤ `bottom`（放不下时以 `top` 为准）。`top`/`bottom` 是 `DockArea` 让开系统栏后的上下边。

- [ ] **Step 1: 写失败的测试**（density=3f，屏幕 1080×2400，可摆范围 top=120、bottom=2280，胶囊中心 cx=1000）

```kotlin
@Test fun fiveAndSixUseDifferentRadius()       // radiusDp(5)==124, radiusDp(6)==165, spanDeg(5)==150, spanDeg(6)==160
@Test fun rightSideFansLeftward()              // side=Right, cy=1200 → 所有 spot.x < cx;中间那个最靠左
@Test fun leftSideMirrors()                    // side=Left, cx=80 → 每个 spot.x - cx == -(右边同样输入的 spot.x - 1000)
@Test fun adjacentButtonsDoNotOverlap()        // n=5 和 n=6:相邻两个中心距离 >= 46*3
@Test fun sixButtonsStayInsideNearTopAndBottom() // cy=130 和 cy=2270, n=6:每个 spot.y-69 >= 120 且 spot.y+69 <= 2280
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests '*ArcLayoutTest*'`
Expected: 编译失败。

- [ ] **Step 3: 写 `ArcLayout.kt`**

- [ ] **Step 4: 跑测试确认通过**（同上命令，PASS）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/wangzan101/mika/capsule/ArcLayout.kt app/src/test/java/com/wangzan101/mika/capsule/ArcLayoutTest.kt
git commit -m "feat(capsule): 扇形按钮在屏幕边上会被切掉 → 按边镜像、整体挪进可摆范围"
```

### Task 3: 入口设置的存取

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt`（胶囊那几项旁边，约 384–440 行）

**Interfaces:**
- Consumes: `CapsuleLauncher.parse/format`、`LaunchSlot`（Task 1）。
- Produces（`FeatureFlags` 上）：
  - `fun capsuleSlots(): List<LaunchSlot>`、`fun setCapsuleSlots(slots: List<LaunchSlot>)`、`fun capsuleSlotsChanges(): Flow<List<LaunchSlot>>`，键 `CAPSULE_SLOTS`。
  - `fun capsuleHoldToTalk(): Boolean`（默认 true）、`fun setCapsuleHoldToTalk(on: Boolean)`、`fun capsuleHoldToTalkChanges(): Flow<Boolean>`，键 `CAPSULE_HOLD_TO_TALK`，用现有 `booleanChanges`。
  - 写法照 `capsuleCardScale` 那组：`commit()`、`callbackFlow` + `distinctUntilChanged()`。

- [ ] **Step 1: 照 `capsuleCardScale` / `capsuleHideAtEdge` 的写法加上这两组**（逻辑都在 Task 1 测过，这里不另写单测）

- [ ] **Step 2: 编译**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: 提交**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt
git commit -m "feat(capsule): 扇形入口没处存 → 记下四格的顺序和长按说话开关"
```

### Task 4: 扇形浮层与点按

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleArc.kt`（扇形的 Compose 界面）
- Create: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleArcOps.kt`（开、关、摆窗口）
- Modify: `CapsuleController.kt`（字段、`capsuleWindowVisibility`、类注释里双击那段）、`CapsuleGestures.kt:19-56`（`tapCapsule`、删 `tap`）、`CapsuleRender.kt`（`openWindows`、`hide`、`render`）。胶囊上读屏的「发送屏幕」自定义操作（`onSendScreen`）不是双击，留着。
- Delete: `app/src/main/java/com/wangzan101/mika/capsule/DoubleTap.kt`，以及 `ScreenSendTest.kt` 里测 `DoubleTap` 的用例
- Test: `app/src/test/java/com/wangzan101/mika/capsule/CapsuleWindowVisibilityTest.kt`、`CapsuleLauncherTest.kt`（加 `urgentClosesTheArc`）
- Test（设备）: `app/src/androidTest/java/com/wangzan101/mika/capsule/CapsuleArcTest.kt`

**Interfaces:**
- Consumes: `CapsuleLauncher.items/opensArc`（Task 1）、`ArcLayout.spots`（Task 2）、`flags.capsuleSlots()`（Task 3）、`MikaApp.recommendedTasks.tasks`。
- Produces（`CapsuleController` 上）：
  - `internal var arcWindow: OverlayWindow?`、`internal var arcOpen by mutableStateOf(false)`、`internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())`、`internal var arcPage by mutableStateOf(ArcPage.Fan)`，`enum class ArcPage { Fan, Saved }`（`Saved` 给 Task 5 的常用任务列表）。
  - `internal fun CapsuleController.openArc()`、`internal fun CapsuleController.closeArc()`、`internal fun CapsuleController.onArcItem(item: ArcItem)`（本任务里只接 `Status` → `closeArc(); expand()` 和 `Hide` → `closeArc(); actions.hideCapsule()`；其余在 Task 5 接）。
  - 在 `CapsuleLauncher` 里加 `fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)`（纯逻辑，`render` 里用）。
  - `capsuleWindowVisibility(expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean)`：`arcOpen` 时胶囊窗口不可见。
  - `@Composable internal fun CapsuleController.ArcOverlay()`：按 `arcItems` 画按钮和标签，位置来自 `ArcLayout.spots` 减去窗口左上角；状态入口用主题色底（办好了用绿色底），「问这一屏」实心主题色，隐藏最淡；按钮以外的地方点一下 → `closeArc()`；读屏下每个按钮 `Role.Button`、标签全文作 `contentDescription`，按列表顺序遍历；`MikaTheme.reduceMotion` 时不放展开动效。

- [ ] **Step 1: 写失败的测试**

```kotlin
// CapsuleWindowVisibilityTest
@Test fun capsuleHidesWhileArcIsOpen()   // capsuleWindowVisibility(false, false, false, arcOpen=true).capsule == false
// CapsuleLauncherTest
@Test fun urgentClosesTheArc()           // closesOnChange(true, NeedConfirm) == true;closesOnChange(true, Running) == false;closesOnChange(false, NeedConfirm) == false
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleWindowVisibilityTest*' --tests '*CapsuleLauncherTest*'`
Expected: 编译失败。

- [ ] **Step 3: 改 `capsuleWindowVisibility`、加 `closesOnChange`，跑测试到 PASS**

- [ ] **Step 4: 接扇形窗口**
  - `openWindows`：在卡片窗口之后加 `arcWindow = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), ::closeArc) { ArcOverlay() }`；加不上时和卡片窗口一样整组放弃。平时 `setVisible(false)`。`hide()`、服务换了（`render` 开头）时一起拆掉、`arcOpen = false`。
  - `openArc()`：读 `loadIdle()` 不需要；用 `model.cardRuns()` 里胶囊此刻说的那件（`view.runKey` 对上的）的 `run.goal` 一行化作 `statusTitle`，拼 `arcItems`；按 `ArcLayout.spots` 的外接框（加标签宽度留在内侧，标签宽度量不到时先按 160dp 留）摆窗口，`setVisible(true)`，`arcOpen = true`，`syncWindowVisibility()`。
  - `closeArc()`：`arcOpen = false`、`arcPage = ArcPage.Fan`、窗口 `setVisible(false)`、`syncWindowVisibility()`。
  - `render`：`if (CapsuleLauncher.closesOnChange(arcOpen, shown.kind)) closeArc()`；扇形开着时 `arcItems` 按新状态重拼（比如进度变了、办完了）。
  - `tapCapsule`：提示条那段不动；接着 `resetTaps()`，`arcOpen` → `closeArc()`；否则 `opensArc(v.kind)` → `openArc()`，不然 `expand()`。删 `tap(touch)`、`taps`、`tapJob`、`Touch`、`capsuleTouch`（`resetTaps()` 留着改成只清长按相关的待定状态，或整个删掉并改掉调用处，按读代码时哪样改动少定）。
  - 删 `DoubleTap.kt` 和它的测试用例；类注释里讲双击的那段改成讲扇形。

- [ ] **Step 5: 设备用例 `CapsuleArcTest`**（照 `CapsuleContentTest` 的写法，直接渲染 `ArcOverlay` 的内容部分）

```kotlin
@Test fun idleShowsFiveButtonsInOrder()     // 读屏节点依次是 问这一屏、说话、打字、常用任务、隐藏
@Test fun tappingBlankSpaceCloses()         // 点两个按钮之间的空白 → onClose 被调一次,没有按钮回调
@Test fun statusLabelIsReadInFull()         // Running + "订周六的票" → 有一个节点 contentDescription == "看进度 · 订周六的票"
```

- [ ] **Step 6: 跑本地单测和编译设备用例**

Run: `./gradlew :app:testDebugUnitTest --tests '*Capsule*' :app:assembleDebugAndroidTest`
Expected: PASS，BUILD SUCCESSFUL

- [ ] **Step 7: 提交**

```bash
git add -A app/src/main/java/com/wangzan101/mika/capsule app/src/test/java/com/wangzan101/mika/capsule app/src/androidTest/java/com/wangzan101/mika/capsule
git commit -m "feat(capsule): 点胶囊要等双击时限再展开一张卡片 → 单击马上沿边展开扇形，急事照旧直达"
```

### Task 5: 每个入口点了去哪

**Files:**
- Modify: `CapsuleArcOps.kt`（`onArcItem` 其余分支）、`CapsuleArc.kt`（`ArcPage.Saved` 的常用任务列表）、`CapsuleController.kt`（字段 `pinned`）、`CapsuleRender.kt:38`（`card = …`）、`CapsuleRender.kt` `resetCard`、`CapsuleInputOps.kt`（`previewScreen`、`submit`）、`CapsuleTalkOps.kt`（`sendSpoken`）
- Test: `app/src/test/java/com/wangzan101/mika/capsule/CapsuleLauncherTest.kt`

**Interfaces:**
- Consumes: `CapsuleLauncher.target`（Task 1）、`arcPage`/`closeArc`（Task 4）、`MikaApp.recommendedTasks.tasks`、`actions.voiceChat/teach/hideCapsule`、`open(null)`。
- Produces:
  - `internal var pinned: CardView.Chat?`：入口指定的聊天卡片。`render` 里 `card = if (expanded) pinned ?: CapsuleCards.of(...) else null`；`resetCard()` 清掉；`startIn` 之后清掉（卡片接着 `follow` 看回答）。
  - 在 `CapsuleLauncher` 里加 `fun savedAction(task: RecommendedTask): SavedAction`，`enum class SavedAction { Send, Fill }`：`fillIn` 为 true 是 `Fill`。
  - `internal var talkInto: CardView.Chat?`：从扇形「说话」开始的这一段说完发去哪；长按说话时为 null。
  - `internal fun CapsuleController.previewScreen(into: CardView.Chat? = null)`、`internal fun CapsuleController.sendSpoken(text: String, into: CardView.Chat? = null)`：给了 `into` 时用它，不再 `CapsuleCards.of` 挑。
  - `internal suspend fun CapsuleController.launchTarget(): CardView.Chat = CapsuleLauncher.target(model.cardRuns(), loadIdle())`

- [ ] **Step 1: 写失败的测试**

```kotlin
@Test fun savedTaskWithoutBlanksIsSentStraightAway()  // savedAction(RecommendedTask("t","查快递","查快递", fillIn=false)) == Send
@Test fun savedTaskWithBlanksOpensTheCardToFill()      // fillIn=true → Fill
@Test fun typingDuringARunStartsANewConversation()     // target(runs=[Running 在 c1], idle=Chat("c1", current=true)) 的 target 属性 == null(新开一个);runs 为空时 == "c1"
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: 编译失败。

- [ ] **Step 3: 加 `savedAction`，跑到 PASS**

- [ ] **Step 4: 接 `onArcItem` 其余分支**（都先 `closeArc()`，在 `scope.launch` 里 `val t = launchTarget()`）
  - `AskScreen` → `previewScreen(into = t)`（截屏前浮层藏起来的逻辑不变；`previewScreen` 里 `open()` 前设 `pinned = t`）。
  - `Talk` → 设 `talkInto = t`，`beginTalk(byTouch = false)`；`spoken` 里 `sendSpoken(text, into = talkInto)` 后清掉。长按说话不设 `talkInto`，照旧。
  - `Type` → `pinned = t; open(); refresh(); openInput()`。
  - `NewChat` → 同 `Type`，但 `pinned = CardView.Chat(null, fresh = true)`。
  - `Favorites` → `arcPage = ArcPage.Saved`（不关扇形窗口，原位换成列表：每行任务标题，右边写「直接发」或「先填再发」；没有常用任务时一行「还没有常用任务」和去设置的入口 → `open(null)` 进 Mika）。点一行：`Send` → `submit(t, CardInputKind.Start, task.prompt, t.target)`，`showNote(CapsuleVoice.sent(CardInputKind.Start, task.title), …)`；`Fill` → `pinned = t; open(); inputUi = inputUi.copy(draft = task.prompt); refresh(); openInput()`。
  - `Saved`（设置里换上的那一条）→ 同上面点一行。
  - `VoiceCall` → `actions.voiceChat()`；`Teach` → `actions.teach()`；`OpenMika` → `open(null)`。
  - `submit` 里 `CardInputKind.Start` 分支 `startIn` 之后 `pinned = null`。

- [ ] **Step 5: 编译 + 本地单测**

Run: `./gradlew :app:testDebugUnitTest --tests '*Capsule*' :app:assembleDebug`
Expected: PASS，BUILD SUCCESSFUL

- [ ] **Step 6: 提交**

```bash
git add -A app/src/main/java/com/wangzan101/mika/capsule app/src/test/java/com/wangzan101/mika/capsule
git commit -m "feat(capsule): 扇形入口点了没反应 → 问这一屏、说话、打字、常用任务接上，任务在跑时另开新对话"
```

### Task 6: 长按说话开关与设置页「点开胶囊后的入口」

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/capsule/ui/CapsuleEntriesScreen.kt`
- Create: `app/src/main/res/values*/strings_capsule_launcher.xml`（13 个语言）
- Modify: `CapsuleLayout.kt` `applyDrag()`（长按只在 `canTalk() && flags.capsuleHoldToTalk()` 时挂）、`CapsuleController.start()`（收 `capsuleHoldToTalkChanges()` → `applyDrag()`；收 `capsuleSlotsChanges()` → 扇形开着时重拼）
- Modify: `capsule/ui/CapsuleSettingsScreen.kt`（加一行进新页）、`settings/ui/SettingsScreen.kt`（`SettingsPage.CapsuleEntries`）、`settings/ui/SettingsSearchIndex.kt`、`settings/ui/SettingsFocusKey.kt`
- Test（设备）: `app/src/androidTest/java/com/wangzan101/mika/capsule/CapsuleEntriesScreenTest.kt`

**Interfaces:**
- Consumes: `flags.capsuleSlots/setCapsuleSlots/capsuleHoldToTalk/setCapsuleHoldToTalk`（Task 3）、`LaunchEntry`（Task 1）、`MikaApp.recommendedTasks.tasks`。
- Produces: `@Composable fun CapsuleEntriesScreen(onBack: () -> Unit)`：
  - 上面一组「自动出现」：状态入口、隐藏，灰字说明，不能点。
  - 中间一组固定四格：每行图标 + 名字 + 拖动把手；长按把手上下拖改顺序（读屏下每行有「上移」「下移」两个自定义操作）；点一行弹出候选（新对话、语音通话、教 Mika、打开 Mika、每条常用任务、以及四个默认入口里不在当前四格的），选了就换掉这一格；已在别格的不列出。
  - 下面一行开关「长按胶囊直接说话」。
  - 改动当场 `setCapsuleSlots` 存下。

- [ ] **Step 1: 写设备用例**

```kotlin
@Test fun showsFixedFourInSavedOrder()   // 预置 slots=[Type, AskScreen, Talk, Favorites] → 四行依次是 打字、问这一屏、说话、常用任务
@Test fun swappingASlotSavesIt()         // 点「打字」→ 选「新对话」→ flags.capsuleSlots()[0] == LaunchSlot(NewChat)
@Test fun moveDownActionReorders()       // 读屏自定义操作「下移」作用在第一行 → slots 前两格互换
@Test fun holdToTalkSwitchSaves()        // 点开关 → flags.capsuleHoldToTalk() == false
```

- [ ] **Step 2: 写 `CapsuleEntriesScreen` 和字符串，接进设置**

- [ ] **Step 3: 编译设备用例、跑翻译检查**

Run: `./gradlew :app:assembleDebugAndroidTest && python3 tools/i18n/translations.py check`
Expected: BUILD SUCCESSFUL；翻译检查无缺项。

- [ ] **Step 4: 提交**

```bash
git add -A app/src/main/java/com/wangzan101/mika/capsule app/src/main/java/com/wangzan101/mika/settings app/src/main/res app/src/androidTest/java/com/wangzan101/mika/capsule
git commit -m "feat(capsule): 扇形入口没法换 → 设置里加「点开胶囊后的入口」，长按说话可关"
```

### Task 7: 文档与整体验证

**Files:**
- Modify: `docs/features.md`、`docs/features.en.md`（胶囊那段改成扇形入口）、`docs/dev/capsule-controls.md`（双击那句删掉，加扇形和入口设置）

- [ ] **Step 1: 更新三份文档**

- [ ] **Step 2: 全量本地验证**

Run:
```bash
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
python3 tools/i18n/translations.py check
```
Expected: 全部 PASS / BUILD SUCCESSFUL。

- [ ] **Step 3: 真机验收**（连得上手机时做，做不了就在交付时写明没做）
  - 胶囊停右边、左边，各在屏幕顶、中、底：5 个和 6 个入口都完整在屏内、不重叠。
  - 深色、浅色；系统「移除动画」打开时直接出现。
  - TalkBack：按从上到下的顺序读，状态入口读出任务名。
  - 每个入口点进去对；点扇形空白处收起，下面的 App 没被点到。
  - 有任务在跑时点「打字」发一句：多出一个新对话，原任务没被插话。
  - 扇形开着时触发一次要你确认：扇形收起、胶囊变橙，点它直达确认卡片。
  - 隐藏后从快捷设置磁贴、设置页都能找回。

- [ ] **Step 4: 提交**

```bash
git add docs/features.md docs/features.en.md docs/dev/capsule-controls.md
git commit -m "docs(capsule): 文档还写着双击和展开卡片 → 改成扇形入口和入口设置"
```
