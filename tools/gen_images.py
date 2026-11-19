#!/usr/bin/env python3
"""用 OpenAI 图片接口批量生成插图。

插图清单在 art/catalog.json（名字、中文、英文、用在哪些课、画什么）。生成的图存在 art/library/（素材库，
不进应用）；课程用到的图（course/*.json 里的 img）自动复制到 enlighten/src/main/assets/img/ 打包进应用。

  python3 tools/gen_images.py                    # 生成素材库里还没有的图，并更新应用里用到的图
  python3 tools/gen_images.py --only cat,dog     # 只生成这几张
  python3 tools/gen_images.py --force --only cat # 重新生成某一张
  python3 tools/gen_images.py --sync             # 不生成，只把课程用到的图复制进应用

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
APP_IMG = ROOT / "enlighten/src/main/assets/img"
COURSES = ROOT / "enlighten/src/main/assets/course"
SIZE = 512  # 电视上最大显示约 270dp，512 像素足够清楚
MODEL = os.environ.get("IMAGE_MODEL", "gpt-image-2.6-flare")

# 统一画风：所有图都带上这段，保证几百张看起来是一套
STYLE = ("Children's picture-book illustration for a preschool learning app on TV. "
         "Flat vector style with soft rounded shapes, gentle thick outlines, warm cheerful colors, "
         "simple and instantly recognizable, a single subject centered with generous margin, "
         "plain warm cream background (#FFF6E8), no text, no letters, no numbers, no watermark.")


def generate(prompt: str) -> bytes:
    body = json.dumps({"model": MODEL, "prompt": prompt, "size": "1024x1024", "quality": "medium", "n": 1}).encode()
    req = urllib.request.Request("https://api.openai.com/v1/images/generations", data=body, headers={
        "Content-Type": "application/json", "Authorization": "Bearer " + os.environ.get("OPENAI_API_KEY", "proxy-injected")})
    with urllib.request.urlopen(req, timeout=240) as r:
        d = json.load(r)
    return base64.b64decode(d["data"][0]["b64_json"])


def shrink(png: bytes) -> bytes:
    from PIL import Image
    im = Image.open(io.BytesIO(png)).convert("RGB").resize((SIZE, SIZE), Image.LANCZOS)
    out = io.BytesIO()
    im.save(out, "WEBP", quality=86, method=6)  # WebP：比 PNG 小近 10 倍，安卓 5 起都支持
    return out.getvalue()


class Fatal(Exception):
    pass


def make(item: dict) -> str:
    dest = LIBRARY / f"{item['name']}.webp"
    for _ in range(3):
        try:
            dest.write_bytes(shrink(generate(f"{item['subject']}. {STYLE}")))
            return f"✓ {item['name']}（{item['zh']}）"
        except urllib.error.HTTPError as e:
            msg = e.read().decode(errors="replace")[:300]
            if e.code < 500 and e.code != 429:
                raise Fatal(f"✗ {item['name']}：{e.code} {msg}")
            time.sleep(20)
        except (OSError, TimeoutError):
            time.sleep(10)
    return f"✗ {item['name']}：重试 3 次都失败（下次运行会再试）"


def sync():
    """把课程用到的图复制进应用；应用里不再用到的图删掉"""
    used = set()

    def walk(x):
        if isinstance(x, dict):
            if isinstance(x.get("img"), str):
                used.add(x["img"])
            for v in x.values():
                walk(v)
        elif isinstance(x, list):
            for v in x:
                walk(v)

    for f in COURSES.glob("*.json"):
        walk(json.loads(f.read_text(encoding="utf-8")))
    APP_IMG.mkdir(parents=True, exist_ok=True)
    missing = []
    for n in sorted(used):
        src = LIBRARY / f"{n}.webp"
        if not src.exists():
            missing.append(n)
            continue
        dst = APP_IMG / src.name
        if not dst.exists() or dst.read_bytes() != src.read_bytes():
            shutil.copyfile(src, dst)
    for f in APP_IMG.glob("*.webp"):
        if f.stem not in used:
            f.unlink()
    print(f"应用里的插图：{len(used) - len(missing)} 张" + (f"；素材库还缺 {missing}" if missing else ""))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="只生成这些（逗号分隔的图片名）")
    ap.add_argument("--force", action="store_true", help="已经有图也重新生成")
    ap.add_argument("--sync", action="store_true", help="不生成，只更新应用里的图")
    ap.add_argument("--workers", type=int, default=4, help="同时生成几张")
    a = ap.parse_args()
    if not a.sync:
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
