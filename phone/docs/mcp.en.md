# Computer access (MCP): let AIs on your computer and the web talk to Mika

[简体中文](mcp.md) | English

> Using Mika from a computer? Start with [Use Mika from a computer](computer.en.md): how to choose between CLI + Skill and MCP, and how to connect. For terminal or Skill-based use, see [CLI and Skill](cli.en.md).

With "Computer access" on, Mika is an MCP server: an AI on your computer or on the web (an MCP client) can talk to Mika the way you do, passing on your own words. Mika does the work on the phone its own way (operating apps, using the built-in browser, working with files), and the AI sees the progress and the results and tells you as they are. Mika on the phone decides how.

All of this lives on the "Use from other AIs" page on the phone: the top row of the sidebar, also in Settings.

There are two ways to connect. Each has its own switch and token, and both can be on at once:

- **Over USB (recommended)**: with the phone on a cable and USB debugging on, one command on the computer turns it on, without touching the phone. It listens on the phone itself only, so it can't be reached over Wi-Fi.
- **Over Wi-Fi or a private network**: turned on in the phone's settings, off by default. When the computer and the phone are on the same Wi-Fi, or in the same private VPN network (a virtual LAN made by a mesh networking tool), they can connect without any port forwarding on your router. This is also how you use Mika remotely.

## Connecting over USB (recommended)

You need adb on the computer, the phone listed in `adb devices`, and Mika opened at least once (that's when it writes the script onto the phone).

1. On the computer, run:

   ```
   adb shell sh /sdcard/Android/data/com.ufo.galaxy.phone/files/connect-computer.sh
   ```

   It first starts Mika's phone helper (the same as "Start from a computer"; skipped if it's already running), then turns USB mode on, and finally prints the connection info, like this:

   ```json
   {
       "transport": "streamable-http",
       "url": "http://127.0.0.1:8765/mcp",
       "headers": {
           "Authorization": "Bearer <token>"
       },
       "token": "<token>",
       "port": 8765,
       "forward": "adb forward tcp:8765 tcp:8765",
       "boot": "17"
   }
   ```

2. Forward port 8765 on the computer to the phone:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. In your MCP client, add a server of type Streamable HTTP (also called "HTTP"): URL `http://127.0.0.1:8765/mcp`, header `Authorization: Bearer <token>`. See the config example under "Connecting over Wi-Fi or a private network" below; just use `http://127.0.0.1:8765/mcp` as the URL.

To see the connection info again later:

```
adb shell cat /sdcard/Android/data/com.ufo.galaxy.phone/files/mcp-usb.json
```

Once it's on:

- A "Mika is running" notification stays in the shade, and it stays on while Mika is in the background. While remote connection is off, the card at the top of Settings › Use from other AIs on the phone says "Only reachable nearby".
- **After you unplug and replug the cable** (or adb on the computer restarts), run `adb forward tcp:8765 tcp:8765` again. The token stays the same.
- Running the command in step 1 again while it's on keeps the token, so clients you already set up keep working.
- **It turns off when the phone restarts.** Run the command in step 1 again; the token is new then, so update it in your client config.

To turn it off (any of these; the old token stops working at once and the connection info file is deleted; the next time you turn it on you get a new token):

```
adb shell sh /sdcard/Android/data/com.ufo.galaxy.phone/files/connect-computer.sh off
```

Or switch off "Connect through USB" in Settings › Use from other AIs › Other ways to connect on the phone, or tap "Turn off" on the notification (which also turns off the Wi-Fi mode if it's on).

What the script does can also be done with plain commands (after turning it on, the connection info file takes a second or two to appear):

```
adb shell am start-foreground-service -n com.ufo.galaxy.phone/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.ufo.galaxy.phone/files/mcp-usb.json
adb shell am start-foreground-service -n com.ufo.galaxy.phone/com.wangzan101.mika.mcp.McpService -a com.wangzan101.mika.mcp.USB_OFF
```

## Connecting over Wi-Fi or a private network

### Turning it on

1. In Mika, open Settings › Use from other AIs › Other ways to connect and turn on "Connect through Wi-Fi" under "Computer nearby". Network access is off by default.
2. While it is on, a "Mika is running" notification stays in the shade to show Mika is listening in the background; to switch it off, turn off the switch from the previous step.
3. Once it is on, the phone's addresses (such as `http://192.168.1.5:8765`) are listed under "Connect through Wi-Fi"; tap the one the computer can reach to copy it, then go back to the Use from other AIs page and copy "Header value" under "Enter the address and token" in "Connect a new AI" (or copy the whole "MCP config"). In your MCP client, add the address with `/mcp` appended and the header `Authorization: Bearer <token>`, for example

   ```json
   {"mcpServers": {"mika": {"url": "http://192.168.1.5:8765/mcp", "headers": {"Authorization": "Bearer <token>"}}}}
   ```
4. Connect or refresh tools in the client; once it lists Mika's tools, it is connected.

Every way of connecting another AI is under "Connect a new AI" on the Use from other AIs page; a paragraph at the top lists the AIs that can connect, and below it are three ways to pick one from (the cards are separated by "or"; they are not steps), chosen by what that AI asks you to fill in, each item with **Copy** on the right. **Enter the address and token**: for AIs whose MCP settings take a URL and a header or a pasted JSON (WorkBuddy, Doubao, Cursor, the config files of Claude Code and Codex); copy the server URL, the header name `Authorization` and the header value `Bearer <token>`, choose HTTP as the transport, or copy the whole "MCP config (JSON)" below the divider. **Just the URL, then a code on its sign-in page**: for web AIs that only have a URL box and cannot set headers (claude.ai, Claude Desktop, Today); copy the URL and enter the code on its authorization page, see Web AIs below. **Send it a message to connect itself**: for agents that set things up themselves (Manus, Claude Code, Codex); copy the setup instructions and send them, and the AI picks the Skill, CLI or MCP itself and connects. The instructions carry the access token (and, once remote connection is ready, this phone's public address with a note not to use a USB cable), so there is no separate token to hand over; send them only to your own AI. The code way needs remote connection turned on (until then that card only offers to turn it on); the address-and-token way works once remote connection or "Connect through Wi-Fi" is on. Each time you copy the setup message, the header value, the MCP config or the command-line access token, it carries a new token, one per AI; a copied token nobody uses stops working after 7 days. Once remote connection is ready, the top of the Use from other AIs page is a single "Remote connection · Ready" row, followed by "Connect a new AI" and "Conversations with Mika", then "Connected AIs" lists every AI that has connected (signed in with a code, connected with a token, or over a USB cable), with a small tag after the name for remote, Wi-Fi or USB and when it was last used underneath. Tap one to see how it connected and its conversations, with "Remove" at the bottom: its token or sign-in stops working at once, and its conversations stay. AIs on a USB cable disconnect when unplugged and are not removed here. The access token that earlier versions shared still works; AIs that use it are listed too, and removing one of them replaces that shared token, disconnecting the others that use it (the page says so first). "Other ways to connect" holds the USB and Wi-Fi switches, "Self-hosted gateway" and "Command line and Skill"; the "Command line and Skill" page has the access token and "Install and command docs" (opens the [command-line guide](cli.en.md)). With the CLI, network mode uses the HTTP origin and a token file (`mika connect --url http://ADDRESS:8765 --token-file …`), without MCP configuration. To hide the persistent notification, long-press it and turn that kind of notification off in the system; computer access keeps working.

The token is stored encrypted on the phone, the same way as provider API keys. Turning the switch off closes the port (if USB mode is still on, only the listener on the phone itself stays). If the default port 8765 is taken by another service on the phone, the page says "Couldn’t start: …"; tap "Change port" to pick another (1024–65535); it applies immediately, and `connect` and `adb forward` on the computer follow the port shown on the phone.

### Connecting from a computer

- **Same Wi-Fi**: use the Wi-Fi address from the list (usually `192.168.*.*` or `10.*.*.*`).
- **Private VPN network**: once the phone and the computer are in the same network, use that network's address from the list (these networks often use the `100.64.*.*` to `100.127.*.*` range).
- When the phone is on mobile data, or the other side has a public address, Mika refuses the connection.

In your MCP client, add a server of type "HTTP" (also called Streamable HTTP), enter the address, and add the header `Authorization: Bearer <token>`. Each client words its config file a little differently; most look like this:

```json
{
  "mcpServers": {
    "mika": {
      "type": "http",
      "url": "http://192.168.1.23:8765/mcp",
      "headers": { "Authorization": "Bearer <token>" }
    }
  }
}
```

You can also try it from a terminal first (use your own address and token):

```sh
curl -s http://192.168.1.23:8765/mcp \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
```

## Remote access

Remote connection is turned on from the card at the top of Settings › Use from other AIs, which shows its current state. It uses **Tailscale** (no server) by default; to switch to a **self-hosted gateway**, open "Other ways to connect › Self-hosted gateway" and tap **Use your own server (self-hosted gateway)** (while Tailscale is on, sign out of Tailscale first), and **Use Tailscale instead** switches back before the gateway is paired. Either way the phone authenticates every request: it needs the access token (shared with Wi-Fi access) or a web AI authorization.

### Use Tailscale (no server)

Mika runs a Tailscale node on the phone and, with your own free Tailscale account, gets a public HTTPS address (`https://mika.<your-tailnet>.ts.net`) that claude.ai, ChatGPT and computers anywhere can reach. Nothing starts on its own; nothing runs until you tap:

1. On the top card, tap **Sign in to Tailscale**, then **Sign in**, and sign in or sign up to Tailscale in the browser (GitHub, Google and Microsoft accounts work).
2. When the card says **One step left**, tap **Turn on** and choose **Enable Funnel** on the page that opens (it turns on HTTPS certificates and the Funnel permission together; once only).
3. The card changes to **Ready · reachable from anywhere** with the MCP address (`https://….ts.net/mcp`) below; tap **Copy**. Connect AIs under "Connect a new AI": AIs that take a header or config use "Enter the address and token"; claude.ai, Claude Desktop and Today use "Just the URL, then a code on its sign-in page", see Web AIs below; Manus, Claude Code and Codex can also use "Send it a message to connect itself", whose text includes the phone's public address once remote connection is ready.

Traffic is decrypted only on the phone; Tailscale's relays cannot read it. Before the first ready state the phone obtains a certificate, which takes about half a minute. The address is public (certificate logs list it) and gets scanned; requests without a token or authorization are refused. Tap the ready card to open the **Remote connection** page; **Sign out of Tailscale** there removes the phone from your tailnet, turns remote connection off and revokes web AI authorizations. Only arm64 phones include this; other phones offer the self-hosted gateway only.

### Self-hosted gateway

For public remote access you can also deploy the optional self-hosted gateway. In "Other ways to connect › Self-hosted gateway", switch to the self-hosted gateway, pair, turn on **Allow remote access**, then use **Copy MCP address** / **Copy MCP config** for a client supporting Authorization headers. The CLI / Skill connects with `mika connect --url <gateway address> --token-file <token file>`, using the same gateway and phone LAN access token. The phone authenticates requests; the gateway manages pairing and forwards requests, without access-token management. No shared Wi-Fi or VPN is required. The first version is single-owner, single-device. See the [deployment guide](../companions/relay/README.md). HTTPS ends at the gateway, which can read forwarded contents; use one you trust.

### Web AIs (claude.ai, Claude Desktop, Today and others)

These AIs run on someone else's servers, cannot take a custom header and only support sign-in authorization (OAuth). Once remote access is ready (Tailscale shows an address, or the gateway is paired and **Allow remote access** is on):

1. On the phone, open **Settings › Use from other AIs › Connect a new AI** and copy the URL (`https://….ts.net/mcp` or `https://your-domain/mcp`) under "Just the URL, then a code on its sign-in page"; the authorization code is below it.
2. Paste it into the AI's "add connector" screen (the name varies by product) and connect.
3. The authorization page comes from Mika on the phone, forwarded by Tailscale or the gateway. Check the site you will return to, enter the 6-digit code shown on the phone and choose **Allow**.

The code changes after each use, or on **New code**; five wrong codes in a row lock authorization for a minute. Authorized AIs are listed with the others under **Connected AIs**; tap one to **Remove** it. Unpairing the gateway or signing out of Tailscale revokes them too. Their tokens carry the same access as an access token (the same conversations, and the same "Wake and unlock" switch on the phone), but rotate hourly and can be withdrawn one by one. Both the phone and the gateway must run this version or newer; an older gateway still forwards MCP, but web AIs cannot connect.

## Tools

Once connected, a computer or web AI has three tools. They talk to Mika the way you do: your own words go to Mika, and Mika decides whether to answer, start work on the phone, or follow up on work in progress. The other AI and you typing in Mika take the same path and see the same conversation.

| Tool | Arguments | What it does |
| --- | --- | --- |
| `mika_send` | `text` (required, your words), `conversation`, `new`, `attachments` (optional) | Passes one message to Mika and returns once Mika has replied to it (usually seconds; when that takes a while, earlier with `replying: true`), with what is new in the conversation and a `cursor`. Answering Mika's question, adding a requirement or telling it to stop are all just another message. Without `conversation` it continues this AI's latest conversation; when you ask for a new one it passes `new: true`. `attachments` are upload ids from `mika_file`; a message with files goes straight to work, as in Mika. |
| `mika_read` | `conversation`, `cursor` (optional) | What is new after `cursor`: Mika's replies, every step of work in progress, questions waiting on you, results and files. Returns at once when Mika speaks, needs you, or finishes; plain progress comes along with the next return, every step of it. Without `conversation` it lists recent conversations, including ones you started on the phone. |
| `mika_file` | send: `name` and `size` first, then `upload_id`, `offset`, `data` (base64, at most 128 KiB a call); drop with `upload_id` and `discard: true`; fetch: `conversation`, `file_id`, `offset` | Sends files from the computer to Mika (up to 9 at a time, 200 MiB in all), or fetches a file from a conversation. Images come back as images the AI can look at and show you; other files are read in base64 chunks. |

The text it returns is the conversation as it stands, one item per line: who said what (messages through another AI are marked "via …"), what Mika said, work it started, files (each with a `file_id`), and under "In progress" the work under way: its state, every step so far, and what it is waiting on (the question and its options, word for word). Long results are in a document Mika hands over; the reply gives the conclusion and key points.

- **How long to wait**: the phone decides; the AI sets nothing. A call is held at most 20 s; AI apps give up on a call after different times, so the phone remembers when each one actually gave up and from then on holds only three quarters of that. If Mika hasn't finished replying in time, `mika_send` returns `replying: true`; follow with `mika_read`, nothing lost or repeated. Even if the AI's side cuts a call off, Mika keeps working and the next read picks up from the cursor.
- **Which conversation**: with `conversation` it continues that one; without, the AI's latest one, however long ago. If that one was deleted on the phone, a new one starts and `note` says so.
- **Carry on on the phone**: a conversation started by another AI is an ordinary conversation; open it on the phone and keep talking. It is the same conversation and the same work, and the AI sees what you said there on its next `mika_read`.
- **Same abilities as on the phone**: an authorized AI is you. What you hand Mika through it works as if typed on the phone, including schedules, reading folders you granted, making images, audio and video, and operating apps on the phone. Payments, confirmations and steps handed to you stay on the phone.
- **Notifications**: while the AI follows with `mika_read`, it tells you when work finishes and the phone doesn't notify again; when it isn't following, the phone notifies as usual. Anything you must confirm or take over on the phone always notifies.
- **When something is wrong**: you get one sentence to pass on as is, such as "Mika has no model set up yet. Please open Mika on the phone and set one in Settings."

On connecting, Mika tells the AI what it can do on the phone (the same list Mika itself works from) and asks it to show Mika's words to you as they are, especially questions, options and any step you must take on the phone.

Waking and unlocking the phone, phone calls and mini apps are also just things you ask Mika for: "unlock the phone", "call 138… and ask about opening hours", "log a 30 yuan lunch in my expenses app". Waking and unlocking follow the single "Wake and unlock" switch under Settings › Phone control (on by default), shared with Mika's own tasks, schedules and chat apps.

## Security

- **Off by default**; it listens only while on and stops at once when turned off.
- **USB mode listens on the phone itself (127.0.0.1) only**; it can't be reached over Wi-Fi or any other network, and the computer comes in through adb's port forwarding. Other apps on the phone can reach that port too, so the token is still required, and the USB token is only accepted from the phone itself.
- **Only the computer can turn USB mode on and get its token**: Mika's service only accepts callers holding the `INTERACT_ACROSS_USERS_FULL` permission. The adb shell has it; ordinary apps can't get it (and adb can't grant it to other apps). The token is written in Mika's external files folder (`/sdcard/Android/data/com.ufo.galaxy.phone/files/mcp-usb.json`); since Android 11 other apps can't read that folder, only Mika and the adb shell can.
- **Every request needs the token.** The token is 32 random bytes and is compared in constant time; 5 wrong tries from one address within a minute lock that address out for a minute.
- **No browser requests**: anything carrying an `Origin` header is refused, so web pages can't reach the port through your browser.
- **Private networks only**: both ends must be on a LAN, a private VPN network, or the phone itself; connections from public addresses are dropped immediately.
- **Whoever connects is you**: a token holder or an authorized AI can do what you can on the phone and can see and continue conversations you started there, so don't share the token, and only tap Allow on the authorization page for your own AI.
- **Spending and confirmations stay on the phone**: payments, actions that need your approval and steps handed to you can only be done on the phone; another AI cannot answer them for you.
- Messages that came through another AI are marked in the conversation ("via Claude").
- The transport is plain HTTP, so use it only on networks you trust. Don't share the token; if you think it leaked, remove the AI that uses it under "Connected AIs" and copy a fresh one for it.

## When it doesn't work

- **No address in the list**: the phone isn't on Wi-Fi or a private VPN network.
- **Status says "Couldn't start"**: another app may be using the port; turn the switch off and on again.
- **The USB script says the file doesn't exist**: open Mika once, wait a few seconds, and try again. If it's still missing, the Mika on the phone doesn't have this feature yet.
- **Can't connect over USB** (`curl` reports connection refused or reset): run `adb forward tcp:8765 tcp:8765` again; if the phone restarted, run the command that turns it on again first.
- **Port 8765 is already used on the computer** (the forward fails with `cannot bind`, or you get a response that isn't from Mika): pick another free port on the computer, e.g. `adb forward tcp:18765 tcp:8765`, and use `http://127.0.0.1:18765/mcp` in the config. Nothing changes on the phone.
- **HTTP 429**: too many wrong tokens from one address; wait a minute. Over USB, everything on the phone that connects to the local port counts as the same address.
- **The computer can't connect**: make sure both are on the same network; some Wi-Fi networks (guest networks, for example) block devices from reaching each other.
- **Work never starts** (Mika says it started, then later that it couldn't): open Mika on the phone and try again. Android sometimes stops a background app from starting work on its own; once you've opened Mika it works.
- **It keeps waiting for an unlock**: the phone is most likely locked. Unlock it on the phone, or, with "Wake and unlock" on under Settings › Phone control, ask Mika to unlock the phone.
