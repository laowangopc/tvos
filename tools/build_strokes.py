#!/usr/bin/env python3
"""汉字笔顺数据：从 hanzi-writer-data（Arphic Public License，源自 Make Me a Hanzi）里取识字课用到的字，打包进启蒙乐园。

  # 先下载数据包（npm 上的压缩包），解压到任意目录
  curl -sSL -o hwd.tgz https://registry.npmjs.org/hanzi-writer-data/-/hanzi-writer-data-2.0.1.tgz && tar -xzf hwd.tgz
  python3 tools/build_strokes.py package/     # package/ 是解压出来的目录

输出 enlighten/src/main/assets/stroke/strokes.json（{字: {"s": [每一笔的轮廓], "m": [每一笔的中线点]}}）
和许可证 ARPHICPL.TXT（按许可证要求随数据一起分发）。坐标是 1024×1024，y 轴朝上（画的时候 y' = 900 - y）。
"""
import json
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
src = Path(sys.argv[1] if len(sys.argv) > 1 else "package")
out = ROOT / "enlighten/src/main/assets/stroke"
out.mkdir(parents=True, exist_ok=True)

chars = []
for f in sorted((ROOT / "enlighten/src/main/assets/course").glob("hanzi*.json")):
    for h in json.loads(f.read_text(encoding="utf-8")):
        if h["c"] not in chars:
            chars.append(h["c"])

data, missing = {}, []
for c in chars:
    p = src / f"{c}.json"
    if not p.exists():
        missing.append(c)
        continue
    d = json.loads(p.read_text(encoding="utf-8"))
    data[c] = {"s": d["strokes"], "m": d["medians"]}
(out / "strokes.json").write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
shutil.copy(src / "ARPHICPL.TXT", out / "ARPHICPL.TXT")
size = (out / "strokes.json").stat().st_size
print(f"{len(data)} 个字，{size // 1024} KB" + (f"；没有数据：{''.join(missing)}" if missing else ""))
