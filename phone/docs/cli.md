# 电脑端 CLI 与 Agent Skill

简体中文 | [English](cli.en.md)

> 从电脑使用 Mika，先看[从电脑使用 Mika](computer.md)：怎么在 CLI + Skill 和 MCP 之间选、怎么连。

CLI 调用手机上的普通 HTTP 任务 API,直接开任务、查状态;这套接口目前冻结(不加新功能)。MCP 不走这条路:经 MCP 是像用户一样跟 Mika 说话,话交给对话的前台,见[电脑连接(MCP)](mcp.md)。CLI 不需要 MCP SDK、握手、工具发现或 MCP 客户端配置。Skill 告诉电脑 Agent 怎样使用 CLI、处理追问和报告真实结果;手机上的 Mika 仍负责规划和执行。

```mermaid
flowchart LR
    Skill["电脑 Agent + Skill"] --> CLI["Mika CLI"]
    Shell["用户 / Shell 脚本"] --> CLI
    subgraph Phone["Android 手机 · 同一监听与鉴权"]
        API["RemoteTaskApi · /api/v1"]
        Shared["RemoteTaskService · 共用任务用例"]
        Hub["RemoteTaskHub · 同一任务索引"]
        Engine["TaskService / TaskRun / AgentLoop"]
        API --> Shared
        Shared --> Hub --> Engine
    end
    CLI -->|"HTTP，可经 ADB 转发"| API
```

## 安装与维护

安装、升级、回退和卸载见 [CLI / Skill 安装指南](computer-install.md)。CLI 与 MCP 通常二选一。手机需要 task API v1,官方 APK 从 v0.1.23 起提供。

只装 Skill 时,下面的 `mika` 代表 `python3 <技能目录>/mika/scripts/mika_cli.py`（Windows 用 `py -3`）。

## 连接手机

ADB 模式需要 Android platform-tools。数据线或已经配对并连接的无线 ADB 都可以；无线 ADB 需要这台电脑与手机完成配对、连接，并在 `adb devices` 中显示为 `device`。Mika 在手机内为启动助手完成的配对，不等于电脑已配对；它们也不同于下面的直接局域网访问。

```bash
mika devices --json
mika connect --device SERIAL --json
mika doctor --device SERIAL --json
```

只有一个在线设备时可省略 `--device`;也支持已有的 ANDROID_SERIAL 环境变量。多设备不猜目标,连接失败也不切换到另一台手机。`connect` 调用 Mika 写到手机上的官方启动脚本,打开电脑连接并启动所需助手;此动作不提交业务任务。其余命令只读取当前连接。

每次调用重新读取当前令牌、端口和开机编号,申请自己的 `adb forward tcp:0` 临时端口,完成后只删除该转发。令牌只保存在进程内存中,启动脚本的原始输出不转发到终端。CLI 退出不关闭手机服务,也不停止正在执行的任务。

同一台手机并排装了调试版时，可以用 `mika connect --package com.ufo.galaxy.phone.dev` 连接。它是连接选项，每个走 ADB 的子命令都接受，后续命令继续指定同一个包名即可。省略 `--package` 时连接 `com.ufo.galaxy.phone`。如果两个版本都开启电脑连接，请为它们设置不同的监听端口。`--package` 用于 ADB 连接，不能与 `--url` 同用。

CLI 会处理端口转发，无需照 MCP 步骤手工转发固定端口。拔插后先让同一台手机重新出现在 ADB 中；手机重启或电脑连接开关被关闭后，再运行 `connect`。

电脑上另有程序占着默认的 ADB 服务器端口(通常是 5037)、和米卡用的 ADB 冲突时,可以给米卡单独指定一个服务器端口:

```bash
mika --adb-server-port 5038 devices --json
mika --adb-server-port 5038 connect --device SERIAL --json
```

它和 `--device` 一样是连接选项,每个子命令都接受。这是电脑上 ADB 服务器的端口,与手机上 Mika 的监听端口无关,也不能与 `--url` 同用。不指定时沿用 adb 自己的选择(包括 `ANDROID_ADB_SERVER_PORT` 环境变量)。换了服务器端口后,无线 ADB 设备要在这个服务器上重新 `adb -P 5038 connect`。有的手机拔插 USB 时会重启 `adbd`,由 USB 启动的手机助手会随之退出;在 Mika 里完成无线调试配对后,手机端会自己重新拉起助手。

也可以使用手机设置里显式开启的局域网/私有网络连接:

```bash
mika --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

令牌文件只包含访问令牌,由用户按私有文件保存。URL 使用服务器根地址或 `/api/v1`,不要填 `/mcp`;不允许 URL 内嵌凭据。CLI 不跟随 HTTP 重定向、不使用环境中的 HTTP 代理。服务器沿用私有网络限制;局域网 HTTP 的链路本身不加密,可使用 ADB 或可信私有组网。

## 经 ADB 只读读屏

```bash
mika screen --device SERIAL --json
# 并排安装的调试版
mika screen --device SERIAL --package com.ufo.galaxy.phone.dev --json
```

`screen` 经已授权的 ADB 以 shell 身份运行 Mika APK 里的读屏入口,读出各显示屏(包括 Mika 的虚拟屏)上可访问的窗口和控件树,每个窗口带 `display_id`。它用安卓公开的 `UiAutomation` 能力连接,并带 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`,读屏期间 Mika 的无障碍服务照常运行;系统自带的 `adb shell uiautomator dump` 用的是会压制其他无障碍服务的连接,会让 Mika 暂时断开,所以不要用它代替。系统给不出这种连接时直接报错,不退回会压制的方式。

只读:不点击、不输入、不改设置,也不需要手机上的任务服务。密码框(及其子控件)不输出文字和描述,只标 `password: true`;单次最多 2500 个控件、60 层,每段文字最多 1000 个字符,整次输出约 100 万个字符;获得焦点的、活动的窗口先读。超出时 `truncated` 为真,`truncated_by` 写明是哪一项(`nodes`、`depth`、`text`、`output`),用结果前先看 `node_count` 和 `truncated`。另一个界面自动化会话正占用时返回 `screen_unavailable`(`reason` 为 `connect_failed`),手机上 15 秒内读不完返回 `timeout`。需要包含此入口的 Mika 版本;旧版本返回 `reason` `outdated_app` 并提示更新,ADB 出错为 `adb_failed`,输出不是读屏结果为 `unreadable`,都不会把手机上的原始输出当结果。只用局域网连接(`--url`)时没有这个命令。

## 排查 App 通知收不到

```bash
mika notification-doctor --device SERIAL --package com.example.app --json
```

某个 App 的通知收不到时，用它经 ADB 读出这个 App 的通知相关配置，不需要手机上的任务服务。`--dependency 包名` 一并检查相关的包（可重复），`--listener 包名/类名` 检查某个通知监听服务的授权和绑定，`--user ID` 查看别的安卓用户或分身（默认 0）。它不打开 App、不改设置，也不返回通知内容。报告里没发现问题不代表通知一定能送达，之后再用一条真实通知试一下。只用局域网连接（`--url`）时没有这个命令。

## 任务命令

```bash
mika --device SERIAL task run --goal-file task.txt --json
mika --device SERIAL task status TASK_ID --json
mika --device SERIAL task wait TASK_ID --timeout 45 --json
mika --device SERIAL task answer TASK_ID --text-file answer.txt --json
mika --device SERIAL task steer TASK_ID --text "补充一下，只整理今天的消息" --json
mika --device SERIAL task cancel TASK_ID --json
mika --device SERIAL task list --limit 10 --json
mika --device SERIAL task export TASK_OR_RUN_ID --json
```

简单文本也可用 `--goal` / `--text`;文件参数为 `-` 时读取标准输入。`run --conversation CONVERSATION_ID` 创建同一远程对话中的下一项任务,`answer` 只回答当前追问。保留现有对话的 mcp- 前缀以兼容已经发出的 ID;这个历史前缀不代表 CLI 走 MCP 协议。

`run` 返回任务 ID 即结束。`wait` 一次最多等待 50 秒,状态变化或任务结束时返回;如果已经在等回答或手机接管,立即交回。预算用完仍返回当前状态,不判失败、不取消、不重新提交。取消返回的 `accepted` 只表示请求已交给任务服务;必须查询到 cancelled 才能报告已经取消。

`steer` 向 `running` 的远程任务追加要求,保留同一个任务 ID 和上下文;也支持 `--text-file`(文件或 `-` 标准输入)。最多 4000 字符。返回 `accepted: true` 与 `message_id` 只表示收件箱已接收;用 `status` 查询 `steers` 中这条消息的 `state`: `received` 为已收到,`joined` 为已加入当前任务上下文,`not_applied` 为结束或取消前未用上。`joined` 不表示要求已经执行成功。正在执行的动作会先做完,追加要求不会撤销已做的事。

排队、暂停、追问、手机接管和终态任务拒绝追加(409);追问用 `answer`,接管/审批在手机上处理。任务结束竞态也不会把追加要求转成新任务。响应丢失时不要重复发送;查询同一任务,没有收到消息编号且无法确认时照实报告不确定。此入口需要 APK 的 `task_steer` 能力;旧 APK 会提示升级,不回退成新任务。

`export` 按任务编号或运行记录编号拉取这一轮已经落盘的脱敏记录(和手机「查看过程」同一份 `run.json` + `events.jsonl`,再过一遍脱敏)。默认一个 JSON 对象,`exportFormat` 为 1,头里写明 `task_id`、`conversation_id`、run_id;`events` 是事件数组。`partial` 为 true 表示还在进行,内容是到目前为止的事件。`--events` 改成第一行是头、之后一行一个事件。默认不含截图文件,`media` 事件只留编号和步号。未知编号会失败并说明原因;手机上自己发起的运行拉不到。旧 APK 没有 run_export 能力时会提示升级。

导出只写到标准输出，没有 `--output` 参数，要存成文件请重定向，例如 `mika task export RUN_ID --events > run.jsonl`。加了 `--events` 时输出原样的 NDJSON，`--json` 不起作用，换行固定为 LF（Windows 上也一样）。CLI 最多读 32 MiB，超过时报 `export_too_large`。手机声明 `run_export_chunks` 时，CLI 按块拉取（每块最多 512 KiB）再拼起来，所以局域网、USB 和中继三种连接都能导出超过 1 MiB 的记录；任务还在跑、记录在拉取途中变了时会从头再拉，连续三次都在变则报 `export_changed`，等任务结束再导。

`task list` 用 `--limit` 控制条数，范围 1–50，默认 10。还有更早的任务时结果带 `next_before`，把它传给 `--before` 取下一页。本机对话和运行记录的分页（`offset` / `limit`）只在下面的 HTTP 历史接口里提供，CLI 没有对应命令。

`--json` 将成功结果和错误都作为单个 JSON 对象写入 stdout;默认输出缩进 JSON,错误写入 stderr。连接选项和 `--json` 可以写在命令前后。可用 `--request-timeout` 调整 HTTP 超时（1–120 秒，默认 15）;等待请求的读取预算至少是任务等待时间加 5 秒。`--adb` 指定 ADB 程序（默认 `adb`），`--version` 显示 CLI 版本。Mika 自己的 `--package`（指定 Mika 的应用 ID）不能用于 `devices` 和 `notification-doctor`；`notification-doctor` 的 `--package` 指要排查的 App。

| 退出码 | 含义 |
| --- | --- |
| 0 | 调用成功;任务仍可能运行、等待用户或尚未完成取消。 |
| 1 | API 明确拒绝,或查询到任务 failed / cancelled。 |
| 2 | 输入、配置、连接或协议不兼容。 |
| 4 | 写入结果不明;可能已被手机接受,没有自动重试。 |
| 130 | 本地读取/等待被中断,没有请求取消手机任务。 |

支持 `task_recovery` 的手机会在执行前保存收件记录。新版 CLI 会在发送前生成小写 UUID，用作任务编号。自动化程序也可以先保存自己的 UUID，通过 `task run --request-id UUID --goal ...` 提交。回执丢失时，退出码 4 的错误里带有 `task_id`。重新连接同一台手机，运行 `mika task status UUID` 即可查询。若暂时返回 404，需要重试时请使用原编号、原目标及原对话参数。相同请求返回原任务，复用编号提交不同内容返回 409。CLI 不会自动重发。

手机进程重启后，可用原编号读取原答复、核验状态、失败原因或取消状态。未正常收尾的任务返回 `failed` 和 `failure_kind=interrupted`。删除对话会清除对应的远程任务内容，旧编号返回 410，也不能再次启动任务。已收尾的任务记录保留 30 天、至多最近 1000 条，过后同一编号按新请求处理。升级前只在内存里的编号无法补回。在旧手机版本上，普通提交仍可用，丢回执后需要核对近期任务。显式指定 `--request-id` 会要求升级手机；此时报错写明手机版本与缺失的能力，去掉该参数即可照常提交。

`doctor` 只检查连接/API 和可用的设备状态,`model_configuration` 明确为 unverified。它不会调用模型或提交任务,也不能证明真实手机操作已经验收。结果缺少 `verified` 时表示核实情况未知。付款确认、手机接管和手机本地任务的访问边界与 MCP 共用同一套规则。

## 任务附件与下载

任务 API 声明 `task_files` 时，CLI 可以随任务上传本地文件，并按任务编号下载该轮实际导出的文件。每批最多 9 件、合计 200 MiB。文件按块传输，完整导入对话工作区后才派发任务。回答已有追问和运行中追加仍使用文本。

```bash
mika task run --goal "核对清单并导出结果" --attach 清单.csv --attach 图片.png --json
mika task status TASK_ID --json
mika task download TASK_ID FILE_ID --output 核对结果.csv
```

`status` 返回的 `files` 含输出文件的编号、名称、字节数和导出时的 SHA-256。CLI 在目标目录暂存并校验数据，校验通过后才创建指定文件。已有同名文件会保留。macOS 和 Linux 上不支持硬链接的卷（例如 exFAT）使用独占创建后复制，若这一步写盘中断，需检查输出文件。可下载范围沿用手机保留的远程任务索引。任务编号的保留期结束后，已导出的文件仍可从手机的下载目录查看。带附件的提交丢失回执时，先按原请求编号查询。任务台重试会沿用原上传编号及顺序。重新运行带附件路径的 CLI 命令会得到新的上传编号。如果原请求已受理，手机会返回 409，可按原请求编号查回结果。

## 亮屏解锁、通话与小应用

这些命令走 HTTP 接口上的手机工具（`PhoneTools`）。手机发现响应里有对应能力（`device_control`、`calls`、`miniapps`、`miniapp_import`）时才可用；手机不支持的项不会出现，CLI 会报缺哪项能力。亮屏和解锁还要手机 设置 › 手机操作 里的「亮屏和解锁」开着（默认开），关着时返回 `disabled`。

```bash
mika device state --json                       # 只读设备状态
mika device wake --json                        # 点亮屏幕
mika device unlock --json                      # 用手机上保存的解锁凭据解锁
mika call state --json
mika call dial 10086 --sim-id 1 --task-file call-task.json --json
mika call answer CALL_ID --json
mika call hangup CALL_ID --json
mika call takeover --json
mika miniapp list --json
mika miniapp authoring --json
mika miniapp open APP_ID [--file PATH] --json
mika miniapp query APP_ID --action ACTION [--params '{"k":"v"}'] --json
mika miniapp query APP_ID --sql "SELECT ..." --json
mika miniapp run APP_ID ACTION [--params '{"k":"v"}'] --json
mika miniapp save request.json --json          # 正文同 mika_miniapp_save 的参数
mika miniapp import app.mikaapp --json
```

手机工具返回 `"ok": false` 时退出码为 1，结果里的 `message` 说明原因。

## 浏览器任务台

```bash
mika ui                      # 打开本机浏览器里的任务台
mika ui --device SERIAL --no-open
```

`mika ui` 在 `127.0.0.1` 的随机端口起一个只给本机用的页面，用同一套任务命令派任务、看进度、回答追问、追加要求和取消，界面按浏览器语言显示简体中文或英文。链接末尾 `#` 后面是本次启动的会话密钥，浏览器不会把它发给别处；服务端还核对 Host 和 Origin，只接受固定几种操作。它是给人用的交互界面，不支持 `--json`。详见[从电脑使用 Mika](computer.md#电脑任务台mika-ui)。

## HTTP 契约

以下路径都在 `/api/v1` 下,使用同一 Bearer 认证;POST 正文是 application/json 对象。API 通过结构化错误的 code/message 和 HTTP 状态返回失败,不返回 MCP 信封。未知字段会被拒绝。

| 方法与路径 | 输入 / 返回 |
| --- | --- |
| GET 根路径 | API 版本、服务器版本、能力和输入上限。 |
| GET /device | 只读设备状态;未提供设备接口时返回 503。 |
| POST /device/wake、/device/unlock | 空对象；亮屏 / 用手机上保存的凭据解锁。 |
| GET /calls | 当前通话状态。 |
| POST /calls/dial | `number`，可选 `sim_id`、`task`（通话任务说明）。 |
| POST /calls/answer、/calls/hangup | `call_id`。 |
| POST /calls/takeover | 空对象；机主接管当前通话。 |
| GET /miniapps、/miniapps/authoring | 小应用列表 / 编写说明。 |
| POST /miniapps/open、/query、/run、/save、/import | 小应用的查看、查询、动作、保存和导入。 |
| POST /uploads | `name` 和字节数 `size`，返回一次性 `upload_id`。 |
| POST /uploads/ID | 按顺序发送 `offset` 和 Base64 的 `data`，每块原始数据最多 128 KiB，确认值为 `next_offset`。 |
| POST /uploads/ID/discard | 空对象，放弃暂存的附件。未使用的编号空闲 30 分钟后失效。 |
| POST /tasks | `goal`、可选的 `conversation`、“request_id” 和上传编号列表 `attachments`。带请求编号时，返回的任务编号与之相同。 |
| GET /tasks/ID/files/FILE_ID?offset=N | 返回本轮输出文件自该字节偏移起的一块数据，响应含 `offset`、Base64 的 `data`、文件总字节数 `size` 和下一块的 `next_offset`（读完为 null）。 |
| GET /tasks?limit=10 | 最近远程任务;limit 范围 1–50。还有更早的任务时返回 `next_before`，作为下一页的 `before` 参数。 |
| GET /tasks/ID | 当前任务状态。 |
| GET /tasks/ID/export | 这一轮的脱敏运行记录，一个 JSON 对象。加 `?events=jsonl` 并在 Accept 里带 `application/x-ndjson` 时改为 NDJSON。只接受 `events` 和 `offset`。带 `offset=N` 时改为分块：返回该字节偏移起最多 512 KiB 的 Base64 `data`、整份字节数 `size`、`next_offset`（读完为 null）和整份的 `sha256`，按 `next_offset` 拉完拼接；`sha256` 前后不一致说明记录变了，从 0 重来。发现响应含 `run_export_chunks` 时可用。 |
| POST /tasks/ID/wait | timeout_s 范围 1–50,默认 30;返回状态与 changed。 |
| POST /tasks/ID/answer | text;返回 task_id 与 accepted。 |
| POST /tasks/ID/steer | text;202 返回 task_id、message_id 与 accepted。只接受 running 任务。 |
| POST /tasks/ID/cancel | 空对象;接受时 202,终态任务 200,返回 accepted。 |

业务校验失败为 400,任务不存在为 404,当前状态不能回答为 409,任务服务拒绝启动为 503。认证、来源和限流策略与 `/mcp` 共用。任务控制接口只认电脑交来的任务。状态中有运行记录时额外返回 `"run_id"`，任务 ID 与运行 ID 各自保留。

支持历史查询的手机在发现响应中报告 `history` 能力及 `"history_enabled"` 字段（新版手机始终为 `true`，留给旧版电脑端识别）。连上的电脑都可以用以下 GET 接口读取本机对话与运行记录，手机上不用另开。旧版手机关着「查看历史记录」时会返回 `403 history_disabled`；缺失的对话、运行或请求返回 404。

| 路径 | 返回 |
| --- | --- |
| /history/conversations | `conversations` 列出 ID、标题和更新时间，`next_offset` 指向下一页。 |
| /history/conversations/C | `turns` 含要求、答复、`"run_id"` 与 `turn_index`，页内按对话顺序排列。`offset` 从最新轮次往前计，`total` 为当前总轮数。 |
| /history/conversations/C/runs/R | 该对话所属运行的 `events` 与 Trace `rows`，并报告归档是否存在及是否仍在录制。 |
| /history/conversations/C/runs/R/bodies/S | 指定 Trace span 的脱敏请求与回复正文，`text` 为一页，`next_offset` 为后续字符位置。 |

保存的轮次只有在实际核验过时才返回 `verified`。旧记录缺少核验信息时省略该字段。由电脑派发的轮次可带 `"source_task_id"`，即使排队时取消、没有运行编号，也能与近期任务对应。

各接口只接受 `offset`、`limit`。默认每页 20 项，最多 50 项；正文默认且最多每页 3,000 个字符。`next_offset` 为 null 表示已到末页。长对话文本和运行事件的展示节选分别带 `text_truncated` 或 `truncated`。历史读取不把手机任务加入远程控制索引，不能用它的编号去回答、追加或取消手机任务。

## 开发验证

```bash
./gradlew :core:test :core:cliTest :app:testDebugUnitTest :app:assembleDebug
# Python 可单独运行;指定解释器可用 -PmikaPython=/path/to/python3
python3 -m unittest discover -s companions/mika/tests -v
```

纯 JVM 测试覆盖共享服务、API/MCP 互操作、鉴权、状态与原有协议回归。`cliTest`(要 Python 3.10+,不在 `check` 里,需要时显式运行)运行真实 CLI 对 Kotlin HTTP 服务的契约测试(核对 CLI 只请求 `/api/v1`),以及假 ADB、丢响应、令牌变化、端口清理和独立 Skill 目录测试。这些都不需要真机或模型 Key。真机无线断连、手机重启和真实 Agent 执行需要另行验收,不能用这些隔离测试代替。
