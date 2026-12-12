#!/usr/bin/env python3
"""睡前故事的封面小图：用每个故事第 1 页的插图缩成 360x240，打包在应用里（故事屋一打开就有封面，不用等下载）。

  python3 tools/make_story_covers.py    # 改了故事或第 1 页插图后运行一次
"""
import json
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
stories = json.loads((ROOT / "enlighten/src/main/assets/course/stories.json").read_text(encoding="utf-8"))["stories"]
total = 0
for s in stories:
    src = ROOT / "art/library" / f"{s['pages'][0]['img']}.webp"
    dst = ROOT / "art/library" / f"storycover_{s['id']}.webp"
    Image.open(src).convert("RGB").resize((360, 240), Image.LANCZOS).save(dst, "WEBP", quality=80, method=6)
    total += dst.stat().st_size
print(f"{len(stories)} 张封面，共 {total // 1024} KB")
