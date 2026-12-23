<div align="center">

<img src="docs/media/logo.png" alt="Mika" width="88" />

# Mika

**The AI assistant that lives in your phone: say one sentence, and it gets the job done in the background.**

It operates apps, browses the web, runs code, makes images and videos, answers and places calls, and reads and writes your phone's data. It works on a hidden background screen, so you keep using your phone as usual.

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/media/readme/download.en.dark.svg" /><img src="docs/media/readme/download.en.light.svg" height="102" alt="Download APK" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/media/readme/star.en.dark.svg" /><img src="docs/media/readme/star.en.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · Open source and free · No server · No root</sub><br/>
<sub><a href="#get-started-in-three-steps">Get started ↓</a> · <a href="docs/README.en.md">Docs</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=downloads&color=2ea043" alt="downloads" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=version" alt="version" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-%231%20Kotlin%20daily%20%26%20weekly-555" alt="Trendshift" /></a>

<img src="docs/media/readme/hero.webp" width="100%" alt="Mika intro animation: it opens with the Mika logo and the line &quot;The AI assistant that lives in your phone&quot;; then say &quot;compare three milk tea shops nearby and make a table&quot;, keep scrolling your phone while Mika opens a delivery app on its background screen, compares the shops one by one and hands back a table; then three real screen recordings: comparing two phones on the web as a table, saving three cafés seen on Xiaohongshu to Dianping, and charting a bill; finally the eight kinds of things it can do" />

English · [简体中文](docs/readme/README.zh-CN.md) · [繁體中文](docs/readme/README.zh-Hant.md) · [日本語](docs/readme/README.ja.md) · [한국어](docs/readme/README.ko.md) · [Español](docs/readme/README.es.md) · [Türkçe](docs/readme/README.tr.md) · [Tiếng Việt](docs/readme/README.vi.md) · [Português](docs/readme/README.pt.md) · [Русский](docs/readme/README.ru.md) · [Bahasa Indonesia](docs/readme/README.id.md) · [العربية](docs/readme/README.ar.md) · [فارسی](docs/readme/README.fa.md) · [ئۇيغۇرچە](docs/readme/README.ug.md) · [Uyghurche](docs/readme/README.ug-Latn.md)

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>Leaves your screen alone</b><br/><sub>Works on a separate background screen while you use your phone</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>Works with any app</b><br/><sub>Reads the screen and finds buttons like a person, no per-app integration</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>Install and go</b><br/><sub>One APK: no root, no computer kept plugged in</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>Your data stays on your phone</b><br/><sub>No Mika server; it talks only to the model you pick</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>Gets better with use</b><br/><sub>Remembers your preferences and turns finished tasks into skills</sub></td>
</tr>
</table>

## What it can do for you

Just say it. Everything below is a real screen recording or screenshot from a test phone.

<sub>Several demos use apps popular in China: WeChat is the main messaging app there, Meituan is for food delivery, and Xiaohongshu (RED) and Dianping are for finding places to go. Mika isn't tied to them; it works with any app or website on your phone.</sub>

<table>
<tr>
<th colspan="2" align="center">📱 Operate any app</th>
<th align="center">🌐 Browse the web</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="docs/media/readme/app-capsule-order.webp" width="220" alt="While watching a video, tap the capsule and say &quot;order the same takeout as last time on Meituan&quot;; Mika opens Meituan in the capsule's small live view, finds that restaurant and stops before checkout to wait for you; the video never pauses" /><br/><b>"Order the same takeout as last time on Meituan"</b><br/><sub>Said from the capsule while a video plays; it stops before checkout for your OK</sub></td>
<td align="center" valign="top" width="33%"><img src="docs/media/readme/app-ask-screen-save.webp" width="220" alt="Looking at a list of cafés on Xiaohongshu, tap the capsule, ask about this screen and say &quot;save the top three on Dianping&quot;; Mika opens Dianping in the background and saves them one by one" /><br/><b>"Save the top three on Dianping"</b><br/><sub>"Ask about this screen" on a Xiaohongshu list; it finds and saves each one</sub></td>
<td align="center" valign="top" width="33%"><img src="docs/media/readme/web-compare-phones.webp" width="220" alt="The background browser goes through web pages and a comparison table of two phones appears in the chat" /><br/><b>"Compare the iPhone 17 Pro and Xiaomi 17 Pro in a table"</b><br/><sub>Reads official sites and reviews in the background browser; sources included</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 Files and computing</th>
<th align="center">🎨 Images and videos</th>
</tr>
<tr>
<td align="center" valign="top"><img src="docs/media/readme/files-bill-chart.webp" width="220" alt="Send a bill and Mika runs Python to draw a spending chart" /><br/><b>"Where did my money go last month? Draw a chart"</b><br/><sub>Runs Python on the phone and replies with a chart and takeaways</sub></td>
<td align="center" valign="top"><img src="docs/media/readme/files-receipts-pdf.webp" width="220" alt="Picks this month's receipt photos from the gallery and puts them into one PDF in the chat" /><br/><b>"Put this month's receipt photos into one PDF"</b><br/><sub>Picks the receipts from the gallery and sends the PDF to the chat</sub></td>
<td align="center" valign="top"><img src="docs/media/readme/gen-poster.webp" width="220" alt="A beige invitation-style poster for a book club appears in the chat, with a PNG for phones and an A4 PDF for printing" /><br/><b>"Make a poster for this weekend's book club"</b><br/><sub>Plus an A4 PDF ready to print</sub></td>
</tr>
<tr>
<th align="center">📞 Answer and place calls</th>
<th align="center">🗂️ Phone data</th>
<th align="center">⏰ Automation</th>
</tr>
<tr>
<td align="center" valign="top"><img src="docs/media/readme/phone-auto-answer.webp" width="220" alt="The answer tab of AI calls: auto-answer is on standby, with settings for who to answer, how long to wait, who you always answer yourself, the greeting and instructions for the AI" /><br/><b>It answers calls for you and makes calls to get things done</b><br/><sub>You get a summary and to-dos after hang-up</sub></td>
<td align="center" valign="top"><img src="docs/media/readme/data-app-usage.webp" width="220" alt="Asked which apps were used most in the last 7 days, Mika reads the phone's usage stats directly and ranks them in seconds" /><br/><b>"Which apps did I use most in the last 7 days?"</b><br/><sub>No app opened, ranked in seconds</sub></td>
<td align="center" valign="top"><img src="docs/media/readme/auto-daily-issues.webp" width="220" alt="Say &quot;every morning at 8, check new issues in wangzan101/Mika on GitHub, pick out the bugs and rank them&quot;; Mika agrees on the ranking rules and confirms a scheduled task that runs daily at 08:00" /><br/><b>"Every day at 8, check new issues and rank the bugs"</b><br/><sub>Sets up a scheduled task that runs on time</sub></td>
</tr>
</table>

You can also say:

- **Apps**: "Sum up what the group chatted about today"; set Mika as the default digital assistant and long-press the power button to call it with the current screen <sub>(works with any app, no root, no per-app integration; logins, verification codes and payments are handed to you)</sub>
- **Web**: "See what people say about these earbuds and sum up the pros and cons", "Download this paper's PDF and translate it into Chinese" <sub>(a built-in desktop-class browser that stays signed in, downloads and uploads)</sub>
- **Files**: "Transcribe this recording and turn it into meeting notes", "Combine the tables in these screenshots into one Excel sheet" <sub>(each conversation has a Linux sandbox that runs Python, Node and shell)</sub>
- **Create**: send a photo, "change the background to a beach"; "make a 5-second video from this photo" <sub>(images with OpenAI or Gemini, videos with Volcengine Ark Seedance or OpenAI, all on your own key)</sub>
- **Calls**: "Call the repairman and ask what time he can come fix the AC tomorrow"; after a call, draft a follow-up message <sub>(Standard mode: speech recognition → your chat model → speech synthesis, any models; or Realtime with OpenAI Realtime, Volcengine Ark Doubao, or Google Gemini Live)</sub>
- **Phone data**: "Move tomorrow's meeting to 4 and text everyone invited", "What was that verification code just now?", "Turn on Do Not Disturb and turn it off at 7 tomorrow"
- **Automation**: "Do my daily check-ins in these shopping apps, and every day at 8 from now on", "Tell me when this drops by more than $50"
- **Mini apps**: "Make me a water-intake tracker", "How much water did I drink this week?" <sub>(little tools Mika builds in chat, each with its own data and screen; scheduled tasks and reminders can write into them)</sub>

## Call it from anywhere

<table>
<tr>
<td align="center" width="26%"><img src="docs/media/readme/remote-wechat.webp" width="180" alt="In WeChat, send Mika &quot;check how many stars wangzan101/Mika has on GitHub and send me a screenshot&quot;; Mika checks in the background and sends the text and screenshot back to WeChat" /><br/><b>Out and about? Send one line in WeChat</b><br/><sub>Results come back to WeChat; Feishu works too</sub></td>
<td align="center" width="74%"><img src="docs/media/readme/remote-computer.webp" width="700" alt="On the left, Claude on a computer hands off a task in one sentence; on the right, Mika on the phone opens an SUV sales chart on its background screen, and the result goes back to the computer" /><br/><b>AI agents on your computer can hand it tasks</b><br/><sub>One sentence in Claude Code or Codex and it gets done on the phone (<a href="docs/computer.en.md">use Mika from a computer</a>)</sub></td>
</tr>
</table>

<table>
<tr>
<th colspan="2" align="center">🤖 Any AI product can call Mika</th>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-doubao.webp" width="360" alt="In Doubao, say &quot;use Mika MCP, open Settings and look up this phone's model&quot;; Mika opens Settings in the background and replies with the model, system, chip, memory and storage" /><br/><b>Doubao</b><br/><sub>"Open Settings and tell me this phone's model"</sub></td>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-workbuddy.webp" width="360" alt="In WorkBuddy, say &quot;use Mika MCP to open Xiaohongshu and see what's there&quot;; Mika opens the app and lists the posts on the feed" /><br/><b>WorkBuddy</b><br/><sub>"Open Xiaohongshu and see what's there"</sub></td>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-today.webp" width="180" alt="In Today, say &quot;open the first three jobs and just say hi&quot;; Mika opens each job on the app, greets the recruiter and moves on, then reports all three as delivered" /><br/><b>Today</b><br/><sub>"Open the first three jobs and say hi"</sub></td>
<td align="center" valign="top" width="50%"><img src="docs/media/readme/remote-manus.webp" width="180" alt="In Manus, ask to send a message to a test group; Mika opens WeChat, finds the group, sends the message and confirms it appeared" /><br/><b>Manus</b><br/><sub>"Send a message to the test group on WeChat"</sub></td>
</tr>
</table>

| From | How |
|---|---|
| **Floating capsule** | In any app, tap the capsule and pick **Ask about this screen** to send it what you're looking at: "how should I reply?", "save these places"; you can also type or speak |
| **Long-press power** | Once Mika is the default digital assistant, long-press to call it with the current screen attached |
| **Phone calls** | Answers and places calls for you, then writes up a summary and follow-up messages |
| **Other AI products** (Doubao, Manus, Today, WorkBuddy…) | Open **Use from other AIs** and connect it; that AI then talks to Mika just like you ([use Mika from a computer](docs/computer.en.md)) |

## Get started in three steps

1. **Install**: download the APK from [Releases](https://github.com/wangzan101/Mika/releases/latest).
2. **Connect a model**: in Settings › Model, enter an API key, or just sign in with a ChatGPT, xAI or OpenRouter account ([models and sign-in](docs/models.en.md)). Models are billed at the provider's prices; Mika itself is free.
3. **To operate phone apps**: follow the "Set up phone control" wizard in Settings and pair wireless debugging on the phone once ([setup guide](docs/setup-guide.en.md)). Skip this if you only want chat, web and files.

Then try saying: "Set alarms for 9:40 and 10:00 tomorrow morning".

> 💡 Have a computer handy? Send this to the AI agent on it and it will set everything up for you:<br/>
> `Follow https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.en.md to install Mika on the Android phone connected over USB.`

## And more

<table>
<tr>
<td align="center" width="25%"><img src="docs/media/readme/skip-splash-ad.webp" width="150" alt="A splash ad gets skipped automatically" /><br/><sub>Splash ads, skipped in a blink</sub></td>
<td align="center" width="25%"><img src="docs/media/readme/ask-screen-reply.webp" width="150" alt="A text message arrives; tap the capsule and ask about this screen, &quot;how should I reply?&quot;, and Mika suggests replies for a few cases" /><br/><sub>Ask about this screen: "how should I reply?"</sub></td>
<td align="center" width="25%"><img src="docs/media/readme/teach-skill.webp" width="150" alt="Teaching Mika to look up an SUV sales ranking in a car app; after one demo it turns the steps into a skill" /><br/><sub>Show it once and it learns</sub></td>
<td align="center" width="25%"><img src="docs/media/readme/memory-preference.webp" width="150" alt="Say &quot;from now on, always less ice in my coffee&quot; and a new preference appears on the memory page" /><br/><sub>Say it once, remembered for good</sub></td>
</tr>
</table>

- **Talk while it works**: add, correct or stop at any time while a task runs; after a stop, say "continue" and it picks up where it left off.
- **Saved and multi-step tasks**: save things you say often as templates with blanks; chain several steps and it does them in order.
- **Hold to talk**: the phone's built-in recognition, a dozen-plus speech providers, or an offline voice pack.
- **Extensions**: MCP servers (Notion, GitHub and more, with guided setup) and plugins; a Feishu bot ([Feishu](docs/feishu.en.md)).
- **See every step**: replay what it tapped and typed at each step; token usage by day and by provider.

By default Mika runs in **Autonomous mode** and just does everything; turn it off under Settings › Phone control and Mika checks with you first before paying, calling, or uninstalling and resetting apps ([what Mika asks first](docs/modes.en.md)). For the details of each feature, see [features in detail](docs/features.en.md).

<details>
<summary>Apps and websites with built-in usage knowledge (anything not listed still works)</summary>

The names are shown as they appear in the knowledge files.

<!-- generated:knowledge:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
| Category | Built in |
|---|---|
| **Apps** | 阿里巴巴, 支付宝, Amazon, Android 设置, 百度, 百家号, 哔哩哔哩, BOSS直聘, ChatGPT, Chrome, 得到, 大众点评, Discord, 抖音, 飞书, GitHub, Gmail, Google Calendar, Google Maps, Instagram, 京东, 即刻, 快手, 领英, 美团, 美团外卖, Netflix, 拼多多, QQ, QQ邮箱, QQ音乐, Reddit, Slack, Spotify, 淘宝, Telegram, TikTok, 今日头条, Uber, Uber Eats, 微信, 微博, WhatsApp, X, 闲鱼, 小黑盒, 小红书, YouTube, 知乎 |
| **Websites** | 铁路12306, 1688, Amazon, 百度搜索, 哔哩哔哩, Google Calendar, 携程旅行, 大众点评, 豆瓣, 抖音, GitHub, Instagram, 京东, Gmail, Google Maps, 美团, 淘宝网, Telegram, 百度贴吧, 百度热搜, 微博, 搜狗微信, WhatsApp, 小红书, 小宇宙, QQ音乐, YouTube, 知乎, BOSS直聘 |
| **How-to skills** | App 自带函数, 改 Mika 自己的设置, 把内容整理成文字, 处理 PDF 文档, 查清一件事, 消息与邮件, 做小应用, 写技能 |
<!-- generated:knowledge:end -->

</details>

<details>
<summary>Supported model providers</summary>

<!-- generated:providers:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
Presets for DeepSeek, 通义千问, 阿里云百炼 Token Plan, Kimi, 智谱, 智谱 Coding Plan, 硅基流动, 火山方舟, 火山方舟 Coding Plan, 火山方舟 Agent Plan, MiniMax, 阶跃星辰, 腾讯混元, 百度千帆, OpenRouter, OpenCode Go, Anthropic, Gemini, OpenAI, xAI, Mistral, Groq, Cloudflare Workers AI, Ollama, LM Studio and more; for any other provider pick Custom (自定义), which takes any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint.
<!-- generated:providers:end -->

You can also skip the key and sign in with a ChatGPT (Plus / Pro), xAI / Grok or OpenRouter account. Steps for adding a model, and what to know about each sign-in, are in [models and sign-in](docs/models.en.md).

</details>

## Which phones

Chat, web and files work from Android 10; operating apps needs Android 12, and **Android 14+ is recommended**. Not sure your phone is up to it? Run Settings › Phone control › **Compatibility self-check**: it takes about a minute, and you can [send us the results](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml) in one tap.

<details>
<summary>Detailed requirements</summary>

| | Requirement |
|---|---|
| Chat, web, files | Android 10 or later |
| Operating phone apps | Android 12 or later; **Android 14+ recommended** (the background screen has its own focus, so it doesn't get in the way of your typing on the main screen, and tasks from different conversations can run at the same time) |
| Linux sandbox | arm64 devices |
| AI calls | Depends on the phone's call audio; on a few models the other side can't hear the AI |

</details>

## Privacy & safety

- **There is no Mika server**: what you say and what's on your screen go only to the model provider you set up; API keys are stored encrypted on the phone; memories, conversations and run records stay on the device (Android backup and phone transfer carry them to a new phone, without the keys), and update checks only contact GitHub and the update mirrors listed under About (on by default; you can edit them or turn them off).
- Memory keeps only preferences and ways of doing things you've clearly told it, and you can view, edit or delete them; passwords, codes and card numbers are kept only when you ask it to remember them.
- Operating third-party apps and websites automatically may break their terms of service, so use your own judgment. For anything important, check the results ([disclaimer](docs/disclaimer.en.md)). Apps like WeChat run their own risk controls and may show a security warning or restrict login when operated automatically: keep the pace moderate and be careful with important accounts.

<details>
<summary><b>FAQ</b></summary>

**Wireless debugging turned itself off?** Android turns it off when you change Wi-Fi or restart. With your permission, Mika turns it back on by itself; if it still can't connect, go back to "Set up phone control" and pair again.

**Can't find wireless debugging on my phone?** Some phone systems leave it out. You can start the phone helper from a computer over USB instead; see the [setup guide](docs/setup-guide.en.md).

**Some screens can't be read or captured?** Pages like payments and password entry block screenshots, so Mika asks you to take over there.

**Can I use a model running on my own computer?** Yes: pick "Custom" as the provider and enter its address on your local network.

**Is the app in English?** Yes. The app UI comes in English, Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish and Vietnamese, follows your system language, and can be switched in Settings › Language & appearance. The built-in app and website knowledge is written in Chinese, but that doesn't limit you: the model reads it fine, and you can talk to Mika in English.

**Where do updates come from?** Only from this repository's [Releases](https://github.com/wangzan101/Mika/releases); you can also upgrade in the app from About › Check for updates.

More answers are in the [FAQ](docs/faq.en.md).

</details>

## How it works

The phone helper is started over wireless debugging (pair once) and opens apps on a separate virtual screen; Mika reads the UI structure, looks at a screenshot when that isn't enough, and decides what to tap next. The full design is in the [architecture notes](docs/dev/architecture.md).

<details>
<summary>Diagram</summary>

```mermaid
flowchart LR
    you["What you say"] --> mika["Mika<br/>(on your phone)"]
    mika <--> model["Model provider you pick"]
    mika --> screen["Background screen<br/>phone helper + accessibility"] --> apps["Apps on the phone"]
    mika --> web["Built-in browser"] --> sites["Websites"]
    mika --> data["Phone data<br/>SMS, calendar, contacts…"]
    mika --> box["Linux sandbox"]
    mika --> call["Calls<br/>real-time voice"]
```
</details>

## Community & contributing

- **Docs**: all docs and a suggested reading order are in the [docs index](docs/README.en.md)
- **Community**: join the [X group chat](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL); to reach the author on WeChat, scan the QR code in the app under About › Contact the author (mention Mika in your request)
- **Follow the author**: X [@wangzan101](https://x.com/wangzan101)
- **Report a problem**: [open an issue](https://github.com/wangzan101/Mika/issues/new/choose); About › Send feedback in the app can attach diagnostics
- **Contribute**: the easiest start is adding usage knowledge for an app or website (plain text, no code needed); code contributions are welcome too, see the [contributing guide](.github/CONTRIBUTING.md)

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/media/readme/star-card.en.dark.svg" /><img src="docs/media/readme/star-card.en.light.svg" width="640" alt="If Mika saves you time, give it a star — it helps more people find it." /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## Contributors

Thanks to everyone who has helped build Mika:

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Contributors" />
</a>

## License

[Apache-2.0](LICENSE) · [NOTICE](NOTICE) · [Third-party components](licenses/THIRD_PARTY_NOTICES.md)
