#!/usr/bin/env python3
"""检查题库格式，并维护在线题库的清单文件 index.json。

  python3 tools/validate_questions.py                  只检查（清单过期也会报错）
  python3 tools/validate_questions.py --update-index   检查并更新清单（改完题目后运行一次）
"""
import datetime
import hashlib
import json
import pathlib
import sys
from collections import Counter

MANIFEST = "index.json"

SUBJECTS = {"语文", "拼音", "数学", "英语", "常识", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治"}
root = pathlib.Path(__file__).resolve().parent.parent / "quiz/src/main/assets/questions"
errors, total, per = [], 0, Counter()
seen = {}

files = sorted(f for f in root.glob("*.json") if f.name != MANIFEST)
for f in files:
    try:
        data = json.loads(f.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        errors.append(f"{f.name}: JSON 格式错误 {e}")
        continue
    for i, q in enumerate(data):
        where = f"{f.name}#{i}"
        total += 1
        for k in ("s", "g", "q", "a", "w"):
            if k not in q:
                errors.append(f"{where}: 缺少字段 {k}")
        if errors and errors[-1].startswith(where):
            continue
        if q["s"] not in SUBJECTS:
            errors.append(f"{where}: 未知科目 {q['s']}")
        if not isinstance(q["g"], int) or not 0 <= q["g"] <= 12:
            errors.append(f"{where}: 年级应为 0-12（0 是学龄前）")
        w = q["w"]
        if len(w) != 3:
            errors.append(f"{where}: 需要正好 3 个干扰项")
        opts = [q["a"], *w]
        if len(set(opts)) != len(opts):
            errors.append(f"{where}: 选项有重复 {opts}")
        if any(not str(o).strip() for o in opts):
            errors.append(f"{where}: 有空选项")
        key = (q["s"], q["q"])
        if key in seen:
            errors.append(f"{where}: 与 {seen[key]} 题干重复")
        seen[key] = where
        per[(q["g"], q["s"])] += 1

# ---- 清单：version 是所有题库文件内容的摘要，题目一变它就变，电视据此判断要不要下载
digest = hashlib.sha256()
for f in files:
    digest.update(f.name.encode() + b"\0" + f.read_bytes())
version = digest.hexdigest()[:16]
manifest_path = root / MANIFEST
try:
    current = json.loads(manifest_path.read_text(encoding="utf-8"))
except (FileNotFoundError, json.JSONDecodeError):
    current = {}
expected_files = [f.name for f in files]
stale = current.get("version") != version or current.get("files") != expected_files
if "--update-index" in sys.argv[1:]:
    if stale and not errors:
        manifest_path.write_text(json.dumps({
            "version": version,
            "updated": datetime.date.today().isoformat(),
            "count": total,
            "files": expected_files,
        }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"已更新 {MANIFEST}：version {version}")
elif stale:
    errors.append(f"{MANIFEST} 已过期：改完题目后请运行 python3 tools/validate_questions.py --update-index")

for e in errors:
    print("✗", e)
print(f"共 {total} 题，{len(errors)} 个问题")
for g in range(0, 13):
    row = [f"{s}{per[(g, s)]}" for s in sorted(SUBJECTS) if per[(g, s)]]
    print(f"  {'学龄前' if g == 0 else f'{g:>2} 年级'}: {' '.join(row)}")
sys.exit(1 if errors else 0)
