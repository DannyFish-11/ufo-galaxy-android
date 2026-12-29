# 开发文档

简体中文 | [English](README.en.md)

写给想读代码、改代码、补知识的人。怎么构建、怎么提 PR，先看[贡献指南](../../.github/CONTRIBUTING.zh-CN.md)。用户文档在[上一级](../README.md)。

## 先读

| 文档 | 讲什么 |
| --- | --- |
| [architecture.md](architecture.md) | 按代码现状写的整体结构，带类名和文件路径：主循环、工具、手机操作、浏览器、沙箱、电脑连接、知识与技能 |
| [roadmap.md](roadmap.md) | 已完成、接下来、已知问题与暂缓 |
| [capabilities.md](capabilities.md) | 能力模块（architecture 第 6 节拆出）：手机、网页、沙箱、看图、视频、子任务、电脑连接 |
| [ui.md](ui.md) | 界面与可见性（第 15 节拆出）：主题、导航、对话页、悬浮胶囊、诊断信息、界面语言等 |
| [voice-input.md](voice-input.md) | 语音输入（第 16 节拆出）：语音目录、引擎选择、本机离线识别 |
| [calls.md](calls.md) | AI 电话与语音通话（第 19 节拆出） |

## 写知识和技能

| 文档 | 讲什么 |
| --- | --- |
| [knowledge-format.md](knowledge-format.md)（[English](knowledge-format.en.md)） | 内置 App 知识（`APP.md`）、网站知识（`SITE.md`）和技能（`SKILL.md`）的格式 |
| [skill-scripts.md](skill-scripts.md) | 知识和技能自带的脚本怎么放、在沙箱里怎么运行 |

## 专题说明

| 文档 | 讲什么 |
| --- | --- |
| [phone-data.md](phone-data.md) | 手机数据直读直写：短信、通话、联系人、日历、健康、设置、开关、App 管理、通知、系统声音 |
| [main-screen.md](main-screen.md) | 接手用户屏幕上的 App、做完放回用户屏幕 |
| [app-access.md](app-access.md) | 应用访问规则、主动分享授权与标准手机工具的限制边界 |
| [foldables.md](foldables.md) | 折叠屏布局规则、铰链避让、状态连续性与设备验收 |
| [persona.md](persona.md) | 人格（可命名的自定义指令）：提示词位置、存储、对话绑定与安全边界 |
| [account-signin.md](account-signin.md) | 用账号登录模型服务商（不填 Key）的设计，以及明确不做的部分 |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | 上手机之前，在电脑上用 App 同一套代码走一遍「用 ChatGPT 登录」 |
| [remote-mcp.md](remote-mcp.md) | 自托管远程 CLI / MCP 的部署、手机鉴权和断线语义；[英文部署说明](../../companions/relay/README.md) |
| [teach-mika.md](teach-mika.md) | 人工示范怎样收成待确认的知识型技能 |
| [anywhere.md](anywhere.md) | 只读 Web 控制台的手机端端点：对话与运行状态的契约、安全边界、已知限制与验证；网关侧见 [CONSOLE.md](../../companions/relay/CONSOLE.md)（英文） |
| [assistant.md](assistant.md) | 默认数字助理：长按电源键叫出、系统交来的屏幕、和胶囊共用的发送与语音识别的影响 |
| [capsule-controls.md](capsule-controls.md) | 悬浮胶囊：侧键与缩小版对话框、快捷设置磁贴、全屏自动隐藏、扇形入口与对话页小画面缩放 |
| [model-groups.md](model-groups.md) | 模型组：一个用途配多个模型，按策略选用、失败时换下一个 |
| [doubao-asr.md](doubao-asr.md) | 豆包流式语音识别：凭据配置、实时识别路径与费用边界 |
| [live-asr.md](live-asr.md) | 千问实时语音识别：自建识别服务怎么部署，以及接阿里云百炼 |
| [wechat-images.md](wechat-images.md) | 微信本人私聊通道里收发图片 |
| [adb-logs.md](adb-logs.md) | 用 Mika Logs 检查包在 USB 连接的手机上读取完整运行日志 |
| [release.md](release.md) | 发版：改版本号、出签名包、发布到 GitHub；发布密钥、换钥证明和备份 |

## 记录

按日期留下的一次性记录，写的是当时的情况，不随代码更新。

| 文档 | 讲什么 |
| --- | --- |
| [remote-device-access-check.md](remote-device-access-check.md) | 远程亮屏与解锁的验证记录（2026-10-31） |
| [flashphone-v1.1.6-v1.1.12.md](flashphone-v1.1.6-v1.1.12.md) | 移植 FlashPhone v1.1.6–v1.1.13 通话改动的记录（英文） |
| [triage-2026-11-18.md](triage-2026-11-18.md) | 远端 issue 分析（2026-11-18） |
| [triage-2026-11-29.md](triage-2026-11-29.md) | open issue 分诊（2026-11-29） |
| [miniapps-acceptance-2026-12-01.md](miniapps-acceptance-2026-12-01.md) | 小应用验收（2026-12-01） |

## 仓库里别处的开发文档

- [`eval/README.md`](../../eval/README.md)：真机评测。
- [`docs/experience/README.md`](../experience/README.md)：项目经验，排查过的几类问题各有什么信号、是什么机制、验证到什么程度。
- [`tools/sandbox/README.md`](../../tools/sandbox/README.md)：沙箱原生程序和自带运行环境的重新构建。

开发文档目前除知识格式外只有中文版。
