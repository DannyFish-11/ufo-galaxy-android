# 任务：多段引用并批注（annotated quote）

> **实施依据**：`openspec/changes/feat-annotated-quote/design.md`（D1–D6），本计划逐条对应。
> **分支**：以 #1436（左滑引用）的 head 为起点（`refs/pull/1436/head`），新建特性分支；#1436 不单独合并，与本特性一起做完、一起测。独立 worktree，不动 main。
> **执行方式**：TDD，先写失败测试再实现；每个任务独立可测、独立提交；中文提交信息。

## 全局约定

- 纯文本存储：新格式原样存 `Turn.userText`，不加字段、不动历史与提示词缓存（D6 反目标）。
- 向后兼容：旧单条引用格式（无编号）照常解析与显示；新编号格式只在「多段」或「有批注」时出现（D2）。
- 引文累计上限 `MAX_CHARS = 1000`；单段引文 ≤ 500 字、单条批注 ≤ 200 字（D2，实现时可调）。
- 测试命令：core `./gradlew :core:test`；app `./gradlew :app:testDebugUnitTest`。
- 中文提交信息，每个任务单独 commit。

## Review Focus（spec 没说、但最容易咬到人的输入，每条由归属任务的测试钉住）

1. **旧格式别解析坏**：历史消息里的单条引用（无编号）必须照旧显示、剥离（任务 1、4 测试）。
2. **空批注不留空行**：`note` 为空的条目，compose 不得输出 `批注：` 行，否则 compose→parse 往返对不上（任务 1 测试）。
3. **引文带换行/编号**：多行引文、引文首行以「1. 」开头时，parse 不得误判成新条目（任务 1 测试）。
4. **选区为空/读不到**：选中内容为空或读不到时，不得往列表追加空条目（任务 5 测试）。
5. **空列表不发送**：列表为空且无自由文本、无附件时，发送照旧返回 false（任务 2 测试）。

---

### Task 0：Spike——确认系统选区可捕获选中文字（不 TDD，产出决策）

**Files:** 临时分支试，不落正式提交；结论写回 design.md 的 D4。

- [ ] 在「选择文字」模式（`MessageArea` 的 `SelectionContainer`）外提供 `LocalTextToolbar`，加一个「引用」动作，从工具栏状态读 `TextRange`，用 `MessageTarget.text` 切片出选中文字，`Log` 打出来。
- [ ] 真机验证：选中一段文字 → 点「引用」→ 日志是选中的那一段（不是全文）。
- [ ] 结论二选一，写回 design D4：可行 → 后续用自定义选区工具栏；不可行（拿不到 `TextRange`）→ 改用「选择文字模式下选区旁浮动『引用这段』按钮」，读 `SelectionRegistrar` 的选区。

### Task 1：core 多段类型 + compose/parseQuotes（纯 Kotlin，TDD）

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/QuoteMessage.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/agent/QuoteMessageTest.kt`

**Interfaces:**
- Consumes: 现有 `From`、`MAX_CHARS`、`clip`。
- Produces:
  - `data class AnnotatedQuote(val text: String, val note: String = "")`
  - `data class Quotes(val from: From, val items: List<AnnotatedQuote>)`
  - `fun compose(quotes: Quotes, words: String, max: Int = MAX_CHARS): String`
  - `data class ParsedQuotes(val quotes: Quotes?, val words: String)`
  - `fun parseQuotes(text: String): ParsedQuotes`
- 格式（编号块，仅当「多段」或「有批注」；单段无批注走旧单条格式）：
  ```
  > [Quoting your earlier reply]
  > 1. 明天上午有小雨……
  >    批注：这里的“明天”指哪天？
  > 2. 建议带伞，午后转晴。
  >
  那要带伞吗
  ```
  标记：条目行 `> N. `；多行引文的续行 `> ` + 3 空格 + 文本；批注行 `> ` + 3 空格 + `批注：`（空批注整行省略）。

- [ ] **1.1 写失败测试**（`QuoteMessageTest` 追加）：单条无批注的 `compose(Quotes(Mika,[AnnotatedQuote("明天…")]), words)` 与旧 `compose(Quote(Mika,"明天…"), words)` 字节相等；多条 round-trip `parseQuotes(compose(q, words))` 还原 `q` 与 `words`；空批注不产生 `批注：` 行；多行引文/首行以 `1. ` 开头的条目 round-trip 不串行；累计超 1000 字按 `clip` 截断；`parseQuotes` 读旧单条格式 → `Quotes(from,[AnnotatedQuote(text)])`；`parseQuotes("查天气")` → `quotes==null, words=="查天气"`。
- [ ] **1.2 跑测试确认失败**。Run：`./gradlew :core:test --tests "*QuoteMessageTest"`，期望 FAIL（类型不存在）。
- [ ] **1.3 实现** `AnnotatedQuote`/`Quotes`/`compose`/`parseQuotes` 于 `QuoteMessage.kt`；旧 `Quote`/`compose(Quote,…)`/`parse` 原样保留（旧消费者不动）。
- [ ] **1.4 跑测试确认通过**。
- [ ] **1.5 提交**：`feat(quote): 多段引用与批注的消息类型、组合与解析`

### Task 2：状态迁移 ChatUi.quote → Quotes? 与发送（app，TDD）

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatUiState.kt`（`:266`、`:274`、`:282`、`:287`、`:330`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatSendOps.kt`（`quote`/`clearQuote`/`send` 及编辑路径里所有 `quote`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatViewModel.kt`（`:518`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatComposer.kt`、`ChatScreen.kt`、`ChatDraftOps.kt`（所有 `quote` 引用，`rg "\.quote\b"` 定位）
- Test: `app/src/test/java/com/wangzan101/mika/chat/ui/` 下 `ChatSendOps` 相关测试（若已有则追加）

**Interfaces:**
- `ChatUi.quote`、`ComposerDraft.quote` 类型改为 `Quotes?`（`applyTo`/`draft()`/`rebuildForConversation` 跟着改）。
- `ChatSendOps` 改为对列表操作：
  - `fun quote(from: From, text: String)` → 追加 `AnnotatedQuote(text)` 到现有列表（沿用旧签名，左滑/长按「引用」都走它）；空文本不追加。
  - `fun addAnnotated(from: From, text: String, note: String = "")` → 追加带批注条目（选区入口用）。
  - `fun removeQuote(index: Int)`、`fun updateNote(index: Int, note: String)`、`fun clearQuote()`（清空列表）。
- 发送：`send` 里 `QuoteMessage.compose(ui.quote, words)` 改为 `compose(ui.quotes, words)`；`ui.quote != null` 判断改为「列表非空」。
- 编辑路径（`parts.quote`，来自 `ChatBranch`）：v1 把多段引用在编辑时**压平为组合后的文本**（保留内容、丢结构），不新增编辑多段的 UI。

- [ ] **2.1 写失败测试**：`ChatSendOps` 单测——追加/删除/改批注/清空；空文本不追加；空列表且无输入发送返回 false；发送后 `userText` 等于 `compose(quotes, words)` 的编号文本。
- [ ] **2.2 跑测试确认失败**。Run：`./gradlew :app:testDebugUnitTest --tests "*ChatSendOps*"`，期望 FAIL。
- [ ] **2.3 实现** 上述类型与函数，`rg "\.quote\b"` 逐个改引用，确保 app 编译通过。
- [ ] **2.4 跑测试确认通过**。
- [ ] **2.5 提交**：`feat(quote): 引用状态从单条扩成待发列表并接入发送`

### Task 3：输入区列表 UI（QuoteChip → QuoteList，app）

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/MessageMenu.kt`（`QuoteChip` `:187`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatComposer.kt`（渲染 `QuoteChip` 处）

**Interfaces:**
- `@Composable fun QuoteList(quotes: Quotes, onRemove: (Int) -> Unit, onNote: (Int, String) -> Unit, modifier: Modifier = Modifier)`
- 每条：左侧竖线 + 引文摘要（`maxLines = 2`）+ 单行批注输入框（`TextField`）+ 删除 ✕；单条且无批注时视觉退化为现有 `QuoteChip`（复用其布局）。
- 测试 tag：列表 `quote-list`、每条 `quote-item-$index`、批注框 `quote-note-$index`、删除 `quote-remove-$index`。

- [ ] **3.1 写失败测试**（若 repo 有 chat UI 单测/真机测试目录则加，否则用 `testTag` 的真机测试）：渲染 2 条 → 两个 `quote-item`；点删除 → 回调 `onRemove(0)`。
- [ ] **3.2 跑测试确认失败**。
- [ ] **3.3 实现** `QuoteList`，替换 `ChatComposer` 里的 `QuoteChip` 调用。
- [ ] **3.4 跑测试确认通过**。
- [ ] **3.5 提交**：`feat(quote): 输入区待发引用列表（片段 + 批注 + 删除）`

### Task 4：发送侧显示（SentQuote 渲染多段，app）

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/MessageMenu.kt`（`SentQuote` `:214`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatTurn.kt`（`:242`，`parse` → `parseQuotes`）

**Interfaces:**
- `@Composable fun SentQuote(quotes: Quotes, maxWidth: Dp)`：气泡上方淡色块，逐条渲染「引文（`maxLines=2`）+ 批注（有则一行小字）」；单条无批注时视觉与现在一致。
- `ChatTurn` 用 `QuoteMessage.parseQuotes(…).quotes` 取列表传给 `SentQuote`。

- [ ] **4.1 写失败测试**：单条无批注的多段消息显示同现状；两条带批注显示两个块。
- [ ] **4.2 跑测试确认失败**。
- [ ] **4.3 实现** `SentQuote(quotes)` 并改 `ChatTurn`。
- [ ] **4.4 跑测试确认通过**。
- [ ] **4.5 提交**：`feat(quote): 气泡上方渲染多段引用与批注`

### Task 5：选区入口（自定义选区工具栏 + 引用并批注，app）

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/MessageMenu.kt`（选择文字模式提供 `LocalTextToolbar`）
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatScreen.kt`（动作回调到 `vm.addAnnotated`）

**Interfaces:**
- 按 Task 0 结论：自定义 `TextToolbar`（或浮动按钮）加「引用并批注」动作；动作从 `TextRange` + `MessageTarget.text` 切片得到选中文字，调 `addAnnotated(from, 选中文字, note = "")` 追加后退出选择模式。
- 选中文字 trim 后为空 → 不追加（Review Focus 4）。

- [ ] **5.1 写失败测试**：选中文字 → 触发动作 → 列表多一条、内容等于选中片段；选中空 → 列表不变。
- [ ] **5.2 跑测试确认失败**。
- [ ] **5.3 实现** 入口与切片逻辑。
- [ ] **5.4 跑测试确认通过**（真机验证选中一段 → 「引用并批注」→ 列表出现该段）。
- [ ] **5.5 提交**：`feat(quote): 选择文字后引用并批注进待发列表`

### Task 6：文档与收尾

**Files:**
- Modify: `docs/dev/ui.md`（引用一节，补「选文字引用并批注、多段一次发出」）
- 检查 `docs/features.md`/`features.en.md` 是否要补一句（与现有引用措辞一致）

- [ ] **6.1 更新 `docs/dev/ui.md`** 引用段，按现状写：左滑/长按引整条，选文字「引用并批注」引部分、多段攒在输入框上方一次发出。
- [ ] **6.2 全量测试**：`./gradlew :core:test :app:testDebugUnitTest`，期望全绿。
- [ ] **6.3 提交**：`docs(dev): 引用改为多段并可批注`
