# Mika 文档

简体中文 | [English](README.en.md)

这里是 Mika 的全部文档。第一次用，按「上手」的顺序读就够了；其余的遇到再查。

## 上手（按顺序）

| 文档 | 讲什么 | 什么时候看 |
| --- | --- | --- |
| [模型与登录](models.md) | 添加模型服务商、用账号登录、思考强度、用自己电脑或局域网里的模型 | 装好以后第一件事 |
| [设置手机操作](setup-guide.md) | 配对无线调试、无障碍、用电脑经 USB 启动，一步一步来 | 要 Mika 操作手机 App 时；只聊天、上网、处理文件可以跳过 |
| [自主与询问](modes.md) | 默认哪些步骤先问你，和不问直接做的自主模式 | 开始让它办正事之前 |

## 用起来

| 文档 | 讲什么 |
| --- | --- |
| [功能详细说明](features.md) | README 里「能做什么」每一项的细节：后台屏、浏览器、此刻的屏幕、定时、插话、记忆、沙箱等 |
| [常见问题](faq.md) | 安装、手机操作、模型、电脑、语言、隐私方面的问答 |
| [给 AI 助手：帮用户写人格](persona-writing.md) | 写给 AI 助手看的人格编写要求：人格能改什么、选项怎么选、指令怎么写、怎么交付 |
| [免责声明与数据隐私](disclaimer.md) | Beta 说明、使用风险、数据存在哪、发给谁 |
| [使用系统授权的手机文件夹](granted-folders.md) | 授权手机上的文件夹后，让 Mika 在里面查找、导入和读写文件 |
| [备份与数据](backup-export-import.md) | 导出全部数据到 ZIP、在新安装上导入：包含什么、不包含什么、大小和版本限制 |

## 从电脑使用

先读[从电脑使用 Mika](computer.md)：选 CLI + Skill 还是 MCP、经 USB 还是 Wi-Fi / VPN 连接。选好以后按下面对应的一份做。

| 文档 | 讲什么 |
| --- | --- |
| [Agent 快速路径](agent-quickstart.md) | 写给电脑上的 AI Agent：按固定步骤安装 Mika 并连接手机 |
| [CLI / Skill：安装、升级和卸载](computer-install.md) | 在电脑上装 `mika` 命令或 Agent 用的 Skill |
| [CLI 与 Skill：连接与任务命令](cli.md) | 连接手机、派任务、查进度、追问和插话的命令 |
| [消息渠道](channels.md) | 在微信、Telegram、Discord、Slack 里给 Mika 发消息派任务：各渠道怎么配置、配对和远程解锁 |
| [飞书机器人](feishu.md) | 扫码新建、关联已有应用、私聊派任务与收取结果 |
| [电脑连接（MCP）](mcp.md) | 让 MCP 客户端把任务交给 Mika：USB、Wi-Fi / VPN、工具、安全 |
| [用电脑上的 AI 助手安装](install-with-agent.md) | 写给电脑上的 AI 助手看的安装步骤：手机经 USB 连着电脑时，把这份交给它，它替你装好 |

## 参与开发

想贡献代码、补 App 和网站的使用知识，先读[贡献指南](../.github/CONTRIBUTING.zh-CN.md)，再看[开发文档](dev/README.md)（架构、知识格式、路线图等）。
