#!/usr/bin/env python3
"""用 OpenAI 图片接口批量生成「启蒙乐园」的插图，放到 enlighten/src/main/assets/img/<名字>.webp。

  python3 tools/gen_images.py --only ri,yue      # 先生成几张看画风
  python3 tools/gen_images.py                    # 生成所有还没有图的
  python3 tools/gen_images.py --force --only ri  # 重新生成某一张

需要环境变量 OPENAI_API_KEY（云端会话里由网络代理代填，设成任意值即可）。
已经有图的会跳过，所以可以分几次跑。模型默认 gpt-image-2.6-flare（可用环境变量 IMAGE_MODEL 换）。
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
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "enlighten/src/main/assets/img"
SIZE = 512  # 电视上最大显示约 270dp，512 像素足够清楚
MODEL = os.environ.get("IMAGE_MODEL", "gpt-image-2.6-flare")

# 统一画风：所有图都带上这段，保证几百张看起来是一套
STYLE = ("Children's picture-book illustration for a preschool learning app on TV. "
         "Flat vector style with soft rounded shapes, gentle thick outlines, warm cheerful colors, "
         "simple and instantly recognizable, a single subject centered with generous margin, "
         "plain warm cream background (#FFF6E8), no text, no letters, no numbers, no watermark.")

# 每张图画什么（英文描述更稳定）。键是 hanzi1.json 里的 img
SUBJECTS = {
    "ri": "a smiling bright sun with short rays",
    "yue": "a crescent moon with a few small stars",
    "shan": "three green mountains, the middle one tallest",
    "shui": "a clear blue water drop splashing into small waves",
    "huo": "a friendly campfire flame on a few logs",
    "mu": "a big leafy tree with a brown trunk",
    "ren": "a cheerful child standing with arms open",
    "kou": "a smiling open mouth with lips, close-up",
    "shou": "an open child's hand waving, palm facing viewer",
    "eye": "one big friendly eye with eyelashes",
    "er": "a child's ear, side view, cute and simple",
    "tian": "a square farm field divided into four green plots",
    "tu": "a mound of brown soil with a tiny sprout",
    "shi": "a few smooth grey stones piled together",
    "yun": "a fluffy white cloud on a light blue patch of sky",
    "yu_rain": "a grey cloud with rain drops falling",
    "hua": "a red flower with a green stem and two leaves",
    "cao": "a tuft of green grass",
    "niao": "a little bird perched on a branch",
    "yu_fish": "a cute orange fish swimming",
    "niu": "a friendly cow with spots",
    "yang": "a fluffy white sheep",
    "ma": "a brown horse standing",
    "chong": "a cute green caterpillar on a leaf",
    "zhu": "green bamboo stalks with leaves",
    "mi": "a bowl of white cooked rice",
    "men": "a wooden front door, closed",
    "che": "a red toy car, side view",
    "xing": "a few shining yellow stars",
    "guo": "a basket of fruit: an apple, a banana and grapes",
}


def generate(prompt: str) -> bytes:
    body = json.dumps({"model": MODEL, "prompt": prompt, "size": "1024x1024", "quality": "medium", "n": 1}).encode()
    req = urllib.request.Request("https://api.openai.com/v1/images/generations", data=body, headers={
        "Content-Type": "application/json", "Authorization": "Bearer " + os.environ.get("OPENAI_API_KEY", "proxy-injected")})
    with urllib.request.urlopen(req, timeout=180) as r:
        d = json.load(r)
    return base64.b64decode(d["data"][0]["b64_json"])


def shrink(png: bytes) -> bytes:
    from PIL import Image
    im = Image.open(io.BytesIO(png)).convert("RGB").resize((SIZE, SIZE), Image.LANCZOS)
    out = io.BytesIO()
    im.save(out, "WEBP", quality=86, method=6)  # WebP：比 PNG 小近 10 倍，安卓 5 起都支持
    return out.getvalue()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="只生成这些（逗号分隔的图片名）")
    ap.add_argument("--force", action="store_true", help="已经有图也重新生成")
    a = ap.parse_args()
    hanzi = json.loads((ROOT / "enlighten/src/main/assets/course/hanzi1.json").read_text(encoding="utf-8"))
    names = [h["img"] for h in hanzi]
    missing = [n for n in names if n not in SUBJECTS]
    if missing:
        sys.exit(f"这些图还没写画什么：{missing}")
    if a.only:
        names = [n for n in names if n in a.only.split(",")]
    OUT.mkdir(parents=True, exist_ok=True)
    for n in names:
        dest = OUT / f"{n}.webp"
        if dest.exists() and not a.force:
            continue
        for attempt in range(3):
            try:
                dest.write_bytes(shrink(generate(f"{SUBJECTS[n]}. {STYLE}")))
                print(f"✓ {n}", flush=True)
                break
            except urllib.error.HTTPError as e:
                if e.code < 500:
                    sys.exit(f"✗ {n}：{e.code} {e.read().decode(errors='replace')[:300]}")
                print(f"… {n} 服务器错误 {e.code}，重试", flush=True)
            except (OSError, TimeoutError) as e:  # 网络中断：等一下再试
                print(f"… {n} 网络中断（{e}），重试", flush=True)
            time.sleep(10)
        else:
            sys.exit(f"✗ {n}：重试 3 次都失败")


if __name__ == "__main__":
    main()
