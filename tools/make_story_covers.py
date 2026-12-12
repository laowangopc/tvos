#!/usr/bin/env python3
"""睡前故事的封面小图：用每个故事第 1 页的插图缩成 360x240，打包在应用里（故事屋一打开就有封面，不用等下载）。

  python3 tools/make_story_covers.py    # 改了故事或第 1 页插图后运行一次
"""
import json
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
total = n = 0
# 书架：内容文件、封面小图前缀（和应用里 Shelf 一致）
for file, prefix in [("stories.json", "storycover_"), ("whys.json", "whycover_")]:
    stories = json.loads((ROOT / "enlighten/src/main/assets/course" / file).read_text(encoding="utf-8"))["stories"]
    for s in stories:
        src = ROOT / "art/library" / f"{s['pages'][0]['img']}.webp"
        if not src.exists():
            print(f"还没有插图：{src.name}（先运行 tools/gen_images.py）")
            continue
        dst = ROOT / "art/library" / f"{prefix}{s['id']}.webp"
        Image.open(src).convert("RGB").resize((360, 240), Image.LANCZOS).save(dst, "WEBP", quality=80, method=6)
        total += dst.stat().st_size
        n += 1
print(f"{n} 张封面，共 {total // 1024} KB")
