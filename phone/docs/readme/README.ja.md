<!-- translated-from: README.md @ cace81bcd7c3 -->

<div align="center">

<img src="../media/logo.png" alt="Mika" width="88" />

# Mika

**スマホの中に住む AI アシスタント。ひと言伝えれば、バックグラウンドで用事を片づけてくれます。**

アプリの操作、ウェブ検索、コードの実行、画像や動画の生成、電話の応答と発信、スマホのデータの読み書きまでこなします。作業は見えないバックグラウンド画面で進むので、その間もスマホはいつもどおり使えます。

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/download.ja.dark.svg" /><img src="../media/readme/download.ja.light.svg" height="102" alt="APK をダウンロード" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star.ja.dark.svg" /><img src="../media/readme/star.ja.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · オープンソースで無料 · サーバーなし · Root 不要</sub><br/>
<sub><a href="#3-ステップで始める">3 ステップで始める ↓</a> · <a href="../README.en.md">ドキュメント</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="Star" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=%E3%83%80%E3%82%A6%E3%83%B3%E3%83%AD%E3%83%BC%E3%83%89&color=2ea043" alt="ダウンロード数" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=%E3%83%90%E3%83%BC%E3%82%B8%E3%83%A7%E3%83%B3" alt="バージョン" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-Kotlin%20デイリー%2Fウィークリー%201位-555" alt="Trendshift" /></a>

<img src="../media/readme/hero.webp" width="100%" alt="Mika の紹介アニメーション：まず Mika のアイコンと「スマホの中の AI アシスタント」。続いて「近くのミルクティー店を 3 軒比べて表にして」とひと言。あなたがスマホを使い続けている間に、Mika はバックグラウンド画面でデリバリーアプリを開いて 1 軒ずつ比べ、表にして会話に返します。続いて実機の画面録画 3 本：ウェブで 2 機種を比べて表にする、小紅書で見たカフェ 3 軒を大衆点評に保存する、明細から支出のグラフを描く。最後にできることを 8 種類紹介" />

[English](../../README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-Hant.md) · 日本語 · [한국어](README.ko.md) · [Español](README.es.md) · [Türkçe](README.tr.md) · [Tiếng Việt](README.vi.md) · [Português](README.pt.md) · [Русский](README.ru.md) · [Bahasa Indonesia](README.id.md) · [العربية](README.ar.md) · [فارسی](README.fa.md) · [ئۇيغۇرچە](README.ug.md) · [Uyghurche](README.ug-Latn.md)

<sub>この日本語版は中国語（簡体字）版からの翻訳です。不自然な表現や原文とのずれに気づいたら、ぜひ PR で直してください。</sub>

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>画面を取られない</b><br/><sub>別のバックグラウンド画面で作業し、スマホは普段どおり使える</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>どのアプリでも使える</b><br/><sub>人と同じように画面を見てボタンを探す。アプリごとの対応は不要</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>入れればすぐ使える</b><br/><sub>APK ひとつ。Root 不要、パソコンにつなぎっぱなしも不要</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>データはスマホの中に</b><br/><sub>Mika のサーバーはなく、送り先は選んだモデルだけ</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>使うほど手になじむ</b><br/><sub>好みを覚え、うまくいった作業をスキルにする</sub></td>
</tr>
</table>

## Mika にできること

ひと言いえば大丈夫。以下はすべてテスト機での実際の画面録画とスクリーンショットです。

<sub>いくつかのデモでは中国でよく使われるアプリが登場します。WeChat は中国の主要なメッセージアプリ、美団（Meituan）はフードデリバリー、小紅書（RED）と大衆点評（Dianping）はお店探しに使われます。Mika はこれらのアプリ専用ではなく、スマホに入っているどのアプリやサイトでも使えます。</sub>

<table>
<tr>
<th colspan="2" align="center">📱 どんなアプリも操作</th>
<th align="center">🌐 ウェブを使う</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-capsule-order.webp" width="220" alt="動画を見ながらカプセルをタップして「美団で前回と同じお店のデリバリーを頼んで」と言うと、Mika はカプセルパネルの小さなライブ画面で美団を開いて前回のお店を見つけ、注文の手前で止まってあなたの OK を待つ。動画は止まらない" /><br/><b>「美団で前回と同じお店のデリバリーを頼んで」</b><br/><sub>動画を見ながらカプセルから。注文確定の手前であなたの OK を待つ</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-ask-screen-save.webp" width="220" alt="小紅書のカフェ一覧を見ながらカプセルをタップし、「この画面について聞く」で「上位 3 軒を大衆点評で保存して」と言うと、Mika はバックグラウンドで大衆点評を開いて 1 軒ずつ保存する" /><br/><b>「上位 3 軒を大衆点評で保存して」</b><br/><sub>小紅書の一覧で「この画面について聞く」。1 軒ずつ探して保存</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/web-compare-phones.webp" width="220" alt="バックグラウンドのブラウザでウェブページを読み、会話に 2 機種の比較表が出てくる" /><br/><b>「iPhone 17 Pro と Xiaomi 17 Pro を比べて表にして」</b><br/><sub>バックグラウンドのブラウザで公式サイトやレビューを読み、情報源つき</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 ファイルと計算</th>
<th align="center">🎨 画像と動画の生成</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/files-bill-chart.webp" width="220" alt="明細を送ると、Mika が Python を実行して支出のグラフを描く" /><br/><b>「先月のお金、何に使ったか見てグラフにして」</b><br/><sub>スマホの中で Python を実行し、グラフとひと言の結論を返す</sub></td>
<td align="center" valign="top"><img src="../media/readme/files-receipts-pdf.webp" width="220" alt="ギャラリーから今月のレシートの写真を選び出し、1 つの PDF にまとめて会話に送る" /><br/><b>「今月のレシートの写真を 1 つの PDF にまとめて」</b><br/><sub>ギャラリーから直接レシートを選び、PDF を会話に送る</sub></td>
<td align="center" valign="top"><img src="../media/readme/gen-poster.webp" width="220" alt="会話にベージュの招待状風の読書会ポスターが出てくる。スマホ用の PNG と A4 印刷用の PDF つき" /><br/><b>「週末の読書会のポスターを作って」</b><br/><sub>画像に加えて、そのまま印刷できる A4 PDF も</sub></td>
</tr>
<tr>
<th align="center">📞 電話の応答と発信</th>
<th align="center">🗂️ スマホのデータ</th>
<th align="center">⏰ 自動化</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/phone-auto-answer.webp" width="220" alt="AI 通話の応答タブ：着信の自動応答が待機中。応答する相手、応答までの待ち時間、常に自分で出る相手、最初のあいさつ、AI への指示を設定できる" /><br/><b>かかってきた電話に代わりに出て、用事の電話もかけてくれる</b><br/><sub>切ったあとに要約と ToDo</sub></td>
<td align="center" valign="top"><img src="../media/readme/data-app-usage.webp" width="220" alt="「この 7 日間でいちばん使ったアプリは？」と聞くと、Mika はスマホの利用時間を直接読み取り、数秒でランキングを出す" /><br/><b>「この 7 日間でいちばん使ったアプリは？」</b><br/><sub>アプリを開かず、数秒でランキング</sub></td>
<td align="center" valign="top"><img src="../media/readme/auto-daily-issues.webp" width="220" alt="「毎朝 8 時に GitHub の wangzan101/Mika で新しく立った issue を見て、バグを選んで並べて送って」と言うと、Mika は並べ方のルールを決め、毎日 08:00 に動く定期タスクを確定する" /><br/><b>「毎日 8 時に新しい issue を見て、バグを並べて」</b><br/><sub>定期タスクを作り、時間になれば自分でこなす</sub></td>
</tr>
</table>

ほかにもこんなことが言えます：

- **アプリ**：「グループで今日なにを話してたかまとめて」、Mika をデフォルトのデジタルアシスタントにすれば、電源ボタンの長押しでも今の画面ごと呼び出せる<sub>（どのアプリでも使え、Root もアプリごとの対応も不要。ログイン、認証コード、支払いはあなたに任せます）</sub>
- **ウェブ**：「このイヤホンの評判を調べて、長所と短所をまとめて」「この論文の PDF をダウンロードして日本語に訳して」<sub>（PC 版相当の内蔵ブラウザ。ログインしたままにでき、ダウンロードもアップロードもできます）</sub>
- **ファイル**：「この録音を文字起こしして、議事録にまとめて」「このスクリーンショットの表を 1 つの Excel にまとめて」<sub>（会話ごとに Linux サンドボックスがあり、Python、Node、シェルを実行できます）</sub>
- **生成**：写真を送って「背景を海辺に変えて」、「この写真から 5 秒の動画を作って」<sub>（画像は OpenAI か Gemini、動画は Volcengine Ark の Seedance か OpenAI。どれも自分の API キーで）</sub>
- **電話**：「修理屋さんに電話して、明日何時にエアコンを直しに来られるか聞いて」、電話のあとにフォローアップのメッセージを下書き<sub>（標準モードは音声認識 → チャットモデル → 音声合成で、モデルは自由に選べます。リアルタイムモードなら OpenAI Realtime、Volcengine Ark の Doubao、Google Gemini Live）</sub>
- **スマホのデータ**：「明日の会議を 4 時に変更して、参加者に SMS で知らせて」「さっきの認証コードは何だった？」「おやすみモードをオンにして、明日の朝 7 時にオフにして」
- **自動化**：「いくつかのショッピングアプリのデイリーチェックインを済ませて、これからは毎日 8 時に自動で」「この商品が 1,000 円以上値下がりしたら教えて」
- **ミニアプリ**：「水分補給の記録アプリを作って」「今週どれくらい水を飲んだ？」<sub>（Mika がチャットで作る小さなツール。それぞれ専用のデータと画面を持ち、スケジュールタスクやリマインダーからも記録できます）</sub>

## どこからでも呼べる

<table>
<tr>
<td align="center" width="26%"><img src="../media/readme/remote-wechat.webp" width="180" alt="WeChat で Mika に「GitHub の wangzan101/Mika のスター数を見て、スクリーンショットを送って」と送ると、Mika がバックグラウンドで調べ、文章とスクリーンショットを WeChat に返す" /><br/><b>外出先から WeChat でひと言</b><br/><sub>結果は WeChat に返ってくる。Feishu でも同じ</sub></td>
<td align="center" width="74%"><img src="../media/readme/remote-computer.webp" width="700" alt="左はパソコン上の Claude がひと言で作業を頼む様子、右はスマホの Mika がバックグラウンド画面で自動車アプリを開いて SUV の販売ランキングを調べ、結果がパソコンに返る様子" /><br/><b>パソコンの AI エージェントからも頼める</b><br/><sub>Claude Code や Codex でひと言いえば、スマホで作業が始まる（<a href="../computer.en.md">パソコンから Mika を使う</a>）</sub></td>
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

| どこから | 使い方 |
|---|---|
| **フローティングカプセル** | どのアプリの上でもカプセルをタップし、「この画面について聞く」を選ぶと、見ている画面を送れます：「これなんて返せばいい？」「このお店を全部保存して」。文字入力や音声でも話しかけられます |
| **電源ボタンの長押し** | Mika をデフォルトのデジタルアシスタントにすると、長押しで今の画面ごと呼び出せます |
| **電話** | 代わりに電話に出たりかけたりして、切ったあとに要約とフォローアップのメッセージをまとめます |

## 3 ステップで始める

1. **インストール**：[Releases](https://github.com/wangzan101/Mika/releases/latest) から APK をダウンロード。
2. **モデルをつなぐ**：設定 › モデル で API キーを入力するか、ChatGPT・xAI・OpenRouter のアカウントでそのままログイン（[モデルとログイン](../models.en.md)）。モデルの料金はプロバイダーの価格どおりにかかり、Mika 自体は無料です。
3. **スマホのアプリを操作させたいとき**：設定の「Set up phone control」ウィザードに沿って、ワイヤレスデバッグを一度だけペアリング（[セットアップガイド](../setup-guide.en.md)）。チャット、ウェブ、ファイル処理だけならこの手順は不要です。

あとは話しかけてみてください：「明日の朝 9:40 と 10:00 にアラームをセットして」。

> 💡 パソコンが手元にあるなら、この一文をパソコンの AI エージェントに送れば、代わりにセットアップしてくれます：<br/>
> `https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.en.md の手順に従って、USB で接続している Android スマホに Mika をインストールしてください。`

## ほかにも

<table>
<tr>
<td align="center" width="25%"><img src="../media/readme/skip-splash-ad.webp" width="150" alt="起動時の広告が自動でスキップされる" /><br/><sub>起動時の広告は一瞬でスキップ</sub></td>
<td align="center" width="25%"><img src="../media/readme/ask-screen-reply.webp" width="150" alt="SMS が届き、カプセルをタップして「この画面について聞く」で「これなんて返せばいい？」と聞くと、Mika がいくつかのケースに分けて返信案を出す" /><br/><sub>この画面について聞く：「これなんて返せばいい？」</sub></td>
<td align="center" width="25%"><img src="../media/readme/teach-skill.webp" width="150" alt="自動車アプリで SUV の販売ランキングを見る手順を Mika に教え、一度やって見せるとスキルにまとめる" /><br/><sub>一度やって見せれば覚える</sub></td>
<td align="center" width="25%"><img src="../media/readme/memory-preference.webp" width="150" alt="「これからコーヒーはいつも氷少なめで」と言うと、記憶ページに好みが 1 件増える" /><br/><sub>一度言えば、ずっと覚えている</sub></td>
</tr>
</table>

- **作業中も話せる**：タスクの途中でいつでも追加、訂正、中止ができます。止めたあとに「続けて」と言えば、止めたところから再開します。
- **よく使うタスク、複数ステップのタスク**：よく言うことは穴埋め式のテンプレートとして保存。いくつかの手順をつなげれば、順番にこなします。
- **押して話す**：端末内蔵の音声認識、十数社の音声プロバイダー、またはオフラインの音声パックを使えます。
- **拡張**：MCP サーバー（Notion、GitHub などはガイドに沿って接続）とプラグイン。Feishu ボット（[Feishu](../feishu.en.md)）。
- **すべての手順を確認できる**：各ステップで何をタップし何を入力したかを振り返れます。トークン使用量は日別・プロバイダー別に集計。

既定では、支払い・電話・アプリの削除やリセットの前に確認します。すべてそのままこなしてほしいときは、設定 › スマホの操作 で**自律モード**をオンにしてください（[Mika が先に確認すること](../modes.en.md)）。それぞれの機能の詳細は[機能の詳細](../features.en.md)をご覧ください。

<details>
<summary>使い方の知識が用意されているアプリとサイト（載っていないものも普通に使えます）</summary>

一覧は英語版 README の [And more](../../README.md#and-more) にあり、内蔵の知識に合わせて自動で更新されます。

</details>

<details>
<summary>対応しているモデルプロバイダー</summary>

内蔵のプロバイダープリセットと、「Custom」で接続できる API の種類は、英語版 README の [And more](../../README.md#and-more) に一覧があり、コードに合わせて自動で更新されます。

API キーなしで、ChatGPT（Plus / Pro）、xAI / Grok、OpenRouter のアカウントでログインすることもできます。モデルの追加手順や、各サービスでログインするときの注意点は[モデルとログイン](../models.en.md)にまとめています。

</details>

## 対応スマホ

チャット、ウェブ、ファイルは Android 10 から使えます。アプリの操作には Android 12 が必要で、**Android 14 以降を推奨**します。自分のスマホで動くか不安なら、設定 › スマホの操作 › **互換性セルフチェック** を実行してください。1 分ほどで終わり、結果はワンタップで[私たちに送れます](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml)。

<details>
<summary>詳しい動作環境</summary>

| | 必要な環境 |
|---|---|
| チャット、ウェブ、ファイル | Android 10 以降 |
| スマホのアプリ操作 | Android 12 以降。**Android 14 以降を推奨**（バックグラウンド画面が独自のフォーカスを持つので、メイン画面での入力を邪魔せず、別々の会話のタスクも同時に進められます） |
| Linux サンドボックス | arm64 端末 |
| AI 通話 | 端末の通話音声の仕組みによります。一部の機種では相手に AI の声が聞こえません |

</details>

## プライバシーと安全

- **Mika のサーバーはありません**：話した内容や画面の内容は、あなたが設定したモデルプロバイダーにだけ送られます。API キーは暗号化してスマホに保存、記憶・会話・実行記録は端末内だけに残り（機種変更時は Android のバックアップと端末移行で引き継がれます。キーは除く）、アップデートの確認で接続するのは GitHub と「情報」に並んでいる更新ミラーだけです（ミラーは初期状態でオン。編集やオフも可能）。
- 記憶に残すのは、あなたがはっきり伝えた好みややり方だけで、見る・直す・消すが自由にできます。パスワード、認証コード、カード番号は、覚えてと頼んだときだけ記憶します。
- 他社のアプリやサイトを自動で操作すると、その利用規約に反する場合があります。ご自身で判断してください。大事な用事は結果を確かめてください（[免責事項](../disclaimer.en.md)）。WeChat などのアプリには独自のリスク管理があり、自動で操作されるとセキュリティ警告を出したりログインを制限したりすることがあります。頻度を控えめにし、大事なアカウントでは慎重に使ってください。

<details>
<summary><b>よくある質問</b></summary>

**ワイヤレスデバッグが勝手にオフになる？** Android は Wi-Fi を切り替えたときや再起動したときにオフにします。許可しておけば Mika が自分でオンに戻します。それでもつながらなければ、「Set up phone control」に戻ってペアリングし直してください。

**ワイヤレスデバッグの項目が見つからない？** 項目そのものがないスマホもあります。その場合はパソコンから USB 経由でスマホアシスタントを起動できます。[セットアップガイド](../setup-guide.en.md)を参照してください。

**読み取れない、キャプチャできない画面がある？** 支払いやパスワード入力などの画面はスクリーンショットが禁止されているので、Mika はあなたに操作を代わってもらいます。

**自分のパソコンで動かしているモデルは使える？** 使えます。プロバイダーで「Custom」を選び、ローカルネットワーク上のアドレスを入力してください。

**アプリは日本語に対応している？** はい。画面は日本語のほか英語、アラビア語、ペルシア語、簡体字中国語、繁体字中国語、韓国語、スペイン語、ポルトガル語、ロシア語、インドネシア語、トルコ語、ベトナム語に対応し、システムの言語に合わせて切り替わります（設定 › 言語と外観 でも変更可）。Mika には日本語で話しかけて大丈夫です。内蔵のアプリ・サイト知識は中国語で書かれていますが、モデルは問題なく読めます。

**アップデートはどこから？** このリポジトリの [Releases](https://github.com/wangzan101/Mika/releases) だけで公開しています。アプリの「Mika について › アップデートを確認」からもそのまま更新できます。

ほかの質問と回答は [FAQ](../faq.en.md) にあります。

</details>

## しくみ

スマホアシスタントをワイヤレスデバッグ経由で起動し（ペアリングは一度だけ）、独立した仮想画面でアプリを開きます。Mika は画面の UI 構造を読み、それで足りないときはスクリーンショットも見て、次にどこをタップするかを決めます。全体の設計は[アーキテクチャ解説](../dev/architecture.md)にあります。

<details>
<summary>構成図</summary>

```mermaid
flowchart LR
    you["あなたのひと言"] --> mika["Mika<br/>（あなたのスマホ上）"]
    mika <--> model["選んだモデルプロバイダー"]
    mika --> screen["バックグラウンド画面<br/>スマホアシスタント + ユーザー補助"] --> apps["スマホのアプリ"]
    mika --> web["内蔵ブラウザ"] --> sites["ウェブサイト"]
    mika --> data["スマホのデータ<br/>SMS、カレンダー、連絡先…"]
    mika --> box["Linux サンドボックス"]
    mika --> call["電話<br/>リアルタイム音声"]
```

</details>

## コミュニティと貢献

- **ドキュメント**：すべてのドキュメントとおすすめの読む順番は[ドキュメント一覧](../README.en.md)へ
- **コミュニティ**：[X のグループチャット](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL)に参加できます。WeChat で作者に連絡するには、アプリの「Mika について › 作者に連絡」にある QR コードを読み取ってください（友達申請に「Mika」と書いてください）
- **作者をフォロー**：X [@wangzan101](https://x.com/wangzan101)
- **問題を報告**：[Issue を作成](https://github.com/wangzan101/Mika/issues/new/choose)。アプリの「Mika について › フィードバックを送信」から診断情報を添えられます
- **貢献する**：いちばん気軽なのは、アプリやサイトの使い方の知識を書き足すこと（プレーンテキストで、コードは不要）。コードでの貢献も歓迎します。[コントリビューションガイド](../../.github/CONTRIBUTING.md)をご覧ください

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star-card.ja.dark.svg" /><img src="../media/readme/star-card.ja.light.svg" width="640" alt="Mika が時間を節約してくれたら、Star を付けてより多くの人に見つけてもらいましょう。" /></picture></a></p>

## Star History

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## コントリビューター

Mika に関わってくれたすべての方に感謝します：

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="Contributors" />
</a>

## ライセンス

[Apache-2.0](../../LICENSE) · [NOTICE](../../NOTICE) · [サードパーティコンポーネント](../../licenses/THIRD_PARTY_NOTICES.md)
