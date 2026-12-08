#!/usr/bin/env python3
"""把 art/ui/ 里的界面插画放进各应用：应用图标、电视横幅、页面插画、桌面壁纸。

  python3 tools/place_ui_art.py

图标和横幅用插画主体 + 底色 + 应用名合成；改了配色或名字重新运行即可。
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
UI = ROOT / "art/ui"
FONT = "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc"

# 模块 → (应用名, 图标主体, 渐变起止色, 文字颜色)
APPS = {
    "launcher": ("简桌面", "app_launcher", ("#5B8CFF", "#2B3FBF"), "#FFFFFF"),
    "quiz": ("每日一练", "app_quiz", ("#34D1B0", "#11806F"), "#FFFFFF"),
    "manager": ("电视管家", "app_manager", ("#46587E", "#1B2333"), "#FFFFFF"),
    "enlighten": ("启蒙乐园", "app_enlighten", ("#FFE08A", "#FFA54A"), "#5A3210"),
}

# 页面插画放在哪个模块（core 里的给所有应用共用）
HEROES = {
    "manager": ["hero_manager", "hero_device", "hero_member", "hero_remote", "hero_update", "hero_about"],
    "quiz": ["quiz_owl", "quiz_done", "quiz_think", "hero_quiz_settings", "hero_mistakes",
             "move_reach", "move_neck", "move_twist", "move_march", "move_far", "move_blink", "move_clap", "move_squat"],
    "launcher": ["hero_launcher_settings", "hero_setup"],
    "core": ["hero_lock"],
    "enlighten": [f"badge_{b}" for b in ("star10", "star30", "star60", "star100", "star200", "lesson1", "lesson10", "lesson30",
                                         "lesson60", "course1", "course5", "streak3", "streak7", "streak14", "quiz50", "quiz200")],
}
WALLS = ["wall_night", "wall_ocean", "wall_aurora", "wall_forest"]
HERO_PX = 384  # 页面上最大显示约 200dp，xhdpi 下 384 像素够用


def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5))


def gradient(w, h, a, b, horizontal=False):
    a, b = rgb(a), rgb(b)
    g = Image.new("RGB", (w, h))
    px = g.load()
    for y in range(h):
        for x in range(w):
            t = (x / (w - 1) * 0.7 + y / (h - 1) * 0.3) if horizontal else (y / (h - 1) * 0.75 + x / (w - 1) * 0.25)
            px[x, y] = tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return g


def rounded(im, r):
    m = Image.new("L", im.size, 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, im.width - 1, im.height - 1), r, fill=255)
    out = Image.new("RGBA", im.size, (0, 0, 0, 0))
    out.paste(im, (0, 0), m)
    return out


def icon(module, obj, colors):
    s = 192  # xxxhdpi 下 48dp
    tile = gradient(s, s, *colors).convert("RGBA")
    o = Image.open(UI / f"{obj}.webp").convert("RGBA").resize((int(s * .86),) * 2, Image.LANCZOS)
    tile.alpha_composite(o, ((s - o.width) // 2, (s - o.height) // 2))
    d = ROOT / module / "src/main/res/drawable-xxxhdpi"
    d.mkdir(parents=True, exist_ok=True)
    rounded(tile, 40).save(d / "ic_launcher.png", optimize=True)


def banner(module, name, obj, colors, fg):
    w, h = 640, 360  # xhdpi 下 320x180dp
    b = gradient(w, h, *colors, horizontal=True).convert("RGBA")
    o = Image.open(UI / f"{obj}.webp").convert("RGBA").resize((300, 300), Image.LANCZOS)
    b.alpha_composite(o, (w - o.width - 24, (h - o.height) // 2))
    d = ImageDraw.Draw(b)
    size = 76 if len(name) <= 3 else 64
    f = ImageFont.truetype(FONT, size)
    tw = d.textlength(name, font=f)
    x, y = 44, (h - size) // 2 - 6
    if tw > w - 300 - 60:  # 名字太长就缩小
        f = ImageFont.truetype(FONT, int(size * (w - 360) / tw))
    d.text((x, y), name, font=f, fill=fg, stroke_width=2, stroke_fill=fg)
    dd = ROOT / module / "src/main/res/drawable-xhdpi"
    dd.mkdir(parents=True, exist_ok=True)
    b.convert("RGB").save(dd / "banner.png", optimize=True)


def main():
    for module, (name, obj, colors, fg) in APPS.items():
        for old in ("ic_launcher.xml", "banner.xml"):
            p = ROOT / module / "src/main/res/drawable" / old
            if p.exists():
                p.unlink()
        icon(module, obj, colors)
        banner(module, name, obj, colors, fg)
    total = 0
    for module, names in HEROES.items():
        d = ROOT / module / "src/main/res/drawable-nodpi"
        d.mkdir(parents=True, exist_ok=True)
        for n in names:
            p = d / f"{n}.webp"
            Image.open(UI / f"{n}.webp").convert("RGBA").resize((HERO_PX,) * 2, Image.LANCZOS).save(p, "WEBP", quality=86, method=6)
            total += p.stat().st_size
    d = ROOT / "launcher/src/main/res/drawable-nodpi"
    for n in WALLS:
        p = d / f"{n}.webp"
        Image.open(UI / f"{n}.webp").convert("RGB").save(p, "WEBP", quality=78, method=6)
        total += p.stat().st_size
    print(f"图标、横幅已更新；页面插画和壁纸共 {total // 1024} KB")


if __name__ == "__main__":
    main()
