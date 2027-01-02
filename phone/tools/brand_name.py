#!/usr/bin/env python3
"""给人和模型看的文字里,App 叫 Galaxy,不叫底座原来的名字 Mika。

    python3 tools/brand_name.py          # 换掉
    python3 tools/brand_name.py check    # 只查,还有没换的就列出来并退出 1(CI 用)

合并上游新版本以后跑一次即可,不用手工逐句改。换的是字符串资源、Kotlin 字符串、提示词和页面里的文字;
包名、类名、`mika_*` 工具名、注释、许可证和署名、指向原项目的地址都不动。
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NAME = "Galaxy"

# 说的就是原项目本身的:署名、许可证、联系原作者
KEEP_STRINGS = {"licenses_gpl_source_offer", "licenses_runtime_note", "licenses_note_mika", "about_group_sheet_sub"}
KEEP_FILES = {
    "app/src/main/java/com/wangzan101/mika/about/ui/LicensesScreen.kt",
    "app/src/main/java/com/wangzan101/mika/about/QrImage.kt",
    "app/src/test/java/com/wangzan101/mika/ui/LicensesTest.kt",
}
WORD = re.compile(r"(?:(?<![A-Za-z0-9_])|(?<=\\[nt]))(?<!wangzan101/)(?<!X-)Mika(?![A-Za-z0-9_]| authors)")

# 名字换了,跟着它变的词尾和冠词也要换
GRAMMAR = {
    "values-tr": [(re.compile(r"(Mika\\?['’])(\w+)"), lambda m: m[1] + m[2].translate(str.maketrans("ıa", "ie")))],
    "values-pt": [
        (re.compile(rf"\b{old} (?=Mika\b)"), f"{new} ")
        for old, new in [("a", "o"), ("A", "O"), ("da", "do"), ("na", "no"), ("à", "ao"), ("À", "Ao"), ("pela", "pelo")]
    ],
    "values-fa": [(re.compile("میکاست"), "گلکسی است"), (re.compile("میکا"), "گلکسی")],
    "values-ar": [(re.compile("ميكا"), NAME)],
}


def resource(text: str, folder: str) -> str:
    """values*/ 里的 <string> 和 <item>。样式里的 <item name=…> 不是文字,不碰。"""

    def one(m: re.Match) -> str:
        if m["name"] in KEEP_STRINGS:
            return m[0]
        body = m["body"]
        for pattern, new in GRAMMAR.get(folder, []):
            body = pattern.sub(new, body)
        return m["head"] + WORD.sub(NAME, body) + m["tail"]

    return re.sub(
        r'(?P<head><(?P<tag>string|item)(?: name="(?P<name>[a-z0-9_]+)"| quantity="\w+")?(?: (?:formatted|translatable)="\w+")*>)'
        r"(?P<body>.*?)(?P<tail></(?P=tag)>)",
        one, text, flags=re.S,
    )


def kotlin(text: str) -> str:
    """只换字符串里的字;注释和代码原样。认 // 和 /* */(可嵌套)、"…"、\"\"\"…\"\"\"、${…}、字符常量。"""
    out, i, n = [], 0, len(text)
    modes = [["code", 0]]  # code 带一个花括号深度;回到 0 以下就是 ${…} 结束
    literal = []

    def flush() -> None:
        out.append(WORD.sub(NAME, "".join(literal)))
        literal.clear()

    while i < n:
        mode = modes[-1]
        if mode[0] == "code":
            if text.startswith("//", i):
                j = text.find("\n", i)
                j = n if j < 0 else j
            elif text.startswith("/*", i):
                depth, j = 1, i + 2
                while depth and j < n:
                    step = {"/*": 1, "*/": -1}.get(text[j:j + 2], 0)
                    depth += step
                    j += 2 if step else 1
            elif text.startswith('"""', i):
                modes.append(["raw"])
                j = i + 3
            elif text[i] == '"':
                modes.append(["string"])
                j = i + 1
            elif char := re.compile(r"'(?:\\u[0-9a-fA-F]{4}|\\.|[^'\\\n])'").match(text, i):
                j = char.end()
            else:
                j = i + 1
                if text[i] == "{":
                    mode[1] += 1
                elif text[i] == "}":
                    mode[1] -= 1
                    if mode[1] < 0:
                        modes.pop()
            out.append(text[i:j])
        elif text.startswith("${", i):
            flush()
            modes.append(["code", 0])
            j = i + 2
            out.append("${")
        elif mode[0] == "string" and text[i] == "\\":
            j = i + 2
            literal.append(text[i:j])
        elif (mode[0] == "string" and text[i] == '"') or (mode[0] == "raw" and text.startswith('"""', i) and text[i + 3:i + 4] != '"'):
            flush()
            j = i + (1 if mode[0] == "string" else 3)
            modes.pop()
            out.append(text[i:j])
        else:
            j = i + 1
            literal.append(text[i])
        i = j
    if len(modes) != 1:
        raise ValueError("字符串没有配对上")
    return "".join(out)


def renamed(path: str, text: str) -> str:
    if path in KEEP_FILES:
        return text
    if "/res/values" in path:
        return resource(text, path.split("/res/")[1].split("/")[0])
    if path.endswith((".kt", ".kts")):
        return kotlin(text)
    return WORD.sub(NAME, text)


def files() -> list[str]:
    where = [
        "app/src/**/*.kt", "core/src/**/*.kt", "app/build.gradle.kts", "app/src/main/res/values*/*.xml",
        "core/src/**/resources/**", "app/src/main/assets/**", "app/src/test/resources/**", "app/src/androidTest/assets/**", "eval/tasks/**",
    ]
    listed = subprocess.run(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", *(f":(glob){w}" for w in where)],
        cwd=ROOT, capture_output=True, check=True,
    ).stdout.decode()
    return [p for p in listed.split("\0") if p and (ROOT / p).is_file()]


def main() -> int:
    check, left = sys.argv[1:] == ["check"], []
    for path in files():
        try:
            old = (ROOT / path).read_bytes().decode("utf-8")
        except UnicodeDecodeError:
            continue  # 图片、字体这些
        new = renamed(path, old)
        if new != old:
            left.append(path)
            if not check:
                (ROOT / path).write_bytes(new.encode("utf-8"))
    print("\n".join(left))
    print(f"{'还有' if check else '换了'} {len(left)} 个文件", file=sys.stderr)
    return 1 if check and left else 0


if __name__ == "__main__":
    sys.exit(main())
