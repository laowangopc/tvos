#!/usr/bin/env python3
"""生成自动升级用的文件：把三个正式签名的 APK 和升级清单 update.json 放到 dist/update/。

  ./gradlew assembleRelease            # 先编译（要配好正式签名）
  python3 tools/make_update.py --notes "修复了……"

之后 tools/publish_server.sh apk 会把 dist/update/ 发布到服务器的 /dist/apk/ 目录，
电视每天检查一次 apk/update.json，发现版本号更大就提示家长更新。
版本号来自 gradle.properties 的 appVersionCode / appVersionName：每次发版记得把 appVersionCode 加 1。
"""
import argparse
import hashlib
import json
import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APPS = {"launcher": "com.jianzhuomian.launcher", "quiz": "com.jianzhuomian.quiz", "manager": "com.jianzhuomian.manager",
        "enlighten": "com.jianzhuomian.enlighten"}


def prop(name: str) -> str:
    m = re.search(rf"^{name}=(.*)$", (ROOT / "gradle.properties").read_text(encoding="utf-8"), re.M)
    if not m or not m.group(1).strip():
        sys.exit(f"gradle.properties 里没有 {name}")
    return m.group(1).strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--notes", default="", help="更新说明，会显示在电视上")
    ap.add_argument("--out", default=str(ROOT / "dist" / "update"))
    a = ap.parse_args()
    out = Path(a.out)
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    apps = {}
    for module, pkg in APPS.items():
        src = ROOT / module / "build" / "outputs" / "apk" / "release" / f"{module}-release.apk"
        if not src.exists():
            sys.exit(f"找不到 {src.relative_to(ROOT)}，请先运行 ./gradlew assembleRelease")
        data = src.read_bytes()
        (out / f"{module}.apk").write_bytes(data)
        apps[pkg] = {"url": f"{module}.apk", "sha256": hashlib.sha256(data).hexdigest(), "size": len(data)}
    manifest = {"version_code": int(prop("appVersionCode")), "version_name": prop("appVersionName"), "notes": a.notes, "apps": apps}
    (out / "update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"✓ {manifest['version_name']}（{manifest['version_code']}）→ {out}")
    for pkg, i in apps.items():
        print(f"  {i['url']:<14} {i['size']:>8} 字节  {i['sha256'][:16]}…")


if __name__ == "__main__":
    main()
