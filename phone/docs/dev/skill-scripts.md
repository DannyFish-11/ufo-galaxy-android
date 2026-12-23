# 沙箱脚本

技能和网站知识可以带脚本,放在各自目录的 `scripts/` 下。打包后这些目录出现在沙箱的 `/opt/mika/skills/` 下,
由 `run_bundled_script` 在沙箱里运行。参数:

- `source`:脚本所在的目录,也就是 `knowledge_read`、`skill_read` 结果里给出的 `scriptSource`,例如 `skills/documents`;
- `script`:目录里的脚本路径,例如 `scripts/extract_pdf.py`;
- `args`:参数数组(最多 50 个),原样交给脚本,中间不经过 shell;
- `timeoutSec`:时限,1–600 秒,默认 60。

解释器按扩展名选:`.py` 用 python3,`.mjs`、`.js` 用 node,`.cjs` 也用 node,`.sh` 用 sh,`.bash` 用 bash(`ScriptManifest.interpreterFor`)。

## 导入的技能

从别处导入的技能(见 `architecture.md`「导入别处的技能」)同步在 `/opt/mika/skills/imported/<名字>/`,`source` 写 `imported/<名字>`。
它们原样保存、没有自己写的清单,Mika 导入时替它生成一份(`SkillDeps.manifest`,只放在沙箱里那份,原文不动):

- 解释器按扩展名,没有扩展名的看 shebang(python、node、bash、sh),写在清单项的 `interpreter` 里。
- 依赖从脚本里扫:Python 的 import(去掉标准库和技能自带的模块,常见的 import 名换成 pip 名,如 `PIL` → `pillow`)、`requirements.txt`、`package.json` 的 dependencies、JS 的 `require` / `import`,还有正文里提到的命令(如 `markitdown`、`bash`)。写成 `apk:<包>`、`py:<pip 名>=<import 名>`、`npm:<包>`。
- 头一次跑这份技能的任一脚本时补装:`apk add`,Alpine 有对应 `py3-<名>` 的优先用它,其余 `pip install --break-system-packages`;npm 包装在 `/opt/mika/node_modules`,技能目录往上找得到。装好的记在进程里,这次运行内不再装;装不上就说缺了什么。装东西要联网,和别的命令一样受「允许脚本联网」管(默认打开);关着时装不上,会提示去打开。


目前仓库里有一个脚本:

| 脚本 | 位置 | 做什么 | 需要什么 |
|---|---|---|---|
| `scripts/extract_pdf.py` | `skills/documents/` | 从文本型 PDF 取字,可按页、看元数据、写入文件;扫描件不处理 | Alpine 包 `py3-pypdf` |

以上位置都在 `core/src/main/resources/` 下。脚本都带 `--help`,出错时以非 0 退出,并在标准错误写一句原因。

## `scripts/manifest.json`

每个带脚本的目录有一份 `scripts/manifest.json`,是一个数组,每个脚本一项:

```json
[
  {"file": "scripts/extract_pdf.py", "runnable": true, "needs": ["apk:py3-pypdf"]}
]
```

- `file`:脚本相对该目录的路径;不是目录内相对路径的项会被丢掉。
- `runnable`:能否在沙箱里运行。`false` 的脚本只用来说明缺什么,`run_bundled_script` 会拒绝。
- `reason`:可选,`runnable` 为 `false` 时给出的原因。
- `needs`:依赖列表。`apk:<包名>` 表示需要这个 Alpine 包(必须在 `SANDBOX_PACKAGES` 里);`net` 表示要联网。
- `network`:是否需要联网。为 `true` 而用户在设置 → 高级 → 运行环境里关了「允许脚本联网」(默认打开)时,`run_bundled_script` 会拒绝运行并提示去打开。

解析与「此刻能不能跑」的判断在 `core/.../knowledge/ScriptManifest.kt`;清单、文档里提到的脚本与脚本文件是否对得上,由 `BundledScriptsManifestTest` 核对。

## 运行环境

沙箱基于 Alpine 3.22,`SANDBOX_PACKAGES`(`core/.../cap/sandbox/SandboxPackages.kt`)列出随 APK 自带的软件包,完整清单以那里为准。大致几类:Python 和 Node 运行环境(连同 pip、npm 等打包工具);处理文档和图片的包(如 PDF 取字脚本用的 py3-pypdf、poppler-utils、py3-pillow,以及中文字体);常用命令行工具(如 curl、zip、git、jq);还有让命令按手机当前时区处理本地时间的 tzdata。
这些包在构建时装进随 APK 自带的运行环境(`tools/sandbox/build-runtime.py`,见 `tools/sandbox/README.md`);包有变化时,运行环境的版本随之改变,手机上启动时会自动重新解包。
