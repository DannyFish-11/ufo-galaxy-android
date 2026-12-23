#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Mika authors
"""从一份几何定义生成 Mika 标志的全部资源。

标志:两块圆角方块,中间的缺口以整圆 U 形收口,下方一道桥把两块连起来,桥下沿两端带小圆角。
改标志只改这里的常量,再跑一遍本脚本,所有地方一起更新:

  app/src/main/res/drawable/mika_launcher_foreground.xml   桌面图标前景(自适应图标,也作主题图标的单色层)
  app/src/main/res/values/colors_launcher.xml              桌面图标底色
  app/src/main/res/drawable/ic_notification.xml            通知栏小图标
  app/src/main/res/drawable-nodpi/mika_launcher_art.png    App 内的 logo(胶囊、侧栏、欢迎页、关于页)
  docs/media/logo.svg / logo.png                           README 用的圆角方块 logo
  companions/mika/scripts/mika_desk/mika-logo.png          电脑端页面的图标

PNG 需要 Pillow;矢量文件不需要。用法:python3 tools/brand/build_icons.py
"""

import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

BACKGROUND = "#131317"
MARK = "#F6F4EF"

# 标志自身的比例(以标志总宽为 1)
BLOCK_W = 0.426      # 单块宽
BLOCK_H = 0.680      # 方块高
RADIUS = 0.102       # 方块圆角
BRIDGE = 0.22        # 桥厚,占方块高
FILLET = 0.05        # 桥下沿两端的圆角,占方块高

# 标志在各处占画布宽度的比例
LAUNCHER_LAYER = 0.41   # 自适应图标 108dp 图层;桌面只露出中间 72dp,相当于占可见区 61.5%
VISIBLE = 0.615         # App 内、README、电脑端:画布就是看得到的区域
NOTIFICATION = 0.75     # 通知图标 24dp 画布


def mark_paths(canvas, width_frac):
    """标志在 canvas×canvas 画布正中的轮廓:每条子路径是一串 ("L", 点) / ("A", 圆心, 半径, 起角, 止角)。
    角度按屏幕坐标(y 向下)计,角度增大是顺时针;所有子路径都顺时针,非零规则下取并集。"""
    w = canvas * width_frac
    bw, bh, r = BLOCK_W * w, BLOCK_H * w, RADIUS * w
    x0, y0 = (canvas - w) / 2, (canvas - bh) / 2
    lx1, rx0, x1, y1 = x0 + bw, x0 + w - bw, x0 + w, y0 + bh
    hg = (rx0 - lx1) / 2
    cx = (lx1 + rx0) / 2
    yb = y1 - r                      # 桥下沿和方块圆角起弯处平齐
    yt = yb - BRIDGE * bh
    f = FILLET * bh
    e = min(r, hg) / 2               # 桥两侧伸进方块一点,避免接缝

    def rounded(ax, ay, bx, by):
        return [("L", (ax + r, ay)), ("L", (bx - r, ay)), ("A", (bx - r, ay + r), r, -90, 0),
                ("L", (bx, by - r)), ("A", (bx - r, by - r), r, 0, 90),
                ("L", (ax + r, by)), ("A", (ax + r, by - r), r, 90, 180),
                ("L", (ax, ay + r)), ("A", (ax + r, ay + r), r, 180, 270)]

    # 桥下沿两端的圆角:同时切于桥下沿和方块的圆角
    reach = math.sqrt(r * r + 2 * r * f)
    rc, lc = (rx0 + r, yb), (lx1 - r, yb)              # 两块靠里的下角圆心
    rf, lf = (rx0 + r - reach, yb + f), (lx1 - r + reach, yb + f)
    ra = math.degrees(math.atan2(rc[1] - rf[1], rc[0] - rf[0]))
    la = math.degrees(math.atan2(lc[1] - lf[1], lc[0] - lf[0]))
    bridge = [("L", (lx1 - e, yt - hg)), ("L", (lx1, yt - hg)),
              ("A", (cx, yt - hg), hg, 180, 0),
              ("L", (rx0 + e, yt - hg)), ("L", (rx0 + e, yb)),
              ("L", _pt(rf, f, ra)), ("A", rf, f, ra, -90),
              ("L", (lf[0], yb)),
              ("A", lf, f, -90, la - 360 if la > 0 else la),
              ("L", (lx1 - e, yb))]
    return [rounded(x0, y0, lx1, y1), rounded(rx0, y0, x1, y1), bridge]


def _pt(c, rad, a):
    return c[0] + rad * math.cos(math.radians(a)), c[1] + rad * math.sin(math.radians(a))


def _n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def path_data(paths):
    """SVG / 安卓矢量图共用的 pathData。"""
    out = []
    for sub in paths:
        first = True
        for seg in sub:
            if seg[0] == "L":
                out.append(("M" if first else "L") + f"{_n(seg[1][0])},{_n(seg[1][1])}")
            else:
                _, c, rad, a0, a1 = seg
                if first:
                    x, y = _pt(c, rad, a0)
                    out.append(f"M{_n(x)},{_n(y)}")
                x, y = _pt(c, rad, a1)
                out.append(f"A{_n(rad)},{_n(rad)} 0 0,{1 if a1 > a0 else 0} {_n(x)},{_n(y)}")
            first = False
        out.append("Z")
    return "".join(out)


def polygons(paths, scale=1.0, steps=24):
    """光栅化用:把弧按小段取点。"""
    polys = []
    for sub in paths:
        pts = []
        for seg in sub:
            if seg[0] == "L":
                pts.append(seg[1])
            else:
                _, c, rad, a0, a1 = seg
                for i in range(steps + 1):
                    pts.append(_pt(c, rad, a0 + (a1 - a0) * i / steps))
        polys.append([(x * scale, y * scale) for x, y in pts])
    return polys


def vector_xml(comment, size_dp, viewport, data, color):
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<!-- {comment}由 tools/brand/build_icons.py 生成,不要手改 -->\n'
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{size_dp}dp"\n    android:height="{size_dp}dp"\n'
            f'    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n'
            f'    <path\n        android:fillColor="{color}"\n        android:pathData="{data}" />\n</vector>\n')


def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5))


def raster(px, width_frac, rounded_corner=None, ss=4):
    from PIL import Image, ImageDraw
    n = px * ss
    mask = Image.new("L", (n, n), 0)
    d = ImageDraw.Draw(mask)
    for poly in polygons(mark_paths(px, width_frac), scale=ss):
        d.polygon(poly, fill=255)
    im = Image.new("RGBA", (n, n), rgb(BACKGROUND) + (255,))
    im.paste(Image.new("RGBA", (n, n), rgb(MARK) + (255,)), (0, 0), mask)
    if rounded_corner is not None:
        shape = Image.new("L", (n, n), 0)
        ImageDraw.Draw(shape).rounded_rectangle((0, 0, n - 1, n - 1), rounded_corner * n, fill=255)
        im.putalpha(shape)
    im = im.resize((px, px), Image.LANCZOS)
    return im if rounded_corner is not None else im.convert("RGB")


def write(rel, text):
    p = ROOT / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    print("wrote", rel)


def main():
    write("app/src/main/res/drawable/mika_launcher_foreground.xml",
          vector_xml("桌面图标前景(108dp 自适应图层),也作安卓 13+ 主题图标的单色层。", 108, 108,
                     path_data(mark_paths(108, LAUNCHER_LAYER)), MARK.replace("#", "#FF")))
    write("app/src/main/res/values/colors_launcher.xml",
          '<?xml version="1.0" encoding="utf-8"?>\n<!-- 桌面图标底色;由 tools/brand/build_icons.py 生成 -->\n'
          f'<resources>\n    <color name="mika_launcher_background">{BACKGROUND}</color>\n</resources>\n')
    write("app/src/main/res/drawable/ic_notification.xml",
          vector_xml("通知小图标:Mika 标志;状态栏只显示形状,颜色由系统决定。", 24, 24,
                     path_data(mark_paths(24, NOTIFICATION)), "#FFFFFFFF"))
    corner = 0.225
    write("docs/media/logo.svg",
          '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">\n'
          f'  <rect width="512" height="512" rx="{_n(512 * corner)}" fill="{BACKGROUND}"/>\n'
          f'  <path fill="{MARK}" d="{path_data(mark_paths(512, VISIBLE))}"/>\n</svg>\n')
    try:
        import PIL  # noqa: F401
    except ImportError:
        print("没装 Pillow,跳过 PNG")
        return
    for rel, im in [("app/src/main/res/drawable-nodpi/mika_launcher_art.png", raster(512, VISIBLE)),
                    ("docs/media/logo.png", raster(512, VISIBLE, rounded_corner=corner)),
                    ("companions/mika/scripts/mika_desk/mika-logo.png", raster(108, VISIBLE))]:
        im.save(ROOT / rel, optimize=True)
        print("wrote", rel)


if __name__ == "__main__":
    main()
