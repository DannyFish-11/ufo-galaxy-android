# 飞书消息（能力包示例）

```
manifest.json         只带技能，可以直接安装
manifest.full.json    加 send 工具（webhook）；早期形状，现行校验会拒收（脚本要 .sh、权限要 run-scripts，见上一级 README）
skills/feishu/SKILL.md
scripts/send.py       工具脚本：POST 到飞书自定义机器人 webhook
build.py              打 zip（只用 Python 标准库）
```

## 构建

```bash
python plugins/examples/com.example.feishu/build.py
# 只打技能版:
python plugins/examples/com.example.feishu/build.py --only skill
```

zip 条目统一用 `/`，只包含 manifest、`skills/` 和（工具版的）`scripts/`。

## 安装后的行为

### 技能

- 插件技能名是 `com.example.feishu/feishu`，`skill_read` 可写 `plugin:com.example.feishu/feishu`。
- 停用插件后，下一次任务里搜不到；卸载会删技能。

### 工具（改成现行形状之后）

- manifest 里的 `send` 变成 `plugin_com_example_feishu_send`（`plugin_<id 的点换成下划线>_<工具名>`），风险按 `external` 走现有审批。
- 脚本在 App 进程里用 `/system/bin/sh <脚本> <参数文件>` 跑，参数 JSON 在 `$MIKA_ARGS_FILE`（也作第一个参数传入），脚本最后一行输出 JSON；App 进程里没有 python3。
- 没有插件设置和插件 secret：webhook/secret 现在从工具参数读；不想让它进对话，就像 `mika.translate` 那样放进「环境变量」页，脚本从环境变量读。

## 手动验证工具脚本

```bash
echo '{"webhook":"https://open.feishu.cn/open-apis/bot/v2/hook/xxx","text":"来自 Mika 的测试"}' \
  | python plugins/examples/com.example.feishu/scripts/send.py
```

真实 webhook 会真的发消息；先确认目标和内容。脚本不打印 webhook/secret，失败时最后一行是 `{"ok": false, "error": ...}`。
