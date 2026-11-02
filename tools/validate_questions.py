#!/usr/bin/env python3
"""检查题库格式：python3 tools/validate_questions.py"""
import json
import pathlib
import sys
from collections import Counter

SUBJECTS = {"语文", "数学", "英语", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治"}
root = pathlib.Path(__file__).resolve().parent.parent / "quiz/src/main/assets/questions"
errors, total, per = [], 0, Counter()
seen = {}

for f in sorted(root.glob("*.json")):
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
        if not isinstance(q["g"], int) or not 1 <= q["g"] <= 12:
            errors.append(f"{where}: 年级应为 1-12")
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

for e in errors:
    print("✗", e)
print(f"共 {total} 题，{len(errors)} 个问题")
for g in range(1, 13):
    row = [f"{s}{per[(g, s)]}" for s in sorted(SUBJECTS) if per[(g, s)]]
    print(f"  {g:>2} 年级: {' '.join(row)}")
sys.exit(1 if errors else 0)
