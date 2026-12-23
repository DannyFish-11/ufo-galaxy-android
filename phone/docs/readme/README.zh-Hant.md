<!-- translated-from: README.md @ 5295b43dceb0 -->

<div align="center">

<img src="../media/logo.png" alt="Mika" width="88" />

# Mika

**住在你手機裡的 AI 助理：說一句話，它在背景把事情辦好。**

操作 App、上網、跑程式、生成圖片和影片、接打電話、讀寫手機資料都行。它在一塊看不見的背景螢幕上做事，你照樣用你的手機。

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/download.zh-Hant.dark.svg" /><img src="../media/readme/download.zh-Hant.light.svg" height="102" alt="下載 APK" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star.zh-Hant.dark.svg" /><img src="../media/readme/star.zh-Hant.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · 開源免費 · 沒有伺服器 · 不用 Root</sub><br/>
<sub><a href="#三步開始">三步開始 ↓</a> · <a href="../README.md">文件</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=%E4%B8%8B%E8%BC%89&color=2ea043" alt="下載量" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=%E7%89%88%E6%9C%AC" alt="版本" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-Kotlin%20日榜%2F週榜第一-555" alt="Trendshift" /></a>

<img src="../media/readme/hero.webp" width="100%" alt="Mika 介紹動畫：先是 Mika 圖示和「住在你手機裡的 AI 助手」；接著說一句「比比附近三家奶茶，做成表格」，你照常滑手機，Mika 在背景螢幕上打開外送 App 逐家比價，做成表格交回對話；接著是三段實機錄影：上網比較兩款手機做成表格、看著小紅書到大眾點評收藏三家店、幫帳單畫花費圖；最後是它能做的八類事" />

[English](../../README.md) · [简体中文](README.zh-CN.md) · 繁體中文 · [日本語](README.ja.md) · [한국어](README.ko.md) · [Español](README.es.md) · [Türkçe](README.tr.md) · [Tiếng Việt](README.vi.md) · [Português](README.pt.md) · [Русский](README.ru.md) · [Bahasa Indonesia](README.id.md) · [العربية](README.ar.md) · [فارسی](README.fa.md) · [ئۇيغۇرچە](README.ug.md) · [Uyghurche](README.ug-Latn.md)

<sub>這份繁體中文版譯自簡體中文版。用詞不夠道地、或內容跟原文對不上的地方，歡迎直接發 PR 修改。</sub>

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>不佔用你的螢幕</b><br/><sub>在獨立的背景螢幕上做事，你照常用手機</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>什麼 App 都能用</b><br/><sub>像人一樣看畫面、找按鈕，不用逐一適配</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>裝好就能用</b><br/><sub>一個 APK，不用 Root、不用一直接著電腦</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>資料留在手機上</b><br/><sub>沒有 Mika 伺服器，只傳給你選的模型</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>越用越上手</b><br/><sub>記住偏好，辦成的事變成技能</sub></td>
</tr>
</table>

## 它能幫你辦什麼

說一句話就好。下面都是測試機上的實際錄影和截圖。

<sub>部分示範用到中國大陸常見的 App：美團用來叫外送，小紅書和大眾點評用來找店家。Mika 不綁定這些 App，手機上任何 App 和網站都能用。</sub>

<table>
<tr>
<th colspan="2" align="center">📱 操作任何 App</th>
<th align="center">🌐 上網</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-capsule-order.webp" width="220" alt="你正在看影片，點膠囊說「美團上點一份上次那家的外送」，Mika 在膠囊面板的小畫面裡打開美團找到上次那家，停在下單前等你同意，影片一直沒停" /><br/><b>「美團上點一份上次那家的外送」</b><br/><sub>滑著影片點膠囊說，影片不停；停在下單前等你同意</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-ask-screen-save.webp" width="220" alt="看著小紅書的咖啡店清單，點膠囊「問這一屏」說「把前三家都在大眾點評收藏」，Mika 在背景打開大眾點評逐家收藏" /><br/><b>「把前三家都在大眾點評收藏」</b><br/><sub>看著小紅書的清單「問這一屏」，它一家家搜到收好</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/web-compare-phones.webp" width="220" alt="背景瀏覽器翻網頁，對話裡出現兩款手機的比較表格" /><br/><b>「比較 iPhone 17 Pro 和小米 17 Pro，做成表格」</b><br/><sub>背景瀏覽器翻官網和評測，表格附上資料來源</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 檔案與運算</th>
<th align="center">🎨 生成圖片和影片</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/files-bill-chart.webp" width="220" alt="傳一份帳單，Mika 跑 Python 畫出花費圖" /><br/><b>「看看上個月錢都花到哪了，畫個圖」</b><br/><sub>在手機裡跑 Python，回你一張圖和幾句結論</sub></td>
<td align="center" valign="top"><img src="../media/readme/files-receipts-pdf.webp" width="220" alt="從相簿挑出這個月的單據照片，合成一個 PDF 傳到對話裡" /><br/><b>「把這個月的單據照片合成一個 PDF」</b><br/><sub>直接從相簿挑出單據，PDF 傳到對話裡</sub></td>
<td align="center" valign="top"><img src="../media/readme/gen-poster.webp" width="220" alt="對話裡出現一張米色邀請函風格的「慢讀一本書」讀書會海報，附手機用 PNG 和 A4 列印用 PDF" /><br/><b>「幫週末的讀書會做一張海報」</b><br/><sub>出圖，另附可以直接列印的 A4 PDF</sub></td>
</tr>
<tr>
<th align="center">📞 接打電話</th>
<th align="center">🗂️ 讀寫手機資料</th>
<th align="center">⏰ 自動化</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/phone-auto-answer.webp" width="220" alt="AI 接打電話的接聽頁：自動接聽來電待命中，可設定接聽範圍、接聽等待、始終由本人接聽、開場白和給 AI 的交代" /><br/><b>來電它幫你接，要辦的事它幫你打</b><br/><sub>掛斷後給你摘要和待辦</sub></td>
<td align="center" valign="top"><img src="../media/readme/data-app-usage.webp" width="220" alt="問「最近 7 天我滑最多的是哪幾個 App」，Mika 直接讀手機的使用時間，幾秒就排出名次" /><br/><b>「最近 7 天我滑最多的是哪幾個 App？」</b><br/><sub>不開 App，幾秒排出名次</sub></td>
<td align="center" valign="top"><img src="../media/readme/auto-daily-issues.webp" width="220" alt="說「每天早上 8 點看看 GitHub 上 wangzan101/Mika 新開的 issue，挑出 bug 排個序傳給我」，Mika 定好排序規則，確認排程任務每天 08:00 執行" /><br/><b>「每天 8 點看看新開的 issue，挑出 bug 排個序」</b><br/><sub>建好排程任務，時間到自己辦</sub></td>
</tr>
</table>

還可以說：

- **操作 App**：「總結一下群組裡今天聊了什麼」；設成預設數位助理後，長按電源鍵也能帶著這個畫面叫它<sub>（什麼 App 都能用，不用 Root、不用每個 App 單獨適配；登入、驗證碼、付款交給你）</sub>
- **上網**：「搜搜大家對這款耳機的評價，總結優缺點」「把這篇論文的 PDF 下載下來，翻成中文」<sub>（內建電腦版瀏覽器，登入過的網站保持登入，能下載、上傳）</sub>
- **檔案**：「把這段錄音轉成文字，整理成會議紀錄」「把這幾張截圖裡的表格彙整成一個 Excel」<sub>（每個對話一個 Linux 沙箱，能跑 Python、Node 和 shell）</sub>
- **生成**：傳一張照片「背景換成海邊」；「用這張照片做一段 5 秒的影片」<sub>（畫圖用 OpenAI 或 Gemini，做影片用火山方舟 Seedance 或 OpenAI，都用你自己的 Key）</sub>
- **電話**：「打給王師傅，問明天幾點能來修冷氣」；接完電話，順手起草一則微信跟進訊息<sub>（標準模式：語音辨識 → 你的聊天模型 → 語音合成，什麼模型都行；也可以用即時模式，OpenAI Realtime、火山方舟豆包或 Google Gemini Live）</sub>
- **手機資料**：「明天的會改到 4 點，傳簡訊告訴與會的人」「剛才那則驗證碼是多少」「開勿擾，明早 7 點關掉」
- **自動化**：「把幾個購物 App 的簽到都做了，以後每天 8 點自動做」「這件降價超過 50 元告訴我」
- **小應用**：「幫我做個喝水紀錄」「這週喝了多少水？」<sub>（Mika 在聊天裡做的小工具，各有自己的資料和介面；定時任務、提醒也能往裡記）</sub>

## 在哪都能叫它

<table>
<tr>
<td align="center" width="26%"><img src="../media/readme/remote-wechat.webp" width="180" alt="在微信裡傳給 Mika「看看 GitHub 上 wangzan101/Mika 這個倉庫現在多少 star，截圖傳給我」，Mika 在背景查完，文字和截圖傳回微信" /><br/><b>人在外面，微信裡傳一句</b><br/><sub>結果傳回微信；飛書也一樣</sub></td>
<td align="center" width="74%"><img src="../media/readme/remote-computer.webp" width="700" alt="左邊電腦上的 Claude 一句話交辦任務，右邊手機上 Mika 在背景螢幕打開汽車之家查 SUV 銷量排行，結果回到電腦" /><br/><b>電腦上的 AI 助手也能交辦任務</b><br/><sub>在 Claude Code、Codex 說一句，手機上就辦起來（<a href="../computer.md">從電腦使用 Mika</a>）</sub></td>
</tr>
</table>

<table>
<tr>
<th colspan="2" align="center">🤖 Any AI product can call Mika</th>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-doubao.webp" width="360" alt="In Doubao, say &quot;use Mika MCP, open Settings and look up this phone's model&quot;; Mika opens Settings in the background and replies with the model, system, chip, memory and storage" /><br/><b>Doubao</b><br/><sub>"Open Settings and tell me this phone's model"</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-workbuddy.webp" width="360" alt="In WorkBuddy, say &quot;use Mika MCP to open Xiaohongshu and see what's there&quot;; Mika opens the app and lists the posts on the feed" /><br/><b>WorkBuddy</b><br/><sub>"Open Xiaohongshu and see what's there"</sub></td>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-today.webp" width="180" alt="In Today, say &quot;open the first three jobs and just say hi&quot;; Mika opens each job on the app, greets the recruiter and moves on, then reports all three as delivered" /><br/><b>Today</b><br/><sub>"Open the first three jobs and say hi"</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-manus.webp" width="180" alt="In Manus, ask to send a message to a test group; Mika opens WeChat, finds the group, sends the message and confirms it appeared" /><br/><b>Manus</b><br/><sub>"Send a message to the test group on WeChat"</sub></td>
</tr>
</table>

| 從哪 | 怎麼用 |
|---|---|
| **懸浮膠囊** | 在別的 App 裡點一下膠囊，選「問這一屏」，把眼前這個畫面傳給它：「這要怎麼回」「把這幾家都收藏」；也可以直接打字、說話 |
| **長按電源鍵** | 設成預設數位助理後，長按就能叫出來，自動帶上目前這個畫面 |
| **電話** | 幫你接聽、幫你撥打，掛斷後整理摘要和跟進訊息 |

## 三步開始

1. **下載安裝**：從 [Releases](https://github.com/wangzan101/Mika/releases/latest) 下載 APK。
2. **連上模型**：設定 › 模型，填入一組 API Key，或直接用 ChatGPT、xAI、OpenRouter 帳號登入（[模型與登入](../models.md)）。模型依服務商的價格計費，Mika 本身不收錢。
3. **要它操作 App**：照著設定裡「設定手機操作」的引導，在手機上配對一次無線偵錯（[設定指南](../setup-guide.md)）。只聊天、上網、處理檔案的話可以跳過這一步。

然後說一句試試：「幫我設明天早上 9:40 和 10:00 的鬧鐘」。

> 💡 手邊有電腦？把這句話傳給電腦上的 AI 助手，它會幫你裝好：<br/>
> `請依照 https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.md 的步驟，幫我把 Mika 安裝到透過 USB 連著的 Android 手機上。`

## 還有這些

<table>
<tr>
<td align="center" width="25%"><img src="../media/readme/skip-splash-ad.webp" width="150" alt="開屏廣告被自動跳過" /><br/><sub>開屏廣告，一閃就跳過</sub></td>
<td align="center" width="25%"><img src="../media/readme/ask-screen-reply.webp" width="150" alt="收到一則簡訊，點膠囊「問這一屏」：「這要怎麼回」，Mika 按幾種情況給出回覆" /><br/><sub>問這一屏：「這要怎麼回」</sub></td>
<td align="center" width="25%"><img src="../media/readme/teach-skill.webp" width="150" alt="教 Mika 在汽車之家看 SUV 銷量排行，示範一遍後整理成技能" /><br/><sub>示範一遍，它就學會了</sub></td>
<td align="center" width="25%"><img src="../media/readme/memory-preference.webp" width="150" alt="說一句以後點咖啡都少冰，記憶頁多出一條偏好" /><br/><sub>說一次，以後都記得</sub></td>
</tr>
</table>

- **邊做邊聊**：任務進行中隨時補充、更正或叫停；停下後說「繼續」，它從停下的地方接著做。
- **常用任務、多步驟任務**：常說的話存成帶空格可填的範本；幾步連在一起的事依序一步步辦。
- **按住說話**：手機內建辨識、十幾家語音服務商，或者不用連網的離線語音包。
- **擴充**：MCP 服務（Notion、GitHub 等照著引導就能接上）和外掛；飛書機器人（[飛書](../feishu.md)）。
- **過程可查**：每一步點了什麼、輸入了什麼都能回看；Token 用量按天、按服務商統計。

預設是**自主模式**，事情直接做完；在 設定 › 手機操作 裡關掉它，付款、打電話、解除安裝或清空 App 會先問你（[哪些事先問你](../modes.md)）。每一項的細節見[功能詳細說明](../features.md)。

<details>
<summary>已經寫好使用知識的 App 和網站（沒寫到的照樣能用）</summary>

完整清單見英文版 README 的 [And more](../../README.md#and-more) 一節，會隨內建知識自動更新。

</details>

<details>
<summary>支援的模型服務商</summary>

內建的服務商預設和「自定義」能接的介面類型，完整清單見英文版 README 的 [And more](../../README.md#and-more) 一節，會隨程式碼自動更新。

也可以不填 Key：用 ChatGPT（Plus / Pro）、xAI / Grok、OpenRouter 帳號登入。新增模型的步驟和各家登入的注意事項見[模型與登入](../models.md)。

</details>

## 能在哪些手機上用

Android 10 起能聊天、上網、處理檔案；操作 App 需要 Android 12，**建議 Android 14+**。不確定自己的手機行不行？設定 › 手機操作 › **相容性自我檢查**，一分鐘左右跑完，結果可以一鍵[回報給我們](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml)。

<details>
<summary>詳細需求</summary>

| | 需求 |
|---|---|
| 聊天、上網、檔案 | Android 10 以上 |
| 操作手機 App | Android 12 以上；**建議 Android 14+**（背景螢幕有自己的焦點，不影響你在主螢幕打字；不同對話的任務也能同時進行） |
| Linux 沙箱 | arm64 裝置 |
| AI 接打電話 | 跟機型的通話音訊有關，少數機型對方聽不到聲音 |

</details>

## 隱私與安全

- **沒有 Mika 伺服器**：你說的話、螢幕內容只會傳給你自己設定的模型服務商；API Key 加密保存在手機上，記憶、對話、執行紀錄只存在本機（換手機時隨 Android 的備份和裝置轉移帶走，Key 不帶），檢查更新只連到 GitHub 和「關於」裡列出的更新鏡像（預設開啟，可以增刪或關掉）。
- 記憶只記你明確說過的偏好和做法，可以查看、修改、刪除；密碼、驗證碼、卡號只在你要它記時才記。
- 自動操作第三方 App 和網站可能違反它們的使用條款，請自行判斷。重要的事請檢查結果（[免責聲明](../disclaimer.md)）。微信等 App 有自己的風控，被自動操作時可能提示安全風險或限制登入：控制頻率，重要帳號謹慎使用。

<details>
<summary><b>常見問題</b></summary>

**無線偵錯自己關掉了？** Android 在換 Wi-Fi、重新開機後會關掉它。你允許的話，Mika 會自己重新打開；還是連不上，就回到「設定手機操作」重新配對。

**系統裡找不到無線偵錯？** 有的手機系統拿掉了這一項，可以用電腦透過 USB 啟動手機助手，見[設定指南](../setup-guide.md)。

**有的頁面讀不到、截不到？** 付款、輸入密碼這類頁面禁止截圖，Mika 會請你接手。

**能用自己電腦上跑的模型嗎？** 可以，服務商選「自定義」，填區域網路位址即可。

**App 有繁體中文介面嗎？** 有。介面有繁體中文、簡體中文、英文、阿拉伯語、波斯語、日文、韓文、西班牙文、葡萄牙文、俄文、印尼文、土耳其文和越南文，跟隨系統語言，也可以在 設定 › 語言與外觀 裡切換。

**更新從哪裡來？** 只從本倉庫的 [Releases](https://github.com/wangzan101/Mika/releases) 發布；App 裡「關於 › 檢查更新」也能直接升級。

更多問答見[常見問題](../faq.md)。

</details>

## 它是怎麼做到的

手機助手透過無線偵錯啟動（配對一次），在一塊獨立的虛擬螢幕上打開 App；Mika 讀取介面結構，看不清楚時再看截圖，決定下一步點哪裡。完整架構見[架構說明](../dev/architecture.md)。

<details>
<summary>架構圖</summary>

```mermaid
flowchart LR
    you["你的一句話"] --> mika["Mika<br/>（在你手機上）"]
    mika <--> model["你選的模型服務商"]
    mika --> screen["背景螢幕<br/>手機助手 + 無障礙讀屏"] --> apps["手機上的 App"]
    mika --> web["內建瀏覽器"] --> sites["網站"]
    mika --> data["手機資料<br/>簡訊、行事曆、聯絡人……"]
    mika --> box["Linux 沙箱"]
    mika --> call["電話<br/>即時語音"]
```

</details>

## 社群與貢獻

- **文件**：全部文件和閱讀順序見[文件目錄](../README.md)
- **交流**：App 裡「關於 › 聯絡作者」掃碼加作者微信（請備註 Mika）；不用微信的話可以加入 [X 群聊](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL)
- **關注作者**：X [@wangzan101](https://x.com/wangzan101)
- **回報問題**：[開 Issue](https://github.com/wangzan101/Mika/issues/new/choose)，App 裡「關於 › 回報問題」可以附上診斷資訊
- **參與貢獻**：門檻最低的是為某個 App 或網站補一份使用知識（純文字，不用寫程式）；也歡迎貢獻程式碼，見[貢獻指南](../../.github/CONTRIBUTING.zh-CN.md)

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star-card.zh-Hant.dark.svg" /><img src="../media/readme/star-card.zh-Hant.light.svg" width="640" alt="如果 Mika 幫你省了時間，點個 Star，讓更多人找到它。" /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## 貢獻者

感謝每一位參與 Mika 的人：

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Contributors" />
</a>

## 授權條款

[Apache-2.0](../../LICENSE) · [NOTICE](../../NOTICE) · [第三方元件](../../licenses/THIRD_PARTY_NOTICES.md)
