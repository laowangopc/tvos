#!/usr/bin/env python3
"""用 OpenAI 图片接口批量生成插图。

插图清单在 art/catalog.json（名字、中文、英文、用在哪些课、画什么）。生成的图存在 art/library/（素材库）。
哪些打包进应用、哪些放到服务器用到时下载，由 tools/build_content.py 决定。

  python3 tools/gen_images.py                    # 生成素材库里还没有的图，并更新应用里用到的图
  python3 tools/gen_images.py --only cat,dog     # 只生成这几张
  python3 tools/gen_images.py --force --only cat # 重新生成某一张

需要环境变量 OPENAI_API_KEY（云端会话里由网络代理代填，设成任意值即可）。
"""
import argparse
import base64
import io
import json
import os
import shutil
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "art/catalog.json"
LIBRARY = ROOT / "art/library"
SIZE = 512  # 电视上最大显示约 270dp，512 像素足够清楚
MODEL = os.environ.get("IMAGE_MODEL", "gpt-image-2.6-flare")

# 统一画风：所有图都带上这段，保证几百张看起来是一套
STYLE = ("Children's picture-book illustration for a preschool learning app on TV. "
         "Flat vector style with soft rounded shapes, gentle thick outlines, warm cheerful colors, "
         "simple and instantly recognizable, a single subject centered with generous margin, "
         "plain warm cream background (#FFF6E8), no text, no letters, no numbers, no watermark.")


# 地图、背景等横向场景：画满整个画面，不要单个物体居中
SCENE_STYLE = ("Children's picture-book illustration for a preschool learning app on TV, wide landscape scene. "
               "Flat vector style with soft rounded shapes, gentle outlines, warm cheerful pastel colors, "
               "fills the whole frame edge to edge, calm and uncluttered, no text, no letters, no numbers, no signs with writing, no watermark.")


def generate(prompt: str, size: str = "1024x1024") -> bytes:
    body = json.dumps({"model": MODEL, "prompt": prompt, "size": size, "quality": "medium", "n": 1}).encode()
    req = urllib.request.Request("https://api.openai.com/v1/images/generations", data=body, headers={
        "Content-Type": "application/json", "Authorization": "Bearer " + os.environ.get("OPENAI_API_KEY", "proxy-injected")})
    with urllib.request.urlopen(req, timeout=240) as r:
        d = json.load(r)
    return base64.b64decode(d["data"][0]["b64_json"])


# 睡前故事：全屏横图，画风柔和温暖；夜里的场景用安静的深蓝紫色调
STORY_STYLE = ("Children's bedtime picture-book illustration for a TV story app, wide landscape composition, "
               "soft painterly watercolor look, gentle rounded shapes, warm cozy lighting, calm and soothing, "
               "main character clearly visible in the middle, the bottom quarter of the picture kept simple and calm for subtitles, "
               "no text, no letters, no numbers, no watermark.")


def shrink(png: bytes, wide: bool = False, story: bool = False) -> bytes:
    from PIL import Image
    im = Image.open(io.BytesIO(png)).convert("RGB")
    # 场景图保留 1536x1024 原尺寸（电视全屏背景）；故事页缩到 1280 宽（一个故事 7 张，要下载）；物体图缩到 512
    if story:
        im = im.resize((1280, 853), Image.LANCZOS)
    elif not wide:
        im = im.resize((SIZE, SIZE), Image.LANCZOS)
    out = io.BytesIO()
    im.save(out, "WEBP", quality=80 if story else 86, method=6)  # WebP：比 PNG 小近 10 倍，安卓 5 起都支持
    return out.getvalue()


class Fatal(Exception):
    pass


def make(item: dict) -> str:
    dest = LIBRARY / f"{item['name']}.webp"
    for _ in range(3):
        try:
            story = item.get("style") == "story"
            wide = item.get("style") == "scene" or story
            # 方形场景（古诗插图）：像场景图一样画满画面，但还是 512 的方图
            square_scene = item.get("style") == "square_scene"
            prompt = f"{item['subject']}. {STORY_STYLE if story else SCENE_STYLE.replace('wide landscape scene', 'square scene') if square_scene else SCENE_STYLE if wide else STYLE}"
            dest.write_bytes(shrink(generate(prompt, "1536x1024" if wide else "1024x1024"), wide, story))
            return f"✓ {item['name']}（{item['zh']}）"
        except urllib.error.HTTPError as e:
            msg = e.read().decode(errors="replace")[:300]
            # 余额不足也是 429：不是「太忙」，重试没用，直接告诉家长去充值
            if (e.code < 500 and e.code != 429) or "insufficient_quota" in msg or "credit" in msg:
                raise Fatal(f"✗ {item['name']}：{e.code} {msg}")
            time.sleep(20)
        except (OSError, TimeoutError):
            time.sleep(10)
    return f"✗ {item['name']}：重试 3 次都失败（下次运行会再试）"


def sync():
    """哪些插图打包进应用、哪些放到服务器，由 tools/build_content.py 决定"""
    print("插图已更新到素材库 art/library/。运行 python3 tools/build_content.py 更新应用里打包的内容")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="只生成这些（逗号分隔的图片名）")
    ap.add_argument("--force", action="store_true", help="已经有图也重新生成")
    ap.add_argument("--workers", type=int, default=4, help="同时生成几张")
    a = ap.parse_args()
    if True:
        items = json.loads(CATALOG.read_text(encoding="utf-8"))
        if a.only:
            want = set(a.only.split(","))
            items = [i for i in items if i["name"] in want]
        LIBRARY.mkdir(parents=True, exist_ok=True)
        todo = [i for i in items if a.force or not (LIBRARY / f"{i['name']}.webp").exists()]
        print(f"要生成 {len(todo)} 张（素材库共 {len(items)} 张）", flush=True)
        try:
            with ThreadPoolExecutor(a.workers) as ex:
                for line in ex.map(make, todo):
                    print(line, flush=True)
        except Fatal as e:
            sys.exit(str(e))
    sync()


if __name__ == "__main__":
    main()
