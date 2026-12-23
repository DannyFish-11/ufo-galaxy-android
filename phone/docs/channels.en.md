# Use Mika from WeChat, Telegram, Discord and Slack

[简体中文](channels.md) | English

Mika has four built-in messaging channels: WeChat, Telegram, Discord and Slack. Once one is connected, you can message Mika from any device; it gets the work done on this Android phone and sends text and image results back. Go to Settings › Messaging channels; each channel has its own page.

What all channels have in common:

- Each channel connects directly with your own account or bot, with no shared relay server. Bot tokens and binding details are stored only on the phone.
- By default private chats only, and only with the account you paired or linked; group chats, channels and other people are ignored. Telegram, Discord and Slack can be opened up to groups from their own page (see "Use Mika in groups" below); WeChat and Feishu stay private-chat only.
- Each channel page has a "Receive … messages" switch. Turn it off to pause that channel, on to resume.
- Tasks keep running while the phone is locked as long as "Wake and unlock" under Settings › Phone control is on (on by default; all channels share this one switch); your lock-screen PIN or password is saved on the same row. Only tasks you send from your own private chat unlock the phone.
- Direct messages sent to Discord or Slack while Mika was offline (no network, or the app was stopped) are picked up after it reconnects, including replies inside active Slack DM threads and open follow-up questions; older unrelated Slack threads and @mentions in groups or channels are not. WeChat and Telegram are polled, so offline messages arrive as usual.
- Long replies are split into several messages to fit each channel's limit, preferably at paragraph and sentence breaks. Formatting in replies (bold, headings, links, lists, code) is converted per channel: Discord shows it as is, Slack gets its own format, WeChat and Telegram get plain text with the markup removed (links become "text (URL)").
- Only text and images are handled for now. For other kinds of messages Mika replies that it can't handle them yet.
- On the phone you can say "send the result to my WeChat / Telegram / Discord / Slack" and Mika delivers the result to that chat; without naming one it uses the bound channel you used most recently. Once any channel is bound, scheduled reminders and call summaries are also pushed there (the phone notification stays).
- You can also ask Mika to schedule tasks from a channel (e.g. "send me the weather every morning at 8"); each run's result goes back to the channel that created it.

## WeChat

No token needed: link by scanning a QR code.

1. Open Settings › Messaging channels › WeChat and tap "Scan QR code to connect".
2. Scan the code in WeChat and confirm. The code is only for this binding; if it expires, tap "Get a new QR code".
3. Then open the bot's private chat in WeChat and send text or images.

- Message scope is "Only you, in private chat".
- First version supports private text, images and real tasks, plus Mika's questions, results and notices. Payment confirmations and phone takeover are handled on the phone only. Voice, files, groups and multiple accounts come later.
- Up to 10 images per message, at most 10 MiB each (or the attachment size limit in settings, if smaller).
- Only tasks from your own linked WeChat private chat try to wake and unlock the phone (following the "Wake and unlock" switch). It never uses credentials sent in WeChat messages.
- "Unlink" stops receiving new messages and removes the saved binding from the phone.
- Messages still pass through WeChat's servers; cloud models use your existing network settings.

## Telegram

Uses your own Telegram bot, in a private chat by default; you can also @mention it in groups (see "Use Mika in groups" below).

1. Open Settings › Messaging channels › Telegram. In step 1 tap "Open" (it copies `/newbot` for you), send it to @BotFather, pick a display name, then a unique username ending in `_bot` (for example `my_mika_bot`).
2. Copy the HTTP API token @BotFather replies with, paste it into "Bot token", and tap "Verify & pair".
3. Pair your Telegram account: tap "Open in Telegram" (or scan the QR code from another device) and press Start. From then on the bot answers only your account by default; it greets you with "Connected to Mika!".

- Supported: text tasks and follow-up replies, sending and receiving images, auto-splitting long replies, phone automation and remote unlock.
- The page also has "Send test" and "Open chat". "Unbind bot" removes the saved token and unpairs your account; you can pair again anytime.

## Discord

Uses your own Discord bot in private DMs by default; you can also @mention it in server channels (see "Use Mika in groups" below).

Step 1 · Create & verify bot:

1. Tap "Open Developer Portal", sign in, click New Application (give it a name), open the Bot tab, and tap Reset Token → Copy.
2. Paste the token into "Bot Token" and tap "Verify Bot Token". No server permissions are needed for DMs.

Step 2 · Pair your Discord DM:

1. Add the bot to a private server first: Discord blocks DMs until you share a server or authorize the app. Tap "Add bot", pick a private server, and tap Authorize.
2. Copy the pairing code shown on the page (`!pair` followed by a one-time code).
3. Open the bot DM, paste and send it. The bot replies "Paired with Mika!" when done.

- Supported: text messages and follow-up replies, images and screenshots, auto-split long replies, remote phone tasks.
- While "Receive Discord messages" is on, Mika keeps the Discord connection open in the background.
- If Discord rejects the token, the page says so; check or regenerate it in the Developer Portal and change the token.

## Slack

Uses your own Slack app over Socket Mode, so no public server is needed.

Step 1 · Create & verify Slack app:

1. Tap "Copy setup config" to copy a ready-made app manifest, so you don't have to set permissions by hand.
2. Tap "Open Slack Apps" → Create New App → From a manifest, pick your workspace, paste the config, and click Install to Workspace.
3. Paste your two tokens: under Basic Information → App-Level Tokens, create an `xapp-` token with `connections:write` and paste it into "App-Level Token"; under OAuth & Permissions, copy the `xoxb-` Bot Token into "Bot Token". Tap "Verify Tokens".

Step 2 · Pair your Slack DM:

1. Copy the pairing code shown on the page (`!pair` followed by a one-time code).
2. Open your Mika app DM in Slack, paste and send it.

- Supported: text messages and follow-up replies, sending and receiving images, auto-split long replies, remote phone tasks.
- If the page asks you to enable Socket Mode, turn it on under Settings → Socket Mode in your Slack app; Mika reconnects by itself.

## Use Mika in groups (Telegram, Discord, Slack)

By default these three channels only answer your private chat. To use one in a group, turn on the switches under "Servers & groups" on that channel's page (shown after pairing). The three switches open up step by step; turning an upper one off turns the lower ones off too.

- "Allow server & group mentions": Mika answers in a group or server channel only when someone @mentions it. Messages that don't mention it are neither read nor saved, and the reply goes back to that group or channel. On Slack the reply goes into the thread under the message that mentioned it; on Discord it quotes that message. Each person in the group has their own conversation, so someone else's follow-up or "stop" only affects their own line, never your task.
- "Allow anyone on mention": by default only you can call Mika in a group. With this on, anyone in the group can chat with it and have it look things up on the web; it won't use your phone or your personal info for them.
- "Allow phone tasks for others": with this on, other people can have Mika use your phone, just like you. There is a confirmation first: anyone in the group who @mentions Mika will be able to open apps and run tasks on your phone and see the results, and Mika can use your saved info for them. Only turn this on in small groups you trust.

Group messages never unlock your screen: wake and unlock only works from your own private chat. Payment confirmations still have to be handled on the phone.

What to set up on each platform (the same steps are listed on the page):

- Telegram: add the bot to the group (tap the group name → Add members). With Telegram's privacy mode on by default the bot can't see @mentions in groups, so send /setprivacy to @BotFather, pick your bot and choose Disable, or make the bot an admin of the group instead. Then write "@your_bot + what you need" in the group, or reply to one of its messages.
- Discord: add the bot to the server with the same "Add bot" link as when pairing. The bot needs to see the channel and send messages there (channel settings → Permissions); most servers allow this already. In that channel, write "@your_bot + what you need".
- Slack: apps created from Mika's setup config can already see @mentions. For an older app, add app_mentions:read under OAuth & Permissions in the Slack app settings and subscribe to app_mention under Event Subscriptions, then install it to the workspace again. In the channel, send /invite @your_app_name to invite it, then write "@Mika + what you need".

## Feishu

Feishu is not set up inside the app. A connector runs on your computer (`companions/mika-feishu`) and hands tasks to Mika on the phone over your local or private network. See [Feishu](feishu.en.md).
