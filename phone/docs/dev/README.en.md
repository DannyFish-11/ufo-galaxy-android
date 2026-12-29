# Developer docs

[简体中文](README.md) | English

For people who want to read or change the code, or add knowledge. For building and opening PRs, read the [contributing guide](../../.github/CONTRIBUTING.md) first. User docs are [one level up](../README.en.md).

Apart from the knowledge format, the developer docs are in Chinese for now.

## Read first

| Doc | What it covers |
| --- | --- |
| [architecture.md](architecture.md) | The overall structure as the code stands, with class names and file paths: main loop, tools, phone control, browser, sandbox, computer access, knowledge and skills |
| [roadmap.md](roadmap.md) | Done, next, known issues and deferred items |
| [capabilities.md](capabilities.md) | Capability modules (split out of architecture section 6): phone, web, sandbox, vision, video, sub-tasks, computer access (Chinese) |
| [ui.md](ui.md) | UI and visibility (section 15): theme, navigation, chat screen, floating capsule, diagnostics, app language (Chinese) |
| [voice-input.md](voice-input.md) | Voice input (section 16): voice catalog, engine choice, on-device recognition (Chinese) |
| [calls.md](calls.md) | AI phone calls and voice calls (section 19) (Chinese) |

## Writing knowledge and skills

| Doc | What it covers |
| --- | --- |
| [knowledge-format.en.md](knowledge-format.en.md) ([简体中文](knowledge-format.md)) | Format of built-in app knowledge (`APP.md`), website knowledge (`SITE.md`) and skills (`SKILL.md`) |
| [skill-scripts.md](skill-scripts.md) | Where scripts that come with knowledge and skills go, and how they run in the sandbox |

## Topic notes

| Doc | What it covers |
| --- | --- |
| [phone-data.md](phone-data.md) | Reading and writing phone data directly: SMS, calls, contacts, calendar, health, settings, toggles, app management, notifications, system audio |
| [main-screen.md](main-screen.md) | Taking over an app on the user's screen and handing it back when done |
| [app-access.md](app-access.md) | App access rules, user-initiated sharing and the limits of the standard phone tools |
| [foldables.md](foldables.md) | Foldable layout rules, hinge avoidance, state continuity and device acceptance |
| [persona.md](persona.md) | Named custom instructions (persona): prompt position, storage, per-chat binding and safety boundaries |
| [account-signin.md](account-signin.md) | Design of signing in to model providers with an account (no key), and what is deliberately left out |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | Walking through "Sign in with ChatGPT" on a computer with the app's own code, before trying it on a phone |
| [remote-mcp.md](remote-mcp.md) | Self-hosted remote CLI / MCP: deployment, phone authentication and disconnect semantics; [English deployment guide](../../companions/relay/README.md) |
| [teach-mika.md](teach-mika.md) | How a demonstration becomes a skill draft waiting for review |
| [anywhere.md](anywhere.md) | Phone-side endpoints for the read-only web console: contract for conversations and running tasks, safety boundaries, known limits and checks; gateway side: [CONSOLE.md](../../companions/relay/CONSOLE.md) |
| [assistant.md](assistant.md) | Default digital assistant: invoking with a long press of the power button, the screen the system hands over, and how it shares sending and speech recognition with the capsule |
| [capsule-controls.md](capsule-controls.md) | Floating capsule: side key and mini chat, Quick Settings tile, auto-hide in full screen, arc launcher and resizing the chat's mini screen |
| [model-groups.md](model-groups.md) | Model groups: several models for one role, picked by a strategy, falling over to the next on failure |
| [doubao-asr.md](doubao-asr.md) | Doubao streaming speech recognition: credentials, the live recognition path and cost boundaries |
| [live-asr.md](live-asr.md) | Qwen live speech recognition: deploying your own recognition server, and using Alibaba Cloud Bailian |
| [wechat-images.md](wechat-images.md) | Receiving and sending images in the WeChat self-chat channel |
| [adb-logs.md](adb-logs.md) | Reading full run logs from a USB-connected phone with the Mika Logs build |
| [release.md](release.md) | Cutting a release: version bump, signed APKs, GitHub release; the release key, rotation lineage and backups (Chinese) |

## Records

One-off dated records. They describe things as they were at the time and are not kept up to date with the code.

| Doc | What it covers |
| --- | --- |
| [remote-device-access-check.md](remote-device-access-check.md) | Verification record for remote wake and unlock (2026-10-31) |
| [flashphone-v1.1.6-v1.1.12.md](flashphone-v1.1.6-v1.1.12.md) | Record of porting FlashPhone v1.1.6–v1.1.13 call changes (English) |
| [triage-2026-11-18.md](triage-2026-11-18.md) | Analysis of upstream issues (2026-11-18) |
| [triage-2026-11-29.md](triage-2026-11-29.md) | Triage of open issues (2026-11-29) |
| [miniapps-acceptance-2026-12-01.md](miniapps-acceptance-2026-12-01.md) | Mini apps acceptance (2026-12-01) |

## Developer docs elsewhere in the repo

- [`eval/README.md`](../../eval/README.md): on-device evaluation.
- [`docs/experience/README.md`](../experience/README.md): project experience (Chinese): classes of problems we have debugged, their signals, the mechanism and how far each was verified.
- [`tools/sandbox/README.md`](../../tools/sandbox/README.md): rebuilding the sandbox's native programs and bundled runtime.
