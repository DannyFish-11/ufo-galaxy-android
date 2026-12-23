# 自托管远程 CLI / MCP

首版范围：单用户、单设备、单网关进程。网关提供 HTTPS CLI / MCP 转发，手机主动连接 WSS；不需要手机公网入站端口或额外 VPN。部署代码与英文说明见 [companions/relay/README.md](../../companions/relay/README.md)。

## 部署与配对

准备指向服务器的域名、Docker Compose、TCP 80/443 入站。不要把网关 HTTP 8787 端口直接发布到公网。

```sh
cd companions/relay
cp .env.example .env
# 编辑 .env，设置 MIKA_DOMAIN，仅填写自己的域名，不带协议或路径
docker compose build
docker build --target caddy-check .
docker compose run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose up -d
docker compose cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

在本机私下查看 owner-key 文件。它是管理密钥，不是 MCP 令牌，不填进客户端配置。初始化不会覆盖旧密钥。Caddy 自动申请证书并代理 WebSocket；仅 Caddy 发布主机端口。域名和端口必须可达，保留数据与证书卷。

浏览器打开网关 HTTPS 地址，输入管理密钥，点 Create pairing code。配对码五分钟有效、仅用一次。手机「设置 → 让 AI 用 Mika → 其他连接方式 → 自建网关」点「用自己的服务器（自建网关）」（远程正用 Tailscale 时先退出），填写地址和配对码；配对后仍需显式打开「允许远程访问」。换手机前须撤销旧配对。

### 服务器已有 Nginx

80/443 已被现有 Nginx 使用时，改用独立的 [compose.nginx.yaml](../../companions/relay/compose.nginx.yaml)，不要与默认 Compose 文件合并。配置同一份 .env，以固定项目名执行：

```sh
docker compose -p mika-relay -f compose.nginx.yaml build
docker compose -p mika-relay -f compose.nginx.yaml run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose -p mika-relay -f compose.nginx.yaml up -d
docker compose -p mika-relay -f compose.nginx.yaml cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

网关仅发布到服务器 127.0.0.1:18787；Nginx 须在同一台主机。将 [nginx.conf.example](../../companions/relay/nginx.conf.example) 中的域名和证书路径改为实际值，作为独立虚拟主机配置加入现有 http 配置。证书须覆盖该域名，并已有续期及续期后平滑加载安排。先检查域名、map 名称和 18787 端口没有冲突，再 nginx -t，通过后平滑 reload；失败时只撤回新配置。示例保留 WebSocket 升级，关闭缓冲、代理重试和转发请求的访问日志。

后续所有 Compose 命令沿用相同项目名和 -f 参数。回滚时禁用新虚拟主机，校验并平滑加载 Nginx，再 docker compose -p mika-relay -f compose.nginx.yaml down；保留数据卷。不要改为公网绑定后端端口，也不要在此部署中启动默认 Compose 文件的 Caddy。

## 客户端与统一令牌

手机现有 `McpSettings` 访问令牌同时用于局域网、远程 CLI 和 MCP。网关不生成、校验、摘要保存或同步该令牌，只透明转发 `Authorization`，每个请求由手机 `RemoteAccess` 校验。局域网开关关闭时，已显式开启的远程连接仍可使用此令牌。USB 临时令牌继续仅用于回环入口，不能通过远程访问。

- MCP：在手机「让 AI 用 Mika › 其他连接方式 › 自建网关」页点「复制 MCP 地址」或「复制 MCP 配置」，交给支持自定义 Authorization 请求头的客户端，地址为 `https://你的域名/mcp`。
- CLI：在「让 AI 用 Mika › 其他连接方式 › 命令行和 Skill」复制访问令牌（每次复制是一个新令牌）到电脑私密文件，运行下面的连接命令（远程连接就绪时，「接一个新的 AI › 发一段话」的连接说明里也带着网关地址）。命令不携带令牌原文。

```sh
chmod 600 /path/to/token
mika connect --url https://mika.example.com --token-file /path/to/token
mika --url https://mika.example.com --token-file /path/to/token doctor
mika --url https://mika.example.com --token-file /path/to/token task list --limit 5
```

每次远程调用都须传入 `--url` 和 `--token-file`；`mika connect` 只验证连接，不保存远程配置。经网关的 HTTP 接口和局域网访问同一份任务服务，行为一致；MCP 经网关和局域网一样只有 `mika_send`、`mika_read`、`mika_file` 三件工具，话交给对话的前台。

### 经网关唤醒和解锁

远程唤醒和解锁让持有令牌的人在手机上输入锁屏 PIN/密码。经网关、经 Tailscale 来的请求和局域网、USB 一样能亮屏和解锁（MCP 上跟 Mika 说「把手机解锁」，HTTP 是 `/api/v1/device`），能不能真的亮屏和解锁只看手机 设置 › 手机操作 的「亮屏和解锁」（默认开，Mika 自己的任务、定时任务、聊天软件和电脑交来的任务共用这一个开关），锁屏凭据存在同一行。远程页不再按连法另设唤醒解锁开关；关掉「亮屏和解锁」时调用返回 `disabled`。

在手机更换访问令牌后，局域网和远程的旧令牌立即失效，无须同步网关；客户端须更新配置。任务归属按令牌位（`RemoteOwnership.NETWORK`）而不是令牌值，换令牌后新令牌照样能查询、下载和导出原来的任务；USB 每次开机换令牌也是同样处理（`RemoteOwnership.USB`）。解除配对仅撤销设备通道，不更换访问令牌；重新配对后持有该令牌的客户端仍能访问。若需使这些客户端失效，应在手机更换令牌。

填不了请求头的网页版 AI（claude.ai、ChatGPT 等）走 OAuth，授权服务在手机上（`RemoteOAuth`）：网关只转发 `/.well-known/oauth-protected-resource[/mcp]`、`/.well-known/oauth-authorization-server` 和 `/oauth/*`，不存任何 OAuth 状态。授权码 + PKCE S256 + 动态登记；授权页要填手机「让 AI 用 Mika › 接一个新的 AI」里「只填网址，授权页输授权码」那一块的 6 位授权码，对上一次就换，全局连错 5 次锁一分钟。访问令牌一小时、刷新令牌 90 天且每次续期都换，只存摘要，归属与访问令牌相同（`RemoteOwnership.NETWORK`）；取消配对、退出 Tailscale 时全部撤销；授权服务的地址（issuer）随当前用的是哪种取 Tailscale 地址或网关地址。这些路径要通道协议 `mika-relay.v3`：网关同时接受 v3、v2 手机，只给 v3 转发授权路径和 `Accept-Language`，v2 手机照常用 MCP/CLI，授权页提示升级。网关只放宽授权页的 CSP（内联样式、表单提交后跳回客户端回调）。`/mcp`、`/api/v1` 上带浏览器 Origin 的请求仍由手机拒绝；现有 MCP 使用无状态 JSON，不增加 SSE。

## 架构和凭据职责

| 凭据 | 用途 | 保留位置 |
| --- | --- | --- |
| 手机访问令牌 | 统一的 CLI / MCP 请求鉴权 | 手机加密存储、用户配置的客户端 |
| 设备通道凭据 | 配对手机建立 WSS、解除配对 | 手机加密存储、网关摘要 |
| 管理密钥 | 创建配对码、管理解除配对 | 网关私密文件、进程内摘要 |

`RemoteAccess.handle` 统一鉴权和协议错误，再进入 `RemoteEndpoints`；本地监听与远程通道共用任务服务。LAN 私有地址检查保留。远程请求使用非回环来源，不获得 USB 权限。失败冷却按调用方分开记：网关把它看到的调用方地址（IPv4 地址或 IPv6 的 /64 前缀）随请求带给手机，手机按「网关 + 调用方」计数，与本地监听的地址分开。一个调用方连续猜错只冷却它自己，冷却期间连正确令牌也不放行，不会把「猜对了」透露给它。网关在反向代理后面时所有连接都来自代理，须加 `-trust-proxy`，让网关从代理追加的最后一个 X-Forwarded-For 取调用方（只在直接对端是回环或私有地址时读取）；两份 Compose 文件已加上，Nginx 示例用 `$remote_addr` 覆盖该头。网关自己的管理密钥、配对和转发限流也按同一调用方计数。`McpRuntime` 为远程通道提供手机统一令牌，远程关闭时拒绝访问；配对本身不启用远程。

`RelayGateway` 校验 HTTPS 地址和配对响应，不跟随重定向。`RelayClient` 白名单放行 `/mcp`、`/api/v1` 和 `/api/v1/…` 的 GET/POST/DELETE，独立保留 query 及 Authorization、Origin、X-Mika-Client 和协议头；各端点方法、参数和任务权限由手机继续检查。网关不代理任意 URL 或 TCP。

`RelaySettings` 使用独立 Keystore 密钥加密、原子保存设备配置，状态流仅含非秘密字段。`RelayNetwork` 感知网络切换，`McpService` 沿用前台服务和它的常驻通知（通知上没有关闭动作）。App 引导使用现有组件、中英繁体资源，切换引导不改变权限，复制时才读取令牌。

网关 Web UI 使用 Go 模板和嵌入的本地 CSS/JS，无框架、Node 构建或 CDN。配色、字号、间距、分组卡片和按钮尺寸映射 App 语义值，适配浅色/深色和窄屏。英语、简体中文、繁体中文三份词典覆盖界面、错误、表单校验、确认框；默认跟随浏览器，可单独选择，cookie 只保存语言。管理密钥不回填，配对管理不使用浏览器凭据存储，无 JS 时也可提交和确认。

## 断线和撤销

关闭远程立即关闭通道并保留配对；解除配对先关闭，再请求网关删除设备身份，断网时保留关闭状态以便重试。Web UI 的「解除手机配对」须确认后执行。

连接退避重建，操作不重放；每条请求有独立编号，同连接重复编号不执行。同时最多八个请求，正文上限 1 MiB，query 和头部各上限 8 KiB，超时 65 秒，覆盖手机最多 50 秒的状态等待。手机结果过大时返回错误，不因此撤销通道。

`device_offline` 表示无可用通道，`delivery_unknown` 表示可能已经执行但结果丢失；应查询任务状态，不自动重发任务、插话或解锁。CLI 对写请求的 HTTP 5xx 保守报告 `outcome_unknown`。取消等待不能撤销已执行动作。离线不积压命令。

## 验证与运维

```sh
cd companions/relay
go test -race ./...
go vet ./...
cd ../..
./gradlew :core:test :app:testDebugUnitTest :core:cliTest :core:relayTest
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PdevInstall
```

跨语言测试启动真实 Go 网关，经生产 Kotlin 隧道和手机鉴权调用真实 Python CLI 与 MCP，验证共享任务、统一令牌轮换、USB 令牌拒绝和解除配对。普通 JVM 测试不要求 Go。界面测试为 `RelaySectionTest` 和 `ConnectAiScreenTest`；开发包通过 `devInstall` 与正式版隔离。

`/healthz` 仅证明网关进程可用，不代表手机在线。代理须保留 Host、WebSocket 和协议头，用调用方地址覆盖 X-Forwarded-For，超时大于 65 秒，禁用请求自动重试。默认不记录正文或凭据，反向代理也须如此。备份包含设备身份，恢复旧备份可能恢复被撤销设备；管理密钥轮换需替换私密文件后重启，不改变手机令牌。

HTTPS 在网关/代理终止，网关技术上能读取请求头和任务内容，须使用可信网关；该方案为手机鉴权的透明转发，不是客户端到手机的端到端加密。PIN/密码仍只在手机处理。Android 后台限制、强行停止、断网和重启会影响可用性，须单独验证证书、待机、网络切换及首次解锁限制。

## 用 Tailscale（不用服务器）

「远程连接」页的默认方式（另一种是上面的自建网关），代码在 [companions/tailscale](../../companions/tailscale/README.md)。构建时 `:app:tailscaleBinary` 用 Go 把它编成 arm64 的 `libmikats.so` 放进 APK，Mika（`TailscaleNode`）从 nativeLibraryDir 把它当子进程跑：

- 子进程用 tsnet 加入用户自己的 tailnet，`ListenFunnel(":443")` 拿到公网 https（证书在手机上向 Let's Encrypt 申请），把每个请求原样转给 Mika 只监听在 127.0.0.1 随机端口的入口，带上启动时给的随机密钥和 Funnel 那头真实的调用方地址；入口不认密钥一律 403。
- 入口把请求交给和网关同一套门口：`RemoteOAuth` → `RemoteAccess`（局域网访问令牌或 OAuth 令牌，不认 USB 令牌）→ `RemoteEndpoints`，历史和屏幕能力与局域网一样，亮屏和解锁只看「亮屏和解锁」开关。对方地址记成 0.0.0.0、来源 `relay|调用方`，冷却和任务记录按调用方分开。
- 事件走 stdout 的 JSON 行（login / funnel / ready / error / loggedOut），网络和退出登录走 stdin；stdin 关了子进程就退，不会比 Mika 活得久。安卓 11 起子进程读不了网卡和 DNS，由 `TailscaleNetwork` 从默认网络的 LinkProperties 交给它，换网时再交一次、子进程重绑。
- 子进程意外退出时隔 2 秒起重起，最长隔一分钟；登录状态在 `noBackupFilesDir/tailscale`，不进备份。「退出 Tailscale」先让子进程注销这台设备，再删目录。
- 设置在 `settings/remote-tailscale.json`：用 Tailscale 还是自建网关、开关（只在点了「登录 Tailscale」后打开，退出时关上；进远程页不会自动打开）。
- 第三方许可证原文由 `companions/tailscale/notices.py` 按编出的程序生成到 `assets/licenses/Tailscale.txt`，改 `go.mod` 后重跑。
