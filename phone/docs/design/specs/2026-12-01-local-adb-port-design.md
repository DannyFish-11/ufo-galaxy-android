# 本机 adb 端口：没有无线调试也能自己拉起手机助手

## 意图

手机操作靠内置助手（`com.wangzan101.mika:helper`）。助手没了要重新拉起，现在 Mika 自己拉起它只有一条路：无线调试 + 配对。没有无线调试入口的手机（实测努比亚，安卓 10 及以下的手机也没有这项）只能走 USB 启动命令，于是助手停了、Mika 更新了、手机重启了，每次都要用户插线、在电脑上跑一遍 `usb-start.sh`。这对普通用户门槛太高。

目标是在这些手机上把插线的次数降到「每次开机最多一次」：助手停了、Mika 更新了，Mika 自己在后台拉起来，用户感觉不到。

## 目标 / 不做的

- 目标：用户插线一次（开机后），之后到下次重启前，助手停了或 Mika 更新了，Mika 都能不靠电脑自己重新拉起助手。
- 目标：这是安卓原版（AOSP）就有的机制，作为所有安卓手机都能用的通用做法；有无线调试的手机仍然优先走现有的配对路线。
- 不做：开机后免插线。adbd 重启后回到只认 USB，要保持监听端口需要 root（`persist.adb.tcp.port`），已有的「用 root 启动」覆盖这种情况。
- 不做：改动现有的无线调试配对、Shizuku、root 路线。

## 原理

安卓原版的 adbd 除了 USB，还能在 TCP 端口上监听：电脑经 USB 跑一次 `adb tcpip 5555`，adbd 就重启成「USB + TCP 5555」，一直到下次开机。这个端口走的是老式 adb 认证（RSA 钥匙），不是无线调试的 TLS 配对：

1. 连上后 adbd 发 AUTH TOKEN（一段随机数）。
2. 客户端用自己的 RSA 私钥签名回 AUTH SIGNATURE；钥匙已被信任就直接连上。
3. 不被信任时客户端发 AUTH RSAPUBLICKEY（公钥 + 名字），手机弹「允许 USB 调试吗？」，用户勾「始终允许」并点允许后，这把钥匙记进系统的信任列表，以后直接连。

Mika 现成的 adb 身份（`AdbIdentity`）就是 RSA-2048，公钥格式（`adbPublicKey`）配对时已在用，这里直接复用。Mika 连的是本机 `127.0.0.1:5555`，不经过 Wi-Fi，不受 AP 隔离影响，没连 Wi-Fi 也能用。

## 做法

### 1. 连接：支持老式 RSA 认证

`AdbConnection` 握手时现在收到 AUTH 就报 UNAUTHORIZED（「不是无线调试端口」）。改成：

- 收到 AUTH TOKEN：用身份私钥签名回 SIGNATURE（adb 的签法：对 20 字节 token 按 SHA-1 的 PKCS#1 v1.5 格式签名）。
- 再收到 TOKEN（签名不被认）：发 RSAPUBLICKEY，然后等 CNXN。这一步要等用户在手机上点允许，超时放宽到 60 秒左右，期间界面提示「在手机弹框里勾上始终允许，点允许」。
- 收到 CNXN：连上，和 TLS 路线一样多路复用。

握手本身就能区分两类端口：回 STLS 的是无线调试端口，回 AUTH 的是 tcpip 端口，不用另外判断。

### 2. 一条命令：开端口 + 起助手

不另开引导分支，沿用现有的 USB 启动命令，在前面加上开端口：

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.mika/files/usb-start.sh
```

- `adb tcpip` 返回时 adbd 往往还没重启，直接 `wait-for-device` 会马上放行，下一条撞上 `error: closed`（真机确认过），所以先停 3 秒。`sleep 3` 在 bash、zsh、PowerShell 里都能用。
- 用分号连：`adb tcpip` 不成（比如系统不允许），照旧起助手，退回现在的 USB 路线。
- 端口固定 5555（`AdbConnectPort.TCPIP_PORT`），不扫描、不缓存。

### 3. 授权：助手交接时顺带问一次

电脑起的助手交接过来时（没配对、没用 root、没用 Shizuku），引擎在这个进程里只问一次：用配对钥匙连 `127.0.0.1:5555`，签名不被认就交公钥，手机弹「允许 USB 调试」，用户点允许后记下「本机端口已授权」。端口没开就连不上，什么都不发生，和现在一样。

### 4. 再起助手：引擎里排在无线调试前面

- `HelperRestart` 新增 `HelperRestart.LocalPort`：本机端口已授权时，助手停了以后靠它再起。顺序是：配对过无线调试走 `HelperRestart.Wireless`，其次 `HelperRestart.LocalPort`，再次 `HelperRestart.UsbCommand`。
- 看门狗起助手时，本机端口已授权就先经 5555 起（不需要 Wi-Fi，也不需要无线调试）。`BuiltinShellManager.launchHelper` 和本机端口共用同一段 exec/交接代码，只是拿连接的方式不同。
- 连不上（端口关了，多半是重启过）：没配对就报 `BuiltinShellFailure.UsbHelperStopped`，界面照旧给出 USB 命令；钥匙不被认了（UNAUTHORIZED）就清掉授权标记。配对过的继续走无线调试。
- `RecoveryPolicy` 只管开机恢复，没改。Mika 更新后由现有的重启逻辑带起引擎，自然走上面这条路。

### 5. 界面

不加新页面。成功页和设置页按 `HelperRestart.LocalPort` 给出新的说明（13 种语言）：重启前助手停了、Mika 更新了都会自己恢复，不用插线；重启后插线再跑一次命令。其余地方把 `HelperRestart.LocalPort` 当成 `HelperRestart.UsbCommand` 处理（显示 USB 命令卡片、跳过无线调试步骤）。

### 6. 以后可以做的

- 识别不到无线调试的手机（安卓 10 及以下、设置页打不开、已知去掉了这一项的厂商），在引导里把 USB 命令放到前面。
- 后台管理激进的系统，在完成页提示把 Mika 加进自启动和省电白名单。

## 风险（只提，不加限制）

- `adb tcpip` 打开后，adbd 在所有网卡上监听 5555，同一局域网里的设备能连这个端口。对方连进来仍要在手机上点允许，但在公共 Wi-Fi 下会暴露一个可尝试的端口。重启后自动关闭。
- 跑 `adb tcpip` 会重启 adbd，正在跑的、经 adb 起的进程会被带走（包括之前的助手），命令随后会重新起助手。

## 测试

- 单测：老式认证用认得的钥匙签名能连上；不认的钥匙在 `offerKey` 时交公钥、被允许后连上，否则报 UNAUTHORIZED；引擎在电脑起的助手交接时只问一次授权；已授权未配对时经本机端口起助手，端口没开时报 `BuiltinShellFailure.UsbHelperStopped`。
- 真机（努比亚，没有无线调试），已验证：
  1. 跑起助手后，Mika 经 127.0.0.1:5555 交公钥，手机弹「允许 USB 调试」，允许后记下授权。
  2. 杀掉助手进程，Mika 经本机端口在几秒内把它起回来。
  3. 覆盖安装新版 Mika，没打开 Mika，助手 5 秒内自己起来。
  4. 拔线、熄屏 3 分钟后，端口和助手都还在。
- 真机（荣耀，USB）：确认 `adb tcpip` 后不停顿就 `wait-for-device` 会撞上 `closed`，加 `sleep 3` 后正常。
- 还没验证：重启手机后的提示与恢复。
