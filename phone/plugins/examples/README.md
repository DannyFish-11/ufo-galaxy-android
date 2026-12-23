# 插件示例

这两个示例都以飞书为例，分别对应插件系统的两类形态：

| 目录 | 形态 | 现在能做什么 | 依赖 |
|---|---|---|---|
| [`com.example.feishu/`](com.example.feishu/) | capability pack（能力包） | `manifest.json` 是纯技能插件，可以直接装；`manifest.full.json` 加了一个 webhook 工具，是旧形状，现在装不上（见下） | 技能；工具 |
| [`com.example.feishu-connector/`](com.example.feishu-connector/) | connector（外部连接器） | 只是 manifest 形状样例，展示安装指引/命令/状态字段；不运行 App 内代码，App 现在不收 `kind: "connector"` | — |

## 和官方飞书连接器的关系

官方飞书连接器跑在电脑上（`mika-feishu` / `/api/v1`），负责把飞书私聊转成 Mika 任务、再把结果发回飞书。按规格，它属于 `kind: "connector"`，**不把代码搬进 App**。

`com.example.feishu/` 是另一条路：一个装在 App 里的能力包，提供飞书操作技能，并可选用自定义机器人 webhook 直接发消息。两者可以并存：

- 私聊消息由电脑端连接器接进来；
- 定时提醒、群通知这类「主动发一条」用能力包里的 webhook 工具；
- 读消息、回消息仍走手机上的飞书 App 或连接器。

## 安装技能版

1. 生成 zip：

   ```bash
   python plugins/examples/com.example.feishu/build.py
   ```

   产物在 `plugins/examples/com.example.feishu/dist/com.example.feishu-skill-0.1.0.zip`。

2. 在 App 里打开 设置 › 高级 › 插件 › 安装插件，选这个 zip。
3. 启用后，下一次任务里 `skill_search` 能搜到 `com.example.feishu/feishu`，`skill_read` 能读，正文前会带「第三方插件技能」标记。

## 工具版

App 已经支持插件带工具（官方插件 [`mika.translate`](../mika.translate/) 就是一个能装的工具插件，照它写）。`build.py` 同时生成的 `com.example.feishu-full-0.2.0.zip` 还是早期写的形状，现行校验会拒收：工具脚本必须是 `.sh`（`script_not_sh`，示例是 `send.py`），权限只认 `run-scripts`、`rewrite-prompt`（`invalid_permission`，示例写的是 `sandbox.run`、`network`）。要让它能装，按 `mika.translate` 的写法把脚本换成 `.sh`、权限换成 `run-scripts`。

## connector 样例

`com.example.feishu-connector/manifest.json` 里的 `installDocs`/`command`/`statusApi` 来自计划中的形状。官方飞书连接器已经在仓库里（[`companions/mika-feishu`](../../companions/mika-feishu/)，用法见 [`docs/feishu.md`](../../docs/feishu.md)），走电脑端 `/api/v1`，不经插件安装。校验器只接受 `kind: "capability"`，所以这份样例不能安装，只作形状参考。

## 安全约定

- 技能和工具都不能改 App 全局设置、模型/Key、个人技能或其他插件的数据。
- webhook、secret 不应写进日志或对话；示例工具从参数读取。
- 示例只调用飞书官方自定义机器人域名；脚本不重试、不跟随任意跳转。
