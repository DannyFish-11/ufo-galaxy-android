# FAQ

[简体中文](faq.md) | English

The README keeps only the most common questions; this page has all of them. For specific errors at each step of phone-control setup, see [Troubleshooting](setup-guide.en.md#troubleshooting) in the setup guide.

## Installing and getting started

**Do I need to pair wireless debugging if I only want to chat, browse and work with files?**
No. Pairing wireless debugging is only needed to operate phone apps. Chat, the built-in browser and working with files in the sandbox work as soon as the app is installed and a model is added, on Android 10 and 11 as well (the sandbox needs an arm64 phone).

**Why recommend Android 14? What about older systems?**
Mika operates apps on a separate background screen. Phone control is available from Android 12, but background work can affect main-screen focus on Android 12–13. From Android 14 the background screen has its own focus and does not interfere with your typing on the main screen, so it is recommended. Web, sandbox and chat also work on Android 10 and 11.

**Not sure whether your phone works?**
Run Settings › Phone control › Compatibility self-check. It takes about a minute, and you can send the result to us with one tap as a [device report](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml).

**Google Play Protect or Samsung blocks the install ("harmful app", "suspected malicious app") with only an OK button?**
This is the system blocking apps installed from browsers, messaging apps or file managers; it does not mean Mika contains malicious code. Mika uses sensitive permissions such as accessibility and notification access to operate the phone, and Google's enhanced fraud protection (in some countries and regions) and Samsung's Auto Blocker block sideloaded apps that request them, without an "Install anyway" option. To install:
- Make sure the APK comes from this repository's [GitHub Releases](https://github.com/wangzan101/Mika/releases).
- Samsung: turn off Settings › Security and privacy › Auto Blocker, install, then turn it back on if you like.
- Install from a computer: enable USB debugging, connect the phone and run `adb install Mika-xxx.apk`. Installs from a computer are outside these blocks (on Samsung, turn off Auto Blocker first, since it also blocks USB commands).

**Where do APK updates come from?**
Only from this repository's [GitHub Releases](https://github.com/wangzan101/Mika/releases). Each release's notes list what changed. In the app, About › Check for updates can also download and install it directly.

## Phone control

**Wireless debugging turned itself off?**
Stock Android turns off wireless debugging when Wi-Fi disconnects or the phone reboots. When needed, Mika turns it on and reconnects (this requires allowing Mika to modify system settings). The first time on a given Wi-Fi network, the system asks for permission; turn it on manually once and check "Always allow on this network". If it still cannot connect, go back to the "Set up phone control" (设置手机操作) wizard in Settings and pair again.

**Can't find wireless debugging on my phone?**
Some phone systems leave it out. You can start the phone helper from a computer with adb over a USB cable instead; see [Start it from a computer](setup-guide.en.md#another-way-start-it-from-a-computer-usb-cable) in the setup guide.

**The accessibility service got turned off?**
The system sometimes stops accessibility services (e.g. after the process is cleaned up). Mika turns it back on by itself; if that fails, the Settings page prompts you to turn it on manually. If you turned it off yourself in system settings, that does not apply: Mika remembers you did and stops turning it back on (handy for using banking or payment apps that check); turn it on yourself once and the automatic repair resumes.

**Can scheduled or remote tasks run while the phone is locked?**
From Android 13 on, yes: keep "Wake and unlock" (亮屏和解锁) on in "Screen off and locked" under Settings › Phone control (设置 › 手机操作) — it is on by default and is the one switch for Mika's own tasks, scheduled tasks, chat-app tasks and tasks from computers — and save your screen lock PIN or password on the same row; Mika wakes and unlocks the phone when a task needs it. On Android 12 the system does not give the background screen "trusted" status and Mika cannot enter a PIN or password on the lock screen, so a phone with a screen lock PIN or password cannot run on its own while locked. The settings page says so and does not let you save a credential that cannot be used; phone steps wait until you unlock, while reminder, web and sandbox steps are not affected. Phones with swipe or no screen lock are not affected. Pattern locks cannot be unlocked automatically on any version yet.

**Some app screens cannot be read or captured?**
Some screens (e.g. payment or password entry) block screenshots, so Mika cannot see them and will not try to read text on them. You need to take over on those screens and hand back to Mika when done.

**WeChat shows a security warning after Mika operates it?**
WeChat has its own risk controls. When it detects automated operation it may show a security warning or even restrict login. When using Mika with WeChat, keep the pace moderate and avoid many actions in a short time; be careful with your main or other important accounts. If a warning appears, stop the automation first and follow the steps WeChat shows.

**Only one side can be heard on AI calls?**
Built-in automatic call recording or AI call assistants can take the call audio first, so Mika can only hear or only speak in one direction. Turn them off and try again. On Xiaomi, Redmi and POCO phones: in the Phone app settings, turn off automatic call recording and the AI call assistant (Xiao Ai calls). If you said the sound was wrong after a call, the setup checklist at the top of the AI calls page gains a "Phone call audio" step; that page and call records that look one-way show this tip too.

## Models

**Can I use a model running on my own computer or LAN?**
Yes: pick "Custom" as the provider and enter its address on your local network; see [Models and sign-in](models.en.md#models-on-your-own-computer-or-lan).

**Can I use Mika without an API key?**
Yes, sign in with a ChatGPT (Plus / Pro), xAI / Grok or OpenRouter account; see [Models and sign-in](models.en.md#sign-in-with-an-account-no-key-needed).

## Using it from a computer

**Can I hand tasks to Mika from my computer?**
Yes. AI tools on your computer can use either CLI + Skill or MCP; normally you pick one. See [Use Mika from a computer](computer.en.md).

## Language

**Is the app in English?**
Yes. The app UI comes in English, Simplified Chinese, Traditional Chinese and a number of other languages; the full list is in Settings › Language & appearance › Language. By default it follows your system language (English when your system language isn't one of them), and you can switch it there. The built-in app and website knowledge is written in Chinese, but that doesn't limit you: the model reads it fine, and you can talk to Mika in your own language.

## Privacy

**Where does my data go?**
There is no Mika server: what you say and what's on your screen go only to the model provider you set up. API keys are stored encrypted on the phone; memories, conversations and run records stay on the device. See the [disclaimer and data privacy](disclaimer.en.md).
