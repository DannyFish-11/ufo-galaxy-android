#!/usr/bin/env python3
"""把 plugins/ 下的每个插件打成可安装的 zip(manifest.json 在 zip 根,skills/scripts/docs 原样带入)。"""
import json
import os
import re
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, "dist")

# 不算安装包内容的:Python 的字节码缓存,和 Finder 在目录里留的记录。
SKIP_DIRS = ("__pycache__",)
SKIP_FILES = (".DS_Store",)


def entry_name(rel: str) -> str:
    """相对路径转成 zip 条目名,一律 `/`。

    Windows 上 os.path.relpath 返回反斜杠,而 App 的安装器把含反斜杠(或冒号)的条目判成
    不安全路径、整个包拒装(PluginInstaller.checkName),所以在写 zip 之前就换掉。
    """
    return rel.replace("\\", "/")


def plugin_entries(src: str):
    """逐个给出 (zip 条目名, 磁盘路径);__pycache__、.pyc 和 .DS_Store 不进去。"""
    for dirpath, dirnames, filenames in os.walk(src):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for fn in sorted(filenames):
            if fn.endswith(".pyc") or fn in SKIP_FILES:
                continue
            full = os.path.join(dirpath, fn)
            yield entry_name(os.path.relpath(full, src)), full


# 清单里决定产物文件名的两个字段。缺了就打不出包,所以缺的时候要说清缺哪个。
REQUIRED_KEYS = ("id", "version")

# 这两个字段直接拼进产物文件名,所以形状也要在打包前就卡住:App 侧 PluginManifest.ID 的
# 注释写明 id「同时用作 files/plugins/<id>/ 目录名,正则保证拼不出路径」,version 则必须是
# SemVer。手写的清单写成 "com.example/x" 或 "1.0" 时,App 是拒收的(invalid_id /
# invalid_version),而打包这边原来会拿它去拼路径 —— 拼出来的要么是跑出错外的栈,要么把
# 产物写到 dist 外面,两种都比一句人话难查。正则抄的是 PluginManifest.ID 和 SemVer.RE。
ID_PATTERN = re.compile(r"^[a-z0-9]+(\.[a-z0-9_-]+)+$")
VERSION_PATTERN = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-((?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*)(?:\.(?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*))*))?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)


def read_manifest(p: str, src: str) -> dict:
    """读出插件清单;读不动就停下来说清是哪个插件、为什么,不抛 Python 的栈。

    manifest.json 是手写 JSON,尾逗号、少个字段、把对象写成数组都是预期内的输入;
    App 侧的 PluginManifest 对同样的清单也是 fail-closed 拒收。所以这里报人话,
    不把 json.decoder / KeyError 的栈丢给打包的人。
    """
    path = os.path.join(src, "manifest.json")
    try:
        with open(path, encoding="utf-8") as f:
            m = json.load(f)
    except (OSError, ValueError) as e:  # json.JSONDecodeError 是 ValueError 的子类
        raise SystemExit(f"{p}: manifest.json cannot be read: {e}")
    if not isinstance(m, dict):
        raise SystemExit(f"{p}: manifest.json must be a JSON object, got {type(m).__name__}")
    missing = [k for k in REQUIRED_KEYS if not m.get(k)]
    if missing:
        raise SystemExit(f"{p}: manifest.json is missing {', '.join(missing)}")
    for key, pattern in (("id", ID_PATTERN), ("version", VERSION_PATTERN)):
        value = m[key]
        if not isinstance(value, str):
            raise SystemExit(
                f"{p}: manifest.json {key} must be a string, got {type(value).__name__}")
        if not pattern.match(value):
            raise SystemExit(f"{p}: manifest.json {key} {value!r} is not a valid {key}")
    return m


def build() -> int:
    os.makedirs(DIST, exist_ok=True)
    plugins = [d for d in os.listdir(ROOT)
               if os.path.isdir(os.path.join(ROOT, d)) and not d.startswith(".") and d not in ("dist", "examples")]
    # id 是全局唯一的:App 把每个插件装到 files/plugins/<id>/,同一个 id 装第二个就盖掉
    # 第一个。所以两个目录声明同一个 id 是清单的问题 —— 而且版本号不同时产物文件名不同,
    # 打包这边原来一声不响地打出两个包,谁都看不出这是冲突。先认出来,报清楚。
    seen = {}
    for p in sorted(plugins):
        manifest_path = os.path.join(ROOT, p, "manifest.json")
        if not os.path.isfile(manifest_path):
            print(f"skip {p}: no manifest.json", file=sys.stderr)
            continue
        m = read_manifest(p, os.path.join(ROOT, p))
        if m["id"] in seen:
            raise SystemExit(
                f"{p}: manifest.json id {m['id']} is already used by {seen[m['id']]}; "
                f"one id installs over the other in the app, so the two plugins must not share it")
        seen[m["id"]] = p
        out = os.path.join(DIST, f"{m['id']}-{m['version']}.zip")
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            for arcname, full in plugin_entries(os.path.join(ROOT, p)):
                zf.write(full, arcname)
        print(f"built {os.path.relpath(out, ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(build())
