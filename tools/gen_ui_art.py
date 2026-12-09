#!/usr/bin/env python3
"""生成界面插画：应用图标、电视横幅、各页面左侧插画、每日一练插画、桌面壁纸。

生成的原图存在 art/ui/（透明背景的 webp），再用 tools/place_ui_art.py 放进各应用的资源目录。

  python3 tools/gen_ui_art.py               # 生成还没有的
  python3 tools/gen_ui_art.py --only owl    # 只生成这几张
  python3 tools/gen_ui_art.py --force --only owl

需要环境变量 OPENAI_API_KEY（云端会话里由网络代理代填，设成任意值即可）。
"""
import argparse
import base64
import io
import json
import os
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "art/ui"
MODEL = os.environ.get("IMAGE_MODEL", "gpt-image-2.6-flare")

# 物件：透明背景，放在深色界面上
OBJECT = ("Glossy 3D clay-style render, soft rounded friendly shapes, cheerful saturated colors, "
          "soft studio lighting, a single isolated object group centered with generous margin, "
          "fully transparent background, no glow, no halo, no backdrop, no ground shadow, "
          "no text, no letters, no numbers, no watermark.")
# 壁纸：深色调，界面文字放在上面也看得清
WALL = ("Wide calm illustrated landscape for a TV home screen wallpaper, soft painterly digital art, "
        "deep dark tones with gentle low-contrast highlights so white text on top stays readable, "
        "the upper-left area is quiet and empty, no people, no text, no letters, no watermark.")

ART = {
    # 应用图标 / 横幅用的主体
    "app_launcher": "A cozy little house whose front is a smiling TV screen, with a tiny chimney and a heart on the door",
    "app_quiz": "A cute smiling notebook with a big green check mark and a yellow pencil leaning on it",
    "app_manager": "A friendly smiling orange retro TV set with antennas, a blue shield in front-left and a grey gear in front-right",
    "app_enlighten": "An open picture book with a small rainbow, a star and a building block popping out of the pages",
    # 电视管家各页面
    "hero_manager": "A friendly smiling orange retro TV set with antennas, a blue shield in front-left and a grey gear in front-right",
    "hero_device": "A smiling TV set being checked with a big magnifying glass, a small green check badge",
    "hero_member": "A shiny golden crown sitting on a soft purple velvet cushion with a few small sparkling stars",
    "hero_remote": "A smartphone and a small TV set connected by a dotted line with a red heart in the middle",
    "hero_update": "A small TV set with a circular green refresh arrow around it and a little rocket taking off",
    "hero_about": "A big round speech bubble with a question mark next to a red and white life ring",
    # 每日一练
    "quiz_owl": "A cute round owl wearing a small graduation cap, holding a yellow pencil, waving happily",
    "quiz_done": "A golden trophy cup with three stars above it and colorful confetti around",
    "quiz_think": "A cute round owl wearing a small graduation cap, thinking with one wing on its chin, a small light bulb above",
    "hero_quiz_settings": "A clipboard with checklist and three colorful slider knobs, with a yellow pencil",
    "hero_mistakes": "An open notebook with a red pen and a few colorful sticky bookmark tabs",
    # 动一动（每日一练）：猫头鹰带着做伸展
    "move_reach": "The cute round brown owl mascot with big eyes and a small graduation cap stretching both wings high up toward a few little stars above, standing on tiptoe",
    "move_neck": "The cute round brown owl mascot with big eyes and a small graduation cap slowly tilting its head to one side with eyes closed and a calm smile, small curved motion arrows around the head",
    "move_twist": "The cute round brown owl mascot with big eyes and a small graduation cap twisting its body to the side with wings on its hips, small curved motion arrows around the waist",
    "move_march": "The cute round brown owl mascot with big eyes and a small graduation cap marching in place happily, lifting one foot high, swinging its wings",
    "move_far": "The cute round brown owl mascot with big eyes and a small graduation cap standing by an open window looking far away at green trees and hills, one wing shading its eyes",
    "move_blink": "The cute round brown owl mascot with big eyes and a small graduation cap blinking its big eyes gently, a few small sparkles around the eyes",
    "move_clap": "The cute round brown owl mascot with big eyes and a small graduation cap clapping its wings above its head happily, small sparkle marks around the wings",
    "move_squat": "The cute round brown owl mascot with big eyes and a small graduation cap doing a little squat with wings stretched forward for balance",
    # 启蒙乐园的奖章
    "badge_star10": "A round shiny 3D clay medal badge with a gold rim, a blue center and two short ribbons below, featuring one small shiny yellow star",
    "badge_star30": "A round shiny 3D clay medal badge with a gold rim, a purple center and two short ribbons below, featuring three shiny stars in a little cluster",
    "badge_star60": "A round shiny 3D clay medal badge with a gold rim, a teal center and two short ribbons below, featuring a night sky full of tiny stars and a crescent moon",
    "badge_star100": "A round shiny 3D clay medal badge with a gold rim, a orange center and two short ribbons below, featuring a big golden star wearing a tiny crown",
    "badge_star200": "A round shiny 3D clay medal badge with a gold rim, a red center and two short ribbons below, featuring a cute little rocket flying past a spiral galaxy",
    "badge_lesson1": "A round shiny 3D clay medal badge with a gold rim, a green center and two short ribbons below, featuring an open book with a small green sprout growing from it",
    "badge_lesson10": "A round shiny 3D clay medal badge with a gold rim, a pink center and two short ribbons below, featuring a stack of three colorful books with a heart",
    "badge_lesson30": "A round shiny 3D clay medal badge with a gold rim, a indigo center and two short ribbons below, featuring a graduation cap on top of a book",
    "badge_lesson60": "A round shiny 3D clay medal badge with a gold rim, a blue center and two short ribbons below, featuring a glowing light bulb with a smiling face",
    "badge_course1": "A round shiny 3D clay medal badge with a gold rim, a purple center and two short ribbons below, featuring a little flag on top of a green hill",
    "badge_course5": "A round shiny 3D clay medal badge with a gold rim, a teal center and two short ribbons below, featuring a small golden trophy cup with the number-free laurel wreath",
    "badge_streak3": "A round shiny 3D clay medal badge with a gold rim, a orange center and two short ribbons below, featuring three little footprints walking forward",
    "badge_streak7": "A round shiny 3D clay medal badge with a gold rim, a red center and two short ribbons below, featuring a calendar page with seven green check marks",
    "badge_streak14": "A round shiny 3D clay medal badge with a gold rim, a green center and two short ribbons below, featuring a strong little sapling tree with a sun above",
    "badge_quiz50": "A round shiny 3D clay medal badge with a gold rim, a pink center and two short ribbons below, featuring a yellow pencil and a green check mark",
    "badge_quiz200": "A round shiny 3D clay medal badge with a gold rim, a indigo center and two short ribbons below, featuring a wise owl wearing a graduation cap holding a pencil",
    # 桌面
    "hero_launcher_settings": "A paint palette with colorful paint blobs, a brush and a small round clock",
    "hero_setup": "A small rocket taking off next to a checklist clipboard with green check marks",
    "hero_lock": "A shiny golden padlock with a small key and a heart-shaped keyhole",
    "wall_night": "Rolling hills under a deep blue starry night sky with a crescent moon and a few soft clouds",
    "wall_ocean": "A quiet sea at dusk in deep teal and navy, a small lighthouse on a distant rocky island",
    "wall_aurora": "Snowy mountains and a pine forest under soft green and violet aurora in a dark sky",
    "wall_forest": "A misty dark green forest valley at twilight with fireflies and a winding river",
}


def generate(prompt: str, wall: bool) -> bytes:
    req = {"model": MODEL, "prompt": prompt, "quality": "high" if wall else "medium", "n": 1,
           "size": "1536x1024" if wall else "1024x1024", "output_format": "png"}
    if not wall:
        req["background"] = "transparent"
    r = urllib.request.Request("https://api.openai.com/v1/images/generations", data=json.dumps(req).encode(), headers={
        "Content-Type": "application/json", "Authorization": "Bearer " + os.environ.get("OPENAI_API_KEY", "proxy-injected")})
    with urllib.request.urlopen(r, timeout=300) as resp:
        return base64.b64decode(json.load(resp)["data"][0]["b64_json"])


def save(name: str, png: bytes):
    from PIL import Image
    im = Image.open(io.BytesIO(png))
    if name.startswith("wall_"):
        # 1536x1024 裁成 16:9
        im = im.convert("RGB")
        w, h = im.size
        nh = w * 9 // 16
        im = im.crop((0, (h - nh) // 2, w, (h - nh) // 2 + nh)).resize((1280, 720), Image.LANCZOS)
        im.save(OUT / f"{name}.webp", "WEBP", quality=82, method=6)
    else:
        im = im.convert("RGBA")
        bbox = im.getchannel("A").point(lambda a: 255 if a > 24 else 0).getbbox()
        if bbox:  # 裁掉四周透明边，再留一点边距，放大到 512
            im = im.crop(bbox)
            side = int(max(im.size) * 1.08)
            sq = Image.new("RGBA", (side, side), (0, 0, 0, 0))
            sq.paste(im, ((side - im.width) // 2, (side - im.height) // 2))
            im = sq
        im.resize((512, 512), Image.LANCZOS).save(OUT / f"{name}.webp", "WEBP", quality=88, method=6)


def make(name: str) -> str:
    wall = name.startswith("wall_")
    prompt = f"{ART[name]}. {WALL if wall else OBJECT}"
    for _ in range(3):
        try:
            save(name, generate(prompt, wall))
            return f"✓ {name}"
        except urllib.error.HTTPError as e:
            msg = e.read().decode(errors="replace")[:300]
            if e.code < 500 and e.code != 429:
                return f"✗ {name}：{e.code} {msg}"
            time.sleep(20)
        except (OSError, TimeoutError):
            time.sleep(10)
    return f"✗ {name}：重试 3 次都失败"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only")
    ap.add_argument("--force", action="store_true")
    a = ap.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    names = a.only.split(",") if a.only else list(ART)
    todo = [n for n in names if a.force or not (OUT / f"{n}.webp").exists()]
    with ThreadPoolExecutor(6) as ex:
        for line in ex.map(make, todo):
            print(line, flush=True)
    sys.exit(0)


if __name__ == "__main__":
    main()
