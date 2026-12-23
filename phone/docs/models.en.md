# Models and sign-in

[简体中文](models.md) | English

Mika doesn't come with a model; it uses a model provider you choose. Enter an API key, or sign in with an account. The main model must support tool calling.

## Add a model

Open "Models" (模型) in Settings (the app also walks you through this on first launch). Presets for many common providers are built in; the list is under "Supported model providers" in the [README](../README.md). For any other provider use “Custom endpoint” at the top of the directory, which takes any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint.

1. Add a provider: tap one in the directory, or “Local models” / “Custom endpoint” (enter the endpoint URL) below the filters, and enter your API key on its key page. For local models (Ollama, LM Studio) the address is prefilled with the default port; change it to that machine’s address, and the key is optional. Cloudflare Workers AI takes an Account ID instead of an address.
2. Tap “Test and save” to fetch and save the provider’s model list. If there’s no main model yet (initial setup or your first provider), Mika also asks the recommended model (or the model name you typed) to call a test tool once and makes it the main model only if that works; if it fails, the provider is still saved, the reason is shown and you get a “Choose main model” link. If the provider has no model list (or it comes back empty), Mika uses its built-in model list for that provider; if there is none for it either, enter the model ID from its documentation. On the key page the provider’s addresses (for example “智谱 / 智谱 Coding Plan”) and “Custom URL” sit at the top (local models: Ollama and LM Studio), and one card holds the Base URL, API key and account note (a custom endpoint first asks for the API type and takes a name instead of the note); while testing it shows how many models it read and which one it is trying as the main model, and once saved the same page lists every model it got (chat models and other uses apart); tap “Done” to return to the page that opened the directory (the provider list, or a picker such as main or fallback model, where the new models can be picked right away). “Don’t test, save anyway” only appears after a test fails. Whenever you later choose a main model, Mika first asks exactly that model to call a test tool and switches only if it works; otherwise the previous main model stays. Only the current main model is not tested again; switching a speech-only model back to main tests it again. Picking a vision, light or fallback model from the list makes no test call. Any model name you type yourself (for any role or fallback slot, including under “Use as” in provider details) is test-called once before it takes effect; a vision model passes with a plain reply. A main-model fallback picked from a provider saved without testing is test-called too. Choosing a model group as the main model, and the main model set automatically after an account sign-in, are not test-called.
3. The main model must support tool calling. Optional: a vision model (understands the UI and finds buttons in screenshots), a light model (anything cheap and fast; handles small jobs like judging task outcomes and extracting memories) and speech to text (see below).

You don’t mark models for speech synthesis here: pick the voice under Settings › Model › Read replies aloud — the phone’s system text-to-speech, or a model from a connected provider that can read aloud — and add the account under Providers (see Voice services below). A model the catalog lists as speech-only only shows a note that it can’t be used for chat when you open it under a provider.

The roles on the page are the **main model** (does the work; must support tool calling) and the **vision model** (describes the UI and locates things in screenshots; off by default on a fresh install, or choose "use main model"). The **light model** (small jobs like judging outcomes, extracting memories and understanding intent; defaults to the main model) is optional too and sits under "Advanced settings" on the same page. For exactly what "Test and save" tries and where the capability tags on the model list come from, see [model configuration details](../.github/CONTRIBUTING.md#model-configuration-details) in the contributing guide.

Whether a model can see images: if the provider's model list says, Mika goes by that; if it doesn't (many relays and self-hosted services don't), the preset's initial value applies, and a custom provider is assumed not to see. Tap a model on the provider's page and the sheet has a "Can see images" switch: what you set wins, even over the list. When the main model can see, screenshots go straight to it instead of costing a separate vision call. Picking the main model itself as the vision model (or choosing "use main model") also counts as saying the main model can see; switching away undoes it.

## Providers: add once, pick per use

All providers live under Settings › Model › Providers: chat providers, voice accounts added on their own, and search services with a key. Each has one row saying what its key can do (chat, images, video, listen, speak, realtime, search). "This phone · free" (built-in recognition and read-aloud) sits at the top.

The "Add provider" directory sits at the bottom of the Providers page: search by name at the top, filter by what a provider can do (all, chat, images, video, voice, search); providers you already have are marked "Added", and tapping one opens its details. Tapping one that can chat opens its key page directly; voice-only providers go to the voice account page, search-only ones to web search, and video-only ones (Kling) to their own key page on the video page. Below the filters and above the providers sits a row of three small buttons: sign-in, local models (Ollama, LM Studio) and custom endpoint. Filtered to images only the custom endpoint stays (OpenAI-compatible relays can make images too); filtered to video, voice or search the row is hidden. While searching the row folds away, and when nothing matches a “Custom endpoint” row appears. The main, vision, light and fallback model pickers end with "Add provider" too, which opens the Providers page with the directory filtered to chat and returns to the picker once one is added; on first launch, with no provider yet, the "Set up a model" page shows this directory directly (without the main model card: once a provider is connected the main model is picked for you and the card appears below it). To set it up later, tap "Not now" at the bottom to go straight into the app; sending a message then tells you a model is missing, and you can add one under Settings › Model. With no provider at all, the providers page says why you need one, with "Add provider" below. When part of a provider needs its own account (for example Volcengine voice needs an App ID and token from the Doubao speech console), the directory says so.

The image and video model pages list only providers that can actually do that job. Whether a provider makes images or video comes from the built-in provider table, not from its API type (DeepSeek, which only chats, doesn't show up on the image page). Each added provider is a group combining its built-in models with the provider’s fetched (and refreshable) model list so you can tap to pick, search by name, or expand the rest of that provider’s catalog, while typing a model name manually stays available as a fallback (shown directly when no list is available); the selected row has a “Try” button on its right (on the video page it really generates the shortest clip and the provider bills it), and the result shows on that button — works or failed, with the reason under the row. When none of your providers can do it, the page lists ones that can but aren't added yet; tap one to enter its key. An “Add provider” row at the bottom always opens the directory filtered to images or video.

| Provider | Images (suggested models) | Video |
| --- | --- | --- |
| Qwen · Alibaba Cloud Model Studio | Wan 2.7, Qwen-Image (wan2.7-image, qwen-image-2.0, …) | Wan text/image-to-video (wan2.7-t2v, wan2.7-i2v, …) |
| Volcengine Ark | Seedream (doubao-seedream-5-5-261028) | Seedance |
| Zhipu | glm-image, cogview-4, cogview-3-flash | CogVideoX (cogvideox-3, cogvideox-flash) |
| SiliconFlow | Qwen-Image, Kolors, Qwen-Image-Edit | Wan (Wan-AI/Wan2.2-T2V-A14B, …; 720P) |
| MiniMax | image-01 | Hailuo (MiniMax-Hailuo-2.3, …; 6 or 10 s) |
| OpenAI | gpt-image-1 | Sora |
| Google Gemini | gemini-2.5-flash-image | — |
| xAI | grok-imagine-image-2.0 | — |
| Kling | — | kling-4.0, kling-4.0-flash (on the video page, enter `https://api-singapore.klingai.com` and a Kling console API key) |

Images and video use the same key as chat and only official addresses: plan endpoints (Model Studio Token Plan, Ark Coding / Agent Plan, Zhipu Coding Plan) are chat-only and don't appear there. Relays and self-hosted image services are added with “Custom endpoint” at the top of the directory (OpenAI-compatible relays can make images too). Kling, which only makes video, has its own key page on the video page (tap it in the directory or under the video page's not-yet-added list); once saved its first model is selected. Services added separately on the image or video page before stay listed as their own group and can still be picked or deleted.

## Check task cost

When using the official DeepSeek API, open a finished task's details and look under "More details": the "Cost" row shows an estimate in Chinese yuan, with nothing to turn on. Other providers cannot be priced, so the row does not appear. Mika uses the official price table and the usage recorded for the task. It shows a range during possible weekday peak hours and marks estimates as partial when some requests cannot be priced. Check your DeepSeek bill for the final charge.

## Jev decision model (optional)

Configure it separately in **Settings › Model › Advanced settings › Decision model · Jev**. It is off by default and does not change your main, vision or light model selections.

| Provider | Complete request URL | Default model ID |
|---|---|---|
| TypeSafe | `https://api.typesafe.ai/v1/systemone` | `jev-1.14.0` |
| OpenRouter | `https://openrouter.ai/api/v1/systemone` | `typesafe/jev-1.14` |
| Alibaba Cloud Bailian Token Plan | `https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/systemone` | `decision-model` |
| Custom | A complete System One-compatible endpoint | As specified by the provider |

Enter that provider's API key, enable the switch and choose **Save**. Changes apply to the next task. Selecting a different provider preset clears the previous key. **Test connection** classifies a fixed greeting without sending conversations or screenshots, saving settings, or enabling the service. The provider may charge for this test. Custom endpoints require HTTPS, except for local or LAN services; a chat `/chat/completions` endpoint is not compatible.

When enabled, Jev selects saved routes while experience replay is on. It sends the request, the candidate route templates and parameters extracted from the user's exact words. The API key and settings are encrypted on the phone. The main model still plans, generates text and calls tools; Jev never operates the phone directly or replaces confirmation gates.

Missing candidates, ambiguous parameters, low probabilities, errors and timeouts fall back to the existing model flow. A confident choice not to reuse a route skips replay and lets the main model plan. Disable and save to stop Jev calls in new tasks; tasks already running keep their starting configuration. Usage is recorded by model name, and the `jev_route` run event identifies selection, skipped replay or fallback. This version does not use images, Box grounding, per-step UI action selection or memory generation.

## Speech to text

The recognition model used when you hold to talk; pick it under Settings › Model › Voice › Voice input. By default it uses the phone's built-in speech recognition, which shows words as you speak and costs nothing. If the phone has none, or it is not accurate enough, pick a provider's speech model: it transcribes after you finish speaking and uses your quota. The list only shows models whose names look like speech models; there is nowhere to type a model name in by hand on this page, and models that aren’t listed are added as a voice service (see Voice services below). Picking runs a short test transcription of silence and only selects the model if it works; otherwise you see why right away. If the phone's recognizer never responds when you hold to talk, Mika tells you and points you here; it never switches to a paid model by itself.

The page looks like the image and video model pages: “None” at the top; a “This phone” group with system recognition and the voice packs you've downloaded, each saying whether text appears as you speak or after, whether it needs a network and which languages it hears, with a last “Voice packs” row for downloading and deleting; then the speech-to-text models of your added providers, one group per provider. The selected row has a “Say a sentence” button on its right; afterwards the button says whether it works, and what was heard or why it failed shows under the row. An “Add provider” row at the bottom opens the directory filtered to voice. Which model takes over on errors (the fallback chain) is under Settings › Model › Advanced settings › Backup models.

### Offline voice packs

If the phone has no usable built-in recognition and you don't want to use a provider's speech model, download an offline voice pack: recognition runs on the phone, hold to talk works without a network, your voice never leaves the phone and no quota is used.

- **Where**: Settings › Model › Voice › Voice input › Voice packs. Each pack is one row with the languages it recognizes and its size (“Downloaded” once it is), and one button on the right: Download, Cancel (with progress) or Delete; with a new version it's Update and Delete, and with damaged files it's Download again. The one recommended for your app language comes first, marked “Recommended”. Only 64-bit ARM (arm64) phones are supported; other phones don't show the row. Only downloaded packs appear under “This phone” on the voice input page.
- **Download**: tap “Download”. Sources are tried in order: your GitHub mirrors from About (when turned on), Mika's release page, then the model's original repository (HuggingFace, at a fixed version); downloads go through Settings › Advanced › Network proxy. On mobile data or a hotspot you are asked first, with the size. You can cancel at any time and download again later. If a download fails the button becomes “Retry”; if GitHub won't connect, turn on “Download via mirrors” at the bottom of the page and try again.
- **Every file must match the size and checksum built into the app** before the pack is installed.
- **Space**: SenseVoice Small about 240 MB, Dolphin Base about 104 MB, Whisper Base about 161 MB, Whisper Small about 375 MB; keep about 50 MB extra free when downloading. Voice packs are not backed up: after a new phone or a restore, download again. Your selection is kept and marked “Needs download”, and works as soon as the pack is back.
- **How it's used**: with speech to text on Auto, the phone's built-in recognition is still used whenever it works; only when it can't be used does Mika use an installed pack, preferring the one recommended for the recognition language, otherwise any installed pack. You can also pick a pack directly under “This phone”, or under Backup models put it last in the voice input fallback chain so it takes over when cloud models can't be reached. Offline recognition shows the text after you finish speaking, not as you speak.
- **On calls**: in-app calls and AI phone calls can listen with a voice pack too, but only with one that keeps up with a call (SenseVoice and Dolphin, which decode a whole line at once). Whisper-style packs, which generate word by word, are too slow: calls don't use them and their call lists don't show them. With a pack first in the chain, the cloud model picked for voice input follows it: if the pack fails to load or a line doesn't come out in time, that line goes to the cloud and the call carries on.
- **Traditional Chinese**: when the language is Traditional Chinese, the recognized text currently comes out in Simplified Chinese.
- Deleting a pack asks first; if voice input is using it, it switches back to Auto (system recognition when it works, otherwise another pack).

## Voice services

Accounts for voice input, reading replies aloud and voice calls are added under Settings › Model › Providers (a voice account added on its own opens the voice services page). Enter a key once per service, and all its listen, speak and realtime models become available.

- **This phone · free**: the phone's built-in speech recognition and system text-to-speech. Nothing to fill in.
- **From chat accounts**: if a chat provider you already added under Models shares its key with a voice service, that service's voice models are listed here automatically, marked "Automatic", and use the chat account's key, so you don't enter it again. Services whose keys aren't shared are not listed: a Volcano Ark (text) key and a Doubao speech console key are different, and a Zhipu Coding Plan key does not include voice; an Alibaba Cloud Bailian Token Plan key only works for one-shot recognition.
- **Built in — just add a key**:

| Service | What it does | What to enter |
| --- | --- | --- |
| Alibaba Cloud Bailian | Speech input (including streaming), read aloud | API key, region (Beijing / Singapore), workspace (optional) |
| Volcano Engine | Doubao speech input (streaming), Doubao read aloud, Doubao realtime calls | API key, or App ID plus Access Token |
| MiniMax | Read aloud | API key, region |
| SiliconFlow | Speech input, read aloud | API key |
| Zhipu | Speech input, read aloud | API key |
| Xiaomi MiMo | Read aloud | API key |
| Tencent Cloud | Speech input (including 8k phone audio), read aloud | SecretId, SecretKey |
| iFlytek | Speech input, read aloud | App ID, API key, APISecret |
| OpenAI | Speech input, read aloud, realtime calls | API key |
| Google Gemini | Speech input, read aloud, realtime calls | API key |
| Azure Speech | Speech input, read aloud | API key, region (such as eastasia) |
| ElevenLabs | Speech input, read aloud | API key |
| Deepgram | Speech input, read aloud | API key |
| Groq | Speech input, read aloud | API key |

- Most services can fetch their full model list; for the others, use the built-in models or type a model name.
- **Advanced**: "OpenAI-compatible service" takes an address and a key and covers speech input, read aloud and realtime voice; "Self-hosted recognition" is a streaming recognition service on your own network, address only, no account; there is also "Custom".

## Sign in with an account (no key needed)

Tap "Sign in with an account" at the top of the "Add provider" directory; a sheet lists the three that support it. Tap one to read what happens, sign in in the browser, and come back to Mika to see the account and its models; you can set one as the main model right there.

- **ChatGPT** (Go, Plus, Pro or Business, uses your plan's usage; on Business a workspace admin must allow plan use in other apps under admin console › External access. To switch account or workspace, sign out and sign in again): tap "Continue with ChatGPT" and sign in in the browser.
- **xAI / Grok** (SuperGrok or X Premium+ subscription): the browser opens xAI's confirmation page; check that it shows the same short code as your phone, then approve. This sign-in borrows the public sign-in entry of xAI's official command-line tool; xAI did not set it up for Mika and may restrict this use. Some subscription tiers still can't make calls after signing in (403); use an xAI API key in that case.
- **OpenRouter**: OpenRouter's official authorization for third-party apps. Once you approve, OpenRouter gives Mika a key of your own (named "Mika"), paid from your OpenRouter balance; to stop, delete it on OpenRouter's Keys page.

Signing out only clears the sign-in on this phone.

## Check balance and usage

In a conversation, open its usage sheet. The "Current model" section shows the main model this conversation uses and its provider's balance: DeepSeek, Kimi, and SiliconFlow show the account balance, and OpenRouter shows how much the current key can still spend; for other providers Mika can't read a balance, so check their website. If you signed in with a ChatGPT or xAI account, **Manage usage** in the provider details opens the official page.

The token usage recorded on this device is under **Settings › Model › Token usage**, with date filters.

## Reasoning effort

Models on ChatGPT sign-in, xAI sign-in, and the Responses API can adjust **Reasoning effort** (the "Thinking effort" rows) per role under Settings › Model › Advanced settings; OpenAI-compatible, Anthropic Messages, and Gemini models can too when the provider's model list states the levels for that model. The default leaves the choice to the provider. "Use main model" inherits its effort; explicitly picking the same model lets each role use a different effort. Options come from the provider's model list when available (the Anthropic model list states each model's levels; models that only take a thinking budget get none). Without listed levels, only Responses models get generic manual options, subject to server support; OpenAI-compatible, Anthropic, and Gemini models are not guessed. Higher effort usually takes longer and uses more tokens.

To change the effort for one conversation only, tap "＋" › "Thinking effort" in that chat (shown only when the current main model has levels). It applies to the next task in this chat; "Default" follows the main model's effort in Settings. "Change model" in the same panel picks a main model just for this chat.

## Response speed

In **Settings → Models → Providers**, open your OpenAI (API key) or ChatGPT provider and tap a model. Under **Use as**, select **Response speed**. Default uses the server setting. Choose Fast or Ultrafast to request that tier. The choice is saved per provider and model and applies to every role that uses that model. Availability depends on the model, project, or ChatGPT plan, and faster tiers may use more of your API or plan budget. If the server rejects a tier, select Default again.

## Context window and compaction

Open **Context and compaction** for a role under **Settings › Model › Advanced settings**. Leave the window blank to use the selected model’s window. Leave the trigger blank for automatic compaction, or enter an absolute token count. The trigger counts the whole request, including the system prompt, tools, and messages. A window of 1,000,000 tokens has an automatic trigger of 967,000. Enter 600,000 to compact earlier. Use digits only in the fields. The dialog shows the allowed range and effective values. After compaction, the request can grow by a margin before it triggers again.

The settings apply on the next task and are shared by roles using the same provider and model. Choose **Reset** and save to restore both defaults. If reselecting a model gives it a smaller window, the effective trigger stays within its new bounds. A window override sets the local budget. The provider still enforces its own context limit.

## On-device model (works offline)

Tap “On-device model” under Settings › Model to download it, about 2 GB; Mika asks first on mobile data or a hotspot. Tap it again to delete it. It runs on the phone: chats and screen content never leave it, and it costs nothing.

- **When it's used**: with no other model set up, it handles both chat and phone control. With another model set up, it only takes over when there's no network or the provider can't be reached, and hands back once the network returns. A wrong key, used-up quota or a rate limit doesn't switch; you're told the reason as usual.
- **What it can do**: chat, open apps, tap, type, scroll and go back. It is much weaker than online models and suits short tasks. Titles, memory, web search and making files don't use it. Steps that need your approval, like paying or calling, still ask first.
- **Which phones**: 64-bit ARM with a fairly recent processor (roughly mid-range or better since 2018); 8 GB of memory or more is safer. Phones that can't run it don't show the row. It starts when needed and stops after five idle minutes to give the memory back.
- **Where it comes from**: HuggingFace, or the community mirror hf-mirror.com (run by a third party) when that can't be reached. Size and checksum are verified after download; a mismatch is never installed.

## Models on your own computer or LAN

When adding a provider choose "Local models" or "Custom endpoint"; the base URL may start with `http://`, e.g. `http://192.168.1.10:11434/v1` (with the phone on the same Wi-Fi). Local and LAN addresses show no warning; an unencrypted address outside your LAN shows a short warning, since your API key and chats could be seen by others on the network. Use `https://` when you can.

## Network proxy

If you need a proxy to reach a model service but don't want a system-wide VPN, enter an address in **Settings › Advanced › Network proxy**: `http://host:port` or `socks5://host:port` (`socks5h` works too; host names are resolved by the proxy). For a proxy that needs a login, write `http://user:password@host:port`. The address is stored encrypted on the phone; the screen only shows the scheme, host and port.

- Goes through the proxy: model requests (chat, speech to text, connection tests), model lists, provider allowance checks, token exchange when you sign in with an account, in-app update downloads, the in-app browser, and commands in Runtime (while network access is on there).
- Always direct: addresses on this phone or your LAN (localhost, 127.x, 10.x, 172.16–31.x, 192.168.x, 100.64–127.x, names ending in `.local` or `.lan`, and single-word machine names), so local models such as Ollama or LM Studio keep working.
- If the proxy can't be reached or rejects the user name or password, Mika says so instead of blaming your key or model.
- `https://` proxies (an encrypted connection to the proxy itself) are only used by commands in Runtime; Mika's own connections stay direct. Use `http://` or `socks5://` to cover everything.
- The in-app browser uses the proxy only if the phone's WebView supports a per-app proxy, and it can't use a SOCKS proxy that needs a login. In those cases the settings row says the browser connects directly.

## Multiple API keys and rotation

A provider can have several keys: separate them with commas, semicolons or new lines in the API key field, or tap "Add API Key" in the provider's details.

- With several usable keys, requests take turns across them.
- When a key is rejected, that request is sent again with the next key, trying each key at most once. A key that got `429` (rate limit) cools down for a while (the provider's `Retry-After`, or 60 seconds if none is given) and rejoins the rotation when the cooldown ends. A key that got `401` or `403` (invalid or blocked) is marked unusable. It shows as "Rejected" in the provider's details; once the problem is fixed, tap "Enable again" to put it back into the rotation, or remove it and add it again. When no usable key is left, later requests are sent with the first key; as soon as one of them succeeds, that key becomes usable again and rejoins the rotation. Other rejected keys still need "Enable again".
- If every key has been tried and rejected, the error is handled as before (passed to a fallback model if you have one).

## Fallback models

Under **Settings › Model › Advanced settings › Backup models** you can add fallback models for the main model and other roles, in order; they take over when the main model is unavailable.

- Rate limits, server 5xx errors, network errors, an invalid key, exhausted quota, a missing or unavailable model, no tool support or an expired sign-in move on to the next fallback. Content refusals, an over-long context and malformed requests do not; the error is reported as is.
- Once a task has switched to a fallback, the rest of that task uses it; the next task starts from the main model again. That start does not always wait for the main model: if it is still cooling down from a rate limit with more than 5 seconds left and a fallback behind it has at most 5 seconds left, the fallback is asked first; if the fallbacks cannot answer, the main model is asked once its cooldown ends.
- If the whole chain fails, the error says what went wrong with the main model and with each fallback.

## Model groups

Put several models, from different providers if you like, into a group. Wherever you pick the main, vision or light model, groups are listed next to single models and can be picked directly.

- **Where**: "Model groups" under Settings › Model › Advanced settings. A new group gets a name (for example "Main with fallback"), a strategy and members; members can be moved up or down to set priority, paused, given their own context setting, or removed.
- **Strategies**:
  - Switch in order (default): use the next model only when the previous one fails.
  - Rotate by conversation: each new conversation is assigned a member and then stays on it.
  - Fastest recently: prefer the member with the best recent success rate and latency.
- **Keep one model per conversation**: on by default; switches only on failure, to avoid changing the prompt prefix.
- **What happens on failure**: rate limits, server errors, network errors, an invalid key, exhausted quota, an unavailable model, no tool support or an expired sign-in first retry the same model, then move to the next member. Content refusals, an over-long context and malformed requests do not switch. A group only sends the request to another provider after a failure; the same request is never sent to several providers in parallel. If every member fails and the role also has fallback models, the fallbacks take over.
- **Requirements**: a main-model group can only hold models that can call tools; a vision group needs at least one model that can see images.
- **Privacy**: if a member fails, that request (screenshots included) may be sent to another provider in the group.
- Deleting a group puts the roles that used it back to unset, none, or the main model.

## ChatGPT reports a workspace access error after switching accounts

If the browser says the app is only available to members of its workspace and shows `3p_login_workspace_scope_denied`, first check that you selected the ChatGPT account and workspace originally used to authorize it. The error means the current sign-in does not meet the app registration's workspace scope; it does not by itself establish a wrong password or exhausted plan usage.

ChatGPT **Sign out** in Mika keeps the registered `client_id` so the same account can sign in again. If you intend to switch to a different account or workspace, repeatedly signing out and back in may keep using the old binding. To create a new connection:

1. Return to Mika and cancel any pending sign-in.
2. Note your main, vision and light model selections.
3. Open **Settings › Model › ChatGPT** and confirm **Delete this provider** at the bottom. This removes that provider's local credentials, model configurations and registration ID; roles using it need to be selected again. Conversations stay on the phone. You do not need to uninstall Mika or clear all app data.
4. Add ChatGPT again, tap **Continue with ChatGPT**, choose the intended account and workspace in the browser, complete authorization, and return to Mika.
5. Select the models for your roles again and send a short request to verify inference. A model list confirms sign-in and model listing, not a successful inference request.

This is for switching accounts or workspaces, not bypassing workspace access controls. If a fresh connection is still denied, check that the account has access to the workspace or contact its administrator. Include the error code and Mika version when reporting it, and redact email addresses, authorization codes and tokens.
