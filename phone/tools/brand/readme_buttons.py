#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Mika authors
"""生成 README 里的按钮图,每种语言一对亮/暗主题 SVG,放在 docs/media/readme/:

  download.<语言>.<light|dark>.svg    顶部「下载安卓版」大按钮(主按钮,实心)
  star.<语言>.<light|dark>.svg        下载按钮旁边的 Star 按钮(次按钮,描边)
  star-card.<语言>.<light|dark>.svg   Star History 上方的「点个 Star」卡片

light 给 GitHub 亮色主题,dark 给暗色主题。颜色取自标志(build_icons.py 的 BACKGROUND / MARK),
下载用安卓绿,Star 用金色。README 里这样用:
  <picture><source media="(prefers-color-scheme: dark)" srcset="….dark.svg" /><img src="….light.svg" /></picture>
GitHub 没有「点一下就 star」的链接,Star 按钮和卡片都链到仓库首页,文案也说明去页面顶部点 Star。
文件名里的语言段让 ReadmeTranslationsTest 把各语言的同一种按钮当成同一张图。
加语言或改文案只改下面几张表,再跑一遍:python3 tools/brand/readme_buttons.py
"""

from __future__ import annotations

import math
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs" / "media" / "readme"

INK = "#131317"
CREAM = "#F6F4EF"
ANDROID_GREEN = "#3DDC84"
GOLD_TOP, GOLD_BOTTOM = "#FFD46B", "#F2A626"

FONT = ("-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Hiragino Sans GB','Microsoft YaHei',"
        "'Noto Sans CJK SC','Noto Sans',Tahoma,Helvetica,Arial,sans-serif")

RTL = {"ar", "fa", "ug"}

# 下载按钮:语言 -> (上面的小字, 大字);大字后面统一跟一个弱化的 APK
DOWNLOAD = {
    "en": ("DOWNLOAD FOR", "Android"),
    "zh-CN": ("免费下载", "安卓版"),
    "zh-Hant": ("免費下載", "Android 版"),
    "ja": ("無料ダウンロード", "Android 版"),
    "ko": ("무료 다운로드", "Android용"),
    "es": ("DESCARGAR PARA", "Android"),
    "pt": ("BAIXAR PARA", "Android"),
    "tr": ("ÜCRETSİZ İNDİR", "Android"),
    "vi": ("TẢI VỀ CHO", "Android"),
    "ru": ("СКАЧАТЬ ДЛЯ", "Android"),
    "id": ("UNDUH UNTUK", "Android"),
    "ar": ("تنزيل مجاني", "Android"),
    "fa": ("دانلود رایگان", "Android"),
    "ug": ("ھەقسىز چۈشۈرۈش", "Android"),
    "ug-Latn": ("HEQSIZ CHÜSHÜRÜSH", "Android"),
}

# Star 按钮上面的小字;大字统一是 Star(GitHub 按钮上就是这个词)
STAR = {
    "en": "ENJOY IT?",
    "zh-CN": "觉得好用",
    "zh-Hant": "覺得好用",
    "ja": "気に入ったら",
    "ko": "마음에 들면",
    "es": "¿TE GUSTA?",
    "pt": "GOSTOU?",
    "tr": "BEĞENDİN Mİ?",
    "vi": "THẤY HAY?",
    "ru": "НРАВИТСЯ?",
    "id": "SUKA?",
    "ar": "أعجبك؟",
    "fa": "خوشت آمد؟",
    "ug": "ياقتىمۇ؟",
    "ug-Latn": "YAQTIMU?",
}

# Star 卡片:语言 -> (标题, 说明)
CARD = {
    "en": ("If Mika saves you time, give it a star",
           "Tap ★ Star at the top of the repo page so more people can find it"),
    "zh-CN": ("如果 Mika 帮你省了时间，点个 Star 吧", "点仓库页顶部的 ★ Star，让更多人找到它"),
    "zh-Hant": ("如果 Mika 幫你省了時間，點個 Star 吧", "點儲存庫頁面頂端的 ★ Star，讓更多人找到它"),
    "ja": ("Mika が役に立ったら、Star をお願いします", "リポジトリ上部の ★ Star を押すと、もっと多くの人に届きます"),
    "ko": ("Mika가 시간을 아껴 줬다면 Star를 눌러 주세요", "저장소 페이지 위쪽의 ★ Star를 누르면 더 많은 사람이 찾을 수 있어요"),
    "es": ("Si Mika te ahorra tiempo, dale una estrella",
           "Pulsa ★ Star arriba en la página del repositorio para que más gente lo encuentre"),
    "pt": ("Se o Mika economiza seu tempo, dê uma estrela",
           "Toque em ★ Star no topo da página do repositório para mais gente encontrá-lo"),
    "tr": ("Mika sana zaman kazandırıyorsa bir yıldız ver", "Depo sayfasının üstündeki ★ Star'a dokun, daha çok kişi bulsun"),
    "vi": ("Nếu Mika giúp bạn tiết kiệm thời gian, hãy cho một sao",
           "Bấm ★ Star ở đầu trang kho mã để nhiều người biết đến hơn"),
    "ru": ("Если Mika экономит вам время, поставьте звезду",
           "Нажмите ★ Star вверху страницы репозитория — так его найдёт больше людей"),
    "id": ("Jika Mika menghemat waktu Anda, beri bintang",
           "Ketuk ★ Star di bagian atas halaman repositori agar lebih banyak orang menemukannya"),
    "ar": ("إن وفّر عليك Mika وقتًا، فامنحه نجمة", "اضغط ★ Star أعلى صفحة المستودع ليكتشفه مزيد من الناس"),
    "fa": ("اگر Mika به کارتان آمد، به آن ستاره بدهید",
           "روی ★ Star بالای صفحهٔ مخزن بزنید تا افراد بیشتری پیدایش کنند"),
    "ug": ("مۇكا ۋاقتىڭىزنى تېجىگەن بولسا، بىر Star بېرىڭ",
           "ئامبار بېتىنىڭ ئۈستىدىكى ★ Star نى چېكىڭ، تېخىمۇ كۆپ كىشى ئۇنى تاپالىسۇن"),
    "ug-Latn": ("Muka waqtingizni tëjigen bolsa, bir Star bëring",
                "Ambar bëtining üstidiki ★ Star ni chëking, tëximu köp kishi uni tapalisun"),
}


def esc(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace("'", "&#39;")


def text_width(text: str, size: float, bold: bool = False, spacing: float = 0) -> float:
    """粗估文字宽度(没有字体可量):全角字 1em,大写 0.68em,其余 0.55em,粗体再宽一点。"""
    em = 0.0
    for ch in text:
        if unicodedata.east_asian_width(ch) in ("W", "F"):
            em += 1.0
        elif ch == " ":
            em += 0.28
        elif ch.isupper():
            em += 0.68
        else:
            em += 0.55
    return em * size * (1.06 if bold else 1) + spacing * len(text)


def spacing_for(lang: str) -> float:
    """小字的字距:拉丁、西里尔大写拉开;中日韩稍拉;阿拉伯、波斯文拉开会断开连写,不拉。"""
    return 0 if lang in RTL else 1 if lang in ("zh-CN", "zh-Hant", "ja", "ko") else 1.6


def bidi(lang: str) -> str:
    """阿拉伯、波斯文按从右到左排,文字左缘仍在给定的 x 上。"""
    return ' direction="rtl" text-anchor="end"' if lang in RTL else ""


def star_path(cx: float, cy: float, outer: float, inner: float | None = None) -> str:
    inner = inner or outer * 0.48
    points = []
    for i in range(10):
        a = -math.pi / 2 + i * math.pi / 5
        r = outer if i % 2 == 0 else inner
        points.append(f"{cx + r * math.cos(a):.2f},{cy + r * math.sin(a):.2f}")
    return "M" + " L".join(points) + " Z"


def gold_star(cx: float, cy: float, outer: float, round_by: float) -> str:
    """金色渐变五角星,同色描边把角磨圆。"""
    return (f'<path d="{star_path(cx, cy, outer)}" fill="url(#gold)" stroke="url(#gold)" '
            f'stroke-width="{round_by}" stroke-linejoin="round"/>')


GOLD_DEFS = (f'<linearGradient id="gold" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{GOLD_TOP}"/>'
             f'<stop offset="1" stop-color="{GOLD_BOTTOM}"/></linearGradient>')


def arrow_out(cx: float, cy: float, color: str, s: float = 5) -> str:
    """↗:去页面顶部点 Star。"""
    return (f'<path fill="none" stroke="{color}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" '
            f'd="M{cx - s},{cy + s} L{cx + s},{cy - s} M{cx - s + 3},{cy - s} H{cx + s} V{cy + s - 3}"/>')


def shadow_filter(color: str, opacity: str, dy: str, blur: str) -> str:
    return (f'<filter id="shadow" x="-10%" y="-20%" width="120%" height="160%"><feDropShadow dx="0" dy="{dy}" '
            f'stdDeviation="{blur}" flood-color="{color}" flood-opacity="{opacity}"/></filter>')


# ---------- 下载按钮 ----------

DOWNLOAD_THEMES = {
    "light": dict(top="#26262C", bottom="#0E0E11", edge="rgba(255,255,255,.14)", sheen=".10",
                  text=CREAM, sub_opacity=".62", chip=ANDROID_GREEN, robot="#0E0E11",
                  arrow_bg="rgba(255,255,255,.08)", arrow=CREAM, shadow=("#000", ".28", "6", "7")),
    "dark": dict(top="#FFFFFF", bottom="#E9E5DC", edge="rgba(255,255,255,.9)", sheen="0",
                 text=INK, sub_opacity=".55", chip=INK, robot=ANDROID_GREEN,
                 arrow_bg="rgba(19,19,23,.07)", arrow=INK, shadow=(ANDROID_GREEN, ".30", "0", "9")),
}


def robot(cx: float, cy: float, color: str, eye: str) -> str:
    """简笔安卓机器人头:半圆脑袋、两根天线、两只眼。"""
    r = 15
    return (f'<path fill="{color}" d="M{cx - r},{cy + 6} a{r},{r} 0 0 1 {2 * r},0 z"/>'
            f'<path stroke="{color}" stroke-width="2.4" stroke-linecap="round" '
            f'd="M{cx - 8},{cy - 10} l-4,-6 M{cx + 8},{cy - 10} l4,-6"/>'
            f'<circle cx="{cx - 6}" cy="{cy - 1}" r="2" fill="{eye}"/>'
            f'<circle cx="{cx + 6}" cy="{cy - 1}" r="2" fill="{eye}"/>')


def download_button(lang: str, theme: str) -> str:
    t = DOWNLOAD_THEMES[theme]
    small, big = DOWNLOAD[lang]
    width, height = 400, 120                 # 画布,给阴影留边
    x, y, w, h = 16, 10, 368, 88             # 按钮本体
    cy = y + h / 2
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(small)} {esc(big)} APK</title>
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t['top']}"/><stop offset="1" stop-color="{t['bottom']}"/></linearGradient>
    <linearGradient id="sheen" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#fff" stop-opacity="0"/><stop offset=".5" stop-color="#fff" stop-opacity="{t['sheen']}"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></linearGradient>
    {shadow_filter(*t['shadow'])}
  </defs>
  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="22" fill="url(#bg)" filter="url(#shadow)"/>
  <rect x="{x}" y="{y}" width="{w}" height="{h / 2}" rx="22" fill="url(#sheen)"/>
  <rect x="{x + .5}" y="{y + .5}" width="{w - 1}" height="{h - 1}" rx="21.5" fill="none" stroke="{t['edge']}"/>
  <circle cx="{x + 50}" cy="{cy}" r="28" fill="{t['chip']}"/>
  {robot(x + 50, cy + 3, t['robot'], t['chip'])}
  <text x="{x + 96}" y="{cy - 9}" font-family="{FONT}" font-size="12.5" font-weight="600" letter-spacing="{spacing_for(lang)}" fill="{t['text']}" fill-opacity="{t['sub_opacity']}">{esc(small)}</text>
  <text x="{x + 95}" y="{cy + 22}" font-family="{FONT}" font-size="{32 if big == 'Android' else 30}" font-weight="700" letter-spacing="-.4" fill="{t['text']}">{esc(big)}<tspan dx="10" font-size="15" font-weight="600" fill-opacity=".55" letter-spacing=".8">APK</tspan></text>
  <circle cx="{x + w - 44}" cy="{cy}" r="22" fill="{t['arrow_bg']}"/>
  <path fill="none" stroke="{t['arrow']}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" d="M{x + w - 44},{cy - 10} v17 M{x + w - 51},{cy + 1} l7,7 l7,-7 M{x + w - 53},{cy + 12} h18"/>
</svg>
"""


# ---------- Star 按钮 ----------

STAR_THEMES = {
    "light": dict(fill="#FFFFFF", edge="#D1D9E0", text=INK, sub_opacity=".55", chip="#FFF4D6",
                  arrow=INK, shadow=("#000", ".10", "4", "6")),
    "dark": dict(fill="#151B23", edge="#3D444D", text=CREAM, sub_opacity=".6", chip="rgba(255,212,107,.14)",
                 arrow=CREAM, shadow=("#000", "0", "0", "0")),
}


def star_button(lang: str, theme: str) -> str:
    """和下载按钮一样高的描边次按钮;宽度随小字长短变,README 里按高度缩放。"""
    t = STAR_THEMES[theme]
    small = STAR[lang]
    sp = spacing_for(lang)
    x, y, h = 8, 10, 88
    w = max(216, round(92 + max(text_width(small, 12.5, True, sp), text_width("Star", 32, True)) + 56))
    width, height = w + 2 * x, 120
    cy = y + h / 2
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(small)} Star</title>
  <defs>{GOLD_DEFS}{shadow_filter(*t['shadow'])}</defs>
  <rect x="{x + .75}" y="{y + .75}" width="{w - 1.5}" height="{h - 1.5}" rx="21.5" fill="{t['fill']}" stroke="{t['edge']}" stroke-width="1.5" filter="url(#shadow)"/>
  <circle cx="{x + 48}" cy="{cy}" r="28" fill="{t['chip']}"/>
  {gold_star(x + 48, cy + 1.5, 16, 3)}
  <text x="{x + 92}" y="{cy - 9}" font-family="{FONT}" font-size="12.5" font-weight="600" letter-spacing="{sp}" fill="{t['text']}" fill-opacity="{t['sub_opacity']}"{bidi(lang)}>{esc(small)}</text>
  <text x="{x + 91}" y="{cy + 22}" font-family="{FONT}" font-size="32" font-weight="700" letter-spacing="-.4" fill="{t['text']}">Star</text>
  {arrow_out(x + w - 30, cy - 20, t['arrow'])}
</svg>
"""


# ---------- Star 卡片 ----------

CARD_THEMES = {
    "light": dict(top="#FFFBF0", bottom="#FBF3DF", edge="#F0E3BF", text=INK, sub="#57534A",
                  pill=INK, pill_text=CREAM, glow=".18"),
    "dark": dict(top="#1A1F27", bottom="#141920", edge="#3A3424", text=CREAM, sub="#B9B4A8",
                 pill=CREAM, pill_text=INK, glow=".22"),
}


def split_two(text: str) -> list[str]:
    """把说明拆成差不多长的两行:中间附近有逗号、顿号就在那断,否则在离中间最近的空格断,都没有就从中间断。"""
    middle = len(text) / 2
    marks = [i + 1 for i, ch in enumerate(text) if ch in "，、," and abs(i - middle) < len(text) * .3]
    spaces = [i for i, ch in enumerate(text) if ch == " "]
    cut = min(marks or spaces or [round(middle)], key=lambda i: abs(i - middle))
    return [text[:cut].strip(), text[cut:].strip()]


def star_card(lang: str, theme: str) -> str:
    t = CARD_THEMES[theme]
    title, sub = CARD[lang]
    width, height = 760, 144
    x, y, w, h = 10, 10, 740, 124
    cy = y + h / 2
    left = x + 136
    right = x + w - 150 - 18                     # 阿拉伯、波斯文右对齐到这里,靠着胶囊
    room = (w - 136 - 150 - 18) * .9    # 文字从星星右边到胶囊左边;宽度是估的,留一成余量
    title_size = 22.0
    while text_width(title, title_size, True) > room and title_size > 17:
        title_size -= .5
    anchor = f'x="{right}" direction="rtl"' if lang in RTL else f'x="{left}"'
    lines = [sub] if text_width(sub, 14.5) <= room else split_two(sub)
    top = cy - 4 - 10 * (len(lines) - 1)
    rows = "".join(
        f'<text {anchor} y="{top + 27 + i * 20}" font-family="{FONT}" font-size="14.5" fill="{t["sub"]}">{esc(line)}</text>'
        for i, line in enumerate(lines))
    sparkles = "".join(
        f'<path d="{star_path(px, py, s, s * .4)}" fill="{GOLD_TOP}" fill-opacity="{o}"/>'
        for px, py, s, o in [(x + 104, y + 26, 5, .9), (x + 34, y + 96, 4, .6), (x + 112, y + 92, 3, .5)])
    pill_x = x + w - 150
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(title)}</title>
  <defs>{GOLD_DEFS}
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t['top']}"/><stop offset="1" stop-color="{t['bottom']}"/></linearGradient>
    <radialGradient id="glow" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="{GOLD_BOTTOM}" stop-opacity="{t['glow']}"/><stop offset="1" stop-color="{GOLD_BOTTOM}" stop-opacity="0"/></radialGradient>
    <clipPath id="clip"><rect x="{x}" y="{y}" width="{w}" height="{h}" rx="24"/></clipPath>
  </defs>
  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="24" fill="url(#bg)"/>
  <g clip-path="url(#clip)"><circle cx="{x + 72}" cy="{cy}" r="90" fill="url(#glow)"/></g>
  <rect x="{x + .5}" y="{y + .5}" width="{w - 1}" height="{h - 1}" rx="23.5" fill="none" stroke="{t['edge']}"/>
  {gold_star(x + 72, cy + 3, 30, 6)}
  {sparkles}
  <text {anchor} y="{top}" font-family="{FONT}" font-size="{title_size}" font-weight="700" letter-spacing="-.2" fill="{t['text']}">{esc(title)}</text>
  {rows}
  <rect x="{pill_x}" y="{cy - 22}" width="124" height="44" rx="22" fill="{t['pill']}"/>
  <path d="{star_path(pill_x + 28, cy, 9)}" fill="url(#gold)" stroke="url(#gold)" stroke-width="2" stroke-linejoin="round"/>
  <text x="{pill_x + 44}" y="{cy + 6.5}" font-family="{FONT}" font-size="17" font-weight="700" fill="{t['pill_text']}">Star</text>
  {arrow_out(pill_x + 102, cy, t['pill_text'])}
</svg>
"""


def main() -> None:
    kinds = {"download": download_button, "star": star_button, "star-card": star_card}
    for lang in DOWNLOAD:
        for theme in ("light", "dark"):
            for kind, draw in kinds.items():
                path = OUT / f"{kind}.{lang}.{theme}.svg"
                path.write_text(draw(lang, theme), encoding="utf-8")
                print(path.relative_to(ROOT))


if __name__ == "__main__":
    main()
