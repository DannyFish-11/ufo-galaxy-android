# 设计：多段引用并批注（annotated quote）

## Context

现状：

- 「引用」只能引整条消息：`ChatUi.quote: QuoteMessage.Quote?`（单条），左滑/长按菜单触发，输入框上方挂一条小条，随下一句话发出。
- 格式（`QuoteMessage.compose`）：`> [Quoting your earlier reply]` + 每行 `> ` 的引文 + 空行 + 用户的话，最多 1000 字，**原样存进 userText**（不加字段、不碰缓存）。
- 「选择文字」已有：长按 → 选择文字 → 系统选区（`SelectionContainer`），选完只能复制。

本设计把「选择文字」和「引用」接起来，并把「单条引用」扩成「多段 + 批注」，守住「纯文本、不加字段、不动缓存」这条。

## 决策

### D1 数据模型（core）

```kotlin
// QuoteMessage.kt 内
data class AnnotatedQuote(val text: String, val note: String = "")   // note 空 = 纯引用
data class Quotes(val from: From, val items: List<AnnotatedQuote>)
```

- 所有片段来自同一条消息，`from` 共享（Mika / You）。
- 旧类型 `Quote(from, text)` 保留，仅用于旧格式解析兼容；新写入统一走 `Quotes`（单条 = `Quotes(from, [AnnotatedQuote(text)])`）。

### D2 消息格式（编号块，向后兼容）

```
> [Quoting your earlier reply]
> 1. 明天上午有小雨……
>    批注：这里的“明天”指哪天？
> 2. 建议带伞，午后转晴。
>    批注：
> 3. 阵风五级，注意收衣服。

（用户补充的自由文本）
```

规则：

- 表头不变（沿用 `From.header`，模型靠它识别「下面是引文 + 批注」）。
- 每段一行 `> N. ` 开头接引文；引文内含换行时，续行仍以 `> ` 前缀（与现有单段一致）。
- 批注单独一行 `>    批注：…`，**批注为空则整行省略**（例中第 2 段留空 → 不写批注行）。
- 结尾空一行后接用户自由文本（同现有 `compose` 的 quote + words 结构）。
- 引文总量沿用 `MAX_CHARS = 1000`，clip 逻辑复用，按累计长度截断；单段引文 ≤ 500 字、单条批注 ≤ 200 字（实现时可调）。

精确标记（`1.`、`批注：`）由单测钉死：`compose → parse → 原对象` 往返一致。`parse` 须同时：

- 兼容旧单段格式（无编号 → 视为一条无批注的引用）；
- 拆出「用户自由文本」时把编号和批注行一并剥掉，标题/纯文本派生照旧干净。

### D3 状态与发送（app）

- `ChatUi.quote` 类型从 `Quote?` 改为 `Quotes?`（待发列表），随会话草稿保留（同现在）。
- 追加 / 删除 / 改批注三个动作，落 `ChatSendOps`（现有 `quote()` 的职责扩展）。
- 发送时 `QuoteMessage.compose(quotes, words)` 拼成一条，存 `Turn.userText`；新任务 / 插话 / 回答的发送路径不变。
- 列表为空且无输入 → 不发送（同现在「只有引用没写话时不发」）。

### D4 选区入口（自定义选区工具栏）

- 「选择文字」模式下（`selecting == key`），为消息提供 `LocalTextToolbar`，在系统选区工具栏里加一个「引用并批注」动作（保留复制 / 全选）。
- 动作读取：消息的 `from` 与全文 `text` 已由 `MessageTarget` 持有；选中范围由工具栏状态里的 `TextRange` 得到 → 切片得到选中文字 → `AnnotatedQuote(选中文字, note = "")` 追加进列表 → 退出选择模式。
- **入口（已由 spike 定）**：不用自定义选区工具栏——Compose 1.7.6 的 `TextToolbar.showMenu` 只给 `Rect` 和复制/粘贴等回调，不给选中范围。改为：在「选择文字」模式下，读 `LocalSelectionRegistrar.current.subselections` + `Selection.toTextRange()` 得到选中范围，用 `MessageTarget.text` 切片出选中文字，选区旁浮动一个「引用并批注」按钮，点按追加进列表并退出选择模式。

### D5 输入区 UI

- 输入框上方：待发列表（每条：片段摘要最多 2 行 + 批注输入框 + ✕）；下方照旧输入自由文本。
- 单条且无批注时，视觉退化成现在的「一条小条」（左蓝线 + ✕），不新增第二套 UI。
- 批注输入框为单行，超长滚动；条目过多时列表可滚动。

### D6 非目标 / 反目标

- 非目标（v1）：跨多条消息选段；拖拽排序；编辑引文原文；带图 / 附件引用；批注富文本。
- 反目标：不加存储字段、不动历史与提示词缓存；不破坏旧对话里已存的单条引用文本的显示与解析；不新增与现有单条引用并行的第二套引用 UI。

## 与既有 PR 的关系

#1436（左滑整条引用）与本特性是**同一个功能**，不再单独立项：它的左滑手势就是本特性「引用整条」的快捷入口，其代码基础（`MessageMenuHost` 持有 `quote` 回调、`QuoteSwipe` 手势）直接作为本特性的地基采用。实施时以 #1436 的分支为起点（或把它的改动并入本特性分支），**不再单独合并 #1436**，把它当成本特性的一部分一起做完、一起测。

## 待实现者定

- 单段引文 / 批注的具体长度上限（上文给了初值）；
- 列表条目过多时的折叠策略；
- D4 spike 确认后，选区工具栏的具体实现路径与落库范围。
