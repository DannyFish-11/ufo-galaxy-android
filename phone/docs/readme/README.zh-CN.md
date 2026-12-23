<!-- translated-from: README.md @ 5295b43dceb0 -->

<div align="center">

<img src="../media/logo.png" alt="Mika" width="88" />

# Mika

**住在你手机里的 AI 助手：说一句，它在后台把事办完。**

操作 App、上网、跑代码、生成图片视频、接打电话、读写手机数据都行。它在一块看不见的后台屏上干活，你的手机照常用。

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/download.zh-CN.dark.svg" /><img src="../media/readme/download.zh-CN.light.svg" height="102" alt="下载 APK" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star.zh-CN.dark.svg" /><img src="../media/readme/star.zh-CN.light.svg" height="102" alt="Star" /></picture></a>

<sub>安卓 10+ · 开源免费 · 没有服务器 · 不用 Root</sub><br/>
<sub><a href="#三步开始">三步开始 ↓</a> · <a href="../README.md">文档</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=%E4%B8%8B%E8%BD%BD&color=2ea043" alt="下载量" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=%E7%89%88%E6%9C%AC" alt="版本" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-Kotlin%20日榜%2F周榜第一-555" alt="Trendshift" /></a>

<img src="../media/readme/hero.webp" width="100%" alt="Mika 介绍动画：先是 Mika 图标和「住在你手机里的 AI 助手」；接着说一句「比比附近三家奶茶，做成表格」，你照常刷手机，Mika 在后台屏上打开外卖 App 逐家比价，做成表格交回对话；接着是三段真机录屏：上网对比两款手机做成表格、看着小红书去大众点评收藏三家店、给账单画花销图；最后是它能做的八类事" />

[English](../../README.md) · 简体中文 · [繁體中文](README.zh-Hant.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · [Español](README.es.md) · [Türkçe](README.tr.md) · [Tiếng Việt](README.vi.md) · [Português](README.pt.md) · [Русский](README.ru.md) · [Bahasa Indonesia](README.id.md) · [العربية](README.ar.md) · [فارسی](README.fa.md) · [ئۇيغۇرچە](README.ug.md) · [Uyghurche](README.ug-Latn.md)

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>不占你的屏幕</b><br/><sub>在单独的后台屏上干活，你照常用手机</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>什么 App 都能用</b><br/><sub>像人一样看屏幕、找按钮，不用逐个适配</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>装上就能用</b><br/><sub>一个 APK，不用 Root、不用一直连电脑</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>数据留在手机上</b><br/><sub>没有 Mika 服务器，只发给你选的模型</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>越用越顺手</b><br/><sub>记住偏好，办成的事变成技能</sub></td>
</tr>
</table>

## 它能替你办什么

说一句话就行。下面都是测试机上的真实录屏和截图。

<table>
<tr>
<th colspan="2" align="center">📱 操作任何 App</th>
<th align="center">🌐 上网</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-capsule-order.webp" width="220" alt="你在看视频，点胶囊说「美团上点一份上次那家的外卖」，Mika 在胶囊面板的小画面里打开美团找到上次那家，停在下单前等你同意，视频一直没停" /><br/><b>「美团上点一份上次那家的外卖」</b><br/><sub>刷着视频点胶囊说，视频不停；停在下单前等你同意</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-ask-screen-save.webp" width="220" alt="看着小红书的咖啡店名单，点胶囊问这一屏说「把前三家都在大众点评收藏」，Mika 在后台打开大众点评逐家收藏" /><br/><b>「把前三家都在大众点评收藏」</b><br/><sub>看着小红书的名单「问这一屏」，它一家家搜到收好</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/web-compare-phones.webp" width="220" alt="后台浏览器翻网页，对话里出两款手机的对比表格" /><br/><b>「对比 iPhone 17 Pro 和小米 17 Pro，做成表格」</b><br/><sub>后台浏览器翻官网和评测，表格附上来源</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 文件与计算</th>
<th align="center">🎨 生成图片和视频</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/files-bill-chart.webp" width="220" alt="发一份账单，Mika 跑 Python 画出花销图" /><br/><b>「看看上个月钱都花哪了，画个图」</b><br/><sub>在手机里跑 Python，回你一张图和几句结论</sub></td>
<td align="center" valign="top"><img src="../media/readme/files-receipts-pdf.webp" width="220" alt="从相册挑出这个月的票据照片，合成一个 PDF 发到对话里" /><br/><b>「把这个月的票据照片合成一个 PDF」</b><br/><sub>直接从相册挑出票据，PDF 发到对话里</sub></td>
<td align="center" valign="top"><img src="../media/readme/gen-poster.webp" width="220" alt="对话里出一张米色邀请函风的「慢读一本书」读书会海报，附手机用 PNG 和 A4 打印用 PDF" /><br/><b>「给周末的读书会做一张海报」</b><br/><sub>出图，另附能直接打印的 A4 PDF</sub></td>
</tr>
<tr>
<th align="center">📞 接打电话</th>
<th align="center">🗂️ 读写手机数据</th>
<th align="center">⏰ 自动化</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/phone-auto-answer.webp" width="220" alt="AI 接打电话的接听页：自动接听来电待命中，可设接听范围、接听等待、始终由本人接听、开场白和给 AI 的交代" /><br/><b>来电它替你接，要办的事它替你打</b><br/><sub>挂断后给你摘要和待办</sub></td>
<td align="center" valign="top"><img src="../media/readme/data-app-usage.webp" width="220" alt="问「最近 7 天我刷得最多的是哪几个 App」，Mika 直接读手机的使用时长，几秒出排行" /><br/><b>「最近 7 天我刷得最多的是哪几个 App？」</b><br/><sub>不开 App，几秒出排行</sub></td>
<td align="center" valign="top"><img src="../media/readme/auto-daily-issues.webp" width="220" alt="说「每天早上 8 点看看 GitHub 上 wangzan101/Mika 新开的 issue，挑出 bug 排个序发我」，Mika 定好排序规则，确认定时任务每天 08:00 运行" /><br/><b>「每天 8 点看看新开的 issue，挑出 bug 排个序」</b><br/><sub>建好定时任务，到点自己办</sub></td>
</tr>
</table>

还可以说：

- **操作 App**：「总结一下群里今天聊了啥」；设成默认数字助理后，长按电源键也能带着这一屏叫它<sub>（什么 App 都能用，不用 Root、不用逐个适配；登录、验证码、付款交给你）</sub>
- **上网**：「搜搜大家对这款耳机的评价，总结优缺点」「把这篇论文的 PDF 下下来，翻成中文」<sub>（内置电脑版浏览器，登录过的网站保持登录，能下载上传）</sub>
- **文件**：「把这段录音转成文字，整理成会议纪要」「把这几张截图里的表格汇总成一个 Excel」<sub>（每个对话一个 Linux 沙箱，能跑 Python、Node 和 shell）</sub>
- **生成**：发一张照片「背景换成海边」；「用这张照片做一段 5 秒的视频」<sub>（画图用 OpenAI 或 Gemini，做视频用火山方舟 Seedance 或 OpenAI，都用你自己的 Key）</sub>
- **电话**：「打给王师傅，问明天几点能来修空调」；接完电话，顺手起草一条微信跟进消息<sub>（标准模式：语音识别 → 你的聊天模型 → 语音合成，什么模型都行；也可以用实时模式，OpenAI Realtime、火山方舟豆包或 Google Gemini Live）</sub>
- **手机数据**：「明天的会改到 4 点，短信告诉参会的人」「刚才那条验证码是多少」「开勿扰，明早 7 点关掉」
- **自动化**：「把淘宝、京东、支付宝的签到都做了，以后每天 8 点自动做」「这件降价超过 50 块告诉我」
- **小应用**：「给我做个喝水记录」「这周喝了多少水？」<sub>（Mika 在聊天里做的小工具，各有自己的数据和界面；定时任务、提醒也能往里记）</sub>

## 在哪都能叫它

<table>
<tr>
<td align="center" width="26%"><img src="../media/readme/remote-wechat.webp" width="180" alt="在微信里给 Mika 发「看看 GitHub 上 wangzan101/Mika 这个仓库现在多少 star，截图发我」，Mika 在后台查完，文字和截图发回微信" /><br/><b>人在外面，微信里发一句</b><br/><sub>结果发回微信；飞书也一样</sub></td>
<td align="center" width="74%"><img src="../media/readme/remote-computer.webp" width="700" alt="左边电脑上的 Claude 一句话派活，右边手机上 Mika 在后台屏打开汽车之家查 SUV 销量榜，结果回到电脑" /><br/><b>电脑上的 AI 助手也能派活</b><br/><sub>Claude Code、Codex 一句话，手机上就办起来（<a href="../computer.md">从电脑使用 Mika</a>）</sub></td>
</tr>
</table>

<table>
<tr>
<th colspan="2" align="center">🤖 别的 AI 产品也能叫 Mika</th>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-doubao.webp" width="360" alt="在豆包里说「用 Mika MCP，打开设置帮我查这个手机的型号」，Mika 在后台打开设置，回型号、系统、芯片、内存和存储" /><br/><b>豆包</b><br/><sub>「打开设置帮我查这个手机的型号」</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-workbuddy.webp" width="360" alt="在 WorkBuddy 里说「用 Mika MCP 打开小红书看看」，Mika 打开 App 读出信息流上的笔记" /><br/><b>WorkBuddy</b><br/><sub>「打开小红书看看有什么」</sub></td>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-today.webp" width="180" alt="在 Today 里说「把前三个岗位点开打招呼」，Mika 逐个点开投递，回报三个都送达" /><br/><b>Today</b><br/><sub>「把前三个岗位点开，打个招呼」</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-manus.webp" width="180" alt="在 Manus 里让 Mika 往测试群发消息，Mika 打开微信找到群、发出并确认" /><br/><b>Manus</b><br/><sub>「给微信测试群发条消息」</sub></td>
</tr>
</table>

| 从哪 | 怎么用 |
|---|---|
| **悬浮胶囊** | 在别的 App 里点一下胶囊，选「问这一屏」，把眼前这一屏发给它：「这个怎么回」「把这几家都收藏」；也可以直接打字、说话 |
| **长按电源键** | 设成默认数字助理后，长按就叫出来，自动带上当前这一屏 |
| **电话** | 替你接听、替你拨打，挂断后整理摘要和跟进消息 |
| **其他 AI 产品**（豆包、Manus、Today、WorkBuddy 等） | 打开「让 AI 用 Mika」接上，这些 AI 就能像你一样叫 Mika（[从电脑使用 Mika](../computer.md)） |

## 三步开始

1. **安装**：从 [Releases](https://github.com/wangzan101/Mika/releases/latest) 下载 APK。
2. **接上模型**：设置 › 模型，填一把 API Key，或者直接用 ChatGPT、xAI、OpenRouter 账号登录（[模型与登录](../models.md)）。模型按服务商的价格计费，Mika 本身不收钱。
3. **要它操作 App**：跟着设置里的「设置手机操作」向导，在手机上配对一次无线调试（[设置指南](../setup-guide.md)）。只聊天、上网、处理文件可以跳过这步。

然后试试说：「帮我订明早 9:40 和 10:00 的闹钟」。

> 💡 手边有电脑？把下面这句话发给电脑上的 AI 助手，它会替你装好：<br/>
> `请按 https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.md 的步骤，帮我把 Mika 安装到通过 USB 连着的安卓手机上。`

## 还有这些

<table>
<tr>
<td align="center" width="25%"><img src="../media/readme/skip-splash-ad.webp" width="150" alt="开屏广告被自动跳过" /><br/><sub>开屏广告，一闪就跳过</sub></td>
<td align="center" width="25%"><img src="../media/readme/ask-screen-reply.webp" width="150" alt="收到一条短信，点胶囊问这一屏「这个怎么回」，Mika 按几种情况给出回复" /><br/><sub>问这一屏：「这个怎么回」</sub></td>
<td align="center" width="25%"><img src="../media/readme/teach-skill.webp" width="150" alt="教 Mika 在汽车之家看 SUV 销量排行，演示一遍后整理成技能" /><br/><sub>演示一遍，它就学会了</sub></td>
<td align="center" width="25%"><img src="../media/readme/memory-preference.webp" width="150" alt="说一句以后点咖啡都少冰，记忆页多出一条偏好" /><br/><sub>说一次，以后都记得</sub></td>
</tr>
</table>

- **边办边聊**：任务进行中随时补充、更正或叫停；停下后说「继续」，它从停下的地方接着做。
- **常用任务、多步骤任务**：常说的话存成带填空的模板；几步连着的事按顺序一步步办。
- **按住说话**：手机自带识别、十几家语音服务商，或者不联网的离线语音包。
- **扩展**：MCP 服务（Notion、GitHub 等跟着引导就能接入）和插件；飞书机器人（[飞书](../feishu.md)）。
- **过程可查**：每一步点了什么、输入了什么都能回看；Token 用量按天、按服务商统计。

默认是**自主模式**，事情直接做完；在 设置 › 手机操作 里关掉它，付款、打电话、卸载或清空 App 会先问你（[哪些事先问你](../modes.md)）。每一项的细节见[功能详细说明](../features.md)。

<details>
<summary>已经写了使用知识的 App 和网站（没写到的照样能用）</summary>

<!-- generated:knowledge:start -->
<!-- 这一段由 ./gradlew updateReadme 生成，不要手改 -->
| 类别 | 内置 |
|---|---|
| **App** | 阿里巴巴、支付宝、Amazon、Android 设置、百度、百家号、哔哩哔哩、BOSS直聘、ChatGPT、Chrome、得到、大众点评、Discord、抖音、飞书、GitHub、Gmail、Google Calendar、Google Maps、Instagram、京东、即刻、快手、领英、美团、美团外卖、Netflix、拼多多、QQ、QQ邮箱、QQ音乐、Reddit、Slack、Spotify、淘宝、Telegram、TikTok、今日头条、Uber、Uber Eats、微信、微博、WhatsApp、X、闲鱼、小黑盒、小红书、YouTube、知乎 |
| **网站** | 铁路12306、1688、Amazon、百度搜索、哔哩哔哩、Google Calendar、携程旅行、大众点评、豆瓣、抖音、GitHub、Instagram、京东、Gmail、Google Maps、美团、淘宝网、Telegram、百度贴吧、百度热搜、微博、搜狗微信、WhatsApp、小红书、小宇宙、QQ音乐、YouTube、知乎、BOSS直聘 |
| **通用做法**（技能） | App 自带函数、改 Mika 自己的设置、把内容整理成文字、处理 PDF 文档、查清一件事、消息与邮件、做小应用、写技能 |
<!-- generated:knowledge:end -->

</details>

<details>
<summary>支持的模型服务商</summary>

<!-- generated:providers:start -->
<!-- 这一段由 ./gradlew updateReadme 生成，不要手改 -->
内置 DeepSeek、通义千问、阿里云百炼 Token Plan、Kimi、智谱、智谱 Coding Plan、硅基流动、火山方舟、火山方舟 Coding Plan、火山方舟 Agent Plan、MiniMax、阶跃星辰、腾讯混元、百度千帆、OpenRouter、OpenCode Go、Anthropic、Gemini、OpenAI、xAI、Mistral、Groq、Cloudflare Workers AI、Ollama、LM Studio 等服务商预设；其他服务商选「自定义」，OpenAI 兼容、Anthropic、Gemini、OpenAI Responses 接口都能接。
<!-- generated:providers:end -->

</details>

## 能在哪些手机上用

安卓 10 起能聊天、上网、处理文件；操作 App 要安卓 12，**推荐安卓 14+**。不确定自己的手机行不行？设置 › 手机操作 › **兼容性自检**，一分钟左右跑完，结果可以一键[反馈给我们](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml)。

<details>
<summary>详细要求</summary>

| | 要求 |
|---|---|
| 聊天、上网、文件 | 安卓 10 及以上 |
| 操作手机 App | 安卓 12 及以上；**推荐安卓 14+**（后台屏有自己的焦点，不影响你在主屏打字；不同对话的任务也能同时进行） |
| Linux 沙箱 | arm64 设备 |
| AI 接打电话 | 和机型的通话音频有关，个别机型对方听不到声音 |

</details>

## 隐私与安全

- **没有 Mika 服务器**：你的话、屏幕内容只发给你自己配置的模型服务商；API Key 加密存在手机上，记忆、对话、运行记录只存在本机（换手机时随安卓的备份和设备迁移带走，Key 不带），检查更新只访问 GitHub 和「关于」里列出的更新镜像（默认打开，可以增删或关掉）。
- 记忆只记你明确说过的偏好和做法，可以查看、修改、删除；密码、验证码、卡号只在你让它记时才记。
- 自动操作第三方 App 和网站可能违反它们的用户协议，请自行判断。重要的事请检查结果（[免责声明](../disclaimer.md)）。微信等 App 有自己的风控，被自动操作时可能提示安全风险或限制登录：控制频率，重要账号谨慎使用。

<details>
<summary><b>常见问题</b></summary>

**无线调试自己关掉了？** 安卓在换 Wi-Fi、重启后会关掉它。你允许的话，Mika 会自己重新打开；还是连不上，就回到「设置手机操作」重新配对。

**系统里找不到无线调试？** 有的手机系统去掉了这一项，可以用电脑经 USB 启动手机助手，见[设置指南](../setup-guide.md)。

**能用自己电脑上跑的模型吗？** 可以，服务商选「自定义」，填局域网地址。

更多问答见[常见问题](../faq.md)。

</details>

## 它是怎么做到的

手机助手经无线调试启动（配对一次），在一块单独的虚拟屏上打开 App；Mika 读界面结构、看不清时再看图，决定下一步点哪。完整结构见[架构说明](../dev/architecture.md)。

<details>
<summary>结构图</summary>

```mermaid
flowchart LR
    you["你的一句话"] --> mika["Mika<br/>（在你手机上）"]
    mika <--> model["你选的模型服务商"]
    mika --> screen["后台屏<br/>手机助手 + 无障碍读屏"] --> apps["手机上的 App"]
    mika --> web["内置浏览器"] --> sites["网站"]
    mika --> data["手机数据<br/>短信、日历、联系人……"]
    mika --> box["Linux 沙箱"]
    mika --> call["电话<br/>实时语音"]
```

</details>

## 社区与贡献

- **文档**：全部文档和阅读顺序见[文档目录](../README.md)
- **交流**：App 里「关于 › 联系作者」扫码加作者微信（请备注 Mika）；不用微信可以加入 [X 群聊](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL)
- **关注作者**：X [@wangzan101](https://x.com/wangzan101)
- **反馈问题**：[提 Issue](https://github.com/wangzan101/Mika/issues/new/choose)，App 里「关于 › 反馈问题」可以附上诊断信息
- **参与贡献**：门槛最低的是给某个 App 或网站补一份使用知识（纯文本，不用写代码）；也欢迎贡献代码，见[贡献指南](../../.github/CONTRIBUTING.zh-CN.md)

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star-card.zh-CN.dark.svg" /><img src="../media/readme/star-card.zh-CN.light.svg" width="640" alt="如果 Mika 帮你省了时间，点个 Star，让更多人找到它。" /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## 贡献者

感谢每一位参与 Mika 的人：

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Contributors" />
</a>

## 许可证

[Apache-2.0](../../LICENSE) · [NOTICE](../../NOTICE) · [第三方组件](../../licenses/THIRD_PARTY_NOTICES.md)
