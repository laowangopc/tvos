#!/usr/bin/env python3
"""决定启蒙乐园的插图和录音哪些打包进应用、哪些放到服务器上用到时再下载。

素材都在 art/：插图 art/library/*.webp，录音 art/audio/*.mp3（tools/gen_images.py、tools/gen_audio.py 生成）。
先跑 ./gradlew :enlighten:testDebugUnitTest，它会写出 enlighten/build/packs.json（每门课用到哪些文件）。

  python3 tools/build_content.py           # 更新应用里打包的素材（enlighten/src/main/assets/img、audio）
  python3 tools/build_content.py --dist    # 另外生成 dist/enlighten/：下载用的文件和清单 index.json
  python3 tools/build_content.py --check   # 只检查应用里打包的素材对不对（CI 用），不改文件

打包进应用的：每门课都会说的话 + BUNDLED 里的课（装好就能离线上课）。
其余课程的文件放到服务器 /dist/enlighten/f/<内容指纹>.<后缀>：文件名由内容决定，内容变了地址就变，电视不会拿到旧缓存。
每门课另有一个整课包（zip）：第一次打开时一次下载完；以后只缺几个文件时单独下载。
"""
import argparse
import hashlib
import json
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ART = {"img": ROOT / "art/library", "audio": ROOT / "art/audio"}
APP = ROOT / "enlighten/src/main/assets"
PACKS = ROOT / "enlighten/build/packs.json"
DIST = ROOT / "dist/enlighten"
# 装好就能用的课：识字第 1 级、数学启蒙
BUNDLED = {"hanzi", "math"}


def source(rel: str) -> Path:
    kind, name = rel.split("/", 1)
    return ART[kind] / name


def sha(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dist", action="store_true")
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()
    if not PACKS.exists():
        sys.exit("没有 enlighten/build/packs.json：先运行 ./gradlew :enlighten:testDebugUnitTest")
    packs = json.loads(PACKS.read_text(encoding="utf-8"))
    bundled = set(packs["common"])
    for cid in BUNDLED:
        bundled |= set(packs["courses"].get(cid, []))
    everything = bundled | {f for fs in packs["courses"].values() for f in fs}
    missing = sorted(f for f in everything if not source(f).exists())
    if missing:
        sys.exit(f"素材缺 {len(missing)} 个（先运行 gen_images.py / gen_audio.py）：{missing[:8]}")

    # 应用里打包的素材
    want = {f: source(f) for f in bundled}
    have = {f"{d.name}/{p.name}": p for d in (APP / "img", APP / "audio") if d.exists() for p in d.iterdir()}
    extra = sorted(set(have) - set(want))
    wrong = sorted(f for f in want if f not in have or have[f].read_bytes() != want[f].read_bytes())
    if a.check:
        if extra or wrong:
            sys.exit(f"应用里打包的素材和课程不一致：多了 {len(extra)} 个，缺或不同 {len(wrong)} 个。运行 python3 tools/build_content.py 更新")
        print(f"✓ 应用里打包的素材正确（{len(want)} 个）")
    else:
        for f in extra:
            have[f].unlink()
        for f in wrong:
            dst = APP / f
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(want[f], dst)
        size = sum(p.stat().st_size for p in want.values())
        print(f"应用里打包：{len(want)} 个文件，{size / 1e6:.1f}MB（删 {len(extra)}，更新 {len(wrong)}）")

    if a.dist:
        import zipfile
        shutil.rmtree(DIST, ignore_errors=True)
        (DIST / "f").mkdir(parents=True)
        index, files = {}, {}
        for cid, fs in sorted(packs["courses"].items()):
            if cid in BUNDLED:
                continue
            entries = []
            for f in sorted(set(fs) - bundled):
                p = source(f)
                h = sha(p)
                name = f"{h[:20]}{p.suffix}"
                if name not in files:
                    shutil.copyfile(p, DIST / "f" / name)
                    files[name] = p.stat().st_size
                entries.append([f, h, p.stat().st_size])
            # 整门课打成一个包：第一次打开时一次下载完，比几百个小文件快得多。
            # 只存不压缩（webp、mp3 本来就压缩过），文件顺序和时间固定，内容不变时包也不变
            tmp = DIST / f"{cid}.zip"
            with zipfile.ZipFile(tmp, "w", zipfile.ZIP_STORED) as z:
                for f, _, _ in entries:
                    info = zipfile.ZipInfo(f, date_time=(2020, 1, 1, 0, 0, 0))
                    z.writestr(info, source(f).read_bytes())
            ph = sha(tmp)
            pack = DIST / "f" / f"{ph[:20]}.zip"
            tmp.rename(pack)
            index[cid] = {"pack": [ph, pack.stat().st_size], "files": entries}
        total = sum(files.values())
        packs_total = sum(v["pack"][1] for v in index.values())
        version = hashlib.sha256(json.dumps(index, sort_keys=True).encode()).hexdigest()[:16]
        (DIST / "index.json").write_text(json.dumps({"version": version, "courses": index}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        print(f"服务器下载内容：{len(index)} 门课（整课包共 {packs_total / 1e6:.1f}MB），单个文件 {len(files)} 个 {total / 1e6:.1f}MB，版本 {version}")


if __name__ == "__main__":
    main()
